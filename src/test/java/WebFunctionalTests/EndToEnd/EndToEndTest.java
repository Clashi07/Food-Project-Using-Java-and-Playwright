package WebFunctionalTests.EndToEnd;

import static init.BaseRunner.assertSavedRestaurant;
import static init.BaseRunner.completeRestaurantSetup;
import static init.BaseRunner.createCategory;
import static init.BaseRunner.createFood;
import static init.BaseRunner.fillNewRestaurantForm;
import static init.BaseRunner.nextCategory;
import static init.BaseRunner.nextFoodName;
import static init.BaseRunner.nextRestaurant;
import static init.BaseRunner.DELIVERY_INSTRUCTIONS;
import static init.BaseRunner.FOOD_INSTRUCTIONS;
import static init.BaseRunner.GULSHAN_1_LATITUDE;
import static init.BaseRunner.GULSHAN_1_LONGITUDE;
import static init.BaseRunner.SUSPEND_REASON;
import static init.BaseRunner.newCustomerPhone;
import static init.BaseRunner.markLastRestaurantSuspended;
import static init.BaseRunner.saveLastCreatedRestaurant;
import com.fasterxml.jackson.databind.JsonNode;
import com.google.gson.JsonObject;
import pages.WebPages.adminPortalPages.CreateRestaurantPage;
import pages.WebPages.adminPortalPages.MenuManagementPage;
import utils.CategoryData;
import utils.GoogleSheetsUtil;
import utils.RestaurantApi;
import utils.RestaurantData;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.Geolocation;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitForSelectorState;
import foodAPIs.driverModule.DriverAPI;
import foodAPIs.driverModule.DriverChat;
import io.qameta.allure.Allure;
import org.testng.Assert;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;
import org.testng.annotations.AfterClass;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;
import pages.WebPages.adminPortalPages.AdminPortalLoginPage;
import pages.WebPages.adminPortalPages.RestaurantOverviewPage;
import pages.WebPages.adminPortalPages.RestaurantsListPage;
import pages.WebPages.customerPages.CartPage;
import pages.WebPages.customerPages.CheckoutPage;
import pages.WebPages.customerPages.HomePage;
import pages.WebPages.customerPages.LoginPage;
import pages.WebPages.customerPages.OrderTrackingPage;
import pages.WebPages.customerPages.RestaurantMenuPage;
import pages.WebPages.webrestaurantPages.LiveOrdersPage;
import pages.WebPages.webrestaurantPages.RestaurantPortalPage;
import pages.WebPages.webrestaurantPages.WebRestaurantLogin;
import utils.AllureEvidence;
import utils.BugWatcher;
import utils.ConfigReader;
import utils.PhaseGate;
import utils.PhasedFlow;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * The whole story end to end: the admin creates a restaurant, the restaurant adds a category and food, a customer
 * orders, the restaurant and the driver complete the order, the restaurant turns Accepting Orders OFF, the admin API
 * turns activation OFF and the admin suspends the restaurant.
 *
 * Each role gets its own browser window (opened the first time it is needed) and logs in once. The windows stay open,
 * so nobody signs out and back in, and the customer's tracking page and chat stay live the whole time.
 *
 * No retries: a retry would create a second restaurant. A failure prints one line saying which phase and step
 * broke, the page address and a screenshot path. A broken phase skips only the phases that need what it should have
 * produced (see the PhaseGate.require lines); the rest still run. For example a failed chat does not stop the
 * delivery, while a restaurant that was not created stops everything. Steps no later phase needs (sheet bookkeeping,
 * checks) are "soft": the phase carries on and is reported failed at its end. If the clean-up phases do not manage it,
 * the restaurant is still turned OFF through the admin API and suspended in the admin portal at the end.
 *
 * The Allure report shows every phase; the Google Sheet's customer_track tab gets one row for the whole test, with each
 * phase's Pass / Fail / Skipped.
 *
 * A subclass can override customerPhone() to log in as a fixed, existing user (see FullEndToEndExistingUserTest).
 *
 * Options (add to the mvn command): -Dheadless=true   -Dslowmo.ms=400   -Dblock.images=false
 */
@PhasedFlow
public class EndToEndTest {

    // The phase names, as shown in the Allure report and in the customer_track tab of the Google Sheet
    private static final String PHASE_01 = "Phase 01 - Admin creates the restaurant";
    private static final String PHASE_02 = "Phase 02 - Restaurant adds category and food";
    private static final String PHASE_03 = "Phase 03 - Customer places the order";
    private static final String PHASE_04 = "Phase 04 - Restaurant accepts the order";
    private static final String PHASE_05 = "Phase 05 - Driver accepts and arrives";
    private static final String PHASE_06 = "Phase 06 - Customer chats with the driver";
    private static final String PHASE_07 = "Phase 07 - Restaurant marks Ready for Pickup";
    private static final String PHASE_08 = "Phase 08 - Customer receives the driver message";
    private static final String PHASE_09 = "Phase 09 - Driver picks up and delivers";
    private static final String PHASE_10 = "Phase 10 - Restaurant stops accepting orders";
    private static final String PHASE_11 = "Phase 11 - Admin turns activation OFF";
    private static final String PHASE_12 = "Phase 12 - Admin suspends the restaurant";

    // A 1x1 transparent PNG, used in place of the restaurant pictures on the customer site
    private static final byte[] TINY_PNG = java.util.Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");

    public static class NoRetry implements IRetryAnalyzer {
        @Override
        public boolean retry(ITestResult result) {
            return false;
        }
    }

    private Playwright playwright;
    private Browser browser;
    private BrowserContext adminContext;
    private BrowserContext restaurantContext;
    private BrowserContext customerContext;
    private BrowserContext suspendContext;
    private Page adminPage;
    private Page restaurantPage;
    private Page customerPage;
    private Page suspendPage;
    private RestaurantApi restaurantApi;
    private DriverAPI driverAPI;
    private DriverChat driverChat;

    // Shared between the phases
    private RestaurantData restaurantData;
    private String restaurantId;
    private int sheetRow;
    private CategoryData categoryData;
    private String foodName;
    private RestaurantPortalPage portal;
    private LiveOrdersPage liveOrders;
    private String orderNo;
    private String orderUuid;
    private String pin;
    private String customerId;
    private OrderTrackingPage tracking;
    private JsonNode acceptedByDriver;
    private boolean activationTurnedOff = false;   // true once the restaurant has been turned OFF through the API
    private boolean suspended = false;             // true once the restaurant has been suspended in the admin portal

    // How far the flow got: what later phases need
    private boolean restaurantActivated;
    private boolean foodReady;
    private boolean orderAccepted;
    private boolean driverAssigned;
    private boolean driverArrived;
    private boolean orderReady;
    private boolean chatOpen;

    private boolean everyPhasePassed = true;
    private final List<String> softFailures = new ArrayList<>();   // failed soft steps of the running phase

    /**
     * The phone number the customer logs in with in phase 3. Here: a fresh random 011... number every run. A subclass
     * overrides it to log in as a fixed, existing user instead (see FullEndToEndExistingUserTest).
     */
    protected String customerPhone() {
        return newCustomerPhone();
    }

    // ---------------------------------------------------------------- Setup and clean-up

    @BeforeClass(alwaysRun = true)
    public void startBrowser() {
        preflight();
        playwright = Playwright.create();
        BrowserType browserType = switch (ConfigReader.browser().toLowerCase()) {
            case "firefox" -> playwright.firefox();
            case "webkit" -> playwright.webkit();
            default -> playwright.chromium();
        };
        // Slow motion is OFF here (TestData.properties has 400 ms per action, which makes a long run much longer)
        double slowMo = Double.parseDouble(System.getProperty("slowmo.ms", "0"));
        boolean headless = System.getProperty("headless") != null
                ? Boolean.getBoolean("headless") : ConfigReader.headless();
        browser = browserType.launch(new BrowserType.LaunchOptions().setHeadless(headless).setSlowMo(slowMo));

        driverAPI = new DriverAPI(playwright, ConfigReader.driverApiBaseUrl(),
                ConfigReader.driverAuthToken(), ConfigReader.driverDeviceId());
    }

    @AfterClass(alwaysRun = true)
    public void closeEverything() {
        cleanUpRestaurantIfRunStoppedEarly();                 // first, while Playwright is still open

        try {
            if (driverChat != null) {
                driverChat.close();
            }
        } catch (Exception ignored) {
            // closing only
        }
        try {
            if (driverAPI != null) {
                driverAPI.close();
            }
        } catch (Exception ignored) {
            // closing only
        }
        for (BrowserContext window : new BrowserContext[] {adminContext, restaurantContext, customerContext, suspendContext}) {
            try {
                if (window != null) {
                    window.close();
                }
            } catch (RuntimeException ignored) {
                // closing only
            }
        }
        if (browser != null) {
            browser.close();
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    /**
     * Safety net, runs after every run. If any phase broke, the restaurant is turned OFF through the admin API and
     * suspended in the admin portal. Never throws, so the original failure stays the one you see.
     */
    private void cleanUpRestaurantIfRunStoppedEarly() {
        if (restaurantData == null || (activationTurnedOff && suspended)) {
            return;                                           // nothing was created, or everything was already done
        }
        System.out.println("[CLEANUP] The run did not finish - making sure " + restaurantData.name()
                + " is turned OFF and suspended");
        if (restaurantId == null) {
            System.out.println("[CLEANUP] The restaurant ID was never read, so it can't be handled automatically. "
                    + "Turn off and suspend " + restaurantData.name() + " (" + restaurantData.email() + ") by hand");
            return;
        }
        if (!activationTurnedOff && restaurantApi != null) {
            try {
                JsonObject reply = restaurantApi.deactivateRestaurant(restaurantId);
                activationTurnedOff = true;
                System.out.println("[CLEANUP] " + restaurantData.name() + " (id=" + restaurantId + ") is now OFF: " + reply);
            } catch (RuntimeException e) {
                System.out.println("[CLEANUP] COULD NOT turn " + restaurantData.name() + " OFF: " + e.getMessage()
                        + " -> turn it OFF by hand (id=" + restaurantId + ")");
            }
        }
        if (!suspended) {
            try {
                suspendRestaurantThroughAdminPortal();
                System.out.println("[CLEANUP] " + restaurantData.name() + " (id=" + restaurantId + ") is now SUSPENDED");
            } catch (Throwable t) {
                System.out.println("[CLEANUP] COULD NOT suspend " + restaurantData.name() + ": " + shortCause(t)
                        + " -> suspend it by hand (id=" + restaurantId + ")");
            }
        }
    }

    @BeforeMethod(alwaysRun = true)
    public void startPhase() {
        softFailures.clear();
    }

    @AfterMethod(alwaysRun = true)
    public void endPhase(ITestResult result) {
        if (result.getStatus() != ITestResult.SUCCESS) {
            everyPhasePassed = false;
        }
    }

    // ---------------------------------------------------------------- Phase 1: admin creates the restaurant

    @Test(retryAnalyzer = NoRetry.class,
            description = PHASE_01)
    public void phase1_adminCreatesRestaurant() {
        step("ADMIN", "Open the admin window", this::openAdminWindow);
        pages.WebPages.adminPortalPages.LoginPage adminLogin = new pages.WebPages.adminPortalPages.LoginPage(adminPage);
        CreateRestaurantPage create = new CreateRestaurantPage(adminPage);
        GoogleSheetsUtil sheet = GoogleSheetsUtil.getInstance();

        stepWithNetworkRetry("ADMIN", "Log in as admin", adminLogin::loginAsAdmin);
        step("ADMIN", "Switch to Food Project", create::switchToFoodApp);
        step("ADMIN", "Open the Restaurants list", create::openRestaurants);
        step("ADMIN", "Click Add Restaurant", create::clickAddRestaurant);

        step("ADMIN", "Read the next restaurant number from the sheet",
                () -> restaurantData = nextRestaurant());
        System.out.println("[ADMIN] Creating " + restaurantData.name() + " (" + restaurantData.email() + ")");

        fillNewRestaurantForm((name, action) -> step("ADMIN", name, action), create, restaurantData);

        restaurantId = restaurantApi.waitForRestaurantId();
        System.out.println("[ADMIN] Restaurant ID: " + restaurantId);
        // The row is saved even if the ID was not found, so the next run still moves on to the next number
        final String idForSheet = restaurantId == null ? "" : restaurantId;
        softStep("ADMIN", "Save the restaurant to the sheet", () -> {
            sheet.appendCredential(restaurantData.name(), restaurantData.email(), restaurantData.password(), idForSheet);
            sheetRow = sheet.lastCredential().row();         // only after a save, so never an older restaurant's row
        });
        Assert.assertNotNull(restaurantId, "FAILED in ADMIN at step 'Read the restaurant ID': the page address did not "
                + "change to /restaurant/edit/<id> after Continue | page: " + adminPage.url());

        completeRestaurantSetup((name, action) -> step("ADMIN", name, action), create);

        JsonObject[] saved = new JsonObject[1];
        step("ADMIN-API", "Verify the restaurant", () -> saved[0] = restaurantApi.verifyRestaurant(restaurantId));
        step("ADMIN-API", "Activate the restaurant", () -> restaurantApi.activateRestaurant(restaurantId));
        restaurantActivated = true;
        // The list on screen was loaded before the verify and activation calls, so reload it once
        softStep("ADMIN", "Refresh the Restaurants list", () -> create.refreshRestaurantsList(restaurantData.name()));
        softStep("ADMIN-API", "Check the saved restaurant against what was entered", () -> assertSavedRestaurant(saved[0], restaurantData));
        System.out.println("[ADMIN] " + restaurantData.name() + " created, verified and activated");
        failIfSoftStepsFailed();
    }

    // ---------------------------------------------------------------- Phase 2: the restaurant adds category and food

    @Test(dependsOnMethods = "phase1_adminCreatesRestaurant", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_02)
    public void phase2_restaurantAddsCategoryAndFood() {
        PhaseGate.require(restaurantActivated, "a created and activated restaurant (Phase 01)");
        step("RESTAURANT", "Open the restaurant window", this::openRestaurantWindow);
        MenuManagementPage menu = new MenuManagementPage(restaurantPage);
        GoogleSheetsUtil sheet = GoogleSheetsUtil.getInstance();

        stepWithNetworkRetry("RESTAURANT", "Log in as " + restaurantData.name(), () ->
                portal = new WebRestaurantLogin(restaurantPage).loginWithEmailAndPassword(
                        restaurantData.email(), restaurantData.password()));

        step("RESTAURANT", "Read the next category number from the sheet",
                () -> categoryData = nextCategory());
        createCategory((name, action) -> step("RESTAURANT", name, action), menu, categoryData);
        if (sheetRow > 0) {                                  // no row: Phase 01 could not save the restaurant
            softStep("RESTAURANT", "Save the category to the sheet",
                    () -> sheet.saveCategory(sheetRow, categoryData.nameEn()));
        }

        step("RESTAURANT", "Read the next food number from the sheet",
                () -> foodName = nextFoodName());
        System.out.println("[RESTAURANT] Category: " + categoryData.nameEn() + " | Food: " + foodName);
        createFood((name, action) -> step("RESTAURANT", name, action), menu, categoryData.nameEn(), foodName);
        softStep("RESTAURANT", "Save the restaurant, category and food in BaseRunner", () -> saveLastCreatedRestaurant(
                new GoogleSheetsUtil.RestaurantCredential(sheetRow, restaurantData.name(), restaurantData.email(),
                        restaurantData.password(), restaurantId), categoryData.nameEn(), foodName));
        if (sheetRow > 0) {
            softStep("RESTAURANT", "Save the food to the sheet", () -> sheet.saveFood(sheetRow, foodName));
        }

        step("RESTAURANT", "Open Live Orders", () -> {
            portal.openLiveOrders();
            liveOrders = new LiveOrdersPage(restaurantPage);
        });
        step("RESTAURANT", "Make sure Accepting Orders is ON", () -> {
            boolean wasAccepting = liveOrders.isAcceptingOrders();
            liveOrders.setAcceptingOrders(true);
            System.out.println("[RESTAURANT] " + restaurantData.name() + " accepting-orders status: "
                    + (wasAccepting ? "already ON" : "was OFF, turned ON"));
        });
        foodReady = true;
        failIfSoftStepsFailed();
    }

    // ---------------------------------------------------------------- Phase 3: the customer orders

    @Test(dependsOnMethods = "phase2_restaurantAddsCategoryAndFood", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_03)
    public void phase3_customerPlacesOrder() {
        PhaseGate.require(foodReady, "the new food on an open restaurant (Phase 02)");
        step("CUSTOMER", "Open the customer window", this::openCustomerWindow);
        HomePage home = new HomePage(customerPage);
        RestaurantMenuPage menuPage = new RestaurantMenuPage(customerPage);
        CartPage cartPage = new CartPage(customerPage);
        CheckoutPage[] checkout = new CheckoutPage[1];

        String phone = customerPhone();
        step("CUSTOMER", "Open the customer site and log in as " + phone, () -> {
            home.open(ConfigReader.baseUrl());
            home.openLogin();
            new LoginPage(customerPage).loginWithPhoneAndOtp(phone, ConfigReader.testUserOtp());
            Assert.assertTrue(home.isLoggedIn(), "Customer must be logged in before ordering");
        });
        step("CUSTOMER", "Set the delivery location to the current location", () -> {
            home.setDeliveryLocationToCurrentLocation();
            waitForModalOverlayToClear("div.fixed.inset-0", "Location modal");
        });
        step("CUSTOMER", "Find and open " + restaurantData.name(), () -> {
            openRestaurantsTabTolerant(home);
            home.searchRestaurantsByName(restaurantData.name());
            tolerantCustomerNavigation("/restaurant?id=", "The restaurant page",
                    () -> home.openRestaurantFromSearchResults(restaurantData.name()));
            Assert.assertTrue(menuPage.restaurantTitle().contains(restaurantData.name()),
                    "Expected to land on " + restaurantData.name());
        });
        step("CUSTOMER", "Add " + foodName + " (L) to the cart", () -> {
            if (!cartPage.isEmpty()) {
                System.out.println("[CUSTOMER] Cart already has items from a previous session - adding " + foodName
                        + " will trigger \"Start a New Order?\" (auto-confirmed Yes, replacing it)");
            }
            menuPage.openCategoryTab(categoryData.nameEn());
            menuPage.searchMenuByName(foodName);
            menuPage.addItemToCartWithSize(foodName, "L", FOOD_INSTRUCTIONS);
            waitForModalOverlayToClear("food-app-detail-modal div.fixed.inset-0", "Item options modal");
            Assert.assertFalse(menuPage.isRestaurantUnavailable(), "Restaurant rejected the order as unavailable");
            Assert.assertTrue(cartPage.containsItem(foodName), "Expected the item in the basket");
            System.out.println("[CUSTOMER] Special Instructions written: \"" + FOOD_INSTRUCTIONS + "\"");
        });
        step("CUSTOMER", "Check out with Delivery Instructions", () -> {
            checkout[0] = cartPage.proceedToCheckout();
            checkout[0].addOrderNotes(DELIVERY_INSTRUCTIONS);
            checkout[0].placeOrder();
            Assert.assertTrue(checkout[0].isOrderConfirmed(), "Expected the order confirmation");
            orderNo = checkout[0].orderId();
            Assert.assertNotNull(orderNo, "Expected a non-null order number on confirmation");
            System.out.println("[CUSTOMER] Order placed: #" + orderNo);
        });
        step("CUSTOMER", "Open order tracking", () -> {
            // The chat sender id is the logged-in user's id: the web app's own MQTT username
            for (Cookie cookie : customerContext.cookies()) {
                if ("_ssl_mu".equals(cookie.name)) {
                    customerId = cookie.value;
                }
            }
            Assert.assertNotNull(customerId, "Expected the _ssl_mu session cookie (customer user id) after login");
            tracking = checkout[0].trackOrder();
        });
    }

    // ---------------------------------------------------------------- Phase 4: the restaurant accepts

    @Test(dependsOnMethods = "phase3_customerPlacesOrder", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_04)
    public void phase4_restaurantAcceptsOrder() {
        PhaseGate.require(orderNo != null, "a placed order (Phase 03)");
        step("RESTAURANT", "Back to the restaurant window", () -> show(restaurantPage));
        step("RESTAURANT", "Open Live Orders", () -> {
            portal.openLiveOrders();
            liveOrders = new LiveOrdersPage(restaurantPage);
        });
        step("RESTAURANT", "Find order #" + orderNo, () -> {
            orderUuid = liveOrders.orderUuidFor(orderNo);
            Assert.assertNotNull(orderUuid, "Expected to find order " + orderNo + " in the on-going orders list");
        });
        step("RESTAURANT", "Accept the order into Preparing", () -> {
            // The platform may put a new order straight into Preparing, so accept only if it waits in the New tab
            boolean accepted = liveOrders.acceptIfNew(orderNo);
            pin = liveOrders.pickupPin();
            System.out.println("[RESTAURANT] Order #" + orderNo + (accepted ? " accepted" : " was already Preparing (auto-accepted)")
                    + " -> Preparing (pin=" + pin + "), no driver assigned yet");
        });
        orderAccepted = true;
    }

    // ---------------------------------------------------------------- Phase 5: the driver accepts and arrives

    @Test(dependsOnMethods = "phase4_restaurantAcceptsOrder", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_05)
    public void phase5_driverAcceptsAndArrives() {
        PhaseGate.require(orderAccepted, "an order accepted by the restaurant (Phase 04)");
        step("DRIVER", "Accept the order", () -> {
            acceptedByDriver = driverAPI.acceptOrder(orderUuid);
            assertDriverStatus(acceptedByDriver, "Accepted");
            System.out.println("[DRIVER] Order #" + orderNo + " -> Accepted (restaurant still Preparing)");
        });
        driverAssigned = true;
        step("DRIVER", "Mark Arrived at the restaurant", () -> {
            assertDriverStatus(driverAPI.markArrived(orderUuid), "Arrived");
            System.out.println("[DRIVER] Order #" + orderNo + " -> Arrived at restaurant (still Preparing, waiting)");
        });
        driverArrived = true;
    }

    // ---------------------------------------------------------------- Phase 6: the customer chats with the driver

    @Test(dependsOnMethods = "phase5_driverAcceptsAndArrives", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_06)
    public void phase6_customerChatsWithDriver() {
        PhaseGate.require(driverAssigned, "a driver on the order (Phase 05)");
        PhaseGate.require(tracking != null, "the customer's order tracking page (Phase 03)");
        step("CUSTOMER", "Back to the customer window", () -> show(customerPage));
        openChatBothSides();
        customerSays("Hi, how long will it take?");
        customerQuickReply("Wait for few minutes");
        customerSays("Please bring extra napkins");
        customerSays("Thank you!");
        driverSays("ok");
    }

    // ---------------------------------------------------------------- Phase 7: the restaurant marks Ready

    @Test(dependsOnMethods = "phase6_customerChatsWithDriver", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_07)
    public void phase7_restaurantMarksReady() {
        PhaseGate.require(orderAccepted, "an order accepted by the restaurant (Phase 04)");
        step("RESTAURANT", "Back to the restaurant window", () -> show(restaurantPage));
        step("RESTAURANT", "Open Live Orders", () -> {
            portal.openLiveOrders();
            liveOrders = new LiveOrdersPage(restaurantPage);
        });
        step("RESTAURANT", "Mark order #" + orderNo + " Ready for Pickup", () -> {
            // Re-open the order first: this page auto-refreshes and can re-render the list under a stale reference
            liveOrders.openTab("Preparing");
            liveOrders.openOrder(orderNo);
            JsonNode readyResponse = liveOrders.markReadyForPickup();
            System.out.println("[RESTAURANT] Order #" + orderNo + " -> " + statusFrom(readyResponse));
        });
        orderReady = true;
    }

    // ---------------------------------------------------------------- Phase 8: the customer sees "I am coming"

    @Test(dependsOnMethods = "phase7_restaurantMarksReady", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_08)
    public void phase8_customerSeesDriverComing() {
        PhaseGate.require(driverAssigned, "a driver on the order (Phase 05)");
        PhaseGate.require(tracking != null, "the customer's order tracking page (Phase 03)");
        step("CUSTOMER", "Back to the customer window", () -> show(customerPage));
        openChatBothSides();
        driverSays("I am coming");
    }

    // ---------------------------------------------------------------- Phase 9: the driver delivers

    @Test(dependsOnMethods = "phase8_customerSeesDriverComing", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_09)
    public void phase9_driverPicksUpAndDelivers() {
        PhaseGate.require(driverArrived, "the driver at the restaurant (Phase 05)");
        PhaseGate.require(orderReady, "the order marked Ready for Pickup (Phase 07)");
        step("DRIVER", "Mark PickedUp", () -> {
            assertDriverStatus(driverAPI.markPickedUp(orderUuid, pin), "PickedUp");
            System.out.println("[DRIVER] Order #" + orderNo + " -> PickedUp, heading to customer");
        });
        step("DRIVER", "Mark Delivered with photo proof", () -> {
            JsonNode delivered = driverAPI.markDeliveredWithRandomProof(orderUuid);
            Assert.assertTrue(DriverAPI.isDelivered(delivered), "Expected the order to be confirmed Delivered: " + delivered);
            System.out.println("[DRIVER] Order #" + orderNo + " -> Delivered (photo proof uploaded)");
        });
        step("DRIVER", "Check both instruction notes in the driver API reply", () -> {
            Assert.assertEquals(acceptedByDriver.at("/data/content/itemDetails/0/foodInstruction").asText(""),
                    FOOD_INSTRUCTIONS, "Driver API reply lost the customer's Special Instructions");
            Assert.assertEquals(acceptedByDriver.at("/data/content/deliveryInstruction").asText(""),
                    DELIVERY_INSTRUCTIONS, "Driver API reply lost the customer's Delivery Instructions");
            System.out.println("[DRIVER] Special Instructions + Delivery Instructions both confirmed in the driver API response");
        });
    }

    // ---------------------------------------------------------------- Phase 10: Accepting Orders OFF

    @Test(dependsOnMethods = "phase9_driverPicksUpAndDelivers", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_10)
    public void phase10_restaurantTurnsAcceptingOrdersOff() {
        PhaseGate.require(portal != null, "the restaurant logged in (Phase 02)");
        step("RESTAURANT", "Back to the restaurant window", () -> show(restaurantPage));
        step("RESTAURANT", "Open Live Orders", () -> {
            portal.openLiveOrders();
            liveOrders = new LiveOrdersPage(restaurantPage);
        });
        step("RESTAURANT", "Turn Accepting Orders OFF and re-check after a reload", () -> {
            liveOrders.setAcceptingOrders(false);
            restaurantPage.reload();
            restaurantPage.waitForLoadState(LoadState.NETWORKIDLE);
            boolean confirmedOff = !liveOrders.isAcceptingOrders();
            System.out.println("[RESTAURANT] " + restaurantData.name() + " accepting-orders status: turned OFF (re-checked "
                    + "after page reload: " + (confirmedOff ? "confirmed OFF" : "STILL SHOWS ON") + ")");
            Assert.assertTrue(confirmedOff, "Expected Accepting Orders to be OFF after a fresh page reload");
        });
    }

    // ---------------------------------------------------------------- Phase 11: activation OFF

    @Test(dependsOnMethods = "phase10_restaurantTurnsAcceptingOrdersOff", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_11)
    public void phase11_activationTurnedOff() {
        PhaseGate.require(restaurantId != null, "the created restaurant (Phase 01)");
        step("ADMIN-API", "Turn the restaurant's activation OFF", () -> {
            System.out.println("[ADMIN-API] DEACTIVATE restaurant " + restaurantData.name() + " (id=" + restaurantId + ")");
            JsonObject reply = restaurantApi.deactivateRestaurant(restaurantId);
            activationTurnedOff = true;                       // the safety net then has nothing left to do for this part
            System.out.println("[ADMIN-API] Activation OFF confirmed for " + restaurantData.name()
                    + " (id=" + restaurantId + "): " + reply);
        });
    }

    // ---------------------------------------------------------------- Phase 12: admin suspends the restaurant

    @Test(dependsOnMethods = "phase11_activationTurnedOff", alwaysRun = true, retryAnalyzer = NoRetry.class,
            description = PHASE_12)
    public void phase12_adminSuspendsRestaurant() {
        PhaseGate.require(restaurantId != null, "the created restaurant (Phase 01)");
        suspendRestaurantThroughAdminPortal();
        if (everyPhasePassed) {                              // otherwise the phase summary says what failed
            System.out.println("[RESULT] SUCCESS: " + restaurantData.name() + " (" + foodName + ") - admin created -> "
                    + "restaurant added category and food -> customer ordered -> restaurant (Preparing -> Ready) -> driver "
                    + "(Accepted -> Arrived -> PickedUp -> Delivered) -> Accepting Orders OFF -> activation OFF -> "
                    + "admin suspended.");
        }
    }

    /** Suspends the restaurant in the Food Admin Management portal, in its own fresh window. Used by phase 12 and the safety net. */
    private void suspendRestaurantThroughAdminPortal() {
        step("ADMIN-PORTAL", "Open the admin portal window", this::openSuspendWindow);
        RestaurantsListPage[] list = new RestaurantsListPage[1];
        RestaurantOverviewPage[] overview = new RestaurantOverviewPage[1];

        stepWithNetworkRetry("ADMIN-PORTAL", "Log in to the Food Admin Management portal", () ->
                list[0] = new AdminPortalLoginPage(suspendPage).loginWithEmailAndPassword(
                        ConfigReader.adminPortalEmail(), ConfigReader.adminPortalPassword()));
        step("ADMIN-PORTAL", "Open " + restaurantData.name() + " from the Restaurants list", () ->
                overview[0] = list[0].openRestaurantOverview(restaurantId));
        step("ADMIN-PORTAL", "Suspend the account", () -> {
            boolean alreadySuspended = overview[0].isSuspended();
            System.out.println("[ADMIN-PORTAL] " + restaurantData.name() + " already suspended before: " + alreadySuspended);
            if (!alreadySuspended) {
                overview[0].suspendAccount(SUSPEND_REASON);
                System.out.println("[ADMIN-PORTAL] Submitted Suspend Account (Block Reason=\"" + SUSPEND_REASON + "\", Block Status=ON)");
            }
        });
        step("ADMIN-PORTAL", "Check it is suspended after a reload", () -> {
            suspendPage.reload();
            boolean suspendedAfter = overview[0].isSuspended();
            System.out.println("[ADMIN-PORTAL] Suspended after reload (Unblock action shown): " + suspendedAfter);
            Assert.assertTrue(suspendedAfter, "Expected " + restaurantData.name()
                    + " to show the Unblock action (i.e. be suspended) after a fresh reload");
            suspended = true;
            markLastRestaurantSuspended(restaurantId);
        });
    }

    // ---------------------------------------------------------------- Windows

    private BrowserContext newWindow(String baseUrl, int width, int height) {
        Browser.NewContextOptions options = new Browser.NewContextOptions()
                .setViewportSize(width, height)
                .setGeolocation(new Geolocation(GULSHAN_1_LATITUDE, GULSHAN_1_LONGITUDE))
                .setPermissions(List.of("geolocation"));
        if (baseUrl != null) {
            options.setBaseURL(baseUrl);
        }
        BrowserContext window = browser.newContext(options);
        window.setDefaultTimeout(ConfigReader.defaultTimeout());
        return window;
    }

    private Page openAdminWindow() {
        if (adminPage == null) {
            adminContext = newWindow(ConfigReader.restaurantAdminUrl(), 1440, 900);
            adminPage = adminContext.newPage();
            BugWatcher.attach(adminPage);
            restaurantApi = new RestaurantApi(adminPage, playwright);   // starts watching for the super admin's token
        }
        return adminPage;
    }

    private Page openRestaurantWindow() {
        if (restaurantPage == null) {
            restaurantContext = newWindow(ConfigReader.restaurantAdminUrl(), 1440, 900);
            restaurantPage = restaurantContext.newPage();
            BugWatcher.attach(restaurantPage);
        }
        return restaurantPage;
    }

    private Page openCustomerWindow() {
        if (customerPage == null) {
            customerContext = newWindow(null, 1366, 768);
            useTinyPlaceholderForRestaurantImages(customerContext);
            customerPage = customerContext.newPage();
            BugWatcher.attach(customerPage);
        }
        return customerPage;
    }

    private void openSuspendWindow() {
        if (suspendPage == null) {
            suspendContext = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900));
            suspendContext.setDefaultTimeout(ConfigReader.defaultTimeout());
            suspendPage = suspendContext.newPage();
            BugWatcher.attach(suspendPage);
        }
    }

    /** Brings a window to the front so you can follow the run. Does nothing when running headless. */
    private void show(Page window) {
        try {
            window.bringToFront();
        } catch (RuntimeException ignored) {
            // only for watching
        }
    }

    // ---------------------------------------------------------------- Customer site helpers

    /**
     * The customer site lists every restaurant with its logo, and every test restaurant uploaded a large picture, so the
     * pages can take a very long time to finish loading. The test does not need the pictures, so the customer window
     * gets a tiny placeholder instead. Add -Dblock.images=false to load the real pictures.
     */
    private void useTinyPlaceholderForRestaurantImages(BrowserContext window) {
        if ("false".equalsIgnoreCase(System.getProperty("block.images"))) {
            return;
        }
        window.route(url -> url.contains("dev-content.example.com"), route -> {
            if ("image".equals(route.request().resourceType())) {
                route.fulfill(new Route.FulfillOptions().setStatus(200).setContentType("image/png").setBodyBytes(TINY_PNG));
            } else {
                route.resume();
            }
        });
    }

    /**
     * Opens the Restaurants tab. The customer site's Restaurants page keeps loading images and data, so the page's own
     * "wait until the network is quiet" can time out even though the tab is already showing. In that case carry on.
     */
    private void openRestaurantsTabTolerant(HomePage home) {
        customerPage.setDefaultTimeout(10000);               // do not spend 30 s on a page that is already showing
        try {
            home.openRestaurantsTab();
        } catch (PlaywrightException e) {
            if (!customerPage.url().contains("/restaurants")) {
                throw e;                                     // the tab really did not open
            }
            System.out.println("[CUSTOMER] The Restaurants page is showing but did not go quiet within 10 s - carrying on");
        } finally {
            customerPage.setDefaultTimeout(ConfigReader.defaultTimeout());
        }
    }

    /**
     * Runs a customer-site navigation with a 10 second limit. These pages keep loading in the background, so the page's own
     * "wait until loaded" can time out even though the right page is already showing. If the address is right, carry on.
     */
    private void tolerantCustomerNavigation(String urlMustContain, String what, Runnable action) {
        customerPage.setDefaultTimeout(10000);
        try {
            action.run();
        } catch (PlaywrightException e) {
            if (!customerPage.url().contains(urlMustContain)) {
                throw e;                                     // the page really did not open
            }
            System.out.println("[CUSTOMER] " + what + " is showing but the page did not go quiet within 10 s - carrying on");
        } finally {
            customerPage.setDefaultTimeout(ConfigReader.defaultTimeout());
        }
    }

    // ---------------------------------------------------------------- Step helpers

    /** Runs one step. A failure says which phase and step broke, the page address, what happened and a screenshot. */
    private void step(String phase, String name, Runnable action) {
        System.out.println("[" + phase + "] " + name);
        try {
            Allure.step("[" + phase + "] " + name, () -> action.run());
        } catch (Throwable t) {
            throw failure(phase, name, 1, t);
        }
    }

    /**
     * A step no later phase needs (bookkeeping, a check). If it fails the phase carries on, and
     * failIfSoftStepsFailed() at its end reports the phase as failed.
     */
    private void softStep(String phase, String name, Runnable action) {
        try {
            step(phase, name, action);
        } catch (AssertionError e) {
            softFailures.add(e.getMessage());
            System.out.println("[WARN] " + e.getMessage() + " - carrying on, no later phase needs this step");
        }
    }

    private void failIfSoftStepsFailed() {
        if (!softFailures.isEmpty()) {
            Assert.fail(String.join(" || ", softFailures));
        }
    }

    /** Connects the driver's chat and opens the customer's chat panel, once each. */
    private void openChatBothSides() {
        if (driverChat == null) {
            step("DRIVER", "Connect the driver chat", () -> {
                try {
                    driverChat = new DriverChat(ConfigReader.driverAuthToken());
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        if (!chatOpen) {
            step("CUSTOMER", "Open the chat with the rider", tracking::openRiderChat);
            chatOpen = true;
        }
    }

    /**
     * Like step(), but if the site did not load (connection timeout), waits 10 seconds and tries again, up to 3 times.
     * Only for steps that create nothing, such as logins, so a retry can never duplicate data.
     */
    private void stepWithNetworkRetry(String phase, String name, Runnable action) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            System.out.println("[" + phase + "] " + name + (attempt > 1 ? " (attempt " + attempt + " of 3)" : ""));
            try {
                Allure.step("[" + phase + "] " + name + (attempt > 1 ? " (attempt " + attempt + " of 3)" : ""),
                        () -> action.run());
                return;
            } catch (Throwable t) {
                boolean siteDidNotLoad = currentUrl(phase).startsWith("chrome-error:")
                        || String.valueOf(t.getMessage()).contains("ERR_");
                if (!siteDidNotLoad || attempt == 3) {
                    throw failure(phase, name, attempt, t);
                }
                System.out.println("[" + phase + "] The site did not load (" + shortCause(t)
                        + "). Waiting 10 seconds, then trying again");
                sleepQuietly(10000);
            }
        }
    }

    private AssertionError failure(String phase, String name, int attempts, Throwable t) {
        String screenshot = takeScreenshot(phase, name);
        return new AssertionError("FAILED in " + phase + " at step '" + name + "' | what happened: " + shortCause(t)
                + (attempts > 1 ? " | attempts: " + attempts : "") + " | page: " + currentUrl(phase)
                + " | screenshot: " + screenshot, t);
    }

    private void customerSays(String text) {
        step("CUSTOMER", "Send chat message: " + text, () -> {
            tracking.sendChatMessage(text);
            Assert.assertTrue(tracking.chatShows(text, 10), "Customer's message never appeared in the chat: " + text);
            System.out.println("[CUSTOMER] Chat sent: \"" + text + "\"");
        });
    }

    private void customerQuickReply(String label) {
        step("CUSTOMER", "Send quick reply: " + label, () -> {
            tracking.sendQuickReply(label);
            Assert.assertTrue(tracking.chatShows(label, 10), "Quick reply never appeared in the chat: " + label);
            System.out.println("[CUSTOMER] Chat sent (quick reply): \"" + label + "\"");
        });
    }

    /** The driver publishes a chat message, then the customer's open chat panel must show it. */
    private void driverSays(String text) {
        step("DRIVER", "Send chat message: " + text, () -> {
            driverChat.send(orderUuid, customerId, text);
            System.out.println("[DRIVER] Chat sent: \"" + text + "\"");
            Assert.assertTrue(tracking.chatShows(text, 15),
                    "Driver's chat message never reached the customer's chat panel: " + text);
            System.out.println("[CUSTOMER] Chat received from driver: \"" + text + "\"");
        });
    }

    private void waitForModalOverlayToClear(String backdropSelector, String label) {
        try {
            customerPage.locator(backdropSelector).first().waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(8000));
        } catch (PlaywrightException stillThereAfter8s) {
            // The same live Angular animation bug the existing lifecycle test works around: only disable its clicks
            System.out.println("[CUSTOMER] " + label + " backdrop stuck after 8s - disabling its clicks (known live Angular animation bug)");
            customerPage.evaluate("(sel) => document.querySelectorAll(sel).forEach(e => e.style.pointerEvents = 'none')", backdropSelector);
        }
    }

    // ---------------------------------------------------------------- Checks

    private void assertDriverStatus(JsonNode response, String expectedStatus) {
        String status = response.at("/data/content/status").asText();
        Assert.assertEquals(status, expectedStatus, "Expected the driver call to move the order to " + expectedStatus);
    }

    /** The restaurant-admin API's markReadyForPickup response shape isn't confirmed, so try the known places. */
    private String statusFrom(JsonNode response) {
        for (String pointer : new String[] {"/data/content/status", "/data/status", "/status"}) {
            JsonNode node = response.at(pointer);
            if (!node.isMissingNode() && !node.isNull()) {
                return node.asText();
            }
        }
        return "status field not found, raw response: " + response;
    }

    // ---------------------------------------------------------------- Failure reporting

    /** The window that belongs to a phase (the driver and customer steps show the customer window). May be null. */
    private Page pageFor(String phase) {
        return switch (phase) {
            case "ADMIN", "ADMIN-API" -> adminPage;
            case "RESTAURANT" -> restaurantPage;
            case "ADMIN-PORTAL" -> suspendPage;
            default -> customerPage != null ? customerPage : (restaurantPage != null ? restaurantPage : adminPage);
        };
    }

    private String currentUrl(String phase) {
        try {
            Page window = pageFor(phase);
            return window == null ? "(no window yet)" : window.url();
        } catch (RuntimeException e) {
            return "(unknown)";
        }
    }

    private String takeScreenshot(String phase, String name) {
        try {
            Page window = pageFor(phase);
            if (window == null) {
                return "(no window to photograph)";
            }
            Path path = Paths.get("target", "test-artifacts",
                    (phase + "_" + name).replaceAll("[^A-Za-z0-9_-]", "_") + ".png");
            window.screenshot(new Page.ScreenshotOptions().setPath(path).setFullPage(true));
            AllureEvidence.screenshot("Failure screenshot", path);
            return path.toString();
        } catch (RuntimeException e) {
            return "(not taken: " + e.getMessage() + ")";
        }
    }

    private static String shortCause(Throwable t) {
        String text = String.valueOf(t.getMessage());
        String first = text.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst()
                .orElse(t.getClass().getSimpleName());
        String waiting = text.lines().map(String::trim).filter(l -> l.contains("waiting for")).findFirst().orElse("");
        String result = t.getClass().getSimpleName() + ": " + first + (waiting.isEmpty() ? "" : " (" + waiting + ")");
        return result.length() > 400 ? result.substring(0, 400) + "..." : result;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** One list of everything missing, before the long run starts. */
    private void preflight() {
        List<String> problems = new ArrayList<>();
        try {
            File key = new File(utils.ConfigReader.get("google.credentials.path"));
            if (!key.exists()) {
                problems.add("Google key file not found: " + key.getAbsolutePath()
                        + " (google.credentials.path in TestData.properties)");
            }
            for (String name : List.of(utils.ConfigReader.get("file.logo"),
                    utils.ConfigReader.get("file.cover"), utils.ConfigReader.get("file.doc"),
                    utils.ConfigReader.get("file.food", "testfood.jpg"))) {
                File image = new File("resources/files", name);
                if (!image.exists()) {
                    problems.add("Upload image missing: " + image.getAbsolutePath());
                }
            }
        } catch (RuntimeException e) {
            problems.add("TestData.properties problem: " + e.getMessage());
        }
        String token = ConfigReader.driverAuthToken();
        if (token == null || token.isBlank() || token.contains("CHANGE_ME")) {
            problems.add("driver.auth.token in TestData.properties is not set");
        }
        if (!problems.isEmpty()) {
            StringBuilder message = new StringBuilder("[PREFLIGHT] " + problems.size()
                    + " problem(s) - fix these before running:");
            for (int i = 0; i < problems.size(); i++) {
                message.append("\n  ").append(i + 1).append(". ").append(problems.get(i));
            }
            throw new IllegalStateException(message.toString());
        }
    }
}