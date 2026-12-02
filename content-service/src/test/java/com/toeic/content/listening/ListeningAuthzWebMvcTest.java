package com.toeic.content.listening;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.listening.core.LessonAccessPort;
import com.toeic.content.listening.core.LessonAccessPort.LessonPlaybackState;
import com.toeic.content.listening.core.LessonRepository;
import com.toeic.content.listening.core.LessonService;
import com.toeic.content.listening.core.ListeningException;
import com.toeic.content.listening.core.MediaRepository;
import com.toeic.content.listening.core.MediaService;
import com.toeic.content.listening.core.ModerationService;
import com.toeic.content.listening.core.YoutubeVideoStatusChecker;
import com.toeic.content.listening.core.ModerationService.AdminLessonItem;
import com.toeic.content.listening.core.ModerationService.AdminLessonPage;
import com.toeic.content.listening.core.ModerationService.StorageResponse;
import com.toeic.content.listening.core.ModerationService.UserUsageResponse;
import com.toeic.content.listening.entrypoints.AdminListeningController;
import com.toeic.content.listening.entrypoints.ListeningController;
import com.toeic.content.listening.entrypoints.ListeningErrors;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

class ListeningAuthzWebMvcTest {
    private static final String JWT_SECRET = "0123456789abcdef0123456789abcdef";

    private TokenService tokens;
    private ModerationService moderation;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        ObjectMapper json = new ObjectMapper();
        tokens = new TokenService(JWT_SECRET, json);
        moderation = mock(ModerationService.class);
        AdminListeningController adminController = new AdminListeningController(tokens, moderation);
        mvc = MockMvcBuilders.standaloneSetup(adminController)
                .setControllerAdvice(new ListeningErrors())
                .build();
    }

    @Test
    void adminWithRbacManageSucceedsOnAllAdminRoutes() throws Exception {
        UUID lessonId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String adminJwt = signJwt(UUID.randomUUID(), List.of("ADMIN"), List.of("rbac:manage", "content:write"));

        when(moderation.listLessons(any(), any(), any(), any(), anyInt()))
                .thenReturn(mock(AdminLessonPage.class));
        when(moderation.takedown(any(), eq(lessonId), eq(1L), any(), any()))
                .thenReturn(mock(AdminLessonItem.class));
        when(moderation.restore(any(), eq(lessonId), eq(2L)))
                .thenReturn(mock(AdminLessonItem.class));
        when(moderation.getUserUsage(userId))
                .thenReturn(mock(UserUsageResponse.class));
        when(moderation.updateUserQuota(any(), eq(userId), any()))
                .thenReturn(mock(UserUsageResponse.class));
        when(moderation.storageStatus())
                .thenReturn(mock(StorageResponse.class));

        mvc.perform(get(ListeningController.BASE + "/admin/lessons")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());

        mvc.perform(post(ListeningController.BASE + "/admin/lessons/" + lessonId + "/takedown")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"reasonCode\":\"ABUSE\",\"note\":\"test\"}"))
                .andExpect(status().isOk());

        mvc.perform(post(ListeningController.BASE + "/admin/lessons/" + lessonId + "/restore")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":2}"))
                .andExpect(status().isOk());

        mvc.perform(get(ListeningController.BASE + "/admin/users/" + userId + "/usage")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());

        mvc.perform(put(ListeningController.BASE + "/admin/users/" + userId + "/quota")
                        .header("Authorization", "Bearer " + adminJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxVideos\":5}"))
                .andExpect(status().isOk());

        mvc.perform(get(ListeningController.BASE + "/admin/storage")
                        .header("Authorization", "Bearer " + adminJwt))
                .andExpect(status().isOk());
    }

    @Test
    void adminWithoutRbacManageGets403OnAllAdminRoutes() throws Exception {
        UUID lessonId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String adminWithoutClaim = signJwt(UUID.randomUUID(), List.of("ADMIN"), List.of("content:write"));

        mvc.perform(get(ListeningController.BASE + "/admin/lessons")
                        .header("Authorization", "Bearer " + adminWithoutClaim))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(post(ListeningController.BASE + "/admin/lessons/" + lessonId + "/takedown")
                        .header("Authorization", "Bearer " + adminWithoutClaim)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"reasonCode\":\"ABUSE\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(post(ListeningController.BASE + "/admin/lessons/" + lessonId + "/restore")
                        .header("Authorization", "Bearer " + adminWithoutClaim)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get(ListeningController.BASE + "/admin/users/" + userId + "/usage")
                        .header("Authorization", "Bearer " + adminWithoutClaim))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(put(ListeningController.BASE + "/admin/users/" + userId + "/quota")
                        .header("Authorization", "Bearer " + adminWithoutClaim)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"maxVideos\":5}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get(ListeningController.BASE + "/admin/storage")
                        .header("Authorization", "Bearer " + adminWithoutClaim))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void unauthenticatedGets401OnAdminRoutes() throws Exception {
        mvc.perform(get(ListeningController.BASE + "/admin/lessons"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(ListeningController.BASE + "/admin/storage"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void draftCatalogLessonRequiresContentWriteToReadDetail() {
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID lessonId = UUID.randomUUID();

        LessonRepository lessonRepo = mock(LessonRepository.class);
        var draftLesson = new com.toeic.content.listening.core.Lesson(
                lessonId,
                ownerId,
                "CATALOG",
                LessonPlaybackState.DRAFT,
                new com.toeic.content.listening.core.Lesson.Metadata("Draft Lesson", "Description", "DAILY", "BEGINNER"),
                new com.toeic.content.listening.core.Lesson.Source(
                        com.toeic.content.listening.core.Lesson.SourceType.YOUTUBE, null, "dQw4w9WgXcQ", null, null),
                null,
                Instant.now(),
                1L,
                null,
                Instant.now(),
                Instant.now());

        when(lessonRepo.findReadable(ownerId, lessonId)).thenReturn(java.util.Optional.of(draftLesson));
        when(lessonRepo.findReadable(otherId, lessonId)).thenReturn(java.util.Optional.empty());
        when(lessonRepo.findReadable(adminId, lessonId)).thenReturn(java.util.Optional.empty());

        var noTx = org.springframework.transaction.support.TransactionOperations.withoutTransaction();
        LessonService service = new LessonService(
                lessonRepo,
                mock(LessonAccessPort.class),
                mock(MediaRepository.class),
                mock(MediaService.class),
                mock(YoutubeVideoStatusChecker.class),
                false,
                20,
                50,
                20,
                noTx,
                noTx,
                java.time.Clock.systemUTC());

        ListeningException ownerLearnerEx = assertThrows(
                ListeningException.class,
                () -> service.get(ownerId, lessonId, false));
        assertEquals(404, ownerLearnerEx.status());

        LessonService.Detail ownerTeacherDetail = service.get(ownerId, lessonId, true);
        assertEquals(lessonId, ownerTeacherDetail.id());

        ListeningException otherEx = assertThrows(
                ListeningException.class,
                () -> service.get(otherId, lessonId, true));
        assertEquals(404, otherEx.status());

        ListeningException adminEx = assertThrows(
                ListeningException.class,
                () -> service.get(adminId, lessonId, true));
        assertEquals(404, adminEx.status());
    }

    private static String signJwt(UUID userId, List<String> roles, List<String> permissions) throws Exception {
        ObjectMapper json = new ObjectMapper();
        String header = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "toeic-identity");
        claims.put("aud", "toeic-services");
        claims.put("sub", userId.toString());
        claims.put("roles", roles);
        claims.put("permissions", permissions);
        claims.put("iat", now);
        claims.put("exp", now + 1800);
        String body = Base64.getUrlEncoder().withoutPadding().encodeToString(json.writeValueAsBytes(claims));
        String data = header + "." + body;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.US_ASCII)));
        return data + "." + sig;
    }
}
