package utils;

/**
 * Why a test failed, as one readable line - the same text for the Google Sheet and the Allure report. The stack trace
 * is left out; Allure and the terminal log still have it in full.
 */
public final class FailureReason {

    private static final int MAX_LINES = 5;
    private static final int MAX_LENGTH = 700;

    private FailureReason() {
    }

    public static String of(Throwable t) {
        if (t == null) {
            return "(no reason given)";
        }
        StringBuilder text = new StringBuilder();
        int kept = 0;
        for (String raw : String.valueOf(t.getMessage()).split("\\R")) {
            if (raw.trim().startsWith("stack=")) {
                break;                                    // Playwright puts the stack trace last
            }
            // Playwright wraps its message as: Error { message='...  name='...  stack='... }
            String line = raw.replace("Error {", "").replace("message='", "").trim();
            if (line.isEmpty() || line.equals("}") || line.equals("'") || line.equals("Call log:")
                    || line.startsWith("name=") || line.startsWith("at ") || line.startsWith("===")) {
                continue;
            }
            if (kept > 0) {
                text.append(text.charAt(text.length() - 1) == ':' ? " " : " | ");
            }
            text.append(line);
            if (++kept == MAX_LINES) {
                break;
            }
        }
        if (t.getMessage() == null || text.length() == 0) {
            return t.getClass().getSimpleName();
        }
        // an assertion's message speaks for itself; other errors need their type
        String reason = (t instanceof AssertionError ? "" : t.getClass().getSimpleName() + ": ") + text;
        return reason.length() > MAX_LENGTH ? reason.substring(0, MAX_LENGTH) + " ..." : reason;
    }
}
