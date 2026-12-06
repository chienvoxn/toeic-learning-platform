package com.toeic.content.entrypoints;

import com.toeic.content.adapters.security.IdentityClient;
import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.data.persistence.QuizQuestionRepo;
import com.toeic.content.data.persistence.QuizRepo;
import com.toeic.content.media.data.JdbcQuizMediaRepository;
import com.toeic.content.media.service.QuizMediaLinks;
import com.toeic.content.media.service.QuizMediaUpload;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MediaUploadMultipartLimitTest {
    private static final String JWT_SECRET = "wave8d-plus-content-test-jwt-secret-key-0123456789";

    @TempDir
    Path tempDir;

    private ObjectMapper json;
    private TokenService tokens;
    private QuizController controller;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        json = new ObjectMapper();
        tokens = new TokenService(JWT_SECRET, json);
        var registry = mock(JdbcQuizMediaRepository.class);
        var transactionManager = mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        controller = new QuizController(
                mock(QuizRepo.class),
                mock(QuizQuestionRepo.class),
                new IdentityClient(tokens),
                mock(com.toeic.content.data.persistence.QuizWriter.class),
                mock(com.toeic.content.data.persistence.ContentProvenanceRepository.class),
                mock(QuizMediaLinks.class),
                new QuizMediaUpload(registry, transactionManager),
                "wave8d-plus-internal-key",
                tempDir.toString()
        );
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private static byte[] createValidWav(int totalBytes) {
        int length = Math.max(totalBytes, 44);
        byte[] wav = new byte[length];
        int dataSize = length - 44;
        int riffSize = length - 8;

        // "RIFF"
        wav[0] = 'R'; wav[1] = 'I'; wav[2] = 'F'; wav[3] = 'F';
        wav[4] = (byte) (riffSize & 0xFF);
        wav[5] = (byte) ((riffSize >> 8) & 0xFF);
        wav[6] = (byte) ((riffSize >> 16) & 0xFF);
        wav[7] = (byte) ((riffSize >> 24) & 0xFF);
        // "WAVE"
        wav[8] = 'W'; wav[9] = 'A'; wav[10] = 'V'; wav[11] = 'E';
        // "fmt "
        wav[12] = 'f'; wav[13] = 'm'; wav[14] = 't'; wav[15] = ' ';
        // Subchunk1Size = 16
        wav[16] = 16; wav[17] = 0; wav[18] = 0; wav[19] = 0;
        // AudioFormat = 1 (PCM)
        wav[20] = 1; wav[21] = 0;
        // NumChannels = 1
        wav[22] = 1; wav[23] = 0;
        // SampleRate = 8000
        wav[24] = 0x40; wav[25] = 0x1F; wav[26] = 0; wav[27] = 0;
        // ByteRate = 8000
        wav[28] = 0x40; wav[29] = 0x1F; wav[30] = 0; wav[31] = 0;
        // BlockAlign = 1
        wav[32] = 1; wav[33] = 0;
        // BitsPerSample = 8
        wav[34] = 8; wav[35] = 0;
        // "data"
        wav[36] = 'd'; wav[37] = 'a'; wav[38] = 't'; wav[39] = 'a';
        // Subchunk2Size
        wav[40] = (byte) (dataSize & 0xFF);
        wav[41] = (byte) ((dataSize >> 8) & 0xFF);
        wav[42] = (byte) ((dataSize >> 16) & 0xFF);
        wav[43] = (byte) ((dataSize >> 24) & 0xFF);

        // Fill data chunk with deterministic pattern
        for (int i = 44; i < length; i++) {
            wav[i] = (byte) ((i - 44) % 128);
        }
        return wav;
    }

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

        byte[] validWav = createValidWav(100);
        byte[] over1MbWav = createValidWav(1_200_000);

        // Unauthenticated -> 401
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "sample.wav", "audio/wav", validWav)))
                .andExpect(status().isUnauthorized());

        // Learner without content:write -> 403
        mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "sample.wav", "audio/wav", validWav))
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

        // Valid >1MB WAV upload (supporting audio/x-wav and audio/wav) -> 200 & GET stream 200
        String responseJson = mvc.perform(multipart("/ms/v1/contents/media/upload")
                        .file(new MockMultipartFile("file", "large-lesson.wav", "audio/x-wav", over1MbWav))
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

        // Verify written to tempDir, NOT /var/toeic/media
        Path storedInTemp = tempDir.resolve(filename);
        assertTrue(Files.exists(storedInTemp), "Uploaded file must exist in injected tempDir");

        // Verify GET streaming returns exact bytes
        byte[] streamedBytes = mvc.perform(get(url))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    String contentTypeHeader = result.getResponse().getContentType();
                    assertNotNull(contentTypeHeader, "Content-Type header must be present");
                    MediaType parsed = MediaType.parseMediaType(contentTypeHeader);
                    assertEquals("audio", parsed.getType(), "MIME type must be audio");
                    assertTrue(
                            Set.of("wav", "x-wav", "wave").contains(parsed.getSubtype().toLowerCase()),
                            "Content-Type subtype must be a valid WAV MIME alias (wav, x-wav, wave), got: " + parsed.getSubtype()
                    );
                })
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        assertTrue(Arrays.equals(over1MbWav, streamedBytes), "Streamed content bytes must match uploaded content exactly");

        // Path traversal rejection -> 400
        mvc.perform(get("/ms/v1/contents/media/..%2Fsecret.txt"))
                .andExpect(status().isBadRequest());

        // Non-existent file -> 404
        mvc.perform(get("/ms/v1/contents/media/non-existent-file.wav"))
                .andExpect(status().isNotFound());
    }
}
