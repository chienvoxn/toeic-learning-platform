package com.toeic.content.importing.service;

import com.toeic.content.importing.adapters.StagingStore;
import com.toeic.content.importing.core.ImportErrorCode;
import com.toeic.content.importing.core.ImportJobState;
import com.toeic.content.importing.core.ImportKind;
import com.toeic.content.importing.core.ImportPackageException;
import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.core.Sha256;
import com.toeic.content.importing.data.ImportJobRecord;
import com.toeic.content.importing.data.JdbcImportJobRepository;
import com.toeic.content.importing.data.JdbcImportJobRepository.CreateJobResult;
import com.toeic.content.importing.data.JdbcImportJobRepository.MarkUploadedResult;
import com.toeic.content.importing.data.JdbcImportJobRepository.TransitionResult;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import com.toeic.content.importing.examschema.ExamSourceDeclaration;
import com.toeic.content.importing.examschema.ExamValidationIssue;
import com.toeic.content.importing.examschema.ExamValidationReport;
import com.toeic.content.importing.service.ImportServiceResult.CreateAndValidateResult;
import com.toeic.content.importing.service.ImportServiceResult.GetJobResult;
import com.toeic.content.importing.service.ImportServiceResult.GetOwnerPreviewResult;
import com.toeic.content.importing.service.ImportServiceResult.ImportFailureCode;
import com.toeic.content.importing.service.ImportServiceResult.CommitResult;
import com.toeic.content.importing.service.ImportServiceResult.ResultRef;
import com.toeic.content.provenance.core.PackageSourceDeclaration;
import com.toeic.content.provenance.core.ResourceKind;
import com.toeic.content.provenance.core.SourceApprovalMatcher;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import com.toeic.content.provenance.core.SourceMatchResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

public class ExamImportService implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ExamImportService.class);

    interface FaultHook {
        FaultHook NOOP = step -> {};
        void beforeStep(String step);
    }

    private final JdbcImportJobRepository repository;
    private final StagingStore stagingStore;
    private final Path stagingRoot;
    private final SourceApprovalRegistry sourceRegistry;
    private final SourceApprovalMatcher sourceMatcher;
    private final ExamPackageValidator packageValidator;
    private final SafeZipReader safeZipReader;
    private final ImportLimitsConfig limits;
    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final ExamCommitWriter commitWriter;
    private final int leaseSeconds;
    private final ScheduledExecutorService leaseRenewalExecutor;
    private volatile FaultHook faultHook = FaultHook.NOOP;

    public ExamImportService(
            JdbcImportJobRepository repository,
            StagingStore stagingStore,
            Path stagingRoot,
            SourceApprovalRegistry sourceRegistry,
            SourceApprovalMatcher sourceMatcher,
            ExamPackageValidator packageValidator,
            SafeZipReader safeZipReader,
            ImportLimitsConfig limits,
            Clock clock) {
        this(repository, stagingStore, stagingRoot, sourceRegistry, sourceMatcher, packageValidator,
                safeZipReader, limits, clock, null, 300);
    }

    public ExamImportService(
            JdbcImportJobRepository repository, StagingStore stagingStore, Path stagingRoot,
            SourceApprovalRegistry sourceRegistry, SourceApprovalMatcher sourceMatcher,
            ExamPackageValidator packageValidator, SafeZipReader safeZipReader,
            ImportLimitsConfig limits, Clock clock, ExamCommitWriter commitWriter, int leaseSeconds) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.stagingStore = Objects.requireNonNull(stagingStore, "stagingStore");
        this.stagingRoot = Objects.requireNonNull(stagingRoot, "stagingRoot").toAbsolutePath().normalize();
        this.sourceRegistry = Objects.requireNonNull(sourceRegistry, "sourceRegistry");
        this.sourceMatcher = Objects.requireNonNull(sourceMatcher, "sourceMatcher");
        this.packageValidator = Objects.requireNonNull(packageValidator, "packageValidator");
        this.safeZipReader = Objects.requireNonNull(safeZipReader, "safeZipReader");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.objectMapper = JsonMapper.builder().build();
        this.commitWriter = commitWriter;
        this.leaseSeconds = leaseSeconds;
        this.leaseRenewalExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "exam-import-lease-renewer");
            thread.setDaemon(true);
            return thread;
        });
    }

    @Override
    public void close() {
        leaseRenewalExecutor.shutdownNow();
    }

    void setFaultHook(FaultHook faultHook) {
        this.faultHook = faultHook == null ? FaultHook.NOOP : faultHook;
    }

    public CreateAndValidateResult createAndValidate(
            UUID ownerUserId,
            Long declaredContentLength,
            InputStream body,
            ImportKind kind) {
        Objects.requireNonNull(ownerUserId, "ownerUserId");
        Objects.requireNonNull(body, "body");
        if (kind != ImportKind.EXAM) {
            throw new IllegalArgumentException("Only EXAM import is supported in 2.6a");
        }
        if (declaredContentLength != null && declaredContentLength > limits.maxPackageBytes()) {
            return new CreateAndValidateResult.Failure(ImportFailureCode.IMPORT_PACKAGE_TOO_LARGE, null);
        }

        UUID importId = UUID.randomUUID();
        OffsetDateTime expiresAt = OffsetDateTime.now(clock).plus(limits.stagingTtl());
        CreateJobResult created = repository.createUploadingJob(importId, ownerUserId, kind, expiresAt);
        if (created instanceof CreateJobResult.ActiveLimit) {
            return new CreateAndValidateResult.Failure(ImportFailureCode.IMPORT_ACTIVE_LIMIT, null);
        }

        ImportJobRecord currentJob = ((CreateJobResult.Created) created).job();
        boolean slotClaimed = false;
        boolean finalized = false;

        try {
            faultHook.beforeStep("after_insert");

            slotClaimed = repository.claimSlot(importId);
            if (!slotClaimed) {
                transitionToFailed(importId, currentJob.state(), currentJob.version());
                finalized = true;
                return new CreateAndValidateResult.Failure(ImportFailureCode.IMPORT_BUSY, importId);
            }
            faultHook.beforeStep("after_claim_slot");

            StagingStore.StagedPackage staged;
            try {
                faultHook.beforeStep("before_stream");
                staged = stagingStore.stage(importId.toString(), body);
            } catch (ImportPackageException ex) {
                transitionToFailed(importId, currentJob.state(), currentJob.version());
                safeDeleteStaging(importId);
                finalized = true;
                return new CreateAndValidateResult.Failure(mapArchiveError(ex.code()), importId);
            }
            faultHook.beforeStep("after_stage");

            MarkUploadedResult markResult = repository.markUploaded(
                    importId, ownerUserId, kind, staged.sha256(), staged.bytes());
            if (markResult instanceof MarkUploadedResult.DuplicateOf dup) {
                repository.markDuplicate(importId, dup.existingImportId());
                safeDeleteStaging(importId);
                finalized = true;
                ImportJobRecord existing = repository.findById(dup.existingImportId())
                        .orElseThrow(() -> new IllegalStateException("Duplicate target job missing: " + dup.existingImportId()));
                if (existing.state() == ImportJobState.COMMITTED) {
                    return new CreateAndValidateResult.AlreadyCommitted(existing.importId(), resultRefs(existing.importId()));
                }
                return new CreateAndValidateResult.Success(toJobView(existing, true, null));
            }
            if (!(markResult instanceof MarkUploadedResult.Uploaded(ImportJobRecord uploadedJob))) {
                transitionToFailed(importId, currentJob.state(), currentJob.version());
                safeDeleteStaging(importId);
                finalized = true;
                throw new IllegalStateException("Unexpected markUploaded result for job " + importId);
            }
            currentJob = uploadedJob;
            faultHook.beforeStep("after_mark_uploaded");

            TransitionResult validatingTx = repository.transition(
                    importId, ImportJobState.UPLOADED, ImportJobState.VALIDATING, currentJob.version());
            if (!(validatingTx instanceof TransitionResult.Transitioned(long validatingVersion))) {
                transitionToFailed(importId, currentJob.state(), currentJob.version());
                safeDeleteStaging(importId);
                finalized = true;
                throw new IllegalStateException("Failed to transition to VALIDATING for job " + importId);
            }
            currentJob = new ImportJobRecord(
                    currentJob.importId(), currentJob.kind(), currentJob.ownerUserId(),
                    ImportJobState.VALIDATING, currentJob.packageSha256(), currentJob.packageBytes(),
                    currentJob.schemaVersion(), currentJob.reportJson(), currentJob.fenceToken(),
                    currentJob.leaseExpiresAt(), currentJob.duplicateOf(), currentJob.createdAt(),
                    currentJob.updatedAt(), currentJob.expiresAt(), validatingVersion);

            faultHook.beforeStep("before_validate");
            Map<String, byte[]> files;
            try {
                files = readZipToMemory(staged.path());
            } catch (ImportPackageException ex) {
                transitionToFailed(importId, ImportJobState.VALIDATING, validatingVersion);
                safeDeleteStaging(importId);
                finalized = true;
                return new CreateAndValidateResult.Failure(mapArchiveError(ex.code()), importId);
            } catch (IOException ex) {
                transitionToFailed(importId, ImportJobState.VALIDATING, validatingVersion);
                safeDeleteStaging(importId);
                finalized = true;
                return new CreateAndValidateResult.Failure(ImportFailureCode.IMPORT_NOT_A_PACKAGE, importId);
            }

            ExamValidationReport schemaReport = packageValidator.validate(files, limits.examValidationLimits());
            SourceMatchResult sourceMatch = matchSource(schemaReport.source());
            ValidationReportView reportView = buildReportView(schemaReport, sourceMatch);

            boolean approvedAndValid = schemaReport.valid() && sourceMatch.approved() && reportView.counts().errors() == 0;
            ImportJobState finalState = approvedAndValid ? ImportJobState.VALIDATED : ImportJobState.REJECTED;
            String schemaVersionStr = schemaReport.schemaVersion() == null ? null : String.valueOf(schemaReport.schemaVersion());
            String reportJson = serializeReport(reportView);

            TransitionResult completed = repository.completeValidation(
                    importId, finalState, schemaVersionStr, reportJson, validatingVersion);
            if (!(completed instanceof TransitionResult.Transitioned(long finalVersion))) {
                throw new IllegalStateException("Failed to complete validation for job " + importId);
            }

            if (finalState == ImportJobState.REJECTED) {
                safeDeleteStaging(importId);
            }
            finalized = true;

            ImportJobRecord completedJob = repository.findById(importId).orElse(currentJob);
            return new CreateAndValidateResult.Success(toJobView(completedJob, false, reportView));
        } finally {
            if (!finalized) {
                try {
                    repository.findById(importId).ifPresent(job -> {
                        if (job.state() == ImportJobState.UPLOADING
                                || job.state() == ImportJobState.UPLOADED
                                || job.state() == ImportJobState.VALIDATING) {
                            transitionToFailed(importId, job.state(), job.version());
                        }
                    });
                } catch (RuntimeException ignored) {
                    // Best-effort cleanup on unexpected failure
                }
                safeDeleteStaging(importId);
            }
            if (slotClaimed) {
                try {
                    repository.releaseSlot(importId);
                } catch (RuntimeException ignored) {
                    // Best-effort slot release
                }
            }
        }
    }

    public GetJobResult getJob(UUID ownerUserId, UUID importId) {
        Objects.requireNonNull(ownerUserId, "ownerUserId");
        Objects.requireNonNull(importId, "importId");

        Optional<ImportJobRecord> maybeJob = repository.findById(importId);
        if (maybeJob.isEmpty() || !maybeJob.get().ownerUserId().equals(ownerUserId)) {
            return new GetJobResult.Failure(ImportFailureCode.IMPORT_NOT_FOUND);
        }
        ImportJobRecord job = maybeJob.get();

        ValidationReportView report = deserializeReport(job.reportJson());
        return new GetJobResult.Found(toJobView(job, job.duplicateOf() != null, report), report,
                job.state() == ImportJobState.COMMITTED ? resultRefs(importId) : null);
    }

    public boolean markOutputDeleted(UUID ownerUserId, UUID quizId) {
        return repository.markOutputDeleted(ownerUserId, quizId);
    }

    public CommitResult commit(UUID ownerUserId, UUID importId) {
        try {
            ImportJobRecord job = repository.findById(importId).orElse(null);
            if (job != null && job.ownerUserId().equals(ownerUserId) && job.kind() == ImportKind.EXAM
                    && job.state() == ImportJobState.COMMITTING
                    && repository.takeOverExpiredCommit(importId)) {
                job = repository.findById(importId).orElse(null);
            }
            CommitResult result = currentCommitResult(job, ownerUserId);
            if (result != null) {
                return result;
            }
            if (Files.getFileStore(stagingRoot).getUsableSpace() < limits.minFreeBytes()) {
                return new CommitResult.Failure(ImportFailureCode.INSUFFICIENT_STORAGE, job.state());
            }
            var claim = repository.acquireCommit(importId, job.version(), leaseSeconds);
            if (!(claim instanceof JdbcImportJobRepository.AcquireCommitResult.Acquired acquired)) {
                ImportJobRecord current = repository.findById(importId).orElse(null);
                CommitResult latest = currentCommitResult(current, ownerUserId);
                return latest == null
                        ? new CommitResult.Failure(ImportFailureCode.IMPORT_IN_PROGRESS, current.state())
                        : latest;
            }
            return commitAcquired(job, acquired.fenceToken());
        } catch (DataAccessException | IOException ex) {
            return new CommitResult.Failure(ImportFailureCode.DEPENDENCY_UNAVAILABLE, null);
        }
    }

    private CommitResult currentCommitResult(ImportJobRecord job, UUID owner) {
        if (job == null || !job.ownerUserId().equals(owner) || job.kind() != ImportKind.EXAM) {
            return new CommitResult.Failure(ImportFailureCode.IMPORT_NOT_FOUND, null);
        }
        return switch (job.state()) {
            case COMMITTED -> new CommitResult.Committed(job.importId(), resultRefs(job.importId()));
            case COMMITTING -> new CommitResult.Failure(ImportFailureCode.IMPORT_IN_PROGRESS, job.state());
            case EXPIRED -> new CommitResult.Failure(ImportFailureCode.IMPORT_EXPIRED, job.state());
            case DUPLICATE -> repository.findById(job.duplicateOf())
                    .filter(existing -> existing.ownerUserId().equals(owner) && existing.kind() == job.kind()
                            && existing.state() == ImportJobState.COMMITTED)
                    .map(existing -> new CommitResult.AlreadyCommitted(existing.importId(), resultRefs(existing.importId())))
                    .filter(existing -> existing.resultRefs().stream().anyMatch(ref -> "ACTIVE".equals(ref.outputState())))
                    .<CommitResult>map(result -> result)
                    .orElseGet(() -> new CommitResult.Failure(ImportFailureCode.IMPORT_STATE_INVALID, job.state()));
            case VALIDATED, FAILED_COMMIT -> job.expiresAt().isAfter(OffsetDateTime.now(clock))
                    ? null : new CommitResult.Failure(ImportFailureCode.IMPORT_EXPIRED, job.state());
            default -> new CommitResult.Failure(ImportFailureCode.IMPORT_STATE_INVALID, job.state());
        };
    }

    private CommitResult commitAcquired(ImportJobRecord job, long fence) {
        List<ResultRef> refs;
        AtomicBoolean leaseLost = new AtomicBoolean(false);
        ScheduledFuture<?> renewalFuture = startLeaseRenewal(job.importId(), fence, leaseLost);
        try {
            faultHook.beforeStep("after_acquire_commit");
            if (leaseLost.get()) {
                throw new ExamCommitWriter.LeaseLostException();
            }
            Map<String, byte[]> files = verifiedCommitFiles(job);
            if (files == null) {
                return failCommit(job, fence, ImportFailureCode.IMPORT_CHECKSUM_MISMATCH);
            }
            if (leaseLost.get()) {
                throw new ExamCommitWriter.LeaseLostException();
            }
            ExamValidationReport report = packageValidator.validate(files, limits.examValidationLimits());
            SourceMatchResult source = matchSource(report.source());
            if (!source.approved()) {
                return failCommit(job, fence, ImportFailureCode.SOURCE_MISMATCH);
            }
            if (!report.valid()) {
                return failCommit(job, fence, ImportFailureCode.IMPORT_COMMIT_FAILED);
            }
            var drafts = parseQuizzes(files).stream()
                    .map(quiz -> new ExamCommitWriter.Draft(quiz, parsePreviewQuestions(files, quiz.quizKey())))
                    .toList();
            String transforms = objectMapper.readTree(files.get("manifest.json")).path("transforms").toString();
            if (drafts.isEmpty()) {
                return failCommit(job, fence, ImportFailureCode.IMPORT_COMMIT_FAILED);
            }
            faultHook.beforeStep("before_c2");
            if (leaseLost.get()) {
                throw new ExamCommitWriter.LeaseLostException();
            }
            refs = commitWriter.write(job, fence, drafts, source.resolvedEntry(),
                    transforms.isEmpty() ? "[]" : transforms, faultHook::beforeStep, leaseLost::get);
        } catch (ExamCommitWriter.LeaseLostException ex) {
            return failCommit(job, fence, ImportFailureCode.IMPORT_COMMIT_FAILED);
        } catch (ExamCommitWriter.SourceChanged ex) {
            return failCommit(job, fence, ImportFailureCode.SOURCE_MISMATCH);
        } catch (DataIntegrityViolationException ex) {
            return failCommit(job, fence, ImportFailureCode.IMPORT_COMMIT_FAILED);
        } catch (DataAccessException ex) {
            return failCommit(job, fence, ImportFailureCode.DEPENDENCY_UNAVAILABLE);
        } catch (IOException | RuntimeException ex) {
            return failCommit(job, fence, ImportFailureCode.IMPORT_COMMIT_FAILED);
        } finally {
            if (renewalFuture != null) {
                renewalFuture.cancel(false);
            }
        }
        try {
            faultHook.beforeStep("after_commit_before_cleanup");
            safeDeleteStaging(job.importId());
        } catch (RuntimeException ignored) {
            // C2 has committed. Staging can be recovered independently.
        }
        return new CommitResult.Committed(job.importId(), refs);
    }

    private ScheduledFuture<?> startLeaseRenewal(UUID importId, long fence, AtomicBoolean leaseLost) {
        if (leaseSeconds <= 0 || leaseRenewalExecutor.isShutdown()) {
            return null;
        }
        long periodMs = Math.max(50L, (leaseSeconds * 1000L) / 3L);
        AtomicReference<ScheduledFuture<?>> self = new AtomicReference<>();
        ScheduledFuture<?> future = leaseRenewalExecutor.scheduleAtFixedRate(() -> {
            try {
                if (!repository.renewLease(importId, fence, leaseSeconds)) {
                    leaseLost.set(true);
                    ScheduledFuture<?> scheduled = self.get();
                    if (scheduled != null) {
                        scheduled.cancel(false);
                    }
                }
            } catch (RuntimeException ex) {
                log.warn("Lease renewal error for import {} fence {}: {}", importId, fence, ex.getMessage());
            }
        }, periodMs, periodMs, TimeUnit.MILLISECONDS);
        self.set(future);
        return future;
    }

    private CommitResult failCommit(ImportJobRecord job, long fence, ImportFailureCode code) {
        if (!repository.failCommit(job.importId(), fence)) {
            ImportJobRecord current = repository.findById(job.importId()).orElse(null);
            CommitResult latest = currentCommitResult(current, job.ownerUserId());
            if (latest != null) {
                return latest;
            }
        }
        return new CommitResult.Failure(code, ImportJobState.FAILED_COMMIT);
    }

    private Map<String, byte[]> verifiedCommitFiles(ImportJobRecord job) throws IOException {
        Path path = stagingRoot.resolve(job.importId().toString()).resolve("package.zip");
        Path snapshot = stagingStore.createCommitSnapshot(job.importId().toString());
        try {
            Sha256.Result digest;
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                 var output = Files.newOutputStream(snapshot)) {
                digest = Sha256.copyAndDigest(input, output, limits.maxPackageBytes());
            } catch (ImportPackageException ex) {
                if (ex.code() == ImportErrorCode.IMPORT_PACKAGE_TOO_LARGE) {
                    return null;
                }
                throw ex;
            }
            if (!digest.sha256().equals(job.packageSha256())) {
                return null;
            }
            return readZipToMemory(snapshot);
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    private List<ResultRef> resultRefs(UUID importId) {
        return repository.listResults(importId).stream()
                .map(result -> new ResultRef(result.position(), result.resultKind().name(), result.resultId(),
                        result.title(), result.lastKnownStatus(), result.state().name()))
                .toList();
    }

    public GetOwnerPreviewResult getOwnerPreview(UUID ownerUserId, UUID importId, String quizKey, Integer page) {
        Objects.requireNonNull(ownerUserId, "ownerUserId");
        Objects.requireNonNull(importId, "importId");

        Optional<ImportJobRecord> maybeJob = repository.findById(importId);
        if (maybeJob.isEmpty() || !maybeJob.get().ownerUserId().equals(ownerUserId)) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.IMPORT_NOT_FOUND);
        }
        ImportJobRecord job = maybeJob.get();
        if (job.state() == ImportJobState.EXPIRED
                || (job.expiresAt() != null && job.expiresAt().isBefore(OffsetDateTime.now(clock)))) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.IMPORT_EXPIRED);
        }
        if (job.state() != ImportJobState.VALIDATED) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.IMPORT_STATE_INVALID);
        }

        int targetPage = page == null ? 1 : page;
        if (targetPage < 1) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.INVALID_PARAMETER);
        }

        Path stagedZip = stagingRoot.resolve(importId.toString()).resolve("package.zip");
        if (!Files.exists(stagedZip, LinkOption.NOFOLLOW_LINKS)) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.IMPORT_STAGING_MISSING);
        }

        Map<String, byte[]> files;
        try {
            files = readZipToMemory(stagedZip);
        } catch (IOException ex) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.IMPORT_STAGING_MISSING);
        }

        List<OwnerPreviewView.QuizInfo> quizzes = parseQuizzes(files);
        if (quizzes.isEmpty()) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.INVALID_PARAMETER);
        }
        String resolvedQuizKey = (quizKey == null || quizKey.isBlank())
                ? quizzes.getFirst().quizKey()
                : quizKey;
        boolean quizExists = quizzes.stream().anyMatch(q -> q.quizKey().equals(resolvedQuizKey));
        if (!quizExists) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.INVALID_PARAMETER);
        }

        List<OwnerPreviewView.PreviewQuestion> allQuestions = parsePreviewQuestions(files, resolvedQuizKey);
        int pageSize = limits.previewPageSize();
        int totalQuestions = allQuestions.size();
        int totalPages = totalQuestions == 0 ? 0 : (int) Math.ceil((double) totalQuestions / pageSize);
        if ((totalPages == 0 && targetPage > 1) || (totalPages > 0 && targetPage > totalPages)) {
            return new GetOwnerPreviewResult.Failure(ImportFailureCode.INVALID_PARAMETER);
        }

        int fromIndex = Math.min((targetPage - 1) * pageSize, totalQuestions);
        int toIndex = Math.min(fromIndex + pageSize, totalQuestions);

        return new GetOwnerPreviewResult.Found(new OwnerPreviewView(
                importId,
                resolvedQuizKey,
                targetPage,
                pageSize,
                totalPages,
                totalQuestions,
                quizzes,
                allQuestions.subList(fromIndex, toIndex),
                true
        ));
    }

    private Map<String, byte[]> readZipToMemory(Path stagedPackage) throws IOException {
        Map<String, byte[]> entries = new TreeMap<>();
        safeZipReader.read(stagedPackage, (name, contents) -> {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = contents.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            entries.put(name, buffer.toByteArray());
        });
        return entries;
    }

    private SourceMatchResult matchSource(ExamSourceDeclaration source) {
        if (source == null) {
            return sourceMatcher.match(sourceRegistry, null);
        }
        PackageSourceDeclaration declaration = new PackageSourceDeclaration(
                source.sourceId(),
                source.revision(),
                ResourceKind.EXAM,
                null,
                null,
                null,
                null,
                null,
                null
        );
        return sourceMatcher.match(sourceRegistry, declaration);
    }

    private ValidationReportView buildReportView(ExamValidationReport schemaReport, SourceMatchResult sourceMatch) {
        List<ValidationReportView.Item> items = new ArrayList<>();
        for (ExamValidationIssue issue : schemaReport.issues()) {
            items.add(new ValidationReportView.Item(
                    issue.sourceItemId(),
                    issue.severity().name(),
                    issue.code().name(),
                    issue.field()
            ));
        }
        int extraErrors = 0;
        if (!sourceMatch.approved()) {
            items.add(new ValidationReportView.Item(
                    null,
                    "ERROR",
                    sourceMatch.errorCode().name(),
                    "source"
            ));
            extraErrors = 1;
        }

        ExamSourceDeclaration src = schemaReport.source();
        String sourceName = sourceMatch.resolvedEntry() != null ? sourceMatch.resolvedEntry().sourceId() : null;
        ValidationReportView.SourceInfo sourceInfo = new ValidationReportView.SourceInfo(
                src != null ? src.sourceId() : null,
                sourceName,
                src != null ? src.revision() : null,
                sourceMatch.approved()
        );

        Map<String, Integer> byPart = new LinkedHashMap<>();
        schemaReport.stats().questionsByPart().forEach((k, v) -> byPart.put(String.valueOf(k), v));

        ValidationReportView.Counts counts = new ValidationReportView.Counts(
                schemaReport.stats().quizCount(),
                schemaReport.stats().totalQuestions(),
                schemaReport.stats().part6GroupCount() + schemaReport.stats().part7GroupCount(),
                schemaReport.totalWarningCount(),
                schemaReport.totalErrorCount() + extraErrors,
                schemaReport.stats().missingExplanationCount(),
                byPart
        );

        return new ValidationReportView(
                schemaReport.schemaVersion(),
                sourceInfo,
                counts,
                items,
                List.of(),
                schemaReport.truncated()
        );
    }

    private List<OwnerPreviewView.QuizInfo> parseQuizzes(Map<String, byte[]> files) {
        byte[] manifestBytes = files.get("manifest.json");
        if (manifestBytes == null) {
            return List.of();
        }
        JsonNode manifest = objectMapper.readTree(manifestBytes);
        JsonNode quizzesNode = manifest.path("quizzes");
        List<OwnerPreviewView.QuizInfo> result = new ArrayList<>();
        if (quizzesNode.isArray()) {
            for (JsonNode q : quizzesNode) {
                result.add(new OwnerPreviewView.QuizInfo(
                        q.path("quizKey").asText(""),
                        q.path("title").asText(""),
                        q.path("part").asInt(0),
                        q.path("premium").asBoolean(false),
                        q.path("questionCount").asInt(0)
                ));
            }
        }
        return result;
    }

    private List<OwnerPreviewView.PreviewQuestion> parsePreviewQuestions(Map<String, byte[]> files, String quizKeyFilter) {
        byte[] questionsBytes = files.get("questions.json");
        byte[] answerKeyBytes = files.get("answer-key.json");
        if (questionsBytes == null || answerKeyBytes == null) {
            return List.of();
        }
        JsonNode questionsNode = objectMapper.readTree(questionsBytes);
        JsonNode answerKeyNode = objectMapper.readTree(answerKeyBytes);

        Map<String, String> answersByItemId = new HashMap<>();
        if (answerKeyNode.isArray()) {
            for (JsonNode entry : answerKeyNode) {
                String id = entry.path("sourceItemId").asText(null);
                String correct = entry.path("correct").asText(null);
                if (id != null && correct != null) {
                    answersByItemId.put(id, correct);
                }
            }
        }

        List<OwnerPreviewView.PreviewQuestion> result = new ArrayList<>();
        if (questionsNode.isArray()) {
            for (JsonNode q : questionsNode) {
                String qQuizKey = q.path("quizKey").asText("");
                if (!quizKeyFilter.equals(qQuizKey)) {
                    continue;
                }
                String sourceItemId = q.path("sourceItemId").asText("");
                int position = q.path("position").asInt(0);
                String groupKey = q.path("groupKey").isNull() ? null : q.path("groupKey").asText(null);
                String prompt = q.path("prompt").asText("");

                List<OwnerPreviewView.OptionItem> options = new ArrayList<>();
                JsonNode optionsNode = q.path("options");
                if (optionsNode.isArray()) {
                    for (JsonNode opt : optionsNode) {
                        options.add(new OwnerPreviewView.OptionItem(
                                opt.path("key").asText(""),
                                opt.path("text").asText("")
                        ));
                    }
                }

                OwnerPreviewView.Passage passage = null;
                String passageRef = q.path("passageRef").isNull() ? null : q.path("passageRef").asText(null);
                if (passageRef != null && files.containsKey(passageRef)) {
                    passage = new OwnerPreviewView.Passage(
                            passageRef,
                            new String(files.get(passageRef), StandardCharsets.UTF_8)
                    );
                }

                JsonNode expNode = q.path("explanation");
                OwnerPreviewView.Explanation explanation = new OwnerPreviewView.Explanation(
                        expNode.path("vi").isMissingNode() || expNode.path("vi").isNull() ? null : expNode.path("vi").asText(),
                        expNode.path("en").isMissingNode() || expNode.path("en").isNull() ? null : expNode.path("en").asText()
                );

                result.add(new OwnerPreviewView.PreviewQuestion(
                        sourceItemId,
                        position,
                        groupKey,
                        prompt,
                        options,
                        answersByItemId.get(sourceItemId),
                        explanation,
                        passage
                ));
            }
        }
        return result;
    }

    private ImportJobView toJobView(ImportJobRecord job, boolean duplicate, ValidationReportView report) {
        String prefix = job.packageSha256() == null
                ? null
                : job.packageSha256().substring(0, Math.min(12, job.packageSha256().length()));
        ImportJobView.Summary summary = report == null
                ? new ImportJobView.Summary(Map.of(), 0, 0)
                : new ImportJobView.Summary(
                        report.counts().byPart(),
                        report.counts().warnings(),
                        report.counts().errors());
        return new ImportJobView(
                job.importId(),
                job.kind(),
                job.state(),
                job.createdAt(),
                job.expiresAt(),
                duplicate,
                prefix,
                summary
        );
    }

    private void transitionToFailed(UUID importId, ImportJobState from, long version) {
        repository.transition(importId, from, ImportJobState.FAILED, version);
    }

    private void safeDeleteStaging(UUID importId) {
        try {
            stagingStore.delete(importId.toString());
        } catch (ImportPackageException ignored) {
            // Best-effort cleanup
        }
    }

    static ImportFailureCode mapArchiveError(ImportErrorCode code) {
        return switch (code) {
            case IMPORT_PACKAGE_TOO_LARGE -> ImportFailureCode.IMPORT_PACKAGE_TOO_LARGE;
            case IMPORT_ARCHIVE_UNSAFE -> ImportFailureCode.IMPORT_ARCHIVE_UNSAFE;
            case INSUFFICIENT_STORAGE -> ImportFailureCode.INSUFFICIENT_STORAGE;
            case IMPORT_STAGING_IO, IMPORT_STAGING_EXISTS, IMPORT_INVALID_ID -> ImportFailureCode.IMPORT_STAGING_FAILED;
            case IMPORT_NOT_A_PACKAGE -> ImportFailureCode.IMPORT_NOT_A_PACKAGE;
        };
    }

    private String serializeReport(ValidationReportView report) {
        return objectMapper.writeValueAsString(report);
    }

    private ValidationReportView deserializeReport(String reportJson) {
        if (reportJson == null || reportJson.isBlank()) {
            return null;
        }
        return objectMapper.readValue(reportJson, ValidationReportView.class);
    }
}
