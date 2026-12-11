package WebFunctionalTests.AdminPortal;

import init.BaseRunner;
import pages.WebPages.adminPortalPages.MenuManagementPage;
import pages.WebPages.adminPortalPages.RestaurantLoginPage;
import utils.GoogleSheetsUtil;
import utils.Steps;
import org.testng.annotations.Test;

public class CreateFoodTest extends BaseRunner {

    public CreateFoodTest() {
        super(Portal.ADMIN);
    }

    @Test
    public void createFood() {
        RestaurantLoginPage restaurantLogin = new RestaurantLoginPage(page);
        MenuManagementPage menu = new MenuManagementPage(page);

        GoogleSheetsUtil sheet = GoogleSheetsUtil.getInstance();
        GoogleSheetsUtil.RestaurantCredential restaurant = sheet.lastCredential();   // the last restaurant in the sheet
        String categoryName = sheet.lastCategoryName(restaurant.row());              // the last category saved for it
        String foodName = nextFoodName();
        System.out.println("Restaurant: " + restaurant.email() + " | Category: " + categoryName + " | Food: " + foodName);

        // Straight to the restaurant login, no admin login
        Steps.run("Login as the last created restaurant",
                () -> restaurantLogin.openAndLoginAs(restaurant.email(), restaurant.password()));
        Steps.run("Wait for the restaurant portal", restaurantLogin::waitForPortal);

        createFood(Steps::run, menu, categoryName, foodName);

        saveLastCreatedRestaurant(restaurant, categoryName, foodName);

        // Saved only after the food was published
        Steps.run("Save food to the sheet", () -> sheet.saveFood(restaurant.row(), foodName));
    }
}