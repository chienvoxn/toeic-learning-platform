package com.toeic.content.media.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.entrypoints.QuizControllerAdvice;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import com.toeic.content.media.core.MediaEntitlementPort;
import com.toeic.content.media.entrypoints.QuizMediaConfiguration;
import com.toeic.content.media.entrypoints.QuizMediaReadController;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

class QuizMediaReadDatabaseIT {
    private static final String BASE = "/ms/v1/contents";
    private static final String FILE = "legacy.jpg";
    private static final String KEY = "fixture-service-key";
    private static final String JWT_SECRET = "quiz-media-read-fixture-jwt-secret-0123456789";
    private final UUID owner = UUID.randomUUID();
    private final UUID media = UUID.randomUUID();
    private final ObjectMapper json = new ObjectMapper();
    private final TokenService tokens = new TokenService(JWT_SECRET, json);
    @TempDir Path directory;
    private JdbcTemplate root;
    private JdbcTemplate jdbc;
    private String schema;
    private MockMvc mvc;
    private JdbcQuizMediaRepository registry;

    @BeforeEach
    void setUp() throws Exception {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        assertThat(url).matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        schema = "quiz_media_read_" + UUID.randomUUID().toString().replace("-", "");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
        var source = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
        jdbc = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        registry = new JdbcQuizMediaRepository(jdbc, manager);
        mvc = mvc((userId, quizId) -> false);

        Files.write(directory.resolve(FILE), new byte[]{1, 2, 3, 4});
        jdbc.update("""
                INSERT INTO quiz_media (media_id,file_name,uploader_user_id,kind,declared_mime,
                    verified_mime,sha256,size_bytes,status,legacy,verified_at)
                VALUES (?,?,?,'IMAGE','image/jpeg','image/png',?,4,'READY',true,now())
                """, media, FILE, owner, "a".repeat(64));
    }

    @AfterEach
    void dropSchema() {
        if (root != null) root.execute("DROP SCHEMA " + schema + " CASCADE");
    }

    @Test
    void publicRequiresEveryActiveLinkToBePublishedFree() throws Exception {
        String path = BASE + "/media/" + FILE;
        mvc.perform(get(path)).andExpect(status().isNotFound());
        link(false, true);
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(header().string("Content-Type", "image/png"));
        UUID pro = link(true, true).quiz();
        mvc.perform(get(path).header("Authorization", bearer(owner, "TEACHER")))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE quiz_media_links SET removed_at=now() WHERE quiz_id=?", pro);
        mvc.perform(get(path)).andExpect(status().isOk());
    }

    @Test
    void publicRejectsUnpublishedAndUnservableStatuses() throws Exception {
        String path = BASE + "/media/" + FILE;
        Slot unpublished = link(false, false);
        for (String token : new String[]{bearer(owner, "TEACHER"), bearer(owner, "ADMIN"),
                bearer(owner, "LEARNER")}) {
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isNotFound());
        }
        mvc.perform(head(path)).andExpect(status().isNotFound());
        jdbc.update("UPDATE toeic_quizzes SET published=true WHERE quiz_id=?", unpublished.quiz());
        for (String state : new String[]{"UNLINKED", "QUARANTINED", "REJECTED"}) {
            jdbc.update("UPDATE quiz_media SET status=? WHERE media_id=?", state, media);
            mvc.perform(get(path).header("Range", "bytes=0-1")).andExpect(status().isNotFound());
        }
        Files.write(directory.resolve("unknown.jpg"), new byte[]{1, 2, 3, 4});
        mvc.perform(get(BASE + "/media/unknown.jpg")).andExpect(status().isNotFound());
    }

    @Test
    void contextUsesTheExactQuizQuestionAndRole() throws Exception {
        Slot free = link(false, true);
        Slot unpublished = link(false, false);
        String learner = bearer(UUID.randomUUID(), "LEARNER");
        String teacher = bearer(owner, "TEACHER");
        String otherTeacher = bearer(UUID.randomUUID(), "TEACHER");
        String draft = context(unpublished);
        mvc.perform(get(draft)).andExpect(status().isUnauthorized());
        mvc.perform(get(draft).header("Authorization", learner)).andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "private, no-store"));
        mvc.perform(head(draft).header("Authorization", otherTeacher).header("Range", "bytes=0-1"))
                .andExpect(status().isNotFound());
        mvc.perform(get(draft).header("Authorization", teacher)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"));
        mvc.perform(get(context(free)).header("Authorization", learner)).andExpect(status().isOk());
        mvc.perform(get(context(free)).header("Authorization", otherTeacher)).andExpect(status().isOk());
        mvc.perform(get(context(new Slot(free.quiz(), unpublished.question()))).header("Authorization", teacher))
                .andExpect(status().isNotFound());
        mvc.perform(get(context(free).replace("/image", "/audio")).header("Authorization", teacher))
                .andExpect(status().isNotFound());
        mvc.perform(get(context(free).replace("/image", "/other")).header("Authorization", teacher))
                .andExpect(status().isNotFound());
        jdbc.update("UPDATE quiz_media_links SET removed_at=now() WHERE quiz_id=?", unpublished.quiz());
        mvc.perform(get(draft).header("Authorization", teacher)).andExpect(status().isNotFound());
    }

    @Test
    void entitledDualRoleNonOwnerCanGetHeadAndRangePublishedPremiumMedia() throws Exception {
        Slot premium = link(true, true);
        UUID reader = UUID.randomUUID();
        String token = dualRoleBearer(reader);
        String path = context(premium);
        MockMvc entitled = mvc((user, quiz) -> reader.equals(user) && premium.quiz().equals(quiz));
        entitled.perform(get(path).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(content().bytes(new byte[]{1, 2, 3, 4}));
        entitled.perform(head(path).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(header().string("Content-Length", "4")).andExpect(content().bytes(new byte[0]));
        entitled.perform(get(path).header("Authorization", token).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent())
                .andExpect(header().string("Content-Range", "bytes 1-2/4"))
                .andExpect(content().bytes(new byte[]{2, 3}));
    }

    @Test
    void dualRoleNonOwnerMustPassPublicationAndEntitlementChecks() throws Exception {
        String token = dualRoleBearer(UUID.randomUUID());
        String premium = context(link(true, true));
        mvc.perform(get(premium).header("Authorization", token)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("PREMIUM_REQUIRED"));
        MockMvc unavailable = mvc((user, quiz) -> { throw new IllegalStateException("Fixture unavailable"); });
        unavailable.perform(get(context(link(false, true))).header("Authorization", token))
                .andExpect(status().isOk());
        unavailable.perform(get(context(link(true, false))).header("Authorization", token))
                .andExpect(status().isNotFound());
        unavailable.perform(get(premium).header("Authorization", token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("ENTITLEMENT_UNAVAILABLE"));
    }

    @Test
    void dualRoleNonOwnerCannotReadUnservableMedia() throws Exception {
        String token = dualRoleBearer(UUID.randomUUID());
        String path = context(link(false, true));
        for (String state : new String[]{"UNLINKED", "QUARANTINED", "REJECTED"}) {
            jdbc.update("UPDATE quiz_media SET status=? WHERE media_id=?", state, media);
            mvc.perform(get(path).header("Authorization", token)).andExpect(status().isNotFound());
        }
        jdbc.update("DELETE FROM quiz_media_links WHERE media_id=?", media);
        jdbc.update("DELETE FROM quiz_media WHERE media_id=?", media);
        mvc.perform(get(path).header("Authorization", token)).andExpect(status().isNotFound());
    }

    @Test
    void adminUsesTheManagementRoute() throws Exception {
        String draft = context(link(false, false));
        String admin = bearer(UUID.randomUUID(), "ADMIN");
        String management = draft.replace("/quizzes/", "/quizzes/admin/");
        mvc.perform(get(draft).header("Authorization", admin)).andExpect(status().isNotFound());
        mvc.perform(get(management).header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"));
        mvc.perform(get(management).header("Authorization", bearer(owner, "TEACHER")))
                .andExpect(status().isNotFound());
        mvc.perform(get(context(link(true, true))).header("Authorization", admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PREMIUM_REQUIRED"));
    }

    @Test
    void premiumFailsClosedAndDependencyFailureIsUnavailable() throws Exception {
        String premium = context(link(true, true));
        String learner = bearer(UUID.randomUUID(), "LEARNER");
        mvc.perform(get(premium).header("Authorization", learner).header("Range", "bytes=0-0"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PREMIUM_REQUIRED"));
        mvc.perform(head(premium).header("Authorization", learner)).andExpect(status().isForbidden());
        mvc((user, quiz) -> true).perform(get(premium).header("Authorization", learner))
                .andExpect(status().isOk());
        mvc.perform(get(premium).header("Authorization", bearer(owner, "TEACHER"))).andExpect(status().isOk());
        mvc((user, quiz) -> { throw new IllegalStateException("Fixture unavailable"); })
                .perform(get(premium).header("Authorization", learner)).andExpect(status().isServiceUnavailable());
    }

    @Test
    void internalRequiresServiceKeyAndReadyRegistryEntry() throws Exception {
        link(true, false);
        String internal = BASE + "/quizzes/internal/media/" + FILE;
        mvc.perform(get(internal)).andExpect(status().isUnauthorized());
        mvc.perform(head(internal).header("X-Service-Key", "wrong").header("Range", "bytes=0-0"))
                .andExpect(status().isForbidden());
        mvc.perform(get(internal).header("X-Service-Key", KEY).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent()).andExpect(content().bytes(new byte[]{2, 3}))
                .andExpect(header().string("Content-Range", "bytes 1-2/4"))
                .andExpect(header().string("Cache-Control", "private, no-store"));
        mvc.perform(get(internal).header("X-Service-Key", KEY).header("Range", "bytes=4-"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */4"));
        mvc.perform(head(internal).header("X-Service-Key", KEY).header("Range", "bytes=1-2"))
                .andExpect(status().isPartialContent()).andExpect(content().bytes(new byte[0]));
        for (String state : new String[]{"UNLINKED", "QUARANTINED"}) {
            jdbc.update("UPDATE quiz_media SET status=? WHERE media_id=?", state, media);
            mvc.perform(get(internal).header("X-Service-Key", KEY)).andExpect(status().isNotFound());
        }
    }

    @Test
    void uploadPreviewRequiresUploaderAndUnlinkedStatus() throws Exception {
        String path = BASE + "/media/uploads/" + media;
        String uploader = bearer(owner, "TEACHER");
        jdbc.update("UPDATE quiz_media SET status='UNLINKED' WHERE media_id=?", media);
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header("Authorization", bearer(UUID.randomUUID(), "TEACHER")))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", bearer(UUID.randomUUID(), "ADMIN")))
                .andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization", uploader)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "private, no-store"))
                .andExpect(header().string("Content-Type", "image/png"));
        mvc.perform(head(path).header("Authorization", uploader)).andExpect(status().isOk())
                .andExpect(content().bytes(new byte[0]));
        link(false, true);
        jdbc.update("UPDATE quiz_media SET status='READY' WHERE media_id=?", media);
        mvc.perform(get(path).header("Authorization", uploader)).andExpect(status().isNotFound());
    }

    @Test
    void publicHeadersRevalidateOnlyAfterAuthorization() throws Exception {
        Slot free = link(false, true);
        String path = BASE + "/media/" + FILE;
        String etag = mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Disposition", "inline"))
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(content().bytes(new byte[]{1, 2, 3, 4}))
                .andReturn().getResponse().getHeader("ETag");
        assertThat(etag).isNotBlank();
        mvc.perform(get(path).header("If-None-Match", etag)).andExpect(status().isNotModified())
                .andExpect(header().string("Cache-Control", "no-cache")).andExpect(content().bytes(new byte[0]));
        mvc.perform(head(path)).andExpect(status().isOk()).andExpect(content().bytes(new byte[0]))
                .andExpect(header().string("Content-Length", "4"));
        mvc.perform(get(path).header("Range", "bytes=-2").header("If-Range", etag))
                .andExpect(status().isPartialContent()).andExpect(content().bytes(new byte[]{3, 4}));
        mvc.perform(get(path).header("Range", "bytes=bad"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string("Content-Range", "bytes */4"));
        mvc.perform(get(path).header("Range", "bytes=0-0").header("If-Range", "\"stale\""))
                .andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1, 2, 3, 4}));
        jdbc.update("UPDATE toeic_quizzes SET published=false WHERE quiz_id=?", free.quiz());
        mvc.perform(get(path).header("If-None-Match", etag)).andExpect(status().isNotFound());
    }

    @Test
    void missingAndUnsafePathsDoNotExposeDiskPaths() throws Exception {
        link(false, true);
        String path = BASE + "/media/";
        for (String unsafe : new String[]{"..", "%2e%2e", "sub\\legacy.jpg", "strange:legacy.jpg"}) {
            mvc.perform(get(java.net.URI.create(path + unsafe.replace("\\", "%5c"))))
                    .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(400, 404));
        }
        Files.delete(directory.resolve(FILE));
        mvc.perform(get(path + FILE)).andExpect(status().isNotFound())
                .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                        .doesNotContain(directory.toString()));
    }

    private MockMvc mvc(MediaEntitlementPort port) {
        return MockMvcBuilders.standaloneSetup(new QuizMediaReadController(new QuizMediaRead(registry, port),
                new IdentityClient(tokens), KEY, directory.toString()))
                .setControllerAdvice(new QuizControllerAdvice())
                .build();
    }

    private String context(Slot slot) {
        return BASE + "/quizzes/" + slot.quiz() + "/questions/" + slot.question() + "/media/image";
    }

    private Slot link(boolean premium, boolean published) {
        UUID quiz = UUID.randomUUID();
        UUID question = UUID.randomUUID();
        jdbc.update("INSERT INTO toeic_quizzes(quiz_id,title,part,premium,published,owner_user_id) VALUES (?,'Fixture',1,?,?,?)",
                quiz, premium, published, owner);
        jdbc.update("""
                INSERT INTO toeic_questions(question_id,quiz_id,prompt,option_a,option_b,option_c,
                    option_d,correct_choice,explanation) VALUES (?,?,'Q','A','B','C','D','A','Explanation')
                """, question, quiz);
        jdbc.update("INSERT INTO quiz_media_links(link_id,media_id,quiz_id,question_id,role) VALUES (?,?,?,?,'IMAGE')",
                UUID.randomUUID(), media, quiz, question);
        return new Slot(quiz, question);
    }

    private String bearer(UUID user, String role) {
        return "Bearer " + tokens.issue(user, role);
    }

    private String dualRoleBearer(UUID user) throws Exception {
        String[] jwt = tokens.issue(user, "TEACHER").split("\\.");
        var claims = json.readTree(Base64.getUrlDecoder().decode(jwt[1]));
        ((tools.jackson.databind.node.ArrayNode) claims.path("roles")).add("LEARNER");
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String payload = jwt[0] + "." + encoder.encodeToString(json.writeValueAsBytes(claims));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "Bearer " + payload + "." + encoder.encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII)));
    }

    private record Slot(UUID quiz, UUID question) {}
}
