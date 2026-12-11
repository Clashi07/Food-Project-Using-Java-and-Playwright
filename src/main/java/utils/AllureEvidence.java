package utils;

import io.qameta.allure.Allure;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** Puts failure screenshots and traces into the Allure report. Best-effort: it never fails a test. */
public final class AllureEvidence {

    private AllureEvidence() {
    }

    public static void screenshot(String name, Path file) {
        attach(name, "image/png", file, "png");
    }

    public static void trace(String name, Path file) {
        attach(name, "application/zip", file, "zip");
    }

    private static void attach(String name, String type, Path file, String extension) {
        try (InputStream in = Files.newInputStream(file)) {
            Allure.addAttachment(name, type, in, extension);
        } catch (IOException | RuntimeException e) {
            System.out.println("[WARN] Allure: could not attach " + file + " - " + e.getMessage());
        }
    }
}
