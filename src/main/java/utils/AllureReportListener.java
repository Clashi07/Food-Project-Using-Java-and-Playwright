package utils;

import io.qameta.allure.Allure;
import org.testng.IExecutionListener;
import org.testng.IInvokedMethod;
import org.testng.IInvokedMethodListener;
import org.testng.ITestListener;
import org.testng.ITestResult;
import org.testng.SkipException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Builds the Allure report after every test run, passed or failed. Auto-registered through
 * META-INF/services/org.testng.ITestNGListener. A failed test gets a "Failure reason" description in the report.
 *
 * Start of a run: empties target/allure-results, so a report holds that run only.
 * End of a run: runs `mvn allure:report` into target/allure-report and copies the one-file report to
 * allure-reports/&lt;test names&gt;_&lt;date&gt;_&lt;time&gt;.html, for example
 * allure-reports/EndToEnd_FullEndToEndExistingUser_2026-11-30_15-06-14.html (the first time, Maven
 * downloads the Allure tool into .allure/, so that run needs the internet).
 *
 * Some tests start a second `mvn test` while they are running (test-suites/adminE2E.xml). That child run finds
 * the parent's owner file, so it keeps the parent's results, adds its own to them and leaves the report to the parent.
 *
 * Switch the automatic report off with -Dallure.report=false (results are still written).
 */
public class AllureReportListener implements IExecutionListener, ITestListener, IInvokedMethodListener {

    private static final Path RESULTS = Paths.get("target", "allure-results");
    private static final Path BUILD = Paths.get("target", "allure-report");
    private static final Path REPORTS = Paths.get("allure-reports");
    /** Holds the process id of the run that owns RESULTS right now. */
    private static final Path OWNER = RESULTS.resolve(".owner");
    private static final long TIMEOUT_MINUTES = 5;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    /** More test classes than this are shortened to "<first>_and_<n>_more" in the file name. */
    private static final int MAX_NAMES_IN_FILE = 3;

    /** Test classes of this run, in the order they ran. */
    private static final Set<String> TEST_NAMES = new LinkedHashSet<>();

    private boolean owner;
    private LocalDateTime started = LocalDateTime.now();

    @Override
    public void onExecutionStart() {
        started = LocalDateTime.now();
        try {
            if (anotherRunOwnsResults()) {
                return;
            }
            deleteRecursively(RESULTS);
            Files.createDirectories(RESULTS);
            Files.writeString(OWNER, Long.toString(ProcessHandle.current().pid()), StandardCharsets.UTF_8);
            owner = true;
        } catch (IOException | RuntimeException e) {
            // reporting must never stop the tests
            System.out.println("[WARN] Allure: could not prepare " + RESULTS + " - " + e);
        }
    }

    @Override
    public void onTestStart(ITestResult result) {
        remember(result);
    }

    @Override
    public void onTestSkipped(ITestResult result) {
        remember(result);
    }

    /** Runs while the Allure test case is still open, which is no longer true in onTestFailure. */
    @Override
    public void afterInvocation(IInvokedMethod method, ITestResult result) {
        Throwable t = result.getThrowable();
        if (!method.isTestMethod() || t == null || t instanceof SkipException) {
            return;
        }
        String reason = FailureReason.of(t);
        Allure.getLifecycle().updateTestCase(test -> test.setDescription("Failure reason: " + reason));
    }

    @Override
    public void onExecutionFinish() {
        if (!owner) {
            return;
        }
        try {
            if (!"false".equalsIgnoreCase(System.getProperty("allure.report"))) {
                generateReport(reportFileName());
            }
        } finally {
            try {
                Files.deleteIfExists(OWNER);
            } catch (IOException ignored) {
                // a left-over file names a process that has ended, so the next run ignores it
            }
        }
    }

    private static void remember(ITestResult result) {
        String name = result.getTestClass().getRealClass().getSimpleName().replaceFirst("(?<=.)Tests?$", "");
        synchronized (TEST_NAMES) {
            TEST_NAMES.add(name);
        }
    }

    private String reportFileName() {
        List<String> names;
        synchronized (TEST_NAMES) {
            names = new ArrayList<>(TEST_NAMES);
        }
        String title;
        if (names.isEmpty()) {
            title = "NoTests";
        } else if (names.size() <= MAX_NAMES_IN_FILE) {
            title = String.join("_", names);
        } else {
            title = names.get(0) + "_and_" + (names.size() - 1) + "_more";
        }
        return title + "_" + STAMP.format(started) + ".html";
    }

    private static boolean anotherRunOwnsResults() throws IOException {
        if (!Files.exists(OWNER)) {
            return false;
        }
        String text = Files.readString(OWNER, StandardCharsets.UTF_8).trim();
        if (!text.matches("\\d+")) {
            return false;
        }
        long pid = Long.parseLong(text);
        return pid != ProcessHandle.current().pid()
                && ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static void generateReport(String fileName) {
        Path buildDir = BUILD.toAbsolutePath();
        String manual = "run `mvn allure:report` (writes target/allure-report/index.html)";
        String maven = Preflight.mavenExecutable();
        if (maven == null) {
            System.out.println("[WARN] Allure: Maven not found, no report built - " + manual);
            return;
        }
        Path log = Paths.get("target", "allure-report.log");
        try {
            deleteRecursively(buildDir);          // never copy an older report if this build produces none
            Files.createDirectories(log.getParent());
            Process process = new ProcessBuilder(List.of(maven, "-B", "allure:report",
                    "-Dallure.report.directory=" + buildDir))
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start();
            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                System.out.println("[WARN] Allure: report took over " + TIMEOUT_MINUTES + " minutes, stopped - " + manual);
                return;
            }
            Path index = buildDir.resolve("index.html");
            if (process.exitValue() == 0 && Files.exists(index)) {
                Files.createDirectories(REPORTS);
                Path report = REPORTS.resolve(fileName).toAbsolutePath();
                Files.copy(index, report, StandardCopyOption.REPLACE_EXISTING);
                System.out.println("ALLURE REPORT: " + report);
            } else {
                System.out.println("[WARN] Allure: report failed, see " + log.toAbsolutePath() + " - " + manual);
            }
        } catch (IOException e) {
            System.out.println("[WARN] Allure: could not build the report - " + e + " - " + manual);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(path);
            }
        }
    }
}
