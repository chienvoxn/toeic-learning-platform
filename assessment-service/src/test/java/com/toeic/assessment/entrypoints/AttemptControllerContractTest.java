package com.toeic.assessment.entrypoints;

import com.toeic.assessment.adapters.http.QuizClient;
import com.toeic.assessment.core.AttemptApplicationService;
import com.toeic.assessment.core.AttemptView;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AttemptControllerContractTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AttemptApplicationService application = mock(AttemptApplicationService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AttemptController(application, mock(QuizClient.class))).build();

    @Test
    void progressRouteRequiresAuthAndReturnsOnlyProgressFields() throws Exception {
        UUID id = UUID.randomUUID();
        String path = "/ms/v1/attempts/{id}/progress";
        String body = """
                {"currentPosition": 3, "elapsedSeconds": 25, "clientRevision": 7}
                """;
        when(application.saveProgress(null, id, 3, 25, 7))
                .thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        when(application.saveProgress("Bearer token", id, 3, 25, 7))
                .thenReturn(new AttemptView.Progress(3, 25, 7));

        mvc.perform(put(path, id).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(path, id).header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        var response = mvc.perform(put(path, id).header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(json.readTree(body), json.readTree(response.getContentAsString()));
    }

    @Test
    void attemptMediaRequiresAuthentication() throws Exception {
        when(application.mediaFile(isNull(),
                any(), any(),
                eq("audio")))
                .thenThrow(new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED));
        mvc.perform(get("/ms/v1/attempts/{id}/questions/{questionId}/media/audio",
                        UUID.randomUUID(), UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void serializedHttpResponsesHideCorrectChoiceInProgressAndExposeItWhenGraded() throws Exception {
        UUID quizId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID qId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        AttemptView inProgressView = new AttemptView(
                attemptId,
                quizId,
                "IN_PROGRESS",
                1,
                null,
                now,
                List.of(new AttemptView.Question(
                        qId, 1, "Prompt", Map.of("A", "Opt A", "B", "Opt B", "C", "Opt C"),
                        null, null, null, null, null, null, null, null
                ))
        );
        AttemptView answeredView = new AttemptView(
                attemptId,
                quizId,
                "IN_PROGRESS",
                1,
                null,
                now,
                List.of(new AttemptView.Question(
                        qId, 1, "Prompt", Map.of("A", "Opt A", "B", "Opt B", "C", "Opt C"),
                        "A", null, null, null, null, null, null, null
                ))
        );
        AttemptView gradedView = new AttemptView(
                attemptId,
                quizId,
                "GRADED",
                1,
                1,
                now,
                List.of(new AttemptView.Question(
                        qId, 1, "Prompt", Map.of("A", "Opt A", "B", "Opt B", "C", "Opt C"),
                        "A", true, "A", "Explanation", null, null, null, null
                ))
        );

        when(application.start("Bearer token", quizId)).thenReturn(inProgressView);
        when(application.mine("Bearer token")).thenReturn(List.of(inProgressView));
        when(application.get("Bearer token", attemptId)).thenReturn(inProgressView);
        when(application.answer("Bearer token", attemptId, qId, "A")).thenReturn(answeredView);
        when(application.submit("Bearer token", attemptId)).thenReturn(gradedView);

        JsonNode startJson = json.readTree(mvc.perform(post("/ms/v1/attempts")
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quizId\":\"" + quizId + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertTrue(startJson.at("/questions/0/correctChoice").isNull());
        assertTrue(startJson.at("/questions/0/correct").isNull());
        assertTrue(startJson.at("/questions/0/explanation").isNull());

        JsonNode listJson = json.readTree(mvc.perform(get("/ms/v1/attempts")
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertTrue(listJson.at("/0/questions/0/correctChoice").isNull());

        JsonNode getJson = json.readTree(mvc.perform(get("/ms/v1/attempts/" + attemptId)
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertTrue(getJson.at("/questions/0/correctChoice").isNull());

        JsonNode answerJson = json.readTree(mvc.perform(put("/ms/v1/attempts/" + attemptId + "/answers/" + qId)
                        .header("Authorization", "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"choice\":\"A\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertTrue(answerJson.at("/questions/0/correctChoice").isNull());

        JsonNode submitJson = json.readTree(mvc.perform(post("/ms/v1/attempts/" + attemptId + "/submit")
                        .header("Authorization", "Bearer token"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertEquals("GRADED", submitJson.path("status").asText());
        assertEquals("A", submitJson.at("/questions/0/correctChoice").asText());
        assertEquals("Explanation", submitJson.at("/questions/0/explanation").asText());
        assertTrue(submitJson.at("/questions/0/correct").asBoolean());
    }
}
