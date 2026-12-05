package com.toeic.content.importing.cli;

import com.toeic.content.importing.builder.ExamPackageBuildException;
import com.toeic.content.importing.builder.ExamPackageBuilder;
import com.toeic.content.importing.converter.a1.A1ReadingConverter;
import com.toeic.content.importing.converter.jsliteral.JsLiteralParser;
import com.toeic.content.importing.examschema.ExamValidationReport;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Pure offline CLI for building and dry-running Exam Package v1 archives.
 * Not a Spring bean; never reads environment variables or accesses the network.
 */
public final class ExamPackageCli {
    private ExamPackageCli() {
    }

    public static void main(String[] args) {
        int code;
        try {
            code = run(args, System.out, System.err);
        } catch (RuntimeException e) {
            System.err.println("Unexpected CLI error: " + e.getClass().getSimpleName());
            code = 1;
        }
        if (code != 0) {
            System.exit(code);
        }
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args == null || args.length == 0 || !"build".equals(args[0])) {
            err.println("Usage: build --input <dir|file> [--output <zip>] --source-id <id> --revision <rev> "
                    + "--license-file <path> [--retrieved-at <iso>] [--source-url <url>] "
                    + "[--premium] [--dry-run] [--force]");
            return 1;
        }

        List<Path> inputs = new ArrayList<>();
        Path output = null;
        String sourceId = null;
        String revision = null;
        String retrievedAt = null;
        String sourceUrl = null;
        Path licenseFile = null;
        boolean premium = false;
        boolean dryRun = false;
        boolean force = false;
        String quizKeyPrefix = "toeic-reading";
        String titlePrefix = "TOEIC Reading";
        int maxPerQuiz = 500;

        try {
            for (int i = 1; i < args.length; i++) {
                String arg = args[i];
                switch (arg) {
                    case "--input" -> inputs.add(Path.of(requireValue(args, ++i, arg)));
                    case "--output" -> output = Path.of(requireValue(args, ++i, arg));
                    case "--source-id" -> sourceId = requireValue(args, ++i, arg);
                    case "--revision" -> revision = requireValue(args, ++i, arg);
                    case "--retrieved-at" -> retrievedAt = requireValue(args, ++i, arg);
                    case "--source-url" -> sourceUrl = requireValue(args, ++i, arg);
                    case "--license-file" -> licenseFile = Path.of(requireValue(args, ++i, arg));
                    case "--quiz-key-prefix" -> quizKeyPrefix = requireValue(args, ++i, arg);
                    case "--title-prefix" -> titlePrefix = requireValue(args, ++i, arg);
                    case "--max-per-quiz" -> {
                        try {
                            maxPerQuiz = Integer.parseInt(requireValue(args, ++i, arg));
                            if (maxPerQuiz <= 0) {
                                err.println("Invalid positive integer for --max-per-quiz");
                                return 1;
                            }
                        } catch (NumberFormatException e) {
                            err.println("Invalid integer for --max-per-quiz");
                            return 1;
                        }
                    }
                    case "--premium" -> premium = true;
                    case "--dry-run" -> dryRun = true;
                    case "--force" -> force = true;
                    default -> {
                        err.println("Unknown option: " + arg);
                        return 1;
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            return 1;
        }

        if (inputs.isEmpty() || isBlank(sourceId) || isBlank(revision) || licenseFile == null) {
            err.println("Missing required options: --input, --source-id, --revision, --license-file");
            return 1;
        }
        if (!dryRun && output == null) {
            err.println("Missing required option: --output (unless --dry-run is set)");
            return 1;
        }
        if (!dryRun && Files.exists(output) && !force) {
            err.println("Output file already exists (use --force to overwrite): " + output.getFileName());
            return 1;
        }

        List<Path> jsFiles;
        try {
            jsFiles = resolveInputFiles(inputs);
        } catch (IOException e) {
            err.println("Failed to read input paths: " + e.getMessage());
            return 1;
        }
        if (jsFiles.isEmpty()) {
            err.println("No .js input files found.");
            return 1;
        }

        byte[] licenseBytes;
        try {
            licenseBytes = Files.readAllBytes(licenseFile);
        } catch (IOException e) {
            err.println("Failed to read license file: " + e.getMessage());
            return 1;
        }

        List<A1ReadingConverter.Input> converterInputs = new ArrayList<>();
        try {
            for (Path jsFile : jsFiles) {
                converterInputs.add(new A1ReadingConverter.Input(Files.readAllBytes(jsFile)));
            }
        } catch (IOException e) {
            err.println("Failed to read input file: " + e.getMessage());
            return 1;
        }

        A1ReadingConverter converter = new A1ReadingConverter();
        A1ReadingConverter.Result converted = converter.convert(converterInputs);
        A1ReadingConverter.Report convReport = converted.report();

        if (converted.canonical().items().isEmpty()) {
            printDryRunReport(out, convReport, null);
            err.println("No accepted items produced by converter.");
            return 2;
        }

        ExamPackageBuilder builder = new ExamPackageBuilder();
        ExamPackageBuilder.BuildResult buildResult;
        try {
            ExamPackageBuilder.SourceInfo sourceInfo = new ExamPackageBuilder.SourceInfo(
                    sourceId, revision, retrievedAt, sourceUrl);
            ExamPackageBuilder.QuizConfig quizConfig = new ExamPackageBuilder.QuizConfig(
                    quizKeyPrefix, titlePrefix, premium, maxPerQuiz);
            buildResult = builder.build(new ExamPackageBuilder.BuildRequest(
                    converted.canonical().items(), sourceInfo, licenseBytes, quizConfig, null));
        } catch (ExamPackageBuildException | IllegalArgumentException e) {
            printDryRunReport(out, convReport, null);
            err.println("Build failed: " + e.getMessage());
            return 3;
        }

        if (dryRun) {
            printDryRunReport(out, convReport, buildResult);
            return buildResult.validationReport().valid() ? 0 : 4;
        }

        try {
            Path parent = output.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(output, buildResult.zipBytes());
        } catch (IOException e) {
            err.println("Failed to write output ZIP: " + e.getMessage());
            return 5;
        }

        out.println("PACKAGE_WRITTEN=" + output.getFileName());
        out.println("PACKAGE_ID=" + buildResult.packageId());
        out.println("ZIP_SHA256=" + buildResult.zipSha256());
        out.println("ZIP_BYTES=" + buildResult.zipBytes().length);
        out.println("VALIDATOR_VALID=" + buildResult.validationReport().valid());
        return 0;
    }

    private static List<Path> resolveInputFiles(List<Path> inputs) throws IOException {
        List<Path> resolved = new ArrayList<>();
        for (Path input : inputs) {
            if (Files.isDirectory(input)) {
                try (Stream<Path> walk = Files.walk(input)) {
                    walk.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().endsWith(".js"))
                            .sorted(Comparator.comparing(Path::toString))
                            .forEach(resolved::add);
                }
            } else if (Files.isRegularFile(input)) {
                resolved.add(input);
            } else {
                throw new IOException("Input path does not exist: " + input.getFileName());
            }
        }
        return resolved;
    }

    private static void printDryRunReport(PrintStream out,
                                          A1ReadingConverter.Report conv,
                                          ExamPackageBuilder.BuildResult build) {
        out.println("=== EXAM PACKAGE DRY-RUN REPORT ===");
        out.println("converterVersion=" + conv.converterVersion());
        out.println("read=" + conv.read() + " accepted=" + conv.accepted()
                + " duplicates=" + conv.duplicates() + " rekeyedGroups=" + conv.rekeyedGroups()
                + " shuffled=" + conv.shuffled());
        out.println("rejectedByReason=" + conv.rejected());
        out.println("quarantinedMembers=" + conv.quarantinedMembers());
        out.println("quarantinedGroups=" + conv.quarantinedGroups());
        out.println("perPart=" + conv.perPart());
        out.println("skippedShuffle=" + conv.skippedShuffle());
        out.println("missingExplanationVi=" + conv.missingExplanationVi()
                + " missingExplanationEn=" + conv.missingExplanationEn());
        long unsupportedCount = conv.unsupportedFiles().stream()
                .filter(f -> f.status() == JsLiteralParser.Status.UNSUPPORTED)
                .count();
        out.println("unsupportedFiles=" + unsupportedCount);
        out.println("answerDistributionBefore=" + conv.before());
        out.println("answerDistributionAfter=" + conv.after());
        out.println("inputSha256=" + conv.inputSha256());
        out.println("canonicalOutputSha256=" + conv.outputSha256());
        if (build != null) {
            ExamValidationReport vr = build.validationReport();
            out.println("expectedPackageId=" + build.packageId());
            out.println("expectedZipSha256=" + build.zipSha256());
            out.println("expectedZipBytes=" + build.zipBytes().length);
            out.println("validatorValid=" + vr.valid()
                    + " errors=" + vr.totalErrorCount()
                    + " warnings=" + vr.totalWarningCount());
        }
    }

    private static String requireValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
