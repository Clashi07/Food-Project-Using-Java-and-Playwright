package WebFunctionalTests.ValidationFlows;

import static init.BaseRunner.QA_MENU_ITEM;
import static init.BaseRunner.QA_MENU_ITEM_SIZE;
import static init.BaseRunner.QA_RESTAURANT_ID;
import static init.BaseRunner.newCustomerPhone;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.Geolocation;
import org.testng.Assert;
import org.testng.annotations.Test;
import pages.WebPages.webrestaurantPages.WebRestaurantLogin;
import pages.WebPages.webrestaurantPages.MenuManagementPage;
import pages.WebPages.webrestaurantPages.RestaurantPortalPage;
import pages.WebPages.customerPages.CartPage;
import pages.WebPages.customerPages.CheckoutPage;
import pages.WebPages.customerPages.HomePage;
import pages.WebPages.customerPages.LoginPage;
import pages.WebPages.customerPages.RestaurantMenuPage;
import utils.ConfigReader;

import java.util.List;

/**
 * Negative-path validation: a menu item toggled "Not Available" in the admin
 * panel's Menu Management (see MenuManagementPage) must not be orderable.
 *
 * KNOWN BUG, CONFIRMED LIVE (2026-09-23, real order #01E-B04 on QA Burger
 * Express [QA], item "Crispy Burger"): toggling an item to "Not Available"
 * does NOT block ordering it - the item still SHOWS on the customer menu
 * (not hidden), the size-selection modal and "Add to Cart" both work exactly
 * as if the item were available, and a full checkout completes normally.
 * This test is expected to FAIL until that's fixed - that failure IS the bug
 * report; don't "fix" this test by loosening the assertion.
 *
 * Always restores the item to "Available" in a finally block - this flips a
 * real shared admin setting every other test in this repo assumes is on.
 */
public class MenuItemNotAvailableTest {

    @Test(description = "A menu item marked 'Not Available' must not let a customer place a real order for it")
    public void cannotOrderMenuItemMarkedNotAvailable() {
        try (Playwright playwright = Playwright.create()) {
            Browser browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                    .setHeadless(ConfigReader.headless())
                    .setSlowMo(ConfigReader.slowMo()));

            MenuManagementPage menuMgmt = openAdminMenuManagement(browser);
            try {
                menuMgmt.setAvailability(false);
                Assert.assertFalse(menuMgmt.isAvailable(), "Precondition failed: could not turn item availability off");
                System.out.println("[RESTAURANT] " + QA_MENU_ITEM + " set to Not Available");

                BrowserContext custContext = browser.newContext(new Browser.NewContextOptions()
                        .setViewportSize(1366, 768)
                        .setGeolocation(new Geolocation(ConfigReader.deliveryLatitude(), ConfigReader.deliveryLongitude()))
                        .setPermissions(List.of("geolocation")));
                Page custPage = custContext.newPage();

                HomePage home = new HomePage(custPage).open(ConfigReader.baseUrl());
                home.openLogin();
                String phone = newCustomerPhone();
                new LoginPage(custPage).loginWithPhoneAndOtp(phone, ConfigReader.testUserOtp());
                System.out.println("[CUSTOMER] Logged in as " + phone);

                home.setDeliveryLocationToCurrentLocation();
                home.openRestaurantById(ConfigReader.baseUrl(), QA_RESTAURANT_ID);

                RestaurantMenuPage menuPage = new RestaurantMenuPage(custPage);
                menuPage.addItemToCartWithSize(QA_MENU_ITEM, QA_MENU_ITEM_SIZE);

                CartPage cartPage = new CartPage(custPage);
                if (cartPage.isEmpty()) {
                    System.out.println("[RESULT] CORRECT: item never entered the cart while marked Not Available.");
                    custContext.close();
                    return;
                }
                System.out.println("[WARN] Item was added to cart despite being marked Not Available. Continuing to checkout.");

                CheckoutPage checkoutPage = cartPage.proceedToCheckout();
                checkoutPage.placeOrder();
                boolean confirmed = checkoutPage.isOrderConfirmed();
                String orderId = confirmed ? checkoutPage.orderId() : null;

                custContext.close();

                Assert.assertFalse(confirmed,
                        "BUG: order placed (id=" + orderId + ") for \"" + QA_MENU_ITEM + "\" while it was marked Not Available. "
                                + "The item stayed visible and orderable on the customer menu throughout.");
            } finally {
                // Restore BEFORE closing the browser - see RestaurantNotAcceptingOrdersTest's
                // finally block for why (a real shared setting almost got stuck off
                // here from exactly this ordering mistake).
                menuMgmt.setAvailability(true);
                System.out.println("[CLEANUP] " + QA_MENU_ITEM + " restored to Available: " + menuMgmt.isAvailable());
                browser.close();
            }
        }
    }

    private MenuManagementPage openAdminMenuManagement(Browser browser) {
        Page page = browser.newContext(new Browser.NewContextOptions()
                .setBaseURL(ConfigReader.restaurantAdminUrl())
                .setViewportSize(1440, 900)).newPage();
        RestaurantPortalPage restaurant = new WebRestaurantLogin(page)
                .loginWithEmailAndPassword(ConfigReader.restaurantAdminEmail(), ConfigReader.restaurantAdminPassword());
        restaurant.openMenuManagement();
        MenuManagementPage menuMgmt = new MenuManagementPage(page);
        menuMgmt.searchItem(QA_MENU_ITEM);
        return menuMgmt;
    }
}
