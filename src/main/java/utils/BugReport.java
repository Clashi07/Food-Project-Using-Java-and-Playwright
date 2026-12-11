package utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;


public final class BugReport {

    public static final Path DIR = Paths.get("bug_results");
    private static final Path CSV = DIR.resolve("bug-log.csv");
    private static final Path ERROR_LOGS = DIR.resolve("error-logs");
    private static final String HEADER = "timestamp,run_id,test,kind,role,status,method,where,detail";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** One id per JVM, so every row of one `mvn test` invocation shares it. */
    private static final String RUN_ID = LocalDateTime.now().format(FILE_STAMP);

    private static volatile String currentTest = "";

    private static final Path TERMINAL_LOG = DIR.resolve("terminal-logs").resolve(RUN_ID + ".log");
    private static java.io.BufferedWriter terminalWriter;

    /** The id every row of this run carries (and the name of this run's terminal log). */
    public static String runId() {
        return RUN_ID;
    }

    /**
     * Appends one terminal line to this run's terminal log. Called for every line the tests print (ConsoleLogListener), already
     * without colour codes. Flushed per line so a crash or Ctrl+C loses nothing.
     */
    public static synchronized void terminal(String line) {
        try {
            if (terminalWriter == null) {
                Files.createDirectories(TERMINAL_LOG.getParent());
                terminalWriter = Files.newBufferedWriter(TERMINAL_LOG, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            terminalWriter.write(line);
            terminalWriter.newLine();
            terminalWriter.flush();
        } catch (IOException | RuntimeException ignored) {
            // best-effort - printing must never fail because the log file could not be written
        }
    }

    private BugReport() {
    }

    // ------------------------------------------------------------------ one bugs file per run

    /**
     * One file per run: bug_results/bugs/bugs-<run id>.txt. Created by the first bug and added to at the bottom while the
     * run goes: BUG 01, BUG 02 ... (the count restarts every run).
     */
    private static final Path BUG_FILE = DIR.resolve("bugs").resolve("bugs-" + RUN_ID + ".txt");
    private static final Object BUG_LOCK = new Object();   // NOT the class lock: printing takes the console's lock, see found()
    private static final String RULE = "=".repeat(78);
    /** A bug already numbered this run: its number and when it was last seen (see found()). */
    private static final class Seen {
        final int number;
        long last;
        int repeats;

        Seen(int number, long last) {
            this.number = number;
            this.last = last;
        }
    }
    private static final java.util.Map<String, Seen> SEEN_BUGS = new java.util.HashMap<>();
    private static final long SAME_BUG_WINDOW_MS = 3000;
    private static final int MAX_REPEATS_NOTED = 20;
    // "HTTP 404 GET <url>" (xhr listener), "404 GET <url>" (page objects) and "HTTP 404 <url>" (the browser console's twin
    // of the same failed call, which has no method) are all the same bug: key them by status + url only.
    private static final java.util.regex.Pattern HTTP_BUG = java.util.regex.Pattern.compile("^(?:HTTP )?(\\d{3}) (?:[A-Z]+ )?(https?://\\S+)");
    private static int bugCount = 0;
    private static int bugFileLines = 0;                   // lines written to the bugs file so far: the terminal link points at one

    /**
     * A bug seen live while a test runs. Prints exactly ONE terminal line and adds everything else (full message and
     * stack, page address, test, last flow step, time) to this run's single bugs file as the next BUG NN entry.
     * The line ends with the file's full path and the line the entry starts on, so a click on it in the terminal opens
     * the file right at that bug.
     *
     * Each distinct bug takes ONE number per run. Seen again later (the same admin-portal script error on every page load,
     * the same failing call in the next phase) it does not print another line or take another number: a "Seen again" line
     * (time, test, step, page) is added to the file instead. The same failed request reported by two listeners
     * (BugWatcher on the page and NetworkErrorCapture in the page objects) is also one bug.
     *
     * @param role    CUSTOMER / RESTAURANT / ADMIN_PORTAL / DRIVER_APP, or "" when the caller does not know
     * @param summary what the terminal line says after the tag - only its first line is printed
     * @param details everything worth keeping; goes into the file only
     * @param pageUrl the page address when it happened ("" if none)
     */
    public static void found(String role, String summary, String details, String pageUrl) {
        String tag = "[BUG]" + (role == null || role.isEmpty() ? "" : "[" + role + "]");
        String fullFirstLine = firstLine(summary, Integer.MAX_VALUE);
        String oneLine = firstLine(summary, 180);
        int number;
        int entryLine = 0;                                     // the line "BUG NN" is on in the file; 0 = could not be saved
        synchronized (BUG_LOCK) {
            long now = System.currentTimeMillis();
            java.util.regex.Matcher http = HTTP_BUG.matcher(fullFirstLine);
            String key = http.find() ? "HTTP " + http.group(1) + " " + http.group(2) : fullFirstLine;
            Seen seen = SEEN_BUGS.get(key);
            if (seen != null) {
                if (now - seen.last >= SAME_BUG_WINDOW_MS && seen.repeats < MAX_REPEATS_NOTED) {
                    seen.repeats++;
                    noteRepeat(seen.number, pageUrl);
                }
                seen.last = now;
                return;                                        // already numbered earlier in this run
            }
            if (SEEN_BUGS.size() > 500) {
                SEEN_BUGS.clear();
            }
            number = ++bugCount;
            SEEN_BUGS.put(key, new Seen(number, now));
            String nl = System.lineSeparator();
            String flowStep = ConsoleLogListener.lastStep();
            String head = bugFileLines > 0 ? "" : "BUGS FOUND IN RUN " + RUN_ID + nl
                    + "Every new bug is added at the bottom while the run goes: BUG 01, BUG 02 ..." + nl
                    + "A bug seen again later is not numbered again - a \"Seen again\" line is added instead." + nl + nl;
            String entry = RULE + nl
                    + "BUG " + String.format("%02d", number) + nl
                    + "Time       : " + LocalDateTime.now().format(STAMP) + nl
                    + "Test       : " + (currentTest.isEmpty() ? "(none)" : currentTest) + nl
                    + "Last step  : " + (flowStep.isEmpty() ? "(none logged yet)" : flowStep) + nl
                    + "Role       : " + (role == null || role.isEmpty() ? "(not known - see Page)" : role) + nl
                    + "Page       : " + (pageUrl == null || pageUrl.isEmpty() ? "(none)" : pageUrl) + nl
                    + "Summary    : " + oneLine + nl
                    + "-".repeat(78) + nl
                    + (details == null || details.isBlank() ? summary : details) + nl + nl;
            try {
                Files.createDirectories(BUG_FILE.getParent());
                Files.writeString(BUG_FILE, head + entry, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                entryLine = bugFileLines + countLines(head) + 2;   // +1 for the rule line above "BUG NN", +1 to count from 1
                bugFileLines += countLines(head) + countLines(entry);
            } catch (IOException | RuntimeException e) {
                entryLine = 0;                                 // still print the line, say the file is missing
            }
        }
        // Printed OUTSIDE the lock: the console stream calls terminal() (class lock) while holding its own lock.
        String where = entryLine == 0 ? "(bug file could not be saved)"
                : "bug" + String.format("%02d", number) + " -> " + BUG_FILE.toAbsolutePath().normalize() + ":" + entryLine;
        System.out.println(tag + " " + oneLine + " | " + where);
    }

    private static int countLines(String text) {
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    /** First non-blank line, trimmed and capped at {@code max} characters, so the terminal line is always one line. */
    private static String firstLine(String text, int max) {
        if (text == null) {
            return "";
        }
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) {
                String t = line.trim();
                return t.length() > max ? t.substring(0, max) + "..." : t;
            }
        }
        return "";
    }

    /** Adds a "Seen again" line to the bugs file: which bug, when, in which test and step, and on which page. */
    private static void noteRepeat(int number, String pageUrl) {
        try {
            String flowStep = ConsoleLogListener.lastStep();
            String line = "Seen again : BUG " + String.format("%02d", number) + " | " + LocalDateTime.now().format(STAMP)
                    + " | " + (currentTest.isEmpty() ? "(no test)" : currentTest)
                    + " | " + (flowStep.isEmpty() ? "(no step)" : flowStep)
                    + " | " + (pageUrl == null || pageUrl.isEmpty() ? "(no page)" : pageUrl)
                    + System.lineSeparator();
            Files.writeString(BUG_FILE, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            bugFileLines += countLines(line);
        } catch (IOException | RuntimeException ignored) {
            // best-effort - a missing repeat note must never break a test
        }
    }

    /** Called by ConsoleLogListener when a test starts, so rows say which test was running. */
    public static void setCurrentTest(String name) {
        currentTest = name == null ? "" : name;
    }

    /** A backend 4xx/5xx response (status/method/url only - see NetworkErrorCapture for why no body). */
    public static void http(String role, int status, String method, String url) {
        append("HTTP", role, String.valueOf(status), method, url, "");
    }

    /** A failed test (or a retried attempt, which TestNG reports as skipped but which still carries the exception). */
    public static void testFailure(String test, Throwable t) {
        if (t == null) {
            return;
        }
        StackTraceElement[] stack = t.getStackTrace();
        String where = stack.length == 0 ? "" : stack[0].toString();
        append("TEST_FAILURE", "", "", "", where, t.getClass().getSimpleName() + ": " + t.getMessage(), test);
    }

    /** Something outside the code under test that stopped or disturbed a run. */
    public static void environment(String role, String where, String detail) {
        append("ENVIRONMENT", role, "", "", where, detail);
    }

    /** The full error log of one failed test, as its own file. */
    public static void saveErrorLog(String test, String header, String body) {
        try {
            Files.createDirectories(ERROR_LOGS);
            String file = LocalDateTime.now().format(FILE_STAMP) + "-" + test.replaceAll("[^A-Za-z0-9_.-]", "_") + ".txt";
            Files.writeString(ERROR_LOGS.resolve(file),
                    "run " + RUN_ID + System.lineSeparator() + header + System.lineSeparator() + body,
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (IOException | RuntimeException ignored) {
            // best-effort
        }
    }

    private static void append(String kind, String role, String status, String method, String where, String detail) {
        append(kind, role, status, method, where, detail, currentTest);
    }

    private static synchronized void append(String kind, String role, String status, String method, String where,
                                            String detail, String test) {
        try {
            Files.createDirectories(DIR);
            StringBuilder row = new StringBuilder();
            if (!Files.exists(CSV)) {
                // BOM so Excel opens the UTF-8 file with the right characters (the dev-site error text has curly quotes)
                row.append('﻿').append(HEADER).append(System.lineSeparator());
            }
            row.append(csv(LocalDateTime.now().format(STAMP))).append(',')
                    .append(csv(RUN_ID)).append(',')
                    .append(csv(test)).append(',')
                    .append(csv(kind)).append(',')
                    .append(csv(role)).append(',')
                    .append(csv(status)).append(',')
                    .append(csv(method)).append(',')
                    .append(csv(where)).append(',')
                    .append(csv(detail)).append(System.lineSeparator());
            Files.writeString(CSV, row.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ignored) {
            // best-effort
        }
    }

    /** One CSV field: quoted, quotes doubled, line breaks flattened, capped so one huge message cannot bloat the file. */
    private static String csv(String value) {
        String v = value == null ? "" : value.replaceAll("\\s*\\R\\s*", " | ");
        if (v.length() > 400) {
            v = v.substring(0, 400) + "...";
        }
        return '"' + v.replace("\"", "\"\"") + '"';
    }
}
