package com.toeic.content.listening;

import static com.toeic.content.listening.ListeningTestFixtures.signingKey;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.core.LessonAccessPort;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaStorage;
import com.toeic.content.listening.entrypoints.ListeningController;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ListeningConfigurationTest {
    @TempDir Path directory;

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(ListeningConfiguration.class, ListeningController.class)
            .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
            .withBean(JdbcTemplate.class, () -> mock(JdbcTemplate.class))
            .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));

    @Test
    void disabledDoesNotRequireSigningKeyOrDirectory() {
        runner.withPropertyValues("listening.enabled=false", "listening.media-signing-key=",
                "listening.media-dir=" + directory.resolve("absent")).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(ListeningController.class)
                    .doesNotHaveBean(MediaStorage.class).doesNotHaveBean(MediaService.class)
                    .doesNotHaveBean(PlaybackToken.class).doesNotHaveBean(MediaSweeper.class)
                    .doesNotHaveBean(LessonAccessPort.class);
        });
    }

    @Test
    void enabledRejectsMissingShortAndPlaceholderKeyWithoutLoggingIt() {
        String shortKey = signingKey().substring(0, 20);
        for (String key : new String[]{"", shortKey, "replace-me-" + signingKey()}) {
            enabled().withPropertyValues("listening.media-signing-key=" + key).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasStackTraceContaining("LISTENING_MEDIA_SIGNING_KEY");
                if (!key.isEmpty()) {
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("non-placeholder")
                            .hasMessageNotContaining(key);
                }
            });
        }
    }

    @Test
    void enabledRejectsPathThatCannotBeUsedAsWritableDirectory() throws Exception {
        Path regularFile = Files.createFile(directory.resolve("file"));
        enabled().withPropertyValues("listening.media-signing-key=" + signingKey(),
                "listening.media-dir=" + regularFile).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("LISTENING_MEDIA_DIR");
        });
    }

    private ApplicationContextRunner enabled() {
        return runner.withBean(com.toeic.content.adapters.security.TokenService.class,
                () -> mock(com.toeic.content.adapters.security.TokenService.class))
                .withPropertyValues("listening.enabled=true", "listening.media-dir=" + directory);
    }
}
