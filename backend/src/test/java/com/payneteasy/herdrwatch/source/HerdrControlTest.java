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
}
