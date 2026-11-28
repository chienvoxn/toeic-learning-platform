package com.toeic.content.entrypoints;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.data.persistence.QuizQuestionRepo;
import com.toeic.content.data.persistence.QuizRepo;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MediaUploadMultipartLimitTest {
    private static final String JWT_SECRET = "wave8d-plus-content-test-jwt-secret-key-0123456789";

    private final ObjectMapper json = new ObjectMapper();
    private final TokenService tokens = new TokenService(JWT_SECRET, json);
    private final QuizController controller = new QuizController(
            mock(QuizRepo.class),
            mock(QuizQuestionRepo.class),
            new IdentityClient(tokens),
            "wave8d-plus-internal-key"
    );
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

    @Test
    void applicationPropertiesAlignMultipartLimitsWithControllerAndGateway() throws Exception {
        Properties props = new Properties();
        try (var in = new ClassPathResource("application.properties").getInputStream()) {
            props.load(in);
        }
        assertEquals(DataSize.ofMegabytes(20), DataSize.parse(props.getProperty("spring.servlet.multipart.max-file-size")));
        assertEquals(DataSize.ofMegabytes(25), DataSize.parse(props.getProperty("spring.servlet.multipart.max-request-size")));
    }

    @Test
    void uploadValidatesAuthRbacEmptyFormatSizeLimitAndStreamsStoredMedia() throws Exception {
        String teacherBearer = "Bearer " + tokens.issue(UUID.randomUUID(), "TEACHER");
        String learnerBearer = "Bearer " + tokens.issue(UUID.randomUUID(), "LEARNER");

        byte[] wavHeader = new byte[] { 'R', 'I', 'F', 'F', 36, 0, 0, 0, 'W', 'A', 'V', 'E', 'f', 'm', 't', ' ' };
        byte[] over1MbWav = new byte[1_200_000];
        System.arraycopy(wavHeader, 0, over1MbWav, 0, wavHeader.length);

        // Unauthenticated -> 401
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "sample.wav", "audio/wav", wavHeader)))
                .andExpect(status().isUnauthorized());

        // Learner without content:write -> 403
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "sample.wav", "audio/wav", wavHeader))
                        .header("Authorization", learnerBearer))
                .andExpect(status().isForbidden());

        // Empty file -> 400
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "empty.wav", "audio/wav", new byte[0]))
                        .header("Authorization", teacherBearer))
                .andExpect(status().isBadRequest());

        // Unsupported format -> 400
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "notes.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8)))
                        .header("Authorization", teacherBearer))
                .andExpect(status().isBadRequest());

        // Over 20 MiB -> 413
        byte[] over20MbWav = new byte[20 * 1024 * 1024 + 1];
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "huge.wav", "audio/wav", over20MbWav))
                        .header("Authorization", teacherBearer))
                .andExpect(status().isPayloadTooLarge());

        // Valid >1MB WAV upload -> 200 & GET stream 200
        String responseJson = mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "large-lesson.wav", "audio/wav", over1MbWav))
                        .header("Authorization", teacherBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mediaType").value("wav"))
                .andExpect(jsonPath("$.size").value(over1MbWav.length))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode node = json.readTree(responseJson);
        String url = node.path("url").asText();
        assertTrue(url.startsWith("/ms/v1/contents/media/"));
        String filename = url.substring(url.lastIndexOf('/') + 1);
        Path stored = Paths.get("/var/toeic/media").toAbsolutePath().normalize().resolve(filename);
        try {
            mvc.perform(get(url))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType("audio/wav"));
        } finally {
            Files.deleteIfExists(stored);
        }
    }
}
