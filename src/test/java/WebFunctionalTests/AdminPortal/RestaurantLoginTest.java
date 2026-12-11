package WebFunctionalTests.AdminPortal;

import init.BaseRunner;
import pages.WebPages.adminPortalPages.RestaurantLoginPage;
import utils.GoogleSheetsUtil;
import utils.Steps;
import org.testng.annotations.Test;

public class RestaurantLoginTest extends BaseRunner {

    public RestaurantLoginTest() {
        super(Portal.ADMIN);
    }

    @Test
    public void loginWithLastCreatedRestaurant() {
        RestaurantLoginPage restaurantLogin = new RestaurantLoginPage(page);

        // The last restaurant saved in the Credentials tab
        GoogleSheetsUtil.RestaurantCredential restaurant = GoogleSheetsUtil.getInstance().lastCredential();
        System.out.println("Logging in as: " + restaurant.email());

        // Straight to the restaurant login, no admin login
        Steps.run("Login as the last created restaurant",
                () -> restaurantLogin.openAndLoginAs(restaurant.email(), restaurant.password()));
        Steps.run("Wait for the restaurant portal", restaurantLogin::waitForPortal);
    }
}