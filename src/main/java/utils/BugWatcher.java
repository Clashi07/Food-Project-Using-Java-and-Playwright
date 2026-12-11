package utils;

import com.microsoft.playwright.Page;

/**
 * Attaches to a Page and prints "[BUG] ..." lines the moment something goes wrong on the
 * live site during a test — independent of whether the test's own assertions happen to
 * catch it. Covers what a script's assertions typically never check:
 *   - browser console errors (JS exceptions logged via console.error)
 *   - uncaught exceptions in the page's own JS
 *   - failed XHR/fetch calls (4xx/5xx) the app made while the test ran
 *
 * 401 responses are suppressed: HomePage's javadoc documents a startup burst of
 * reverse-geocode/food-carts/newAccessToken calls that legitimately 401 for a
 * logged-out visitor on every page load — reporting those would just be noise that
 * trains readers to ignore real failures.
 *
 * Call once per Page, right after creation (init.BaseRunner does this for its customer
 * and restaurant windows — no per-test wiring needed).
 */
public final class BugWatcher {

    private static final java.util.regex.Pattern FAILED_LOAD =
            java.util.regex.Pattern.compile("^Failed to load resource: the server responded with a status of (\\d{3})");

    private BugWatcher() {
    }

    public static void attach(Page page) {
        // Each bug prints ONE terminal line and adds the full text to the run's single bugs file - see BugReport.found().
        page.onConsoleMessage(msg -> {
            if ("error".equals(msg.type())) {
                String where = safe(msg::location);
                String summary = "console error: " + msg.text();
                // The browser logs every failed request a second time as "Failed to load resource: ... status of 404".
                // Report it under the failed URL so it counts as the same bug as the HTTP failure, not a second one.
                java.util.regex.Matcher failedLoad = FAILED_LOAD.matcher(msg.text());
                String failedUrl = where.replaceFirst(":\\d+:\\d+$", "");
                if (failedLoad.find() && failedUrl.startsWith("http")) {
                    summary = "HTTP " + failedLoad.group(1) + " " + failedUrl + " (the browser console's own note on the failed call)";
                }
                BugReport.found("", summary,
                        "Type      : console error" + System.lineSeparator()
                                + "Raised at : " + (where.isEmpty() ? "(not given)" : where) + System.lineSeparator()
                                + System.lineSeparator() + msg.text(),
                        safe(page::url));
            }
        });

        page.onPageError(error -> BugReport.found("", "uncaught exception: " + error,
                "Type      : uncaught exception in the page's own JavaScript" + System.lineSeparator()
                        + System.lineSeparator() + error,
                safe(page::url)));

        page.onResponse(response -> {
            int status = response.status();
            if (status < 400 || status == 401) {
                return;
            }
            String resourceType = response.request().resourceType();
            if (!"xhr".equals(resourceType) && !"fetch".equals(resourceType)) {
                return;
            }
            // No response body on purpose: reading it from this event thread can stall the page (see NetworkErrorCapture)
            BugReport.found("", "HTTP " + status + " " + response.request().method() + " " + response.url(),
                    "Type      : failed " + resourceType + " call" + System.lineSeparator()
                            + "Request   : " + response.request().method() + " " + response.url() + System.lineSeparator()
                            + "Status    : " + status + " " + response.statusText() + System.lineSeparator()
                            + "Body      : not captured (reading it from the page's event thread can stall the page)",
                    safe(page::url));
        });
    }

    /** The page address / message location are only for the bug file - never let reading them break the listener. */
    private static String safe(java.util.function.Supplier<String> value) {
        try {
            String v = value.get();
            return v == null ? "" : v;
        } catch (RuntimeException e) {
            return "";
        }
    }
}
