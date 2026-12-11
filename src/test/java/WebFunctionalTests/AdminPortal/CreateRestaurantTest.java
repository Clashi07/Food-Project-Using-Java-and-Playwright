package WebFunctionalTests.AdminPortal;

import com.google.gson.JsonObject;
import init.BaseRunner;
import pages.WebPages.adminPortalPages.CreateRestaurantPage;
import pages.WebPages.adminPortalPages.LoginPage;
import utils.GoogleSheetsUtil;
import utils.PerformanceLog;
import utils.RestaurantApi;
import utils.RestaurantData;
import utils.Steps;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.Test;

import java.util.concurrent.atomic.AtomicReference;

public class CreateRestaurantTest extends BaseRunner {

    public CreateRestaurantTest() {
        super(Portal.ADMIN);
    }

    @Test
    public void createRestaurant() {
        PerformanceLog.newRun();

        CreateRestaurantPage createRestaurant = new CreateRestaurantPage(page);
        RestaurantApi restaurantApi = new RestaurantApi(page, playwright);

        Steps.run("Login as admin", () -> new LoginPage(page).loginAsAdmin());
        Steps.run("Switch to Food Project", createRestaurant::switchToFoodApp);
        Steps.run("Open Restaurants list", createRestaurant::openRestaurants);
        Steps.run("Click Add Restaurant", createRestaurant::clickAddRestaurant);

        RestaurantData data = nextRestaurant();

        fillNewRestaurantForm(Steps::run, createRestaurant, data);

        // The new restaurant's ID is in the page address now
        String restaurantId = restaurantApi.waitForRestaurantId();
        System.out.println("Restaurant ID: " + restaurantId);

        // The sheet row also gets the restaurant ID. It is saved even if the ID was not found,
        // so the next run still moves on to the next number.
        Steps.run("Save restaurant to the sheet", () -> GoogleSheetsUtil.getInstance().appendCredential(
                data.name(), data.email(), data.password(), restaurantId == null ? "" : restaurantId));
        Assert.assertNotNull(restaurantId, "Could not read the restaurant ID from the page address after Continue");

        completeRestaurantSetup(Steps::run, createRestaurant);

        // Verify and activate through the APIs
        AtomicReference<JsonObject> saved = new AtomicReference<>();
        Steps.run("Verify restaurant through the API", () -> saved.set(restaurantApi.verifyRestaurant(restaurantId)));
        Steps.run("Activate restaurant through the API", () -> restaurantApi.activateRestaurant(restaurantId));

        // The saved restaurant must match what the bot entered
        assertSavedRestaurant(saved.get(), data);
    }

    // Writes the timing report after the last run
    @AfterClass(alwaysRun = true)
    public void writePerformanceReport() {
        PerformanceLog.writeReport();
    }
}
