package pages.WebPages.adminPortalPages;

import com.microsoft.playwright.Page;

public class RestaurantLoginPage extends BasePage {

    private static final String PROFILE_BUTTON = "button:has(img[alt='User'])";
    private static final String SIGN_OUT_BUTTON = "button:visible:has-text('Sign Out')";

    // The login screen. Same form as the admin login; change these if it differs
    private static final String EMAIL_INPUT = "input[formcontrolname='email']";
    private static final String PASSWORD_INPUT = "#password";
    private static final String SIGN_IN_BUTTON = "button[type='submit']";

    // The restaurant portal's own login screen (override with -Drestaurant.portal.url=...)
    private static final String RESTAURANT_PORTAL_URL =
            System.getProperty("restaurant.portal.url", "https://dev-foodadmin.example.com/");

    public RestaurantLoginPage(Page page) {
        super(page);
    }

    // Profile icon, then Sign Out. Done once the profile icon is gone, which means the login screen is showing
    public void signOut() {
        page.click(PROFILE_BUTTON);
        page.click(SIGN_OUT_BUTTON);
        waitUntilHidden(PROFILE_BUTTON);
    }

    // Opens the restaurant portal's login screen directly: no admin login, no sign out
    public void open() {
        page.navigate(RESTAURANT_PORTAL_URL);
        page.locator(EMAIL_INPUT).waitFor();
    }

    // Opens the login screen and logs in as the restaurant
    public void openAndLoginAs(String email, String password) {
        open();
        loginAs(email, password);
    }

    public void loginAs(String email, String password) {
        page.fill(EMAIL_INPUT, email);
        page.fill(PASSWORD_INPUT, password);
        page.click(SIGN_IN_BUTTON);
    }

    // Logged in once the profile icon is back
    public void waitForPortal() {
        page.locator(PROFILE_BUTTON).waitFor();
    }
}