package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HerdrControlTest {

    @Test
    void localCliRunsThroughALoginShellWithEveryArgumentQuoted() {
        HostDef local = new HostDef("local", "local", "/opt/homebrew/bin/herdr", 2, 5, true, null, true,
                DataSource.COMMAND, null);
        assertEquals(List.of("bash", "-lc", "'/opt/homebrew/bin/herdr' 'pane' 'process-info' '--pane' 'w92:p1'"),
                HerdrControl.cliCommand(local, List.of("pane", "process-info", "--pane", "w92:p1")));
    }

    @Test
    void remoteCliUsesTheSourcesSshOptionsIncludingExtraOnes() {
        HostDef nuc = new HostDef("nuc-2", "nuc-2-nuc", "/home/nuc/.local/bin/herdr", 2, 5, true,
                "-p 2222 -l agent", false, DataSource.COMMAND, null);
        List<String> cmd = HerdrControl.cliCommand(nuc, List.of("pane", "process-info", "--pane", "wW:p1"));
        List<String> expected = new ArrayList<>();
        expected.add("ssh");
        expected.addAll(SshSource.sshBaseOpts());
        expected.addAll(List.of("-p", "2222", "-l", "agent", "nuc-2-nuc",
                "'/home/nuc/.local/bin/herdr' 'pane' 'process-info' '--pane' 'wW:p1'"));
        assertEquals(expected, cmd);
    }

    @Test
    void hostileValuesStayDataInsideTheShellLine() throws Exception {
        String evil = "x'; touch /tmp/hw-pwn; # $(id) `id` \"q\"";
        String line = Shell.join(List.of("printf", "%s", evil));
        Process p = new ProcessBuilder("sh", "-c", line).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor());
        assertEquals(evil, out);
    }

    @Test
    void parsesForegroundArgvOfTheLiveAnswer() throws Exception {
        // живой ответ `herdr pane process-info --pane w92:p1` (result)
        var result = HerdrProtocol.MAPPER.readTree("""
                {"process_info":{"foreground_process_group_id":3939,"foreground_processes":[
                  {"argv":["claude","--resume","21516b77-75b7-44b1-8001-f2336e90b88d"],"argv0":"claude",
                   "cmdline":"claude --resume 21516b77-75b7-44b1-8001-f2336e90b88d",
                   "cwd":"/Users/esinev/svn/cosign_poc","name":"2.1.330","pid":3939}],
                 "pane_id":"w92:p1","shell_pid":2324},"type":"pane_process_info"}""");
        assertEquals(List.of(List.of("claude", "--resume", "21516b77-75b7-44b1-8001-f2336e90b88d")),
                HerdrControl.parseForegroundArgv(result));
        assertTrue(HerdrControl.parseForegroundArgv(HerdrProtocol.MAPPER.readTree("{}")).isEmpty());
    }

    @Test
    void cliErrorEnvelopeAndExitCodeAreFailures() {
        var err = new HerdrControl.CliOutput(1, "{\"error\":{\"code\":\"pane_not_found\",\"message\":\"pane wZ:p9 not found\"},\"id\":\"cli:request\"}\n");
        var e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> HerdrControl.interpretOk(err, "pane run"));
        assertTrue(e.getMessage().contains("pane wZ:p9 not found"));
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> HerdrControl.interpretOk(new HerdrControl.CliOutput(2, ""), "pane run"));
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> HerdrControl.interpretJson(err, "pane close"));
    }

    @Test
    void textCommandSucceedsOnExitZeroEvenIfTheScreenLooksLikeAnError() throws Exception {
        // pane read отдаёт экран панели: строка на нём может выглядеть как конверт ошибки
        HerdrControl.interpretOk(new HerdrControl.CliOutput(0, "$ cat x.json\n{\"error\":{\"message\":\"boom\"}}\n"), "pane read");
        HerdrControl.interpretOk(new HerdrControl.CliOutput(0, ""), "pane run");
    }

    @Test
    void jsonCommandSkipsLoginShellNoise() throws Exception {
        var out = new HerdrControl.CliOutput(0, "Welcome to nuc\n{\"id\":\"cli:pane:close\",\"result\":{\"type\":\"ok\"}}\n");
        assertEquals("ok", HerdrControl.interpretJson(out, "pane close").path("type").asText());
    }

    @Test
    void remoteSocketPathIsQuotedForTheRemoteShell() {
        HostDef nuc = new HostDef("nuc", "nuc-2-nuc", "herdr", 2, 5, true, null, false, DataSource.SOCKET, null);
        List<String> cmd = SocketDuplex.Remote.command(nuc, "/tmp/a; touch /tmp/hw-pwn");
        assertEquals("exec socat - UNIX-CONNECT:'/tmp/a; touch /tmp/hw-pwn'", cmd.get(cmd.size() - 1));
        List<String> home = SocketDuplex.Remote.command(nuc, "~/.config/herdr/herdr.sock");
        assertEquals("exec socat - UNIX-CONNECT:\"$HOME\"'/.config/herdr/herdr.sock'", home.get(home.size() - 1));
    }

    @Test
    void agentListWithoutAnAgentsArrayIsAnErrorNotAnEmptyList() throws Exception {
        for (String body : List.of("{}", "{\"agents\":null}", "{\"agents\":{}}", "{\"agents\":\"x\"}")) {
            org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                    () -> HerdrControl.agentsOf(HerdrProtocol.MAPPER.readTree(body)), body);
        }
        assertEquals(0, HerdrControl.agentsOf(HerdrProtocol.MAPPER.readTree("{\"agents\":[]}")).size());
    }
}
