package com.payneteasy.herdrwatch.http;

import com.payneteasy.herdrwatch.HostStore;
import com.payneteasy.herdrwatch.Registry;
import com.payneteasy.herdrwatch.model.HostDef;
import com.payneteasy.herdrwatch.model.Model.HostState;
import com.payneteasy.herdrwatch.sessions.HostFreshness;
import com.payneteasy.herdrwatch.sessions.LaunchArgs;
import com.payneteasy.herdrwatch.sessions.Placement;
import com.payneteasy.herdrwatch.sessions.SessionRecord;
import com.payneteasy.herdrwatch.sessions.SessionRecord.State;
import com.payneteasy.herdrwatch.sessions.SessionRecordStore;
import com.payneteasy.herdrwatch.sessions.SessionRecorder;
import com.payneteasy.herdrwatch.sessions.ResumeCommands;
import com.payneteasy.herdrwatch.sessions.SessionActions;
import com.payneteasy.herdrwatch.sessions.SessionActions.ActionError;
import com.payneteasy.herdrwatch.sessions.SessionsConfig;
import com.payneteasy.herdrwatch.sessions.TranscriptBackups;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.POST;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * /api/sessions — записи разговоров агентов (openspec change add-session-archive, task 2.4).
 *
 * GET    — список с фильтрами {@code state} (all | active | archived | ACTIVE…), {@code q},
 *          {@code machine}, {@code agent} и сортировкой {@code sort=<поле>:<asc|desc>}.
 * GET    /{id} — одна запись.
 * PATCH  /{id} — правка флагов запуска и заметки.
 * DELETE /{id} — удалить архивную запись и её копию транскрипта (транскрипт агента на машине не трогается).
 * POST   /{id}/archive — архив: проверки, флаги, копия транскрипта, закрытие терминала.
 * POST   /{id}/restore — восстановление на хост хранилища; 202, запись в RESTORING.
 * GET    /{id}/preview — последние строки экрана панели (для подтверждения архива).
 */
@Path("/api/sessions")
@Produces(MediaType.APPLICATION_JSON)
public class SessionsResource {

    @Inject SessionRecordStore records;
    @Inject SessionRecorder recorder;
    @Inject HostStore hosts;
    @Inject Registry registry;
    @Inject SessionActions actions;
    @Inject TranscriptBackups transcripts;
    @Inject SessionsConfig config;

    /** Живое размещение разговора + свежесть состояния его хоста (D12). */
    public record LivePlacement(
            String hostId, String backend, String paneId, String workspaceId, String tabId,
            String status, boolean confirmed, String title,
            String health, Long observedAt, boolean fresh
    ) {}

    public record SessionView(
            String id,
            String sessionStore,
            String agentKind,
            String sessionRefKind,
            String agentSessionId,
            String refConfidence,
            String cwd,
            String workspaceLabel,
            String branch,
            boolean worktree,
            List<String> launchArgs,      // null — ещё не сняты
            String state,                 // ACTIVE | ARCHIVING | ARCHIVED | RESTORING | FAILED
            String lastStatus,
            long firstSeenAt,
            long lastActivityAt,
            Long archivedAt,
            Long restoredAt,
            boolean transcriptBackup,
            String lastError,
            String note,
            Placement lastPlacement,
            List<LivePlacement> placements,
            String liveStatus,            // статус по живым размещениям; null — нигде не открыт
            String resumeCommandLine      // «скопировать команду»: cd '<cwd>' && …; null — не собрать
    ) {}

    /** POST restore: на какой хост хранилища (null — где разговор был последним). */
    public record RestoreRequest(String host) {}

    public record Preview(String text) {}

    /** PATCH: null — поле не меняется. */
    public record SessionPatch(List<String> launchArgs, String note) {}

    private static final int NOTE_MAX = 2000;

    @GET
    public List<SessionView> list(@QueryParam("state") String state,
                                  @QueryParam("q") String q,
                                  @QueryParam("machine") String machine,
                                  @QueryParam("agent") String agent,
                                  @QueryParam("sort") String sort) {
        Set<State> states = states(state);
        String needle = q == null || q.isBlank() ? null : q.trim().toLowerCase(Locale.ROOT);
        long now = Instant.now().getEpochSecond();
        List<SessionView> out = new ArrayList<>();
        for (SessionRecord r : records.all()) {
            if (states != null && !states.contains(r.state())) continue;
            if (agent != null && !agent.isBlank() && !agent.trim().equalsIgnoreCase(r.agentKind())) continue;
            if (needle != null && !matches(r, needle)) continue;
            SessionView v = view(r, now);
            if (machine != null && !machine.isBlank() && !onMachine(v, machine.trim())) continue;
            out.add(v);
        }
        out.sort(comparator(sort));
        return out;
    }

    @GET
    @Path("/{id}")
    public Response get(@PathParam("id") String id) {
        return records.get(id)
                .map(r -> Response.ok(view(r, Instant.now().getEpochSecond())).build())
                .orElseGet(SessionsResource::notFound);
    }

    @PATCH
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response patch(@PathParam("id") String id, SessionPatch patch) {
        if (records.get(id).isEmpty()) return notFound();
        if (patch == null) return badRequest(Map.of("body", "Send launchArgs and/or note"));
        Map<String, String> errors = new LinkedHashMap<>();
        List<String> args = null;
        if (patch.launchArgs() != null) {
            if (patch.launchArgs().stream().anyMatch(a -> a == null)) {
                errors.put("launchArgs", "Arguments must be strings");
            } else if (LaunchArgs.anyControlChars(patch.launchArgs())) {
                // строка восстановления набирается в терминал — управляющие символы её правят (D11)
                errors.put("launchArgs", "Arguments must not contain control characters");
            } else {
                args = patch.launchArgs();
            }
        }
        if (patch.note() != null) {
            if (patch.note().length() > NOTE_MAX) errors.put("note", "Keep the note under " + NOTE_MAX + " characters");
            else if (patch.note().chars().anyMatch(c -> (c < 0x20 && c != '\n' && c != '\t') || (c >= 0x7F && c <= 0x9F)))
                errors.put("note", "The note must not contain control characters");
        }
        if (!errors.isEmpty()) return Response.status(422).entity(Map.of("errors", errors)).build();

        List<String> finalArgs = args;
        SessionRecord updated = records.update(id, r -> {
            SessionRecord.Builder b = r.toBuilder();
            // флаги, выбирающие разговор, вычищаются: восстановление продолжит ровно этот (D2)
            if (finalArgs != null) b.launchArgs(LaunchArgs.strip(r.agentKind(), finalArgs));
            if (patch.note() != null) b.note(patch.note().isBlank() ? null : patch.note());
            return b.build();
        }).orElseThrow();
        return Response.ok(view(updated, Instant.now().getEpochSecond())).build();
    }

    @DELETE
    @Path("/{id}")
    public Response delete(@PathParam("id") String id) {
        SessionRecord r = records.get(id).orElse(null);
        if (r == null) return notFound();
        if (r.state() != State.ARCHIVED && r.state() != State.FAILED) {
            return Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("errors", Map.of("state", "Only archived or failed sessions can be deleted")))
                    .build();
        }
        try {
            transcripts.delete(r);   // наша копия; транскрипт агента на машине не трогаем никогда
        } catch (java.io.IOException e) {
            return Response.serverError()
                    .entity(Map.of("errors", Map.of("transcriptBackup", "Could not delete the backup: " + e.getMessage())))
                    .build();
        }
        records.delete(id);
        return Response.noContent().build();
    }

    @POST
    @Path("/{id}/archive")
    public Response archive(@PathParam("id") String id,
                            @QueryParam("force") @DefaultValue("false") boolean force,
                            @QueryParam("backup") Boolean backup) {
        try {
            SessionRecord r = actions.archive(id, force, backup);
            return Response.ok(view(r, Instant.now().getEpochSecond())).build();
        } catch (ActionError e) {
            return actionError(e);
        }
    }

    @POST
    @Path("/{id}/restore")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response restore(@PathParam("id") String id, RestoreRequest req) {
        try {
            SessionRecord r = actions.startRestore(id, req != null ? req.host() : null);
            return Response.status(Response.Status.ACCEPTED).entity(view(r, Instant.now().getEpochSecond())).build();
        } catch (ActionError e) {
            return actionError(e);
        }
    }

    @GET
    @Path("/{id}/preview")
    public Response preview(@PathParam("id") String id, @QueryParam("lines") @DefaultValue("15") int lines) {
        try {
            return Response.ok(new Preview(actions.preview(id, lines))).build();
        } catch (ActionError e) {
            return actionError(e);
        }
    }

    private static Response actionError(ActionError e) {
        return Response.status(e.status()).entity(Map.of("errors", Map.of("action", e.getMessage()))).build();
    }

    // --- helpers ---

    private SessionView view(SessionRecord r, long now) {
        List<LivePlacement> placements = new ArrayList<>();
        String liveStatus = null;
        for (Placement p : recorder.placements(r.key())) {
            HostDef def = hosts.get(p.hostId()).orElse(null);
            HostState st = registry.get(p.hostId());
            boolean fresh = HostFreshness.fresh(def, st, now);
            placements.add(new LivePlacement(p.hostId(), p.backend(), p.paneId(), p.workspaceId(), p.tabId(),
                    p.status(), p.confirmed(), p.title(),
                    st != null ? st.health().name() : null, st != null ? st.lastUpdate() : null, fresh));
            if (liveStatus == null || priority(p.status()) > priority(liveStatus)) liveStatus = p.status();
        }
        return new SessionView(r.id(), r.sessionStore(), r.agentKind(), r.sessionRefKind(), r.agentSessionId(),
                r.refConfidence(), r.cwd(), r.workspaceLabel(), r.branch(), r.worktree(), r.launchArgs(),
                r.state().name(), r.lastStatus(), r.firstSeenAt(), r.lastActivityAt(), r.archivedAt(),
                r.restoredAt(), r.transcriptBackup() != null, r.lastError(), r.note(), r.lastPlacement(),
                placements, liveStatus, copyLine(r));
    }

    private String copyLine(SessionRecord r) {
        try {
            return ResumeCommands.copyLine(r.cwd(), ResumeCommands.resolve(r, config.resume()));
        } catch (ResumeCommands.Unresolvable e) {
            return null;
        }
    }

    private static int priority(String s) {
        if (s == null) return 0;
        return switch (s) {
            case "blocked" -> 5;
            case "working" -> 4;
            case "done" -> 3;
            case "idle" -> 2;
            default -> 1;
        };
    }

    /** null — все состояния. */
    static Set<State> states(String state) {
        if (state == null || state.isBlank() || state.equalsIgnoreCase("all")) return null;
        String s = state.trim();
        if (s.equalsIgnoreCase("active")) return Set.of(State.ACTIVE, State.ARCHIVING, State.RESTORING);
        if (s.equalsIgnoreCase("archived")) return Set.of(State.ARCHIVED, State.FAILED);
        try {
            return Set.of(State.valueOf(s.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Set.of();   // неизвестное значение — ничего не подходит
        }
    }

    private static boolean matches(SessionRecord r, String needle) {
        for (String f : new String[]{r.cwd(), r.workspaceLabel(), r.agentSessionId(), r.branch()}) {
            if (f != null && f.toLowerCase(Locale.ROOT).contains(needle)) return true;
        }
        return false;
    }

    private static boolean onMachine(SessionView v, String machine) {
        if (machine.equals(v.sessionStore())) return true;
        if (v.lastPlacement() != null && machine.equals(v.lastPlacement().hostId())) return true;
        return v.placements().stream().anyMatch(p -> machine.equals(p.hostId()));
    }

    /** Сортировка {@code поле:направление}; по умолчанию lastActivity:desc; пустые значения — в конце. */
    static Comparator<SessionView> comparator(String sort) {
        String field = "lastActivity";
        boolean desc = true;
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.trim().split(":", 2);
            field = parts[0];
            desc = parts.length < 2 || !parts[1].equalsIgnoreCase("asc");
        }
        Comparator<SessionView> c = switch (field) {
            case "archivedAt" -> nullsLast(SessionView::archivedAt, desc);
            case "restoredAt" -> nullsLast(SessionView::restoredAt, desc);
            case "firstSeen", "firstSeenAt" -> nullsLast(SessionView::firstSeenAt, desc);
            case "agent", "agentKind" -> nullsLast(SessionView::agentKind, desc);
            case "workspace", "workspaceLabel" -> nullsLast(v -> lower(v.workspaceLabel()), desc);
            case "cwd" -> nullsLast(SessionView::cwd, desc);
            case "state" -> nullsLast(SessionView::state, desc);
            case "machine" -> nullsLast(v -> v.lastPlacement() != null ? v.lastPlacement().hostId() : null, desc);
            default -> nullsLast(SessionView::lastActivityAt, desc);
        };
        // при равенстве — свежие выше, затем id: порядок стабилен между запросами
        return c.thenComparing(SessionView::lastActivityAt, Comparator.reverseOrder())
                .thenComparing(SessionView::id);
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    private static <T extends Comparable<? super T>> Comparator<SessionView> nullsLast(
            Function<SessionView, T> key, boolean desc) {
        Comparator<T> order = desc ? Comparator.reverseOrder() : Comparator.naturalOrder();
        return Comparator.comparing(key, Comparator.nullsLast(order));
    }

    private static Response notFound() {
        return Response.status(Response.Status.NOT_FOUND)
                .entity(Map.of("errors", Map.of("id", "No session with this id")))
                .build();
    }

    private static Response badRequest(Map<String, String> errors) {
        return Response.status(Response.Status.BAD_REQUEST).entity(Map.of("errors", errors)).build();
    }
}
