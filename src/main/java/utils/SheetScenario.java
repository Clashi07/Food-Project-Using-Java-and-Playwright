package utils;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Links a test method to a row in the Scenario tab (Feature + Scenario columns).
 * If the row doesn't exist yet, it is added automatically.
 *
 * After the test, SheetResultListener sets Results (Pass/Fail), "Is Automated?" (Yes) and Last Checked Time on that row.
 *
 * Setup: google-credentials.json (service-account key) sits in the repo root, and the "Food Project- Automation data"
 * sheet is shared with that key's client_email (Editor). Sheet id, tab names and key path: TestData.properties.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SheetScenario {
    String feature();
    String scenario();
}
