package WebFunctionalTests.AdminPortal;

import init.BaseRunner;
import pages.WebPages.adminPortalPages.MenuManagementPage;
import pages.WebPages.adminPortalPages.RestaurantLoginPage;
import utils.CategoryData;
import utils.GoogleSheetsUtil;
import utils.Steps;
import org.testng.annotations.Test;

public class AddCategoryTest extends BaseRunner {

    public AddCategoryTest() {
        super(Portal.ADMIN);
    }

    @Test
    public void addCategory() {
        RestaurantLoginPage restaurantLogin = new RestaurantLoginPage(page);
        MenuManagementPage menu = new MenuManagementPage(page);

        GoogleSheetsUtil sheet = GoogleSheetsUtil.getInstance();
        GoogleSheetsUtil.RestaurantCredential restaurant = sheet.lastCredential();   // the last restaurant in the sheet
        CategoryData category = nextCategory();
        System.out.println("Restaurant: " + restaurant.email() + " | Category: " + category.nameEn());

        // Straight to the restaurant login, no admin login
        Steps.run("Login as the last created restaurant",
                () -> restaurantLogin.openAndLoginAs(restaurant.email(), restaurant.password()));
        Steps.run("Wait for the restaurant portal", restaurantLogin::waitForPortal);

        createCategory(Steps::run, menu, category);

        // Saved only after the category was created
        Steps.run("Save category to the sheet", () -> sheet.saveCategory(restaurant.row(), category.nameEn()));
    }
}