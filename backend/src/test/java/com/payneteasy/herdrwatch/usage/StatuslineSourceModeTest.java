package com.payneteasy.herdrwatch.usage;

import com.payneteasy.herdrwatch.Registry;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Выбор источника — это выбор того, ЧТО публикуется, а не только того, кто опрашивает.
 * Спека: «Account API selected alone → a recorded statusline reading is not published».
 * Поймано живой проверкой (группа 9): ридер игнорировал {@code source} и публиковал
 * всегда, из-за чего при {@code source: pull} гейдж показывал статуслайновые цифры.
 */
@QuarkusTest
@TestProfile(StatuslineSourceModeTest.PullOnly.class)
class StatuslineSourceModeTest {

    /**
     * Собственный state-файл с валидным показанием statusline. Раньше тест опирался на
     * настоящий файл оператора; с изолированным user.home (pom.xml) его нет, и без фикстуры
     * тест проходил бы и без проверяемого запрета публикации.
     */
    static final Path STATE_FILE = Path.of("target", "test-fixtures", "statusline-source-mode",
            "claude-usage.json").toAbsolutePath();

    public static class PullOnly implements QuarkusTestProfile {
        @Override
        public Map<String, String> getConfigOverrides() {
            writeFixture();
            // impersonate-claude-cli не включаем: pull обязан не стартовать (fail closed),
            // и никакого исходящего запроса тест не делает.
            return Map.of("herdr-watch.claude-usage.source", "pull",
                    "herdr-watch.claude-usage.state-file", STATE_FILE.toString());
        }
    }

    static void writeFixture() {
        try {
            Files.createDirectories(STATE_FILE.getParent());
            Files.writeString(STATE_FILE, """
                    { "capturedAt": 1787797108,
                      "five_hour": { "used_percentage": 27, "resets_at": 1787803200 },
                      "seven_day": { "used_percentage": 24, "resets_at": 1788206400 } }
                    """, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Inject ClaudeUsageReader reader;
    @Inject Registry registry;

    @Test
    void statuslineReadingIsNotPublishedWhenOnlyTheAccountApiIsSelected() {
        for (UsageSource s : UsageSource.values()) {
            registry.updateClaudeUsage(ClaudeUsage.notConfigured(s));
        }
        registry.updateClaudeUsage(ClaudeUsage.none());

        // Предусловие: фикстура действительно даёт показание statusline — без запрета
        // публикации именно оно и попало бы в Registry.
        assertEquals(UsageSource.STATUSLINE, reader.read(Instant.now()).source());
        assertNotEquals(ClaudeUsage.State.NOT_CONFIGURED, reader.read(Instant.now()).state());

        reader.tick();

        assertNotEquals(UsageSource.STATUSLINE, registry.claudeUsage().source(),
                "при source=pull показание statusline публиковаться не должно");
        assertEquals(ClaudeUsage.State.NOT_CONFIGURED, registry.claudeUsage().state());
    }
}
