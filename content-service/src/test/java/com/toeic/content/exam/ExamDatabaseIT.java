package com.toeic.content.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService.Actor;
import com.toeic.content.exam.data.ExamStore;
import com.toeic.content.exam.entrypoints.ExamController;
import com.toeic.content.exam.service.ExamService;
import java.io.ByteArrayInputStream;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class ExamDatabaseIT {
    @Test
    void publishesRevisesAndArchivesAnExamAlongsideLegacyQuizzes() throws Exception {
        String url = System.getenv("TOEIC_CONTENT_TEST_DB_URL");
        assertThat(url).matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/phase3b_[a-z0-9_]+");
        String user = System.getenv("TOEIC_CONTENT_TEST_DB_USER");
        String password = System.getenv("TOEIC_CONTENT_TEST_DB_PASSWORD");
        String schema = "exam_fixture_" + UUID.randomUUID().toString().replace("-", "");
        var root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        try {
            Flyway.configure().dataSource(url, user, password).schemas(schema).load().migrate();
            var source = new DriverManagerDataSource(url + "?currentSchema=" + schema, user, password);
            var db = new JdbcTemplate(source);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var service = new ExamService(new ExamStore(JdbcClient.create(db), ExamFixture.JSON));
            var teacher = actor("TEACHER");
            byte[] first = ExamFixture.JSON.writeValueAsBytes(ExamFixture.manifest(1));
            assertThatThrownBy(() -> tx.execute(s -> service.stage(actor("LEARNER"), stream(first), false)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("403");
            assertThat(tx.execute(s -> service.stage(teacher, stream(first), true)).testId()).isNull();
            assertThat(db.queryForObject("SELECT count(*) FROM exam_set", Integer.class)).isZero();
            var staged = tx.execute(s -> service.stage(teacher, stream(first), false));
            UUID id = staged.testId();
            var reordered = ExamFixture.JSON.createObjectNode().put("title", "Exam fixture 1");
            reordered.setAll(ExamFixture.manifest(1));
            byte[] same = ExamFixture.JSON.writeValueAsBytes(reordered);
            ExamService.ImportResult retry = tx.execute(s -> service.stage(teacher, stream(same), false));
            assertThat(retry).isEqualTo(staged);
            byte[] changed = ExamFixture.JSON.writeValueAsBytes(ExamFixture.manifest(1).put("title", "Changed"));
            assertThatThrownBy(() -> tx.execute(s -> service.stage(teacher, stream(changed), false)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("409");
            assertThatThrownBy(() -> tx.execute(s -> service.publish(actor("TEACHER"), id, 1)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("404");
            assertThatThrownBy(() -> tx.execute(s -> service.publish(teacher, id, 1)))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("READY");
            assertThat(service.list(0, 20).items()).isEmpty();
            assertThatThrownBy(() -> tx.execute(s -> service.upload(teacher, id, 1, "clip.mp3", stream(new byte[1]))))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("checksum");
            var audio = tx.execute(s -> service.upload(teacher, id, 1, "clip.mp3", stream(ExamFixture.AUDIO)));
            ExamService.AssetResult secondUpload =
                    tx.execute(s -> service.upload(teacher, id, 1, "clip.mp3", stream(ExamFixture.AUDIO)));
            assertThat(secondUpload).isEqualTo(audio);
            tx.execute(s -> service.upload(teacher, id, 1, "photo.png", stream(ExamFixture.IMAGE)));
            assertThat(tx.execute(s -> service.publish(teacher, id, 1)).revision()).isEqualTo(1);

            var snapshot = service.snapshot(id);
            assertThat(snapshot.sections().stream().flatMap(section -> section.groups().stream())
                    .flatMap(group -> group.questions().stream()).map(ExamStore.Question::examPosition).toList())
                    .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 200).boxed().toList());
            var controller = new ExamController(service, org.mockito.Mockito.mock(IdentityClient.class), "fixture-key");
            var mvc = MockMvcBuilders.standaloneSetup(controller).build();
            String path = "/ms/v1/contents/quizzes/internal/exam-sets/" + id + "/snapshot";
            mvc.perform(get(path)).andExpect(status().isForbidden());
            mvc.perform(get(path).header("X-Service-Key", "wrong")).andExpect(status().isForbidden());
            mvc.perform(get(path).header("X-Service-Key", "fixture-key")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.sections[0].groups[0].questions[0].correct").value("A"))
                    .andExpect(jsonPath("$.sections[0].groups[0].documents[0].transcript").doesNotExist());
            mvc.perform(get("/ms/v1/contents/exam-sets/" + id)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.parts.length()").value(7)).andExpect(jsonPath("$.sections").doesNotExist());
            assertThatThrownBy(() -> tx.execute(s -> service.upload(teacher, id, 1, "clip.mp3", stream(ExamFixture.AUDIO))))
                    .isInstanceOf(ResponseStatusException.class).hasMessageContaining("immutable");

            byte[] next = ExamFixture.JSON.writeValueAsBytes(ExamFixture.manifest(2));
            tx.execute(s -> service.stage(teacher, stream(next), false));
            assertThat(service.snapshot(id).revisionId()).isEqualTo(snapshot.revisionId());
            tx.execute(s -> service.upload(teacher, id, 2, "clip.mp3", stream(ExamFixture.AUDIO)));
            tx.execute(s -> service.upload(teacher, id, 2, "photo.png", stream(ExamFixture.IMAGE)));
            assertThat(tx.execute(s -> service.publish(teacher, id, 2)).revision()).isEqualTo(2);
            assertThat(service.snapshot(id).revisionId()).isNotEqualTo(snapshot.revisionId());
            tx.executeWithoutResult(s -> service.archive(teacher, id));
            assertThatThrownBy(() -> service.snapshot(id)).isInstanceOf(ResponseStatusException.class)
                    .hasMessageContaining("404");
            assertThat(service.media(audio.mediaId()).payload()).isEqualTo(ExamFixture.AUDIO);
            String mediaPath = "/ms/v1/contents/quizzes/internal/exam-media/" + audio.mediaId();
            mvc.perform(get(mediaPath)).andExpect(status().isForbidden());
            mvc.perform(get(mediaPath).header("X-Service-Key", "fixture-key").header("Range", "bytes=0-3"))
                    .andExpect(status().isPartialContent()).andExpect(header().string("Content-Type", "audio/mpeg"));
            assertThat(db.queryForObject("SELECT COUNT(*) FROM toeic_quizzes WHERE published", Integer.class))
                    .isGreaterThanOrEqualTo(2);
        } finally {
            root.execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private static Actor actor(String role) {
        return new Actor(UUID.randomUUID(), Set.of(role), Set.of("content:write"));
    }

    private static ByteArrayInputStream stream(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }
}
