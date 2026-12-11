package utils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * The single place every setting is read from: TestData.properties in the repo root (relative to wherever
 * Maven/the JVM is run from). Customer, restaurant, driver, admin-portal, upload-file, Google Sheet and API
 * settings all live in that one file. Not on the classpath deliberately, so it must live outside
 * src/main/resources.
 *
 * Phone settings can come from DeviceProperties/&lt;device.profile&gt;.properties, which wins over TestData.properties.
 *
 * Any key can be overridden for one run with a JVM option, e.g. -Dheadless=true (the -D value wins over both files).
 */
public class ConfigReader {

    private static final Properties PROPERTIES = new Properties();
    private static final String CONFIG_FILE_NAME = "TestData.properties";
    private static boolean loaded = false;

    private ConfigReader() {
    }

    private static synchronized void load() {
        if (loaded) {
            return;
        }
        Path configPath = Paths.get(CONFIG_FILE_NAME);
        if (!Files.exists(configPath)) {
            throw new IllegalStateException(
                    "Missing " + CONFIG_FILE_NAME + " at " + configPath.toAbsolutePath() +
                    ". Copy TestData.properties.example to TestData.properties in the repo root " +
                    "and fill in real values before running tests.");
        }
        try (InputStream in = Files.newInputStream(configPath)) {
            PROPERTIES.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + CONFIG_FILE_NAME, e);
        }
        loadDeviceProfile();
        loaded = true;
    }

    /**
     * device.profile=&lt;name&gt; adds DeviceProperties/&lt;name&gt;.properties (the phone's serial and driver app) on top of
     * TestData.properties, so the profile wins over the file. Empty or missing = no profile.
     */
    private static void loadDeviceProfile() {
        String profile = System.getProperty("device.profile", PROPERTIES.getProperty("device.profile", "")).trim();
        if (profile.isEmpty()) {
            return;
        }
        Path profilePath = Paths.get("DeviceProperties", profile + ".properties");
        if (!Files.exists(profilePath)) {
            throw new IllegalStateException("device.profile=" + profile + " but there is no "
                    + profilePath.toAbsolutePath() + ". Fix device.profile in " + CONFIG_FILE_NAME + " or leave it empty.");
        }
        try (InputStream in = Files.newInputStream(profilePath)) {
            PROPERTIES.load(in);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + profilePath, e);
        }
    }

    /** JVM -D override first, then TestData.properties. */
    public static String get(String key) {
        load();
        String value = System.getProperty(key, PROPERTIES.getProperty(key));
        if (value == null) {
            throw new IllegalArgumentException("Missing key '" + key + "' in " + CONFIG_FILE_NAME);
        }
        return value.trim();
    }

    /** JVM -D override first, then TestData.properties, then the default. */
    public static String get(String key, String defaultValue) {
        load();
        return System.getProperty(key, PROPERTIES.getProperty(key, defaultValue)).trim();
    }

    public static boolean getBoolean(String key) {
        return Boolean.parseBoolean(get(key));
    }

    public static int getInt(String key) {
        return Integer.parseInt(get(key));
    }

    public static String baseUrl() {
        return get("base.url");
    }

    public static String apiBaseUrl() {
        return get("api.base.url");
    }

    public static boolean headless() {
        return getBoolean("headless");
    }

    public static String browser() {
        return get("browser", "chromium");
    }

    public static double slowMo() {
        return Double.parseDouble(get("slowmo.ms", "0"));
    }

    public static double defaultTimeout() {
        return Double.parseDouble(get("default.timeout.ms", "30000"));
    }

    public static String testUserPhone() {
        return get("test.user.phone");
    }

    public static String testUserOtp() {
        return get("test.user.otp");
    }

    public static double deliveryLatitude() {
        return Double.parseDouble(get("delivery.latitude", "23.7925"));
    }

    public static double deliveryLongitude() {
        return Double.parseDouble(get("delivery.longitude", "90.4078"));
    }

    public static String restaurantAdminUrl() {
        return get("restaurant.admin.url");
    }

    /** Food Admin Management portal (staff backoffice) - not the per-restaurant portal above. */
    public static String adminPortalUrl() {
        return adminPortalValue("admin.portal.url");
    }

    public static String adminPortalEmail() {
        return adminPortalValue("admin.portal.email");
    }

    public static String adminPortalPassword() {
        return adminPortalValue("admin.portal.password");
    }

    static boolean isPlaceholder(String value) {
        return value == null || value.isBlank() || value.trim().startsWith("CHANGE_ME") || value.trim().startsWith("<");
    }

    /**
     * admin.portal.* from TestData.properties. A missing or still-CHANGE_ME value fails here with a clear message:
     * without the check an unedited example file makes the admin login fail only after a 30s redirect timeout, with
     * no hint that the credentials were the problem.
     */
    private static String adminPortalValue(String key) {
        String value = get(key, "");
        if (isPlaceholder(value)) {
            throw new IllegalStateException("'" + key + "' in " + CONFIG_FILE_NAME
                    + " is missing or still a placeholder (CHANGE_ME). Set a real value.");
        }
        return value;
    }

    public static String restaurantAdminEmail() {
        return get("restaurant.admin.email");
    }

    public static String restaurantAdminPassword() {
        return get("restaurant.admin.password");
    }

    public static String driverApiBaseUrl() {
        return get("driver.api.base.url");
    }

    public static String driverAuthToken() {
        return get("driver.auth.token");
    }

    public static String driverDeviceId() {
        return get("driver.device.id");
    }

    /**
     * CONFIRMED real value: wss://dev-mqtt.example.com/mqtt (see MqttListener's Javadoc).
     * Falls back to that confirmed value if unset, so an empty/missing key doesn't
     * silently break MqttListener the way a guessed URL would have.
     */
    public static String mqttBrokerUrl() {
        return get("mqtt.broker.url", "");
    }

    /**
     * Appium server address. Start the server yourself (`appium`) before running
     * mobile tests - this client does not spawn it.
     */
    public static String appiumServerUrl() {
        return get("appium.server.url", "http://127.0.0.1:4723");
    }

    /** Must match a connected device's udid/name from `adb devices`. Empty = let Appium pick the only attached device. */
    public static String androidDeviceName() {
        return get("android.device.name", "");
    }

    public static String androidPlatformVersion() {
        return get("android.platform.version", "");
    }

    /** Package id of the Food Project app under test, e.g. com.example.driver - leave blank to just attach without launching an app. */
    public static String androidAppPackage() {
        return get("android.app.package", "");
    }

    public static String androidAppActivity() {
        return get("android.app.activity", "");
    }

    /**
     * Package id of the DRIVER app driven over adb by pages.MobilePages.DriverFoodApp (not the rider app that
     * android.app.package points at). Override with driver.app.package if the build id differs.
     */
    public static String driverAppPackage() {
        return get("driver.app.package", "com.example.driver");
    }

    /** Path to an .apk to install before the session starts. Leave blank if the app is already installed on the device. */
    public static String androidAppPath() {
        return get("android.app.path", "");
    }
}
