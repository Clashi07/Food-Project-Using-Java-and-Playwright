package WebFunctionalTests.AdminPortal;

import init.BaseRunner;
import utils.ConfigReader;
import pages.WebPages.adminPortalPages.LoginPage;
import utils.SheetScenario;
import org.testng.Assert;
import org.testng.annotations.Test;

public class AdminLoginTest extends BaseRunner {

    public AdminLoginTest() {
        super(Portal.ADMIN);
    }

    @Test
    @SheetScenario(feature = "Login", scenario = "Login with valid admin credentials")
    public void loginWithValidCredentials() {
        LoginPage loginPage = new LoginPage(page);
        loginPage.open();
        loginPage.login(ConfigReader.adminPortalEmail(), ConfigReader.adminPortalPassword());
        Assert.assertTrue(loginPage.isLoggedIn(), "Still on the login page after signing in");
    }
}
