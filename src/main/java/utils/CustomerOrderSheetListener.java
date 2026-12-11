package utils;

import org.testng.IClassListener;
import org.testng.IConfigurationListener;
import org.testng.ITestClass;
import org.testng.ITestContext;
import org.testng.ITestListener;
import org.testng.ITestResult;
import org.testng.annotations.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Saves what the customer web flow did to the "customer_track" tab of the Google Sheet - ONE clean row per flow
 * (see {@link CustomerOrderLog} for what is collected and {@link GoogleSheetsUtil#appendCustomerOrder}).
 *
 * What counts as one flow:
 *  - a test class whose methods depend on each other (@Test(dependsOnMethods = ...), e.g. the full end-to-end run with
 *    its 12 phases) is ONE flow: what every phase records is merged, and the row is written when the class finishes;
 *  - every other test method is its own flow and is written as soon as it ends.
 * A flow that never touched the customer web (an admin or API test, or the admin-only phases) writes no row.
 *
 * A {@link PhasedFlow} (the full end-to-end and real-driver flows) ALWAYS writes its one row: "Phase Results" lists every
 * phase and "Phase Status" its Pass / Fail / Skipped on the same line, "Result" is the whole test's, and
 * "Failure Reason" says why the whole test failed (the first failed phase, or the set-up step that stopped it).
 *
 * Auto-registered through META-INF/services/org.testng.ITestNGListener, so it is active for every run (mvn test, a
 * single -Dtest=..., init.TestRunner, the IDE).
 *
 * It can never fail a test: any problem (no key file, no network, sheet not shared) is printed as a [WARN] line and the
 * test result stays as it was. After {@value #GIVE_UP_AFTER} failed saves in a row it stops trying for the rest of the
 * run, so a missing key does not add a network timeout to every test.
 *
 * Switch off with -Dcustomer.sheet.enabled=false (or customer.sheet.enabled=false in TestData.properties).
 */
public class CustomerOrderSheetListener implements ITestListener, IClassListener, IConfigurationListener {

    private static final int GIVE_UP_AFTER = 3;
    private static int failedSavesInARow = 0;

    /** Chained classes, merged phase by phase until the class finishes. */
    private static final Map<Class<?>, Flow> OPEN_FLOWS = new LinkedHashMap<>();
    private static final Map<Class<?>, Boolean> CHAINED = new HashMap<>();

    /** One chained class's merged result. */
    private static final class Flow {
        final CustomerOrderLog.Entry entry = new CustomerOrderLog.Entry();
        int outcomeRank = 0;                  // 0 Pass, 1 Skipped, 2 Fail
        String failure;                       // the first failure
        int laterFailures = 0;
        final List<String> phases = new ArrayList<>();   // PhasedFlow only: one line per phase
        final List<String> statuses = new ArrayList<>(); // the result of each of those phases, same order
        long testStart = 0;                   // first phase
        long customerStart = 0;               // first phase that touched the customer web
        long end = 0;
    }

    @Override
    public void onTestSuccess(ITestResult result) {
        record(result, "Pass");
    }

    @Override
    public void onTestFailure(ITestResult result) {
        record(result, "Fail");
    }

    @Override
    public void onTestSkipped(ITestResult result) {
        record(result, result.wasRetried() ? "Retry" : "Skipped");
    }

    /** A flow whose set-up (or tear-down) broke still says why in its row. */
    @Override
    public void onConfigurationFailure(ITestResult result) {
        if (result.getTestClass() == null || !isPhased(result.getTestClass().getRealClass())) {
            return;
        }
        synchronized (CustomerOrderSheetListener.class) {
            Flow flow = OPEN_FLOWS.computeIfAbsent(result.getTestClass().getRealClass(), k -> new Flow());
            flow.outcomeRank = 2;
            if (flow.failure == null) {
                flow.failure = result.getMethod().getMethodName() + " failed: " + FailureReason.of(result.getThrowable());
            }
            if (flow.testStart == 0) {
                flow.testStart = result.getStartMillis();
            }
            flow.end = Math.max(flow.end, result.getEndMillis());
        }
    }

    /** A chained class is done: write its one merged row. */
    @Override
    public void onAfterClass(ITestClass testClass) {
        flush(testClass.getRealClass());
    }

    /** Safety net: anything still open when the test block ends (a class whose onAfterClass never came). */
    @Override
    public void onFinish(ITestContext context) {
        synchronized (CustomerOrderSheetListener.class) {
            for (Class<?> open : OPEN_FLOWS.keySet().toArray(new Class<?>[0])) {
                flush(open);
            }
        }
    }

    private static synchronized void record(ITestResult result, String outcome) {
        // Always hand the entry over, so nothing recorded here can leak into the next test.
        CustomerOrderLog.Entry entry = CustomerOrderLog.take();
        Class<?> testClass = result.getTestClass().getRealClass();
        String failure = failureText(result.getThrowable());

        if (!isChainedFlow(testClass)) {
            String testName = testClass.getSimpleName() + "." + result.getMethod().getMethodName();
            if (entry.hasData()) {
                save(entry, testName, outcome, List.of(), List.of(), failure, result.getStartMillis(), result.getEndMillis());
            }
            return;
        }

        Flow flow = OPEN_FLOWS.computeIfAbsent(testClass, k -> new Flow());
        if (flow.testStart == 0) {
            flow.testStart = result.getStartMillis();
        }
        if (entry.hasData()) {
            flow.entry.absorb(entry);
            if (flow.customerStart == 0) {
                flow.customerStart = result.getStartMillis();
            }
        }
        if (isPhased(testClass)) {
            flow.phases.add(phaseName(result));
            flow.statuses.add(mark(outcome) + " " + outcome);
        }
        flow.end = Math.max(flow.end, result.getEndMillis());
        int rank = "Fail".equals(outcome) ? 2 : ("Pass".equals(outcome) ? 0 : 1);
        if (rank > flow.outcomeRank) {
            flow.outcomeRank = rank;
        }
        if ("Fail".equals(outcome)) {
            if (flow.failure != null) {
                flow.laterFailures++;
            } else if (isPhased(testClass)) {
                flow.failure = phaseName(result) + ": " + FailureReason.of(result.getThrowable());
            } else {
                flow.failure = result.getMethod().getMethodName() + (failure == null ? "" : ": " + failure);
            }
        }
    }

    private static synchronized void flush(Class<?> testClass) {
        Flow flow = OPEN_FLOWS.remove(testClass);
        if (flow == null) {
            return;
        }
        String outcome = flow.outcomeRank == 2 ? "Fail" : (flow.outcomeRank == 1 ? "Skipped" : "Pass");
        boolean phased = isPhased(testClass);
        if (!phased && !flow.entry.hasData()) {
            return;
        }
        String failure = flow.failure;
        if (phased && failure != null && flow.laterFailures > 0) {
            failure += "  (+" + flow.laterFailures + " more failed, see Phase Status)";
        }
        // a phased row covers the whole test; any other chained row starts where the customer part starts
        long start = phased || flow.customerStart == 0 ? flow.testStart : flow.customerStart;
        save(flow.entry, testClass.getSimpleName(), outcome, flow.phases, flow.statuses, failure, start, flow.end);
    }

    private static void save(CustomerOrderLog.Entry entry, String testName, String outcome, List<String> phases,
                             List<String> statuses, String failure, long startMillis, long endMillis) {
        try {
            if (!enabled() || failedSavesInARow >= GIVE_UP_AFTER) {
                return;
            }
            var row = CustomerOrderLog.toRow(entry, testName, outcome, phases, statuses, failure, startMillis, endMillis);
            GoogleSheetsUtil.getInstance().appendCustomerOrder(row);
            failedSavesInARow = 0;
            System.out.println("[SHEET] Customer data saved to the Google Sheet (" + testName + ", " + outcome + ")");
        } catch (Throwable problem) {
            failedSavesInARow++;
            System.err.println("[WARN] Could not save the customer data to the Google Sheet: " + problem
                    + (failedSavesInARow >= GIVE_UP_AFTER ? " - giving up for the rest of this run" : ""));
        }
    }

    /** True when some @Test in the class depends on another one: its phases are one story, so one row. */
    private static boolean isChainedFlow(Class<?> testClass) {
        return CHAINED.computeIfAbsent(testClass, c -> {
            for (Method method : c.getMethods()) {
                Test test = method.getAnnotation(Test.class);
                if (test != null && (test.dependsOnMethods().length > 0 || test.dependsOnGroups().length > 0)) {
                    return true;
                }
            }
            return false;
        });
    }

    private static boolean isPhased(Class<?> testClass) {
        return testClass.isAnnotationPresent(PhasedFlow.class);
    }

    /** The phase's readable name: its @Test description. */
    private static String phaseName(ITestResult result) {
        String description = result.getMethod().getDescription();
        return description == null || description.isBlank() ? result.getMethod().getMethodName() : description;
    }

    /** Tick, cross or skip sign in front of a phase's status. */
    private static String mark(String outcome) {
        return switch (outcome) {
            case "Pass" -> "\u2705";
            case "Fail" -> "\u274C";
            default -> "\u23ED\uFE0F";
        };
    }

    private static boolean enabled() {
        return Boolean.parseBoolean(ConfigReader.get("customer.sheet.enabled", "true"));
    }

    private static String failureText(Throwable t) {
        if (t == null) {
            return null;
        }
        String message = String.valueOf(t.getMessage()).lines().findFirst().orElse("").trim();
        String text = t.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
        return text.length() <= 300 ? text : text.substring(0, 300) + " ...";
    }
}
