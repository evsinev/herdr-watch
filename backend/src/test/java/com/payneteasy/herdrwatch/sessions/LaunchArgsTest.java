package com.payneteasy.herdrwatch.sessions;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LaunchArgsTest {

    @Test
    void claudeKeepsFlagsAndDropsTheConversationChoice() {
        // живой pane process-info: ["claude","--resume","21516b77-…"]
        assertEquals(List.of(), LaunchArgs.fromArgv("claude", List.of("claude", "--resume", "21516b77")));
        assertEquals(List.of("--dangerously-skip-permissions", "--model", "opus"),
                LaunchArgs.fromArgv("claude", List.of("claude", "--dangerously-skip-permissions",
                        "--resume", "abc", "--model", "opus", "--fork-session")));
        assertEquals(List.of("--model", "opus"),
                LaunchArgs.strip("claude", List.of("--resume=abc", "-c", "--session-id", "s1", "--model", "opus")));
        // --resume без id (выбор из списка) — значение не съедаем
        assertEquals(List.of("--model", "opus"), LaunchArgs.strip("claude-code", List.of("--resume", "--model", "opus")));
    }

    @Test
    void codexAndOpencode() {
        assertEquals(List.of("--model", "o4"), LaunchArgs.strip("codex", List.of("--model", "o4", "resume", "abc")));
        assertEquals(List.of("--model", "o4"), LaunchArgs.strip("codex", List.of("resume", "--last", "--model", "o4")));
        assertEquals(List.of("--port", "1"), LaunchArgs.strip("opencode", List.of("-s", "abc", "--port", "1", "--continue")));
    }

    @Test
    void unknownAgentKeepsEverything() {
        assertEquals(List.of("--resume", "x"), LaunchArgs.strip("pi", List.of("--resume", "x")));
    }

    @Test
    void controlCharactersAreDetected() {
        assertTrue(LaunchArgs.hasControlChars("a\u0015rm -rf ~\r"));
        assertTrue(LaunchArgs.hasControlChars("\u001b[200~"));
        assertTrue(LaunchArgs.hasControlChars("x\u007f"));
        assertTrue(LaunchArgs.hasControlChars("x\u009b"));
        assertFalse(LaunchArgs.hasControlChars("--model opus 'quoted' $(x) ünïcode"));
        assertTrue(LaunchArgs.anyControlChars(List.of("ok", "bad\n")));
    }
}
