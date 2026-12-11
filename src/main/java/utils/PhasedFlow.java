package utils;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a test class whose @Test methods are the phases of one flow. Each phase says itself what it needs
 * ({@link PhaseGate#require}), so:
 *  - a failed phase stops only the phases that need what it should have produced; all other phases still run;
 *  - the "stop at the first failure" rule of ConsoleLogListener is not triggered by its failures;
 *  - CustomerOrderSheetListener writes the whole test as one row of the customer_track tab, listing every phase's
 *    result, and ConsoleLogListener prints a phase summary when the class is done.
 *
 * A phase's name is its @Test description. The phases run in order through
 * @Test(dependsOnMethods = previousPhase, alwaysRun = true): alwaysRun keeps the order without letting a failed phase
 * skip the next one.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Inherited
public @interface PhasedFlow {
}
