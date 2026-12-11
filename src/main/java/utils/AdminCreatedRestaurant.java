package utils;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Properties;


public class AdminCreatedRestaurant {

    /** The hand-off file; written by init.BaseRunner.saveLastCreatedRestaurant(). */
    public static final String FILE_PATH = "target/last-created-restaurant.properties";

    public record CreatedRestaurant(String name, String email, String password,
                                     String restaurantId, String category, String food) {
    }

    /** The restaurant the admin-portal suite (test-suites/adminE2E.xml) most recently finished creating - see FILE_PATH above. */
    public static CreatedRestaurant latest() {
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(FILE_PATH)) {
            props.load(in);
        } catch (IOException e) {
            throw new RuntimeException("Could not read " + FILE_PATH
                    + " - run test-suites/adminE2E.xml first", e);
        }
        return new CreatedRestaurant(
                require(props, "name"), require(props, "email"), require(props, "password"),
                require(props, "restaurantId"), require(props, "category"), require(props, "food"));
    }

    /**
     * Notes in the hand-off file that this restaurant was suspended: it cannot take orders any more. Does nothing when
     * the file is missing or holds another restaurant.
     */
    public static void markSuspended(String restaurantId) {
        Properties props = read();
        if (props == null || !restaurantId.equals(props.getProperty("restaurantId"))) {
            return;
        }
        props.setProperty("suspended", "true");
        try (OutputStream out = Files.newOutputStream(Paths.get(FILE_PATH))) {
            props.store(out, "Written by init.BaseRunner - this restaurant has been suspended since");
        } catch (IOException e) {
            throw new RuntimeException("Could not write " + FILE_PATH, e);
        }
    }

    /** True when the restaurant in the hand-off file was suspended after it was created. */
    public static boolean isSuspended() {
        Properties props = read();
        return props != null && "true".equals(props.getProperty("suspended"));
    }

    /** The hand-off file's contents, or null when there is no file. */
    private static Properties read() {
        if (!Files.exists(Paths.get(FILE_PATH))) {
            return null;
        }
        Properties props = new Properties();
        try (FileInputStream in = new FileInputStream(FILE_PATH)) {
            props.load(in);
        } catch (IOException e) {
            throw new RuntimeException("Could not read " + FILE_PATH, e);
        }
        return props;
    }

    /** Deletes the hand-off file so a failed creation run cannot leave an older restaurant behind (what `mvn clean` used to do). */
    public static void clear() {
        try {
            Files.deleteIfExists(Paths.get(FILE_PATH));
        } catch (IOException e) {
            throw new RuntimeException("Could not delete " + FILE_PATH, e);
        }
    }

    private static String require(Properties props, String key) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing \"" + key + "\" in " + FILE_PATH);
        }
        return value;
    }
}
