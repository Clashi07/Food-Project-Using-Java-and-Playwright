package WebFunctionalTests.EndToEnd;

import static init.BaseRunner.loadLastRestaurant;
import static init.BaseRunner.DELIVERY_INSTRUCTIONS;
import static init.BaseRunner.FOOD_INSTRUCTIONS;
import static init.BaseRunner.GULSHAN_1_LATITUDE;
import static init.BaseRunner.GULSHAN_1_LONGITUDE;
import static init.BaseRunner.newCustomerPhone;
import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.Geolocation;
import com.microsoft.playwright.options.LoadState;
import com.microsoft.playwright.options.WaitForSelectorState;
import io.qameta.allure.Allure;
import org.testng.Assert;
import org.testng.ITestResult;
import org.testng.annotations.AfterClass;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;
import pages.MobilePages.DriverFoodApp;
import pages.WebPages.customerPages.CartPage;
import pages.WebPages.customerPages.CheckoutPage;
import pages.WebPages.customerPages.HomePage;
import pages.WebPages.customerPages.LoginPage;
import pages.WebPages.customerPages.OrderTrackingPage;
import pages.WebPages.customerPages.RestaurantMenuPage;
import pages.WebPages.webrestaurantPages.LiveOrdersPage;
import pages.WebPages.webrestaurantPages.RestaurantPortalPage;
import pages.WebPages.webrestaurantPages.WebRestaurantLogin;
import utils.AdbDevice;
import utils.AdminCreatedRestaurant;
import utils.ConfigReader;
import utils.DriverAppLog;
import utils.PhaseGate;
import utils.PhasedFlow;
import utils.Preflight;
import utils.RestaurantActivationApi;

import java.util.List;

/**
 * Same shape as {@link AdminCreatedRestaurantSuspendTest}: takes the restaurant the admin-portal suite most recently
 * created (AdminCreatedRestaurant.latest()) - it does NOT create one. The difference is the actor: the DRIVER is the real
 * Android app (com.example.driver) on the USB-attached phone, not DriverAPI/DriverChat.
 *
 *   restaurant switched ON + activation ON (web / admin API)  ->  customer orders (web)  ->  restaurant accepts into
 *   Preparing (web)  ->  phone: driver accepts, taps "Arrived at Restaurant", chats  ->  restaurant marks Ready (web)  ->
 *   phone: driver confirms pickup with the PIN, completes delivery with photo proof  ->  restaurant turned OFF + activation OFF.
 *
 * Each step of that story is one phase (a @Test). A broken phase skips only the phases that need what it should have
 * produced (see the PhaseGate.require lines); the rest still run - a failed chat does not stop the pickup and delivery,
 * and the restaurant is turned OFF again even when the order flow broke. The Allure report shows every phase; the Google
 * Sheet's customer_track tab gets one row for the whole test, with each phase's Pass / Fail / Skipped. Nothing is
 * retried: a retry would place a second order.
 *
 * Run it after a lifecycle run (which leaves the restaurant activation-OFF - this test switches it back on) and BEFORE
 * the suspend test: a suspended restaurant cannot take orders and Unblock is not automated.
 *
 * Needs the phone attached with USB debugging authorized and the driver app logged in as the test driver; the app starts
 * offline after a cold launch and this test taps GO, and the phone's animation scales must not be 0 (the app's request
 * countdown is an animation - with animations off it cancels every request instantly). Customer <-> driver chat runs the
 * same way as the API-driver lifecycle, but the driver's side is typed and read in the real app.
 * Every phone step logs "[DRIVER-APP]"; a failed one saves a screenshot + text dump to target/driver-app-diagnostics/.
 */
@PhasedFlow
public class AdminCreatedRestaurantRealDriverTest {

    // The phase names, as shown in the Allure report and in the customer_track tab of the Google Sheet
    private static final String PHASE_01 = "Phase 01 - Phone and test restaurant are ready";
    private static final String PHASE_02 = "Phase 02 - Restaurant is switched on for orders";
    private static final String PHASE_03 = "Phase 03 - Customer places the order";
    private static final String PHASE_04 = "Phase 04 - Restaurant accepts the order";
    private static final String PHASE_05 = "Phase 05 - Driver app accepts the order";
    private static final String PHASE_06 = "Phase 06 - Driver app receives the delivery instructions";
    private static final String PHASE_07 = "Phase 07 - Driver app arrives at the restaurant";
    private static final String PHASE_08 = "Phase 08 - Customer and driver app chat";
    private static final String PHASE_09 = "Phase 09 - Restaurant marks Ready for Pickup";
    private static final String PHASE_10 = "Phase 10 - Customer receives the driver app message";
    private static final String PHASE_11 = "Phase 11 - Driver app confirms pickup with the PIN";
    private static final String PHASE_12 = "Phase 12 - Driver app completes the delivery";
    private static final String PHASE_13 = "Phase 13 - Restaurant stops accepting orders";
    private static final String PHASE_14 = "Phase 14 - Admin turns activation OFF";

    private static final long ACCEPT_TIMEOUT_MS = 3 * 60_000L;
    private static final long DELIVERY_TIMEOUT_MS = 3 * 60_000L;

    private Playwright playwright;
    private Browser browser;
    private DriverFoodApp driverApp;
    private DriverAppLog driverMqtt;

    // Shared between the phases
    private AdminCreatedRestaurant.CreatedRestaurant restaurant;
    private LiveOrdersPage liveOrders;
    private String orderNo;
    private String customerId;
    private OrderTrackingPage tracking;
    private String pin;

    // How far the flow got: what later phases need
    private boolean phoneReady;
    private boolean restaurantSwitchedOn;      // activation was changed, so it has to be turned off again
    private boolean restaurantOpen;
    private boolean orderAccepted;
    private boolean driverAccepted;
    private boolean driverArrived;
    private boolean orderReady;
    private boolean pickedUp;
    private boolean customerChatOpen;
    private boolean driverChatOpen;

    private boolean everyPhasePassed = true;

    @AfterMethod(alwaysRun = true)
    public void endPhase(ITestResult result) {
        if (result.getStatus() != ITestResult.SUCCESS) {
            everyPhasePassed = false;
        }
    }

    @AfterClass(alwaysRun = true)
    public void closeEverything() {
        if (driverMqtt != null) {
            driverMqtt.close();
        }
        try {
            if (browser != null) {
                browser.close();
            }
        } catch (RuntimeException ignored) {
            // closing only
        }
        if (playwright != null) {
            playwright.close();
        }
    }

    // ---------------------------------------------------------------- the phases

    @Test(description = PHASE_01)
    public void phase01_phoneAndRestaurantReady() {
        step("ADMIN", "Check the settings, the restaurant hand-off file and the phone", Preflight::checkRealDriverOrderFlow);
        step("ADMIN", "Read the last created restaurant", () -> restaurant = loadLastRestaurant());
        System.out.println("[ADMIN] Target restaurant: " + restaurant.name() + " (id=" + restaurant.restaurantId()
                + ") | Category: " + restaurant.category() + " | Food: " + restaurant.food());

        // Before any order exists, so a phone that is locked / on the wrong screen fails here, not mid-order.
        AdbDevice adb = new AdbDevice();
        driverApp = new DriverFoodApp(adb);
        step("DRIVER-APP", "Open the driver app and go online", driverApp::openAndGoOnline);
        // The driver's MQTT traffic and HTTP errors, read from the phone's own log (no browser page exists for it) and
        // printed/saved like the web roles ([MQTT] ... DRIVER, [BUG][DRIVER_APP] ...).
        driverMqtt = DriverAppLog.start(adb, ConfigReader.driverAppPackage());
        phoneReady = true;
    }

    @Test(dependsOnMethods = "phase01_phoneAndRestaurantReady", alwaysRun = true, description = PHASE_02)
    public void phase02_restaurantSwitchedOn() {
        PhaseGate.require(phoneReady, "a ready phone and restaurant (Phase 01)");
        // The lifecycle test leaves activation OFF when it finishes; ordering needs it ON.
        step("ADMIN-API", "Turn the restaurant's activation ON", () -> RestaurantActivationApi.setActivated(
                playwright(), browser(), restaurant.restaurantId(), restaurant.name(), true));
        restaurantSwitchedOn = true;
        step("RESTAURANT", "Make sure Accepting Orders is ON", () -> ensureRestaurantIsAcceptingOrders(browser(), restaurant));
        restaurantOpen = true;
    }

    @Test(dependsOnMethods = "phase02_restaurantSwitchedOn", alwaysRun = true, description = PHASE_03)
    public void phase03_customerPlacesOrder() {
        PhaseGate.require(restaurantOpen, "the restaurant accepting orders (Phase 02)");
        placeCustomerOrder();
    }

    @Test(dependsOnMethods = "phase03_customerPlacesOrder", alwaysRun = true, description = PHASE_04)
    public void phase04_restaurantAcceptsOrder() {
        PhaseGate.require(orderNo != null, "a placed order (Phase 03)");
        step("RESTAURANT", "Log in and open Live Orders", () -> {
            BrowserContext window = browser().newContext(new Browser.NewContextOptions()
                    .setBaseURL(ConfigReader.restaurantAdminUrl())
                    .setViewportSize(1440, 900));
            Page page = window.newPage();
            RestaurantPortalPage portal = new WebRestaurantLogin(page)
                    .loginWithEmailAndPassword(restaurant.email(), restaurant.password());
            portal.openLiveOrders();
            liveOrders = new LiveOrdersPage(page);
        });
        step("RESTAURANT", "Find order #" + orderNo, () -> Assert.assertNotNull(liveOrders.orderUuidFor(orderNo),
                "Expected to find order " + orderNo + " in the on-going orders list"));
        step("RESTAURANT", "Accept the order into Preparing", () -> {
            // The platform now often puts a new order straight into Preparing (the customer's modal reads
            // "Preparing your food" at once), so only accept it when it is really waiting in the New tab.
            boolean acceptedByRestaurant = liveOrders.acceptIfNew(orderNo);
            pin = liveOrders.pickupPin();
            System.out.println("[RESTAURANT] Order #" + orderNo + (acceptedByRestaurant ? " accepted" : " was already Preparing (auto-accepted)")
                    + " -> Preparing (pin=" + pin + "), waiting for the driver app");
        });
        orderAccepted = true;
    }

    @Test(dependsOnMethods = "phase04_restaurantAcceptsOrder", alwaysRun = true, description = PHASE_05)
    public void phase05_driverAppAcceptsOrder() {
        PhaseGate.require(orderAccepted, "an order accepted by the restaurant (Phase 04)");
        step("DRIVER-APP", "Accept the request on the phone", () -> driverApp.acceptRequest(ACCEPT_TIMEOUT_MS));
        System.out.println("[DRIVER-APP] Order #" + orderNo + " -> Accepted on the phone (restaurant still Preparing)");
        driverAccepted = true;
    }

    @Test(dependsOnMethods = "phase05_driverAppAcceptsOrder", alwaysRun = true, description = PHASE_06)
    public void phase06_driverAppReceivesInstructions() {
        PhaseGate.require(driverAccepted, "the driver on the order (Phase 05)");
        // What the driver app received over MQTT, independent of what its screen shows: the offer for THIS order,
        // carrying the customer's Delivery Instructions (the API-driver lifecycle asserts the same on its accept response).
        step("DRIVER-MQTT", "Check the offer carries the Delivery Instructions", () -> {
            Assert.assertTrue(driverMqtt.awaitStatus(orderNo, "Pending", 10),
                    "The driver app accepted order " + orderNo + " but its MQTT log shows no Pending offer for it");
            Assert.assertEquals(driverMqtt.firstValue(orderNo, "/deliveryInstruction"), DELIVERY_INSTRUCTIONS,
                    "The driver's MQTT offer lost the customer's Delivery Instructions (deliveryInstruction).");
        });
        System.out.println("[DRIVER-MQTT] Offer for #" + orderNo + " reached the driver app over MQTT with the Delivery Instructions");
    }

    @Test(dependsOnMethods = "phase06_driverAppReceivesInstructions", alwaysRun = true, description = PHASE_07)
    public void phase07_driverAppArrives() {
        PhaseGate.require(driverAccepted, "the driver on the order (Phase 05)");
        step("DRIVER-APP", "Tap Arrived at Restaurant", driverApp::markArrivedAtRestaurant);
        System.out.println("[DRIVER-APP] Order #" + orderNo + " -> Arrived at restaurant on the phone");
        driverArrived = true;
    }

    // Same slot the API-driver lifecycle uses: a driver is assigned (so the customer's "Chat with Rider" exists) but the
    // restaurant has not marked Ready yet. Customer types on the web, the driver app on the phone must show it and answer.
    @Test(dependsOnMethods = "phase07_driverAppArrives", alwaysRun = true, description = PHASE_08)
    public void phase08_customerAndDriverChat() {
        PhaseGate.require(driverAccepted, "the driver on the order (Phase 05)");
        PhaseGate.require(tracking != null, "the customer's order tracking page (Phase 03)");
        openCustomerChat();
        customerSays("Hi, how long will it take?");
        customerQuickReply("Wait for few minutes");
        customerSays("Please bring extra napkins");
        customerSays("Thank you!");
        withDriverChat(() -> {
            for (String fromCustomer : new String[] {"Hi, how long will it take?", "Wait for few minutes",
                    "Please bring extra napkins", "Thank you!"}) {
                step("DRIVER-APP", "Check the phone shows: " + fromCustomer, () -> {
                    Assert.assertTrue(driverApp.chatShows(fromCustomer, 20_000),
                            "Customer's chat message never reached the driver app on the phone: " + fromCustomer);
                    System.out.println("[DRIVER-APP] Chat received from customer: \"" + fromCustomer + "\"");
                });
            }
            driverSays("ok");
        });
    }

    @Test(dependsOnMethods = "phase08_customerAndDriverChat", alwaysRun = true, description = PHASE_09)
    public void phase09_restaurantMarksReady() {
        PhaseGate.require(orderAccepted, "an order accepted by the restaurant (Phase 04)");
        step("RESTAURANT", "Mark order #" + orderNo + " Ready for Pickup", () -> {
            // Re-open the order before acting on it - the page auto-refreshes and can re-render the
            // list/detail panel out from under a stale reference while the phone steps were running.
            liveOrders.openTab("Preparing");
            liveOrders.openOrder(orderNo);
            JsonNode readyResponse = liveOrders.markReadyForPickup();
            System.out.println("[RESTAURANT] Order #" + orderNo + " -> " + statusFrom(readyResponse));
        });
        orderReady = true;
    }

    @Test(dependsOnMethods = "phase09_restaurantMarksReady", alwaysRun = true, description = PHASE_10)
    public void phase10_customerReceivesDriverMessage() {
        PhaseGate.require(driverAccepted, "the driver on the order (Phase 05)");
        PhaseGate.require(tracking != null, "the customer's order tracking page (Phase 03)");
        openCustomerChat();
        withDriverChat(() -> driverSays("I am coming"));
    }

    @Test(dependsOnMethods = "phase10_customerReceivesDriverMessage", alwaysRun = true, description = PHASE_11)
    public void phase11_driverAppConfirmsPickup() {
        PhaseGate.require(driverArrived, "the driver at the restaurant (Phase 07)");
        PhaseGate.require(orderReady, "the order marked Ready for Pickup (Phase 09)");
        step("DRIVER-APP", "Confirm pickup with PIN " + pin, () -> driverApp.confirmPickup(pin));
        System.out.println("[DRIVER-APP] Order #" + orderNo + " -> PickedUp on the phone (PIN " + pin + "), heading to customer");
        pickedUp = true;
    }

    @Test(dependsOnMethods = "phase11_driverAppConfirmsPickup", alwaysRun = true, description = PHASE_12)
    public void phase12_driverAppDelivers() {
        PhaseGate.require(pickedUp, "the picked up order (Phase 11)");
        step("DRIVER-APP", "Complete the delivery with photo proof", () -> driverApp.completeDelivery(DELIVERY_TIMEOUT_MS));
        System.out.println("[DRIVER-APP] Order #" + orderNo + " -> Delivered on the phone (photo proof)");

        // The phone showing the home screen again is only what the app believes. The real proof is the
        // backend pushing "Completed" to the customer - an earlier version of this step passed on the
        // completion screen's title while the order was still Delivering.
        step("CUSTOMER", "Check the order reached Completed", () -> {
            utils.MqttConsoleCapture.awaitStatus(orderNo, "Completed", 20);
            Assert.assertTrue(utils.MqttConsoleCapture.sawStatus(orderNo, "Completed"),
                    "Driver app finished on the phone, but order " + orderNo + " never reached Completed (no Completed push to the customer within 20s)");
        });
        System.out.println("[DRIVER-MQTT] Driver app received a Completed push for #" + orderNo + ": "
                + driverMqtt.awaitStatus(orderNo, "Completed", 10));
    }

    @Test(dependsOnMethods = "phase12_driverAppDelivers", alwaysRun = true, description = PHASE_13)
    public void phase13_restaurantStopsAcceptingOrders() {
        PhaseGate.require(restaurantSwitchedOn, "the restaurant switched on (Phase 02)");
        step("RESTAURANT", "Turn Accepting Orders OFF and re-check after a reload",
                () -> turnOffAcceptingOrders(browser(), restaurant));
    }

    @Test(dependsOnMethods = "phase13_restaurantStopsAcceptingOrders", alwaysRun = true, description = PHASE_14)
    public void phase14_activationTurnedOff() {
        PhaseGate.require(restaurantSwitchedOn, "the restaurant switched on (Phase 02)");
        step("ADMIN-API", "Turn the restaurant's activation OFF", () -> {
            JsonNode deactivated = RestaurantActivationApi.deactivate(
                    playwright(), browser(), restaurant.restaurantId(), restaurant.name());
            System.out.println("[ADMIN-API] Activation OFF confirmed for " + restaurant.name()
                    + " (id=" + restaurant.restaurantId() + "): " + deactivated);
        });
        if (everyPhasePassed) {                      // otherwise the phase summary says what failed
            System.out.println("[RESULT] SUCCESS: " + restaurant.name() + " (" + restaurant.food()
                    + ") - customer (Track My Order, chat) -> restaurant (Preparing -> Ready) -> REAL driver app "
                    + "(Accepted -> Arrived -> chat both ways -> PickedUp -> Delivered, backend Completed) -> restaurant turned OFF.");
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Runs one step, shown in the Allure report. A failure says which step broke. */
    private void step(String role, String name, Runnable action) {
        System.out.println("[" + role + "] " + name);
        try {
            Allure.step("[" + role + "] " + name, () -> action.run());
        } catch (Throwable t) {
            throw new AssertionError("FAILED in " + role + " at step '" + name + "' | " + t.getClass().getSimpleName()
                    + ": " + t.getMessage(), t);
        }
    }

    private Playwright playwright() {
        if (playwright == null) {
            playwright = Playwright.create();
        }
        return playwright;
    }

    private Browser browser() {
        if (browser == null) {
            browser = playwright().chromium().launch(new BrowserType.LaunchOptions()
                    .setHeadless(ConfigReader.headless())
                    .setSlowMo(ConfigReader.slowMo()));
        }
        return browser;
    }

    private void openCustomerChat() {
        if (!customerChatOpen) {
            step("CUSTOMER", "Open the chat with the rider", tracking::openRiderChat);
            customerChatOpen = true;
        }
    }

    /**
     * Opens the chat sheet on the phone, runs the chat steps, and closes the sheet again even when one of them failed:
     * an open sheet covers the order screen, which the pickup and delivery phases need.
     */
    private void withDriverChat(Runnable chatSteps) {
        if (!driverChatOpen) {
            step("DRIVER-APP", "Open the chat sheet", driverApp::openChat);
            driverChatOpen = true;
        }
        boolean passed = false;
        try {
            chatSteps.run();
            passed = true;
        } finally {
            try {
                step("DRIVER-APP", "Close the chat sheet", driverApp::closeChat);
                driverChatOpen = false;
            } catch (AssertionError e) {
                if (passed) {
                    throw e;
                }
                System.out.println("[WARN] " + e.getMessage());   // keep the chat failure as the one reported
            }
        }
    }

    // ------------------------------------------------------------------ web steps (same as the API-driver lifecycle)

    private void waitForModalOverlayToClear(Page page, String backdropSelector, String label) {
        try {
            page.locator(backdropSelector).first().waitFor(new Locator.WaitForOptions()
                    .setState(WaitForSelectorState.HIDDEN).setTimeout(8000));
        } catch (PlaywrightException stillThereAfter8s) {
            // Same CONFIRMED Angular animation bug handled in the API-driver lifecycle: only disable hit-testing,
            // never remove the node (removing it broke the app for the rest of the run).
            System.out.println("[CUSTOMER] " + label + " backdrop stuck after 8s - disabling its clicks");
            page.evaluate("(sel) => document.querySelectorAll(sel).forEach(e => e.style.pointerEvents = 'none')", backdropSelector);
        }
    }

    private void ensureRestaurantIsAcceptingOrders(Browser browser, AdminCreatedRestaurant.CreatedRestaurant restaurant) {
        BrowserContext context = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(ConfigReader.restaurantAdminUrl())
                .setViewportSize(1440, 900));
        Page page = context.newPage();
        RestaurantPortalPage portal = new WebRestaurantLogin(page)
                .loginWithEmailAndPassword(restaurant.email(), restaurant.password());
        portal.openLiveOrders();
        LiveOrdersPage liveOrders = new LiveOrdersPage(page);
        boolean wasAccepting = liveOrders.isAcceptingOrders();
        liveOrders.setAcceptingOrders(true);
        System.out.println("[RESTAURANT] " + restaurant.name() + " accepting-orders status: "
                + (wasAccepting ? "already ON" : "was OFF, turned ON"));
        context.close();
    }

    private void turnOffAcceptingOrders(Browser browser, AdminCreatedRestaurant.CreatedRestaurant restaurant) {
        BrowserContext adminContext = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(ConfigReader.restaurantAdminUrl())
                .setViewportSize(1440, 900));
        Page adminPage = adminContext.newPage();
        RestaurantPortalPage portal = new WebRestaurantLogin(adminPage)
                .loginWithEmailAndPassword(restaurant.email(), restaurant.password());
        portal.openLiveOrders();
        LiveOrdersPage liveOrders = new LiveOrdersPage(adminPage);
        liveOrders.setAcceptingOrders(false);
        // Reload and re-read so this is a real backend round trip, not the toggle's optimistic state.
        adminPage.reload();
        adminPage.waitForLoadState(LoadState.NETWORKIDLE);
        boolean confirmedOffAfterReload = !liveOrders.isAcceptingOrders();
        System.out.println("[RESTAURANT] " + restaurant.name() + " accepting-orders status: turned OFF (re-checked "
                + "after page reload: " + (confirmedOffAfterReload ? "confirmed OFF" : "STILL SHOWS ON") + ")");
        Assert.assertTrue(confirmedOffAfterReload,
                "Expected " + restaurant.name() + " to show Accepting Orders OFF after a fresh page reload");
        adminContext.close();
    }

    /** Sets orderNo as soon as the order exists, so the delivery can go on even if the tracking page then fails. */
    private void placeCustomerOrder() {
        BrowserContext[] context = new BrowserContext[1];
        Page[] window = new Page[1];
        HomePage[] home = new HomePage[1];
        CartPage[] cart = new CartPage[1];
        CheckoutPage[] checkout = new CheckoutPage[1];

        step("CUSTOMER", "Open the customer site and log in", () -> {
            context[0] = browser().newContext(new Browser.NewContextOptions()
                    .setViewportSize(1366, 768)
                    .setGeolocation(new Geolocation(GULSHAN_1_LATITUDE, GULSHAN_1_LONGITUDE))
                    .setPermissions(List.of("geolocation")));
            window[0] = context[0].newPage();
            home[0] = new HomePage(window[0]).open(ConfigReader.baseUrl());
            home[0].openLogin();
            String phone = newCustomerPhone();
            new LoginPage(window[0]).loginWithPhoneAndOtp(phone, ConfigReader.testUserOtp());
            Assert.assertTrue(home[0].isLoggedIn(), "Customer must be logged in before ordering");
            System.out.println("[CUSTOMER] Logged in as " + phone);
        });
        step("CUSTOMER", "Find and open " + restaurant.name(), () -> {
            home[0].setDeliveryLocationToCurrentLocation();
            waitForModalOverlayToClear(window[0], "div.fixed.inset-0", "Location modal");
            home[0].openRestaurantsTab();
            home[0].searchRestaurantsByName(restaurant.name());
            home[0].openRestaurantFromSearchResults(restaurant.name());
            System.out.println("[CUSTOMER] Opened " + restaurant.name());
            Assert.assertTrue(new RestaurantMenuPage(window[0]).restaurantTitle().contains(restaurant.name()),
                    "Expected to land on " + restaurant.name());
        });
        step("CUSTOMER", "Add " + restaurant.food() + " (L) to the cart", () -> {
            RestaurantMenuPage menuPage = new RestaurantMenuPage(window[0]);
            cart[0] = new CartPage(window[0]);
            if (!cart[0].isEmpty()) {
                System.out.println("[CUSTOMER] Cart already has items from a previous session - adding "
                        + restaurant.food() + " will trigger \"Start a New Order?\" (auto-confirmed Yes, replacing it)");
            }
            menuPage.openCategoryTab(restaurant.category());
            menuPage.searchMenuByName(restaurant.food());
            menuPage.addItemToCartWithSize(restaurant.food(), "L", FOOD_INSTRUCTIONS);
            waitForModalOverlayToClear(window[0], "food-app-detail-modal div.fixed.inset-0", "Item options modal");
            Assert.assertFalse(menuPage.isRestaurantUnavailable(), "Restaurant rejected order as unavailable");
            System.out.println("[CUSTOMER] Added to cart: " + restaurant.food() + " (L)");
            Assert.assertTrue(cart[0].containsItem(restaurant.food()), "Expected item in basket");
        });
        step("CUSTOMER", "Check out with Delivery Instructions", () -> {
            checkout[0] = cart[0].proceedToCheckout();
            checkout[0].addOrderNotes(DELIVERY_INSTRUCTIONS);
            checkout[0].placeOrder();
            Assert.assertTrue(checkout[0].isOrderConfirmed(), "Expected order confirmation");
            orderNo = checkout[0].orderId();
            Assert.assertNotNull(orderNo, "Expected a non-null order number on confirmation");
            System.out.println("[CUSTOMER] Order placed: #" + orderNo);
        });
        step("CUSTOMER", "Open order tracking", () -> {
            for (Cookie cookie : context[0].cookies()) {
                if ("_ssl_mu".equals(cookie.name)) {
                    customerId = cookie.value;
                }
            }
            Assert.assertNotNull(customerId, "Expected the _ssl_mu session cookie (customer user id) after login");
            // "Track My Order" on the confirmation modal: the customer's tracking page is where Chat with Rider lives.
            tracking = checkout[0].trackOrder();
        });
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

    /** The driver types in the REAL app on the phone; the customer's open chat panel on the web must show it. */
    private void driverSays(String text) {
        step("DRIVER-APP", "Send chat message: " + text, () -> {
            driverApp.sendChat(text);
            Assert.assertTrue(tracking.chatShows(text, 15),
                    "Driver's chat message never reached the customer's chat panel: " + text);
            System.out.println("[CUSTOMER] Chat received from driver: \"" + text + "\"");
        });
    }

    private String statusFrom(JsonNode response) {
        for (String pointer : new String[] {"/data/content/status", "/data/status", "/status"}) {
            JsonNode node = response.at(pointer);
            if (!node.isMissingNode() && !node.isNull()) {
                return node.asText();
            }
        }
        return "status field not found, raw response: " + response;
    }
}
