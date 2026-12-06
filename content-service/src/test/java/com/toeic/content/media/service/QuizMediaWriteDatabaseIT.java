package com.toeic.content.media.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.core.QuizQuestion;
import com.toeic.content.data.persistence.ContentProvenanceRepository;
import com.toeic.content.data.persistence.QuizQuestionRepo;
import com.toeic.content.data.persistence.QuizRepo;
import com.toeic.content.data.persistence.QuizWriter;
import com.toeic.content.entrypoints.QuizController;
import com.toeic.content.media.core.QuizMediaKind;
import com.toeic.content.media.core.QuizMediaRecord;
import com.toeic.content.media.core.QuizMediaStatus;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

class QuizMediaWriteDatabaseIT {
    private String schema;
    private JdbcTemplate root;
    private JdbcQuizMediaRepository registry;
    private QuizMediaLinks links;
    private TransactionTemplate transaction;
    private DataSourceTransactionManager manager;
    @TempDir Path mediaDir;

    @BeforeEach
    void migrate() {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        schema = "quiz_media_write_" + UUID.randomUUID().toString().replace("-", "");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        var source = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        manager = new DataSourceTransactionManager(source);
        registry = new JdbcQuizMediaRepository(new JdbcTemplate(source), manager);
        links = new QuizMediaLinks(registry);
        transaction = new TransactionTemplate(manager);
    }

    @Test
    void httpUploadReturnsRegistryIdAndRejectsInvalidContent() throws Exception {
        UUID owner = UUID.randomUUID();
        var json = new ObjectMapper();
        var tokens = new TokenService("quiz-media-write-fixture-jwt-secret-0123456789", json);
        var controller = new QuizController(mock(QuizRepo.class), mock(QuizQuestionRepo.class),
                new IdentityClient(tokens), mock(QuizWriter.class), mock(ContentProvenanceRepository.class),
                links, new QuizMediaUpload(registry, manager), null, null, "fixture-service-key", mediaDir.toString());
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        String bearer = "Bearer " + tokens.issue(owner, "TEACHER");
        String endpoint = "/ms/v1/contents/media/upload";

        mvc.perform(multipart(endpoint)
                        .file(new MockMultipartFile("file", "fake.png", "image/png", new byte[]{1}))
                        .header("Authorization", bearer))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MEDIA_INVALID"));
        assertThat(registry.findAllQuizMediaByFileName()).isEmpty();

        byte[] image = png();
        String body = mvc.perform(multipart(endpoint)
                        .file(new MockMultipartFile("file", "picture.png", "image/png", image))
                        .header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaType").value("png"))
                .andExpect(jsonPath("$.size").value(image.length))
                .andReturn().getResponse().getContentAsString();
        var response = json.readTree(body);
        String name = response.path("url").asText().substring("/ms/v1/contents/media/".length());
        var row = registry.findByFileName(name).orElseThrow();
        assertThat(row.mediaId().toString()).isEqualTo(response.path("mediaId").asText());
        assertThat(row.uploaderUserId()).isEqualTo(owner);
        assertThat(row.status()).isEqualTo(QuizMediaStatus.UNLINKED);
    }

    @Test
    void rejectsInvalidUploadBeforeWritingAnything() throws Exception {
        var uploads = new QuizMediaUpload(registry, manager);
        assertThatThrownBy(() -> uploads.store(UUID.randomUUID(), mediaDir, ".png", "image/png",
                new ByteArrayInputStream(new byte[]{1, 2, 3})))
                .isInstanceOf(QuizMediaUpload.InvalidMedia.class);
        assertThat(registry.findAllQuizMediaByFileName()).isEmpty();
        try (var files = Files.list(mediaDir)) {
            assertThat(files.toList()).isEmpty();
        }
    }

    @Test
    void preservesUploadedFileAfterUnlinking() throws Exception {
        UUID owner = UUID.randomUUID();
        var uploads = new QuizMediaUpload(registry, manager);
        var media = uploads.store(owner, mediaDir, ".png", "image/png", new ByteArrayInputStream(png()));
        var stored = registry.findByFileName(media.fileName()).orElseThrow();
        assertThat(stored.uploaderUserId()).isEqualTo(owner);
        assertThat(stored.status()).isEqualTo(QuizMediaStatus.UNLINKED);

        UUID quiz = UUID.randomUUID();
        assertThatThrownBy(() -> replace(owner, quiz, List.of(), List.of(question(quiz, url(media)))))
                .isInstanceOf(QuizMediaLinks.InvalidReference.class);
        var image = question(quiz, null);
        image.imageUrl = url(media);
        replace(owner, quiz, List.of(), List.of(image));
        replace(owner, quiz, List.of(image), List.of());
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).isEmpty();
        assertThat(root.queryForObject("SELECT count(*) FROM " + schema
                + ".quiz_media_links WHERE media_id=? AND question_id=? AND removed_at IS NOT NULL",
                Long.class, media.mediaId(), image.questionId)).isEqualTo(1L);
        assertThat(registry.findByFileName(media.fileName()).orElseThrow().status())
                .isEqualTo(QuizMediaStatus.READY);
        assertThat(Files.readAllBytes(mediaDir.resolve(media.fileName()))).isEqualTo(png());
    }

    @Test
    void removesFileWhenRegistryInsertFails() throws Exception {
        root.execute("ALTER TABLE " + schema + ".quiz_media ADD CHECK (legacy)");
        var uploads = new QuizMediaUpload(registry, manager);
        assertThatThrownBy(() -> uploads.store(UUID.randomUUID(), mediaDir, ".png", "image/png",
                new ByteArrayInputStream(png())))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(registry.findAllQuizMediaByFileName()).isEmpty();
        try (var files = Files.list(mediaDir)) {
            assertThat(files.toList()).isEmpty();
        }
    }

    private static byte[] png() throws Exception {
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", bytes);
        return bytes.toByteArray();
    }

    @AfterEach
    void cleanup() {
        if (root != null) {
            root.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void rejectsForeignUnlinkedAndReadyMediaWithoutChangingLinks() {
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID quiz = UUID.randomUUID();
        var media = upload(owner);
        var question = question(quiz, url(media));
        assertThatThrownBy(() -> replace(other, quiz, List.of(), List.of(question)))
                .isInstanceOf(QuizMediaLinks.InvalidReference.class);
        assertThat(registry.findByFileName(media.fileName()).orElseThrow().status())
                .isEqualTo(QuizMediaStatus.UNLINKED);
        replace(owner, quiz, List.of(), List.of(question));
        assertThatThrownBy(() -> replace(other, quiz, List.of(), List.of(question)))
                .isInstanceOf(QuizMediaLinks.InvalidReference.class);
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).hasSize(1);
    }

    @Test
    void acceptsVerifiedLegacyAndRejectsUnavailableRegistryEntries() {
        UUID actor = UUID.randomUUID();
        UUID quiz = UUID.randomUUID();
        var legacy = upload(UUID.randomUUID());
        var quarantined = upload(actor);
        var rejected = upload(actor);
        root.update("UPDATE " + schema + ".quiz_media SET legacy=true, uploader_user_id=NULL, status='READY'"
                + " WHERE media_id=?", legacy.mediaId());
        root.update("UPDATE " + schema + ".quiz_media SET status='QUARANTINED' WHERE media_id=?",
                quarantined.mediaId());
        root.update("UPDATE " + schema + ".quiz_media SET status='REJECTED' WHERE media_id=?",
                rejected.mediaId());
        for (String invalid : List.of(url(quarantined), url(rejected), "/ms/v1/contents/media/missing.wav")) {
            assertThatThrownBy(() -> replace(actor, quiz, List.of(), List.of(question(quiz, invalid))))
                    .isInstanceOf(QuizMediaLinks.InvalidReference.class);
        }
        replace(actor, quiz, List.of(), List.of(question(quiz, url(legacy))));
        assertThat(registry.findActiveLinksByMediaId(legacy.mediaId())).hasSize(1);
    }

    @Test
    void keepsLegacyExternalValueAndReplacesOnlyTheCurrentQuizLinks() {
        UUID owner = UUID.randomUUID();
        UUID quiz = UUID.randomUUID();
        UUID sharedQuiz = UUID.randomUUID();
        var media = upload(owner);
        var legacy = question(quiz, "https://legacy.invalid/clip.wav");
        var first = question(quiz, url(media));
        assertThatThrownBy(() -> replace(owner, quiz, List.of(), List.of(legacy)))
                .isInstanceOf(QuizMediaLinks.InvalidReference.class);
        replace(owner, quiz, List.of(legacy), List.of(legacy, first));
        replace(owner, sharedQuiz, List.of(), List.of(question(sharedQuiz, url(media))));
        var replacement = question(quiz, url(media));
        replace(owner, quiz, List.of(legacy, first), List.of(replacement, legacy));
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).hasSize(2);
        var repeated = question(quiz, url(media));
        replace(owner, quiz, List.of(replacement, legacy), List.of(legacy, repeated));
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).hasSize(2);
        replace(owner, quiz, List.of(repeated, legacy), List.of());
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).hasSize(1);
        assertThat(registry.findByFileName(media.fileName()).orElseThrow().status())
                .isEqualTo(QuizMediaStatus.READY);
    }

    @Test
    void concurrentFirstLinksShareOneReadyRecord() throws Exception {
        UUID owner = UUID.randomUUID();
        var media = upload(owner);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var tasks = List.of(first, second).stream().map(quiz -> workers.submit(() -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent test did not start");
                }
                replace(owner, quiz, List.of(), List.of(question(quiz, url(media))));
                return null;
            })).toList();
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var task : tasks) {
                task.get(15, TimeUnit.SECONDS);
            }
        }
        assertThat(registry.findActiveLinksByMediaId(media.mediaId())).hasSize(2);
        assertThat(registry.findByFileName(media.fileName()).orElseThrow().status())
                .isEqualTo(QuizMediaStatus.READY);
    }

    private void replace(UUID actor, UUID quiz, List<QuizQuestion> previous, List<QuizQuestion> next) {
        transaction.executeWithoutResult(status -> links.replace(actor, quiz, previous, next));
    }

    private QuizMediaRecord upload(UUID owner) {
        UUID id = UUID.randomUUID();
        var media = new QuizMediaRecord(id, id + ".wav", owner, QuizMediaKind.AUDIO,
                "audio/wav", "audio/wav", "a".repeat(64), 100L, QuizMediaStatus.UNLINKED,
                false, null, OffsetDateTime.now());
        registry.insertUpload(media);
        return media;
    }

    private static QuizQuestion question(UUID quiz, String audio) {
        return new QuizQuestion(quiz, 1, "Question", "A", "B", "C", "D", "A", "Explanation",
                null, audio, null, null);
    }

    private static String url(QuizMediaRecord media) {
        return "/ms/v1/contents/media/" + media.fileName();
    }
}
