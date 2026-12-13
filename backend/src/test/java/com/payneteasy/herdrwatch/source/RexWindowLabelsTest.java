package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.source.RexWindowLabels.Agent;
import com.payneteasy.herdrwatch.source.RexWindowLabels.Change;
import com.payneteasy.herdrwatch.source.RexWindowLabels.Window;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RexWindowLabelsTest {

    private static final String S = "session:1";
    private static final String W = "window:1";

    private static Window win(String label, Agent... agents) {
        return new Window(S, W, label, List.of(agents));
    }

    private static Agent agent(String status, String title) {
        return new Agent(status, title, true);
    }

    /** plan + успешная запись, как делает RexSource. Возвращает записанные метки. */
    private static List<String> step(RexWindowLabels l, Window w) {
        List<Change> cs = l.plan(List.of(w));
        cs.forEach(l::written);
        return cs.stream().map(Change::label).toList();
    }

    @Test
    void customLabelGetsPrefixedAndRestoredWhenAgentLeaves() {
        RexWindowLabels l = new RexWindowLabels();
        assertEquals(List.of("🟠 spb-1 repo"), step(l, win("spb-1 repo", agent("working", "Task"))));
        // свой же ответ — ничего не пишем
        assertEquals(List.of(), step(l, win("🟠 spb-1 repo", agent("working", "Task"))));
        assertEquals(List.of("🔴 spb-1 repo"), step(l, win("🟠 spb-1 repo", agent("blocked", "Task"))));
        assertEquals(List.of("spb-1 repo"), step(l, win("🔴 spb-1 repo")));
        assertEquals(List.of(), step(l, win("spb-1 repo")));
    }

    @Test
    void defaultLabelFollowsTheAgentTitleAndResetsToDefault() {
        RexWindowLabels l = new RexWindowLabels();
        assertEquals(List.of("🟢 Rust-версия clamav"),
                step(l, win("Window e7e2d067", agent("idle", "Rust-версия clamav"))));
        // заголовок сменился — метка за ним
        assertEquals(List.of("🟠 rpm-репозиторий"),
                step(l, win("🟢 Rust-версия clamav", agent("working", "rpm-репозиторий"))));
        // агент ушёл — пустая метка: Rex вернёт Window xxxxxxxx и сам покажет заголовок
        assertEquals(List.of(""), step(l, win("🟠 rpm-репозиторий")));
        assertEquals(List.of(), step(l, win("Window e7e2d067")));
    }

    @Test
    void humanRenameBecomesTheNewBase() {
        RexWindowLabels l = new RexWindowLabels();
        step(l, win("Window e7e2d067", agent("working", "Title")));
        // человек переименовал окно — дальше основа его метка, а не заголовок
        assertEquals(List.of("🟠 deploy"), step(l, win("deploy", agent("working", "Title"))));
        assertEquals(List.of("🟠 deploy"), step(l, win("🔵 deploy", agent("working", "Other"))));
        assertEquals(List.of("deploy"), step(l, win("🟠 deploy")));
    }

    @Test
    void afterRestartAPrefixedTitleIsRecognisedAsTitleDerived() {
        RexWindowLabels l = new RexWindowLabels();
        assertEquals(List.of("🟠 Title"), step(l, win("🟢 Title", agent("working", "Title"))));
        assertEquals(List.of(""), step(l, win("🟠 Title")));
    }

    @Test
    void staleEmojiOnAnAgentlessWindowIsDropped() {
        RexWindowLabels l = new RexWindowLabels();
        assertEquals(List.of("prod"), step(l, win("🟠 prod")));
        assertEquals(List.of(), step(l, win("other")));
    }

    @Test
    void mostUrgentAgentWinsAndFocusedTitleIsUsed() {
        RexWindowLabels l = new RexWindowLabels();
        Window w = win("Window 0123abcd",
                new Agent("idle", "focused one", true),
                new Agent("blocked", "needs me", false));
        assertEquals(List.of("🔴 focused one"), step(l, w));
    }

    @Test
    void restoreReturnsOnlyWhatWeWrote() {
        RexWindowLabels l = new RexWindowLabels();
        l.plan(List.of(new Window(S, "window:a", "a", List.of(agent("done", "t")))))
                .forEach(l::written);
        l.plan(List.of(new Window(S, "window:a", "🔵 a", List.of(agent("done", "t"))),
                new Window(S, "window:b", "Window 0000abcd", List.of(agent("idle", "tb")))))
                .forEach(l::written);
        List<Change> r = l.restore();
        assertEquals(2, r.size());
        assertTrue(r.contains(new Change(S, "window:a", "a")));
        assertTrue(r.contains(new Change(S, "window:b", "")));
        assertEquals(List.of(), l.restore());
    }

    @Test
    void failedWriteIsNotRestored() {
        RexWindowLabels l = new RexWindowLabels();
        assertEquals(1, l.plan(List.of(win("x", agent("working", "t")))).size());   // written() не вызван
        assertEquals(List.of(), l.restore());
    }

    @Test
    void labelIsSanitizedAndTruncatedTo128() {
        RexWindowLabels l = new RexWindowLabels();
        String title = "a\tb" + "x".repeat(300);
        String label = step(l, win("Window 0123abcd", agent("working", title))).get(0);
        assertEquals(RexWindowLabels.MAX_LABEL, label.codePointCount(0, label.length()));
        assertTrue(label.startsWith("🟠 a b"));
        assertTrue(label.endsWith("…"));
    }
}
