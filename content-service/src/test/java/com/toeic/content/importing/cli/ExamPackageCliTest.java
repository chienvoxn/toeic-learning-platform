package com.toeic.content.importing.cli;

import com.toeic.content.importing.core.SafeZipReader;
import com.toeic.content.importing.examschema.ExamPackageValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExamPackageCliTest {
    private static final String SAMPLE_JS = """
            const questions = [
              {
                id: "cli-p5-1",
                part: 5,
                question: "The manager _____ the report yesterday.",
                choices: ["SECRET_OPT_A", "SECRET_OPT_B", "SECRET_OPT_C", "SECRET_OPT_D"],
                answer: 2,
                explanation: "SECRET_ZH_CLI_ONLY"
              }
            ];
            """;

    @Test
    void dryRunDoesNotWriteZipAndDoesNotLeakAnswersOrZh(@TempDir Path tempDir) throws Exception {
        Path jsFile = tempDir.resolve("sample.js");
        Path licenseFile = tempDir.resolve("LICENSE.txt");
        Path outputZip = tempDir.resolve("should-not-exist.zip");
        Files.writeString(jsFile, SAMPLE_JS, StandardCharsets.UTF_8);
        Files.writeString(licenseFile, "MIT License\n", StandardCharsets.UTF_8);

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        int code = ExamPackageCli.run(new String[]{
                "build",
                "--input", jsFile.toString(),
                "--output", outputZip.toString(),
                "--source-id", "synthetic-a1",
                "--revision", "rev-1",
                "--license-file", licenseFile.toString(),
                "--dry-run"
        }, new PrintStream(outBuf, true, StandardCharsets.UTF_8), new PrintStream(errBuf, true, StandardCharsets.UTF_8));

        assertEquals(0, code, "err=" + errBuf);
        assertFalse(Files.exists(outputZip), "Dry-run must not write ZIP");

        String out = outBuf.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("EXAM PACKAGE DRY-RUN REPORT"));
        assertTrue(out.contains("validatorValid=true"));
        assertFalse(out.contains("SECRET_OPT_C"));
        assertFalse(out.contains("SECRET_ZH_CLI_ONLY"));
    }

    @Test
    void writeModeCreatesValidZipAndRespectsForceFlag(@TempDir Path tempDir) throws Exception {
        Path jsFile = tempDir.resolve("sample.js");
        Path licenseFile = tempDir.resolve("LICENSE.txt");
        Path outputZip = tempDir.resolve("exam.zip");
        Files.writeString(jsFile, SAMPLE_JS, StandardCharsets.UTF_8);
        Files.writeString(licenseFile, "MIT License\n", StandardCharsets.UTF_8);

        String[] args = {
                "build",
                "--input", jsFile.toString(),
                "--output", outputZip.toString(),
                "--source-id", "synthetic-a1",
                "--revision", "rev-1",
                "--license-file", licenseFile.toString()
        };

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        int code = ExamPackageCli.run(args,
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                new PrintStream(errBuf, true, StandardCharsets.UTF_8));
        assertEquals(0, code, "err=" + errBuf);
        assertTrue(Files.exists(outputZip));

        SafeZipReader reader = new SafeZipReader(SafeZipReader.DEFAULT_LIMITS);
        Map<String, byte[]> extracted = new LinkedHashMap<>();
        reader.read(outputZip, (name, contents) -> extracted.put(name, contents.readAllBytes()));
        assertTrue(new ExamPackageValidator().validate(extracted).valid());

        // Without --force, overwriting existing file must fail
        int overwriteFail = ExamPackageCli.run(args,
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream()));
        assertNotEquals(0, overwriteFail);

        // With --force, overwriting existing file must succeed
        String[] forceArgs = new String[args.length + 1];
        System.arraycopy(args, 0, forceArgs, 0, args.length);
        forceArgs[args.length] = "--force";
        int overwriteOk = ExamPackageCli.run(forceArgs,
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(new ByteArrayOutputStream()));
        assertEquals(0, overwriteOk);
    }

    @Test
    void missingRequiredArgsReturnsNonZero() {
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        int code = ExamPackageCli.run(new String[]{"build", "--dry-run"},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(errBuf, true, StandardCharsets.UTF_8));
        assertNotEquals(0, code);
        assertTrue(errBuf.toString(StandardCharsets.UTF_8).contains("Missing required options"));
    }

    @Test
    void trailingFlagWithoutValueReturnsNonZeroWithSafeMessage() {
        String[] valueFlags = {
                "--input", "--output", "--source-id", "--revision",
                "--retrieved-at", "--source-url", "--license-file", "--max-per-quiz"
        };
        for (String flag : valueFlags) {
            ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            int code = ExamPackageCli.run(new String[]{"build", "--input", "x", flag},
                    new PrintStream(new ByteArrayOutputStream()),
                    new PrintStream(errBuf, true, StandardCharsets.UTF_8));
            assertEquals(1, code, "Expected exit code 1 for trailing flag " + flag);
            assertTrue(errBuf.toString(StandardCharsets.UTF_8).contains("Missing value for " + flag),
                    "Expected safe missing-value message for " + flag);
        }
    }

    @Test
    void invalidMaxPerQuizAndUnknownOptionReturnNonZero() {
        for (String badVal : new String[]{"abc", "-1", "0"}) {
            ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
            int code = ExamPackageCli.run(new String[]{"build", "--max-per-quiz", badVal},
                    new PrintStream(new ByteArrayOutputStream()),
                    new PrintStream(errBuf, true, StandardCharsets.UTF_8));
            assertEquals(1, code, "Expected exit code 1 for --max-per-quiz " + badVal);
        }

        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        int unknownCode = ExamPackageCli.run(new String[]{"build", "--unknown-flag"},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(errBuf, true, StandardCharsets.UTF_8));
        assertEquals(1, unknownCode);
        assertTrue(errBuf.toString(StandardCharsets.UTF_8).contains("Unknown option: --unknown-flag"));
    }
}
