package init;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.CDPSession;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Tracing;
import com.microsoft.playwright.options.Geolocation;
import org.testng.Assert;
import org.testng.ITestResult;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.AfterSuite;
import org.testng.annotations.BeforeMethod;
import pages.WebPages.adminPortalPages.CreateRestaurantPage;
import pages.WebPages.adminPortalPages.MenuManagementPage;
import utils.AdminCreatedRestaurant;
import utils.AllureEvidence;
import utils.BugWatcher;
import utils.CategoryData;
import utils.ConfigReader;
import utils.GoogleSheetsUtil;
import utils.RestaurantData;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class BaseRunner {

    // ====================================================================== customers

    private static final String DEFAULT_EXISTING_PHONE = "01700000001";
    private static final Random RANDOM = new Random();

    public static String newCustomerPhone() {
        StringBuilder phone = new StringBuilder("011");
        for (int i = 0; i < 8; i++) {
            phone.append(RANDOM.nextInt(10));
        }
        return phone.toString();
    }

    /** The existing customer: existing.user.phone in TestData.properties (or -Dexisting.user.phone=...). */
    public static String existingCustomerPhone() {
        return ConfigReader.get("existing.user.phone", DEFAULT_EXISTING_PHONE);
    }

    // ====================================================================== orders and places

    public static final String FOOD_INSTRUCTIONS = "No onions please, extra pickles on the side";
    public static final String DELIVERY_INSTRUCTIONS = "Please call on arrival, flat 4B - do not ring the bell";


    public static final double GULSHAN_1_LATITUDE = 23.7806;
    public static final double GULSHAN_1_LONGITUDE = 90.4166;

    // ====================================================================== ready-made restaurants

    public static final String QA_RESTAURANT_ID = "00000000-0000-0000-0000-000000000001";
    public static final String QA_RESTAURANT_NAME = "QA Burger Express [QA]";
    public static final String QA_MENU_ITEM = "Crispy Burger";
    public static final String QA_MENU_ITEM_SIZE = "Regular";

    public static final String PIZZA_CLUB_ID = "00000000-0000-0000-0000-000000000002";
    public static final String PIZZA_CLUB_NAME = "PizzaClub";
    public static final String PIZZA_CLUB_MENU_ITEM = "Lahmacun, Middle East_86";

    // ====================================================================== new restaurant, category and food

    // GoogleSheetsUtil.nextBotNumber / nextCategoryNumber / nextFoodNumber find the last number used by these name
    // patterns in the Credentials tab: change a pattern here and there together.
    private static final String RESTAURANT_PREFIX = "Automated Restaurant ";
    private static final String OWNER_PREFIX = "Automated Owner Bot ";
    private static final String EMAIL_PREFIX = "automatedbot";
    private static final String EMAIL_DOMAIN = "@example.com";
    private static final String RESTAURANT_PASSWORD = "CHANGE_ME";
    private static final String CATEGORY_PREFIX = "Automated Food Burger ";
    private static final String CATEGORY_BANGLA = "নাস্তা ";   // "breakfast"
    private static final String CATEGORY_DESCRIPTION = "an item that was created/added automatically during an automated test run";
    private static final String FOOD_PREFIX = "Cheese Automated Burger ";

    // What the admin flow enters for every new restaurant
    private static final String OPERATION_ZONE_SEARCH = "gulshan";
    private static final String OPERATION_ZONE = "Food Project [Gulshan-banani]";
    private static final int MIN_PREP_MINUTES = 30;
    private static final String CUISINE = "Bangladeshi";
    private static final String BANK = "Sonali Bank PLC";
    private static final String ACCOUNT_NAME = "Test Owner";
    private static final String ACCOUNT_NUMBER = "1234567890";
    private static final int MIN_ORDER_AMOUNT = 99;
    private static final int VAT_PERCENT = 15;

    // What the restaurant enters for every new food
    private static final String FOOD_TYPE = "Burger";
    private static final String FOOD_DESCRIPTION = "Test Automation";
    private static final String VARIATION = "Size";
    private static final String LARGE_PRICE = "350";
    private static final String MEDIUM_PRICE = "250";

    /** The reason typed when the admin suspends a test restaurant. */
    public static final String SUSPEND_REASON = "Automated test - restaurant no longer needed";

    /** The next restaurant to create: numbered after the last one in the Credentials tab. */
    public static RestaurantData nextRestaurant() {
        int n = GoogleSheetsUtil.getInstance().nextBotNumber();
        return new RestaurantData(
                RESTAURANT_PREFIX + n,
                OWNER_PREFIX + n,
                EMAIL_PREFIX + n + EMAIL_DOMAIN,
                String.format("017%08d", 11111110L + n),   // n=1 -> 01711111111, n=2 -> 01711111112
                RESTAURANT_PASSWORD);
    }

    /** The next category to create, with a name no earlier run used. */
    public static CategoryData nextCategory() {
        int n = GoogleSheetsUtil.getInstance().nextCategoryNumber();
        return new CategoryData(CATEGORY_PREFIX + n, CATEGORY_BANGLA + n, CATEGORY_DESCRIPTION);
    }

    /** The next food name to create, with a number no earlier run used. */
    public static String nextFoodName() {
        return FOOD_PREFIX + GoogleSheetsUtil.getInstance().nextFoodNumber();
    }

    // ====================================================================== create flows


    public interface StepRunner {
        void run(String name, Runnable action);
    }


    public static void fillNewRestaurantForm(StepRunner step, CreateRestaurantPage create, RestaurantData restaurant) {
        step.run("Fill business info", () -> create.fillBusinessInfo(restaurant));
        step.run("Pick the current location on the map", create::pickCurrentLocation);
        step.run("Select the operation zone",
                () -> create.selectOperationZone(OPERATION_ZONE_SEARCH, OPERATION_ZONE));
        step.run("Set the minimum prep time", () -> create.setMinPrepTime(MIN_PREP_MINUTES));
        step.run("Upload the logo", create::uploadLogo);
        step.run("Upload the cover", create::uploadCover);
        step.run("Activate the store status", create::activateStoreStatus);
        step.run("Upload the BIN document", create::uploadBinDocument);
        step.run("Upload the TIN document", create::uploadTinDocument);
        step.run("Upload the Trade Licence document", create::uploadTradeLicenceDocument);
        step.run("Upload the Food Safety document", create::uploadFoodSafetyDocument);
        step.run("Upload the Owner NID (front and back)", create::uploadOwnerNid);
        step.run("Check the entered name and address", () -> {
            Assert.assertEquals(create.getEnteredRestaurantName(), restaurant.name());
            Assert.assertFalse(create.getEnteredAddress().isBlank(), "Business address was not filled from the map");
        });
        step.run("Click Continue", create::clickContinue);
    }

    /** New restaurant, part 2 (after Continue): cuisine, hours, bank, order limits, delivery area, then Submit. */
    public static void completeRestaurantSetup(StepRunner step, CreateRestaurantPage create) {
        step.run("Select the cuisine", () -> create.selectCuisine(CUISINE));
        step.run("Apply Monday hours to all days", create::applyMondayHoursToAllDays);
        step.run("Update cuisines and hours", create::clickUpdateCuisinesAndHours);
        step.run("Select the bank", () -> create.selectBank(BANK));
        step.run("Fill the account details", () -> create.fillAccountDetails(ACCOUNT_NAME, ACCOUNT_NUMBER));
        step.run("Click Add Banking Details", create::clickUpdateBankingDetails);
        step.run("Set the order limits and fees", () -> create.setupOrderLimitsAndFees(
                String.valueOf(MIN_ORDER_AMOUNT), String.valueOf(VAT_PERCENT)));
        step.run("Open Manage Area", create::openManageArea);
        step.run("Go to the current location on the delivery map", create::clickCurrentLocationOnDeliveryMap);
        step.run("Draw the delivery area", create::drawDeliveryPolygon);
        step.run("Save the delivery area", create::saveDeliveryArea);
        step.run("Click Submit", create::clickSubmit);
    }

    /** The restaurant the admin API returns (after verification) must match what was entered. */
    public static void assertSavedRestaurant(JsonObject saved, RestaurantData restaurant) {
        Assert.assertEquals(saved.get("verificationStatus").getAsString(), "VERIFIED", "Verification status");
        Assert.assertEquals(saved.get("nameEn").getAsString(), restaurant.name(), "Restaurant name");
        Assert.assertEquals(saved.get("ownerName").getAsString(), restaurant.owner(), "Owner name");
        Assert.assertEquals(saved.get("email").getAsString(), restaurant.email(), "Email");
        Assert.assertEquals(saved.get("phone").getAsString(), restaurant.phone(), "Phone");
        Assert.assertEquals(saved.getAsJsonObject("operationZone").get("name").getAsString(),
                OPERATION_ZONE, "Operation zone");
        Assert.assertEquals(saved.get("expectedPreparationTimeInMin").getAsInt(), MIN_PREP_MINUTES, "Minimum prep time");
        Assert.assertTrue(hasCuisine(saved), "Cuisine " + CUISINE + " was not saved");
        Assert.assertTrue(hasPaymentAccount(saved), "Bank account was not saved");
        Assert.assertEquals(saved.get("minOrderAmount").getAsDouble(), MIN_ORDER_AMOUNT, 0.001, "Minimum order amount");
        Assert.assertEquals(saved.get("vatRatePercent").getAsDouble(), VAT_PERCENT, 0.001, "VAT rate");
        Assert.assertTrue(saved.has("deliveryZone") && !saved.get("deliveryZone").isJsonNull(),
                "Delivery area was not saved");
    }

    /** Restaurant portal: Menu Management -> add the category. */
    public static void createCategory(StepRunner step, MenuManagementPage menu, CategoryData category) {
        step.run("Open Menu Management", menu::openMenuManagement);
        step.run("Click + on Categories", menu::openAddCategory);
        step.run("Fill the category details", () -> menu.fillCategory(category));
        step.run("Create the category", () -> menu.createCategory(category.nameEn()));
    }

    /** Restaurant portal: Menu Management -> add a food with sizes L and M to the category, with photo, and publish. */
    public static void createFood(StepRunner step, MenuManagementPage menu, String categoryName, String foodName) {
        step.run("Open Menu Management", menu::openMenuManagement);
        step.run("Click Add Food Item", menu::clickAddFoodItem);
        step.run("Enter the food name", () -> menu.enterFoodName(foodName));
        step.run("Select the category", () -> menu.selectFoodCategory(categoryName));
        step.run("Select the food type", () -> menu.selectFoodType(FOOD_TYPE));
        step.run("Enter the description", () -> menu.enterFoodDescription(FOOD_DESCRIPTION));
        step.run("Enable variation", menu::enableVariation);
        step.run("Enter the variation name", () -> menu.setVariationName(VARIATION));
        step.run("Fill portion L", () -> menu.fillPortion(0, "L", LARGE_PRICE));
        step.run("Add a portion", menu::addPortion);
        step.run("Fill portion M", () -> menu.fillPortion(1, "M", MEDIUM_PRICE));
        step.run("Upload the food photo", menu::uploadFoodPhoto);
        step.run("Save and publish", menu::saveAndPublish);
    }



    // LAST-CREATED:BEGIN - rewritten by the tests, don't edit by hand
    public static AdminCreatedRestaurant.CreatedRestaurant lastRestaurant = new AdminCreatedRestaurant.CreatedRestaurant(
            "Automated Restaurant 228",   // name
            "automatedbot1@example.com",   // email
            "CHANGE_ME",   // password
            "00000000-0000-0000-0000-000000000003",   // restaurant ID
            "Automated Food Burger 183",   // category
            "Cheese Automated Burger 174");   // food
    public static boolean lastRestaurantSuspended = true;
    // LAST-CREATED:END

    /** Where this source file is, from the project root (every run starts there). */
    private static final Path THIS_FILE = Paths.get("src", "test", "java", "init", "BaseRunner.java");
    /** The block above: from the line starting "// LAST-CREATED:BEGIN" to the line starting "// LAST-CREATED:END". */
    private static final Pattern LAST_CREATED_BLOCK =
            Pattern.compile("(?ms)^    // LAST-CREATED:BEGIN.*?^    // LAST-CREATED:END");

    /** Fills lastRestaurant from the file (also one written by an earlier run or a child Maven run) and returns it. */
    public static AdminCreatedRestaurant.CreatedRestaurant loadLastRestaurant() {
        lastRestaurant = AdminCreatedRestaurant.latest();
        return lastRestaurant;
    }

    /**
     * Forgets the last restaurant (variable and target file), so a failed create run cannot leave an older one behind.
     * The block above keeps showing the old one until a new restaurant is saved.
     */
    public static void clearLastRestaurant() {
        AdminCreatedRestaurant.clear();
        lastRestaurant = null;
    }

    /**
     * Keeps the restaurant just created, with its category and food: writes target/last-created-restaurant.properties
     * (`mvn clean` deletes it), sets lastRestaurant and writes the values into this source file.
     */
    public static void saveLastCreatedRestaurant(GoogleSheetsUtil.RestaurantCredential restaurant,
                                                 String categoryName, String foodName) {
        Properties props = new Properties();
        props.setProperty("name", restaurant.name());
        props.setProperty("email", restaurant.email());
        props.setProperty("password", restaurant.password());
        props.setProperty("restaurantId", restaurant.restaurantId());
        props.setProperty("category", categoryName);
        props.setProperty("food", foodName);
        Path file = Paths.get(AdminCreatedRestaurant.FILE_PATH);
        try {
            Files.createDirectories(file.getParent());
            try (OutputStream out = Files.newOutputStream(file)) {
                props.store(out, "Written by init.BaseRunner - read by utils.AdminCreatedRestaurant");
            }
        } catch (IOException e) {
            throw new RuntimeException("Could not write " + file, e);
        }
        loadLastRestaurant();
        lastRestaurantSuspended = false;
        writeIntoThisFile();
    }

    /** Call after suspending a test restaurant, so later runs know it can't take orders (if it is the saved one). */
    public static void markLastRestaurantSuspended(String restaurantId) {
        AdminCreatedRestaurant.markSuspended(restaurantId);
        if (AdminCreatedRestaurant.isSuspended() && loadLastRestaurant().restaurantId().equals(restaurantId)) {
            lastRestaurantSuspended = true;
            writeIntoThisFile();
        }
    }

    /**
     * Rewrites the LAST-CREATED block of BaseRunner.java with the current lastRestaurant. A problem (for example the
     * source is not there) only prints a warning: the test result does not depend on it.
     */
    private static void writeIntoThisFile() {
        AdminCreatedRestaurant.CreatedRestaurant r = lastRestaurant;
        try {
            String code = Files.readString(THIS_FILE, StandardCharsets.UTF_8);
            Matcher block = LAST_CREATED_BLOCK.matcher(code);
            if (!block.find()) {
                System.out.println("[WARN] BaseRunner.java has no LAST-CREATED block - values not written into it");
                return;
            }
            String text = String.join(code.contains("\r\n") ? "\r\n" : "\n",
                    "    // LAST-CREATED:BEGIN - rewritten by the tests, don't edit by hand",
                    "    public static AdminCreatedRestaurant.CreatedRestaurant lastRestaurant = new AdminCreatedRestaurant.CreatedRestaurant(",
                    "            " + javaText(r.name()) + ",   // name",
                    "            " + javaText(r.email()) + ",   // email",
                    "            " + javaText(r.password()) + ",   // password",
                    "            " + javaText(r.restaurantId()) + ",   // restaurant ID",
                    "            " + javaText(r.category()) + ",   // category",
                    "            " + javaText(r.food()) + ");   // food",
                    "    public static boolean lastRestaurantSuspended = " + lastRestaurantSuspended + ";",
                    "    // LAST-CREATED:END");
            // write a copy first, then swap it in, so the source is never left half written
            Path copy = THIS_FILE.resolveSibling("BaseRunner.java.tmp");
            Files.writeString(copy, code.substring(0, block.start()) + text + code.substring(block.end()),
                    StandardCharsets.UTF_8);
            Files.move(copy, THIS_FILE, StandardCopyOption.REPLACE_EXISTING);
            System.out.println("[BASERUNNER] BaseRunner.java now holds: " + r.name() + " | " + r.category() + " | "
                    + r.food() + (lastRestaurantSuspended ? " | suspended" : ""));
        } catch (IOException e) {
            System.out.println("[WARN] Could not write the values into BaseRunner.java: " + e);
        }
    }

    /** The value as a Java string literal. */
    private static String javaText(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n") + '"';
    }

    private static boolean hasCuisine(JsonObject restaurant) {
        for (JsonElement item : restaurant.getAsJsonArray("cuisines")) {
            if (CUISINE.equals(item.getAsJsonObject().get("nameEn").getAsString())) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPaymentAccount(JsonObject restaurant) {
        JsonElement accounts = restaurant.get("paymentAccounts");
        if (accounts == null || !accounts.isJsonArray()) {
            return false;
        }
        for (JsonElement item : accounts.getAsJsonArray()) {
            JsonObject account = item.getAsJsonObject();
            if (ACCOUNT_NUMBER.equals(account.get("accountNo").getAsString())
                    && ACCOUNT_NAME.equals(account.get("accountName").getAsString())) {
                return true;
            }
        }
        return false;
    }

    // ====================================================================== browser window

    /** Which site a test class drives, and so which kind of window it gets. */
    public enum Portal { CUSTOMER, RESTAURANT, ADMIN }

    // CUSTOMER and RESTAURANT tests share one browser per suite
    private static Playwright sharedPlaywright;
    private static Browser sharedBrowser;

    private final Portal portal;

    protected Playwright playwright;
    protected Browser browser;
    protected BrowserContext context;
    protected Page page;

    protected BaseRunner(Portal portal) {
        this.portal = portal;
    }

    @BeforeMethod(alwaysRun = true)
    public void openWindow() {
        switch (portal) {
            case CUSTOMER -> openCustomerWindow();
            case RESTAURANT -> openRestaurantWindow();
            case ADMIN -> openAdminWindow();
        }
    }

    @AfterMethod(alwaysRun = true)
    public void closeWindow(ITestResult result) {
        try {
            if (page != null) {
                keepEvidence(result);
            }
        } finally {
            if (context != null) {
                context.close();
            }
            if (portal == Portal.ADMIN) {                 // its browser belongs to this test only
                if (browser != null) {
                    browser.close();
                }
                if (playwright != null) {
                    playwright.close();
                }
            }
            page = null;
            context = null;
        }
    }

    @AfterSuite(alwaysRun = true)
    public static synchronized void closeSharedBrowser() {
        if (sharedBrowser == null) {
            return;
        }
        sharedBrowser.close();
        sharedPlaywright.close();
        sharedBrowser = null;
        sharedPlaywright = null;
    }

    private static synchronized void startSharedBrowser() {
        if (sharedBrowser != null) {
            return;
        }
        sharedPlaywright = Playwright.create();
        sharedBrowser = browserType(sharedPlaywright).launch(new BrowserType.LaunchOptions()
                .setHeadless(ConfigReader.headless())
                .setSlowMo(ConfigReader.slowMo()));
    }

    private static BrowserType browserType(Playwright playwright) {
        return switch (ConfigReader.browser().toLowerCase()) {
            case "firefox" -> playwright.firefox();
            case "webkit" -> playwright.webkit();
            default -> playwright.chromium();
        };
    }

    private void openCustomerWindow() {
        startSharedBrowser();
        playwright = sharedPlaywright;
        browser = sharedBrowser;
        context = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(ConfigReader.baseUrl())
                .setViewportSize(1366, 768)
                .setGeolocation(new Geolocation(ConfigReader.deliveryLatitude(), ConfigReader.deliveryLongitude()))
                .setPermissions(List.of("geolocation")));
        context.setDefaultTimeout(ConfigReader.defaultTimeout());
        context.tracing().start(new Tracing.StartOptions()
                .setScreenshots(true)
                .setSnapshots(true)
                .setSources(true));
        page = context.newPage();
        BugWatcher.attach(page);
    }

    private void openRestaurantWindow() {
        startSharedBrowser();
        playwright = sharedPlaywright;
        browser = sharedBrowser;
        context = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(ConfigReader.restaurantAdminUrl())
                .setViewportSize(1440, 900));
        context.setDefaultTimeout(ConfigReader.defaultTimeout());
        page = context.newPage();
        BugWatcher.attach(page);
    }

    private void openAdminWindow() {
        playwright = Playwright.create();
        boolean headless = Boolean.parseBoolean(ConfigReader.get("headless", "false"));
        boolean chromium = ConfigReader.browser().equalsIgnoreCase("chromium");
        BrowserType.LaunchOptions launchOptions = new BrowserType.LaunchOptions().setHeadless(headless);
        Browser.NewContextOptions contextOptions = new Browser.NewContextOptions()
                .setPermissions(List.of("geolocation"))
                .setGeolocation(new Geolocation(
                        Double.parseDouble(ConfigReader.get("geo.latitude", String.valueOf(GULSHAN_1_LATITUDE))),
                        Double.parseDouble(ConfigReader.get("geo.longitude", String.valueOf(GULSHAN_1_LONGITUDE)))));

        // Maximize the window when running with a visible browser
        if (headless) {
            contextOptions.setViewportSize(1920, 1080);          // headless has no window to maximize
        } else {
            if (chromium) {
                launchOptions.setArgs(List.of("--start-maximized"));
            }
            contextOptions.setViewportSize(null);                // page fills the whole window
        }

        browser = browserType(playwright).launch(launchOptions);
        context = browser.newContext(contextOptions);
        context.setDefaultTimeout(30000);
        page = context.newPage();

        if (!headless && chromium) {
            maximizeChromiumWindow();
        }
    }

    // Asks Chromium itself to maximize the window, in case --start-maximized is ignored
    private void maximizeChromiumWindow() {
        try {
            CDPSession cdp = context.newCDPSession(page);
            JsonObject window = cdp.send("Browser.getWindowForTarget");

            JsonObject bounds = new JsonObject();
            bounds.addProperty("windowState", "maximized");

            JsonObject params = new JsonObject();
            params.addProperty("windowId", window.get("windowId").getAsInt());
            params.add("bounds", bounds);

            cdp.send("Browser.setWindowBounds", params);
        } catch (Exception e) {
            System.out.println("Could not maximize the window: " + e.getMessage());
        }
    }

    /** Screenshot (and, on the customer web, the Playwright trace) of a test that did not pass. */
    private void keepEvidence(ITestResult result) {
        if (portal == Portal.ADMIN) {
            // after a passed test, keep the browser open (close.delay.ms) so the final screen can be seen
            if (result.isSuccess()) {
                int delay = Integer.parseInt(ConfigReader.get("close.delay.ms", "3000"));
                if (delay > 0) {
                    page.waitForTimeout(delay);
                }
            } else if (result.getStatus() == ITestResult.FAILURE) {
                screenshot(result);
            }
            return;
        }
        if (!result.isSuccess()) {
            screenshot(result);
        }
        if (portal == Portal.CUSTOMER) {
            if (result.isSuccess()) {
                context.tracing().stop();
            } else {
                Path trace = artifact(result, "_trace.zip");
                context.tracing().stop(new Tracing.StopOptions().setPath(trace));
                AllureEvidence.trace("Playwright trace", trace);
            }
        }
    }

    private void screenshot(ITestResult result) {
        Path path = artifact(result, ".png");
        try {
            page.screenshot(new Page.ScreenshotOptions().setPath(path).setFullPage(true));
            AllureEvidence.screenshot("Failure screenshot", path);
        } catch (RuntimeException e) {
            System.out.println("Could not take the failure screenshot: " + e.getMessage());
        }
    }

    private static Path artifact(ITestResult result, String ending) {
        return Paths.get("target", "test-artifacts", result.getTestClass().getRealClass().getSimpleName()
                + "_" + result.getMethod().getMethodName() + ending);
    }
}
