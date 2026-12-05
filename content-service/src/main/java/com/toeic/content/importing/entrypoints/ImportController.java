package com.toeic.content.importing.entrypoints;

import com.toeic.content.adapters.security.TokenService;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.entrypoints.ImportDtos.ErrorResponse;
import com.toeic.content.importing.entrypoints.ImportDtos.ImportJobDetailDto;
import com.toeic.content.importing.entrypoints.ImportDtos.ImportJobDto;
import com.toeic.content.importing.entrypoints.ImportDtos.OwnerPreviewDto;
import com.toeic.content.importing.service.ExamImportService;
import com.toeic.content.importing.service.ExamImportCancellation;
import com.toeic.content.importing.service.ExamImportCancellation.Result;
import com.toeic.content.importing.service.ImportServiceResult.CommitResult;
import com.toeic.content.importing.service.ImportServiceResult.ResultRef;
import com.toeic.content.importing.service.ImportServiceResult.CreateAndValidateResult;
import com.toeic.content.importing.service.ImportServiceResult.GetJobResult;
import com.toeic.content.importing.service.ImportServiceResult.GetOwnerPreviewResult;
import com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/ms/v1/contents/imports")
public class ImportController {
    private static final String NO_STORE = CacheControl.noStore().getHeaderValue();
    private static final JsonMapper COMMIT_BODY = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

    private final TokenService tokenService;
    private final ImportProperties properties;
    private final ExamImportCancellation cancellation;
    private final ObjectProvider<ExamImportService> importServiceProvider;

    public ImportController(
            TokenService tokenService,
            ImportProperties properties,
            ExamImportCancellation cancellation,
            ObjectProvider<ExamImportService> importServiceProvider) {
        this.tokenService = tokenService;
        this.properties = properties;
        this.cancellation = cancellation;
        this.importServiceProvider = importServiceProvider;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> createAndValidate(
            HttpServletRequest request,
            @RequestPart("file") MultipartFile file) {
        // 1. 401
        TokenService.Actor actor = tokenService.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        // 2. Feature flag (404 IMPORT_DISABLED)
        if (!properties.isEnabled()) {
            return disabledResponse();
        }
        // 3. 403
        if (!actor.can("content:write")) {
            return errorResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", "Missing content:write permission", false, null);
        }
        ExamImportService service = importServiceProvider.getIfAvailable();
        if (service == null) {
            return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", "Import service unavailable", true, null);
        }
        if (file == null || file.isEmpty()) {
            return errorResponse(HttpStatus.BAD_REQUEST, "IMPORT_NOT_A_PACKAGE", "Import file is required", false, null);
        }
        long size = file.getSize();
        if (size > properties.getMaxPackageBytes()) {
            return errorResponse(HttpStatus.PAYLOAD_TOO_LARGE, "IMPORT_PACKAGE_TOO_LARGE", "Import package exceeds maximum allowed size", false, null);
        }

        try (InputStream in = file.getInputStream()) {
            CreateAndValidateResult result = service.createAndValidate(
                    actor.userId(),
                    size >= 0 ? size : null,
                    in,
                    ImportKind.EXAM
            );
            if (result instanceof CreateAndValidateResult.Success success) {
                HttpStatus status = success.job().duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
                return ResponseEntity.status(status)
                        .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                        .body(ImportJobDto.from(success.job()));
            }
            if (result instanceof CreateAndValidateResult.AlreadyCommitted existing) {
                return alreadyCommitted(existing.importId(), existing.resultRefs());
            }
            CreateAndValidateResult.Failure failure = (CreateAndValidateResult.Failure) result;
            return mapFailure(failure.code(), null);
        } catch (IOException ex) {
            return errorResponse(HttpStatus.INTERNAL_SERVER_ERROR, "IMPORT_STAGING_FAILED", "Failed to read uploaded package", true, null);
        }
    }

    @GetMapping("/{importId}")
    public ResponseEntity<?> getJob(
            HttpServletRequest request,
            @PathVariable String importId) {
        // 1. 401
        TokenService.Actor actor = tokenService.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        // 2. 400 path syntax
        UUID parsedId = parseUuidOrNull(importId);
        if (parsedId == null) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid importId", false, Map.of("field", "importId"));
        }
        // 3. 404 feature flag
        if (!properties.isEnabled()) {
            return disabledResponse();
        }
        ExamImportService service = importServiceProvider.getIfAvailable();
        if (service == null) {
            return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", "Import service unavailable", true, null);
        }
        // 4. 404 (not found or not owned) before 403
        GetJobResult result = service.getJob(actor.userId(), parsedId);
        if (result instanceof GetJobResult.Failure failure) {
            return mapFailure(failure.code(), null);
        }
        if (!actor.can("content:write")) {
            return errorResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", "Missing content:write permission", false, null);
        }
        GetJobResult.Found found = (GetJobResult.Found) result;
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(ImportJobDetailDto.from(found.job(), found.report(), ImportDtos.resultRefs(found.resultRefs())));
    }

    @PostMapping("/{importId}/commit")
    public ResponseEntity<?> commit(HttpServletRequest request, @PathVariable String importId) {
        TokenService.Actor actor = tokenService.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        UUID id = parseUuidOrNull(importId);
        if (id == null) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid importId", false,
                    Map.of("field", "importId"));
        }
        if (!properties.isEnabled()) {
            return disabledResponse();
        }
        ExamImportService service = importServiceProvider.getIfAvailable();
        if (service == null) {
            return mapFailure(ImportFailureCode.DEPENDENCY_UNAVAILABLE, null);
        }
        if (service.getJob(actor.userId(), id) instanceof GetJobResult.Failure failure) {
            return mapFailure(failure.code(), null);
        }
        if (!actor.can("content:write")) {
            return errorResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", "Missing content:write permission", false, null);
        }
        if (!validCommitBody(request)) {
            return mapFailure(ImportFailureCode.INVALID_PARAMETER, null);
        }
        return switch (service.commit(actor.userId(), id)) {
            case CommitResult.Committed result -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                    .body(new ImportDtos.CommitResultDto(id, "COMMITTED", ImportDtos.resultRefs(result.resultRefs())));
            case CommitResult.AlreadyCommitted result -> alreadyCommitted(result.importId(), result.resultRefs());
            case CommitResult.Failure failure -> mapFailure(failure.code(),
                    failure.state() == null ? null : failure.state().name());
        };
    }

    @DeleteMapping("/{importId}")
    public ResponseEntity<?> cancel(HttpServletRequest request, @PathVariable String importId) {
        TokenService.Actor actor = tokenService.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        UUID id = parseUuidOrNull(importId);
        if (id == null || !id.toString().equalsIgnoreCase(importId)) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid importId", false,
                    Map.of("field", "importId"));
        }
        if (!actor.can("content:write")) {
            if (!cancellation.isOwned(actor.userId(), id)) {
                return mapFailure(ImportFailureCode.IMPORT_NOT_FOUND, null);
            }
            return errorResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", "Missing content:write permission", false, null);
        }
        return switch (cancellation.cancel(actor.userId(), id)) {
            case Result.Cancelled ignored -> ResponseEntity.noContent().header(HttpHeaders.CACHE_CONTROL, NO_STORE).build();
            case Result.Failure failure -> mapFailure(failure.code(),
                    failure.state() == null ? null : failure.state().name());
        };
    }

    private static boolean validCommitBody(HttpServletRequest request) {
        try {
            var body = COMMIT_BODY.readTree(request.getInputStream());
            return body != null && body.isObject() && body.isEmpty();
        } catch (IOException | tools.jackson.core.JacksonException ex) {
            return false;
        }
    }

    private static ResponseEntity<ErrorResponse> alreadyCommitted(UUID id, List<ResultRef> refs) {
        return errorResponse(HttpStatus.CONFLICT, "IMPORT_ALREADY_COMMITTED", "Import already committed", false,
                Map.of("importId", id, "resultRefs", ImportDtos.resultRefs(refs)));
    }

    @GetMapping("/{importId}/preview")
    public ResponseEntity<?> getPreview(
            HttpServletRequest request,
            @PathVariable String importId,
            @RequestParam(required = false) String quizKey,
            @RequestParam(required = false) Integer page) {
        // 1. 401
        TokenService.Actor actor = tokenService.require(request.getHeader(HttpHeaders.AUTHORIZATION));
        // 2. 400 path syntax
        UUID parsedId = parseUuidOrNull(importId);
        if (parsedId == null) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid importId", false, Map.of("field", "importId"));
        }
        // 3. 404 feature flag
        if (!properties.isEnabled()) {
            return disabledResponse();
        }
        ExamImportService service = importServiceProvider.getIfAvailable();
        if (service == null) {
            return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE", "Import service unavailable", true, null);
        }
        // 4. 404 (not found or not owned) before 403
        GetJobResult jobCheck = service.getJob(actor.userId(), parsedId);
        if (jobCheck instanceof GetJobResult.Failure failure) {
            return mapFailure(failure.code(), null);
        }
        if (!actor.can("content:write")) {
            return errorResponse(HttpStatus.FORBIDDEN, "FORBIDDEN", "Missing content:write permission", false, null);
        }

        int effectivePage = page == null ? 1 : page;
        if (effectivePage < 1) {
            return errorResponse(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid page parameter", false, Map.of("field", "page"));
        }
        GetOwnerPreviewResult result = service.getOwnerPreview(actor.userId(), parsedId, quizKey, effectivePage);
        if (result instanceof GetOwnerPreviewResult.Found found) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                    .body(OwnerPreviewDto.from(found.preview()));
        }
        GetOwnerPreviewResult.Failure failure = (GetOwnerPreviewResult.Failure) result;
        String currentState = ((GetJobResult.Found) jobCheck).job().state().name();
        return mapFailure(failure.code(), currentState);
    }

    private ResponseEntity<ErrorResponse> disabledResponse() {
        return errorResponse(HttpStatus.NOT_FOUND, "IMPORT_DISABLED", "Exam import is disabled", false, null);
    }

    private ResponseEntity<ErrorResponse> mapFailure(ImportFailureCode code, String currentState) {
        return switch (code) {
            case IMPORT_PACKAGE_TOO_LARGE -> errorResponse(
                    HttpStatus.PAYLOAD_TOO_LARGE, "IMPORT_PACKAGE_TOO_LARGE", "Import package exceeds maximum allowed size", false, null);
            case IMPORT_NOT_A_PACKAGE -> errorResponse(
                    HttpStatus.BAD_REQUEST, "IMPORT_NOT_A_PACKAGE", "Uploaded file is not a valid zip package", false, null);
            case IMPORT_ARCHIVE_UNSAFE -> errorResponse(
                    HttpStatus.BAD_REQUEST, "IMPORT_ARCHIVE_UNSAFE", "Archive failed safety checks", false, null);
            case IMPORT_ACTIVE_LIMIT, IMPORT_BUSY -> {
                int retryAfter = properties.getRetryAfterSeconds();
                yield ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                        .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                        .body(new ErrorResponse(code.name(), "Import capacity limit reached, please retry later", true, Map.of("retryAfterSeconds", retryAfter)));
            }
            case INSUFFICIENT_STORAGE -> errorResponse(
                    HttpStatus.INSUFFICIENT_STORAGE, "INSUFFICIENT_STORAGE", "Insufficient storage for import staging", true, null);
            case IMPORT_NOT_FOUND -> errorResponse(
                    HttpStatus.NOT_FOUND, "IMPORT_NOT_FOUND", "Import job not found", false, null);
            case IMPORT_STATE_INVALID -> errorResponse(
                    HttpStatus.CONFLICT,
                    "IMPORT_STATE_INVALID",
                    "Import job is not in a valid state for this operation",
                    false,
                    currentState == null ? null : Map.of("state", currentState));
            case IMPORT_EXPIRED -> errorResponse(
                    HttpStatus.GONE, "IMPORT_EXPIRED", "Import job has expired", false, null);
            case IMPORT_IN_PROGRESS -> errorResponse(HttpStatus.CONFLICT, code.name(),
                    "Import commit is in progress", false, Map.of("state", currentState));
            case DEPENDENCY_UNAVAILABLE -> errorResponse(HttpStatus.SERVICE_UNAVAILABLE, code.name(),
                    "Import dependency unavailable", true, null);
            case IMPORT_CHECKSUM_MISMATCH, SOURCE_MISMATCH, IMPORT_COMMIT_FAILED ->
                    errorResponse(HttpStatus.INTERNAL_SERVER_ERROR, code.name(), "Import commit failed", true, null);
            case INVALID_PARAMETER -> errorResponse(
                    HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "Invalid request parameter", false, null);
            case IMPORT_STAGING_MISSING, IMPORT_STAGING_FAILED -> errorResponse(
                    HttpStatus.INTERNAL_SERVER_ERROR, "IMPORT_STAGING_FAILED", "Import staging failed", true, null);
        };
    }

    private static ResponseEntity<ErrorResponse> errorResponse(
            HttpStatus status,
            String code,
            String message,
            boolean retryable,
            Map<String, Object> details) {
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, NO_STORE)
                .body(new ErrorResponse(code, message, retryable, details));
    }

    private static UUID parseUuidOrNull(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
