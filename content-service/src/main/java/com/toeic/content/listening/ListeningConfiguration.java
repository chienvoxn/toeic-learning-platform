package com.toeic.content.listening;

import com.toeic.content.listening.adapters.DiskMediaStorage;
import com.toeic.content.listening.adapters.PlaybackToken;
import com.toeic.content.listening.adapters.YoutubeDataApiChecker;
import com.toeic.content.listening.core.ExerciseService;
import com.toeic.content.listening.core.LessonAccessPort;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.MediaPlayback;
import com.toeic.content.listening.core.MediaQuota.Limits;
import com.toeic.content.listening.core.MediaRepository;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.MediaSettings;
import com.toeic.content.listening.core.MediaStorage;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.data.JdbcLessonRepository;
import com.toeic.content.listening.data.JdbcMediaRepository;
import java.io.IOException;
import java.net.URI;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
@EnableScheduling
public class ListeningConfiguration {
    @Bean
    MediaSettings mediaSettings(Environment env) {
        return new MediaSettings(limits(env, "learner"), limits(env, "teacher"),
                number(env, "global-cap-bytes"), number(env, "min-free-bytes"),
                seconds(env, "reservation-ttl-seconds"), seconds(env, "playback-ttl-seconds"),
                seconds(env, "upload-heartbeat-seconds"), seconds(env, "upload-stale-seconds"),
                integer(env, "purge-max-attempts"), integer(env, "purge-backlog-block"));
    }

    @Bean
    PlaybackToken playbackToken(Environment env, ObjectMapper json, MediaSettings settings) {
        String secret;
        try {
            secret = env.getProperty("listening.media-signing-key");
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("LISTENING_MEDIA_SIGNING_KEY has an invalid configuration");
        }
        return new PlaybackToken(secret, json, Clock.systemUTC(), settings.playbackTtl());
    }

    @Bean
    MediaStorage mediaStorage(Environment env) {
        try {
            return new DiskMediaStorage(Path.of(env.getRequiredProperty("listening.media-dir")));
        } catch (IOException | InvalidPathException | SecurityException e) {
            throw new IllegalStateException("LISTENING_MEDIA_DIR must be an existing writable directory on a single filesystem");
        }
    }

    @Bean
    JdbcLessonRepository lessonRepository(JdbcTemplate jdbc) {
        return new JdbcLessonRepository(jdbc);
    }

    @Bean
    YoutubeVideoStatusChecker youtubeVideoStatusChecker(Environment env, ObjectMapper json) {
        if (!youtubeEnabled(env)) {
            return videoId -> YoutubeVideoStatusChecker.Result.denied(YoutubeVideoStatusChecker.Reason.STATUS_UNKNOWN);
        }
        String key;
        try {
            key = env.getProperty("listening.youtube-api-key", "");
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("YOUTUBE_API_KEY has an invalid configuration");
        }
        if (key.isBlank()) {
            throw new IllegalArgumentException("YOUTUBE_API_KEY is required when Listening YouTube is enabled");
        }
        return new YoutubeDataApiChecker(URI.create("https://www.googleapis.com/youtube/v3/videos"),
                key, json, Clock.systemUTC());
    }

    @Bean
    LessonService lessonService(LessonRepository repository, LessonAccessPort access, MediaRepository media,
                                MediaService mediaService, YoutubeVideoStatusChecker youtube, Environment env,
                                PlatformTransactionManager manager) {
        return new LessonService(repository, access, media, mediaService, youtube, youtubeEnabled(env),
                env.getProperty("listening.max-private-lessons", Integer.class, 50),
                env.getProperty("listening.max-catalog-lessons-per-owner", Integer.class, 200),
                env.getProperty("listening.catalog-page-size", Integer.class, 20),
                new TransactionTemplate(manager), repeatableReads(manager), Clock.systemUTC());
    }

    @Bean
    @ConditionalOnProperty(name = "listening.enabled", havingValue = "true")
    ExerciseService exerciseService(LessonRepository lessons, PlatformTransactionManager manager) {
        return new ExerciseService(lessons, new TransactionTemplate(manager), repeatableReads(manager),
                Clock.systemUTC());
    }

    private static TransactionTemplate repeatableReads(PlatformTransactionManager manager) {
        TransactionTemplate reads = new TransactionTemplate(manager);
        reads.setReadOnly(true);
        reads.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return reads;
    }

    private static boolean youtubeEnabled(Environment env) {
        return env.getProperty("listening.youtube-enabled", Boolean.class, false);
    }

    @Bean
    MediaRepository mediaRepository(JdbcTemplate jdbc) {
        return new JdbcMediaRepository(jdbc);
    }

    @Bean
    MediaService mediaService(MediaRepository repository, MediaStorage storage, LessonAccessPort lessons,
                              MediaSettings settings, PlatformTransactionManager manager) {
        return new MediaService(repository, storage, lessons, settings, new TransactionTemplate(manager),
                Clock.systemUTC());
    }

    @Bean
    MediaPlayback mediaPlayback(MediaService media, MediaRepository repository, LessonAccessPort lessons) {
        return new MediaPlayback(media, repository, lessons);
    }

    @Bean
    MediaSweeper mediaSweeper(MediaService media) {
        return new MediaSweeper(media);
    }

    private static Limits limits(Environment env, String tier) {
        return new Limits(integer(env, tier + "-max-videos"), number(env, tier + "-max-file-bytes"),
                number(env, tier + "-max-total-bytes"));
    }

    private static long number(Environment env, String name) {
        return env.getRequiredProperty("listening." + name, Long.class);
    }

    private static int integer(Environment env, String name) {
        return env.getRequiredProperty("listening." + name, Integer.class);
    }

    private static Duration seconds(Environment env, String name) {
        return Duration.ofSeconds(number(env, name));
    }
}
