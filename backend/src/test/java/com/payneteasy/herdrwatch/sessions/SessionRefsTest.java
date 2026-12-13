package com.payneteasy.herdrwatch.sessions;

import com.payneteasy.herdrwatch.model.Model.SessionRef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionRefsTest {

    static final String ID = "21516b77-75b7-44b1-8001-f2336e90b88d";

    @Test
    void herdrSessionIsConfirmed() {
        // как в живом `herdr agent list`: {"agent":"claude","kind":"id","source":"herdr:claude","value":…}
        SessionRef r = SessionRefs.fromHerdr("claude", "id", ID);
        assertEquals(new SessionRef("claude", "id", ID, SessionRef.CONFIRMED), r);
        assertTrue(r.confirmed());
    }

    @Test
    void agentKindIsCanonical() {
        assertEquals("claude", SessionRefs.canonicalKind("claude-code"));
        assertEquals("claude", SessionRefs.canonicalKind("Claude"));
        assertEquals("codex", SessionRefs.canonicalKind("codex"));
        assertNull(SessionRefs.canonicalKind(" "));
    }

    @Test
    void idThatCouldEscapeAPathIsRejected() {
        assertNull(SessionRefs.fromHerdr("claude", "id", "../../outside"));
        assertNull(SessionRefs.fromHerdr("claude", "id", "a/b"));
        assertNull(SessionRefs.fromHerdr("claude", "id", ".hidden"));
        assertNull(SessionRefs.fromHerdr("claude", "id", "x".repeat(129)));
        assertNull(SessionRefs.fromHerdr("claude", "id", "abc\u0015def"));
        assertNull(SessionRefs.fromHerdr(null, "id", ID));
        assertNull(SessionRefs.fromHerdr("claude", "weird", ID));
    }

    @Test
    void pathRefIsKeptButNotWithControlChars() {
        assertEquals("path", SessionRefs.fromHerdr("pi", "path", "/home/u/.pi/s1.json").kind());
        assertNull(SessionRefs.fromHerdr("pi", "path", "/x\r/y"));
    }

    @Test
    void rexResumeCommandGivesACandidate() {
        // живой Rex: command = ["claude","--resume","25398d6e-…"]
        SessionRef r = SessionRefs.fromResumeCommand(List.of("claude", "--resume", ID));
        assertEquals(new SessionRef("claude", "id", ID, SessionRef.CANDIDATE), r);
        assertFalse(r.confirmed());
        assertEquals(ID, SessionRefs.fromResumeCommand(List.of("/opt/homebrew/bin/claude", "--model", "opus", "-r", ID)).id());
        assertEquals(ID, SessionRefs.fromResumeCommand(List.of("claude", "--resume=" + ID)).id());
        assertEquals(ID, SessionRefs.fromResumeCommand(List.of("codex", "--model", "o4", "resume", ID)).id());
        assertEquals(ID, SessionRefs.fromResumeCommand(List.of("opencode", "--session", ID)).id());
        assertTrue(SessionRefs.fromResumeCommand(List.of("claude", "--resume", ID), true).confirmed(), "сообщила сама программа");
        assertNull(SessionRefs.fromResumeCommand(List.of("claude", "--resume", ID, "--fork-session"), true));
    }

    @Test
    void forkedOrAmbiguousResumeCommandGivesNothing() {
        // --resume A --fork-session запускает новую сессию B: A — не текущий разговор
        assertNull(SessionRefs.fromResumeCommand(List.of("claude", "--resume", ID, "--fork-session")));
        assertNull(SessionRefs.fromResumeCommand(List.of("claude")));
        assertNull(SessionRefs.fromResumeCommand(List.of("claude", "--continue")));
        assertNull(SessionRefs.fromResumeCommand(List.of("codex", "resume", "--last")));
        assertNull(SessionRefs.fromResumeCommand(List.of("vim", "--resume", ID)));
        assertNull(SessionRefs.fromResumeCommand(List.of("claude", "--resume", "../x")));
        assertNull(SessionRefs.fromResumeCommand(List.of()));
    }
}
