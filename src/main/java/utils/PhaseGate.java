package utils;

import org.testng.SkipException;

/** The real dependencies between the phases of a {@link PhasedFlow}. */
public final class PhaseGate {

    /** Start of the skip message, so listeners can tell a "dependency missing" skip from other skips. */
    static final String NOT_RUN = "Not run: needs ";

    private PhaseGate() {
    }

    /**
     * Put at the top of a phase, once for each thing it cannot work without. If an earlier phase did not get far enough
     * to produce it, this phase is reported as Skipped, with the reason.
     */
    public static void require(boolean available, String what) {
        if (!available) {
            throw new SkipException(NOT_RUN + what);
        }
    }
}
