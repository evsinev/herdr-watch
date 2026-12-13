package com.payneteasy.herdrwatch.source;

import com.payneteasy.herdrwatch.model.DataSource;
import com.payneteasy.herdrwatch.model.HostDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Живая проверка ssh-транспорта копий на удалённой машине — только по флагу
 * {@code -Dmachine.live.host=<ssh-target> -Dmachine.live.dir=<свой тестовый каталог>}. Пишет и читает
 * только новые файлы внутри этого каталога; существующие файлы не трогает.
 */
@EnabledIfSystemProperty(named = "machine.live.host", matches = ".+")
class MachineFilesLiveTest {

    @TempDir Path local;

    @Test
    void copiesBackOnlyWhenAbsentOverSsh() throws Exception {
        HostDef host = new HostDef("live", System.getProperty("machine.live.host"), "herdr", 2, 5, true, null, false,
                DataSource.COMMAND, null);
        String dir = System.getProperty("machine.live.dir");
        String name = "hw copy-back " + UUID.randomUUID() + ".jsonl";   // пробел — тоже данные
        String remote = dir + "/sub dir/" + name;

        assertTrue(MachineFiles.isDirectory(host, dir));
        assertFalse(MachineFiles.isDirectory(host, dir + "/no-such-" + UUID.randomUUID()));
        assertNull(MachineFiles.size(host, remote));

        Path src = Files.writeString(local.resolve("backup"), "{\"m\":\"backup\"}\n");
        MachineFiles.uploadIfAbsent(host, src, remote);
        assertEquals(Files.size(src), MachineFiles.size(host, remote));

        Path back = local.resolve("back");
        assertEquals(Files.size(src), MachineFiles.download(host, remote, back));
        assertEquals(Files.readString(src), Files.readString(back));

        Path other = Files.writeString(local.resolve("other"), "other\n");
        assertThrows(IOException.class, () -> MachineFiles.uploadIfAbsent(host, other, remote), "существующий не заменяется");
        assertEquals(Files.size(src), MachineFiles.size(host, remote));
    }
}
