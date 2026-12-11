package pages.WebPages.customerPages;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.options.AriaRole;

import java.util.regex.Pattern;

/**
 * "YOUR BASKET" panel — CONFIRMED against the live site (2026-09-15 probe).
 *
 * Unlike the other page objects this isn't a dedicated route: it's a side
 * panel that renders on both the dashboard ("/home") and a restaurant's menu
 * page whenever the cart is non-empty. There is no reachable "/cart" URL —
 * navigating there directly redirects back to "/home" (client-side route
 * guard, not a real page), so this panel must always be read/acted on from
 * whichever page it's currently rendered on.
 *
 * CORRECTED (2026-11-03, live DOM probe - the site now genuinely has TWO separate cart
 * surfaces, confirmed by dumping both independently):
 *   - `<food-app-cart>` - the in-page "YOUR BASKET" panel on the restaurant's own menu page
 *     (desktop-width only, `hidden lg:block`). This is the one with real item-level detail
 *     (name, add-ons, price, qty stepper) - CONFIRMED its empty state now reads "Your cart is
 *     empty" (changed from "Your delivery basket is empty"). isEmpty()/containsItem()/
 *     couponStatus() below read THIS one.
 *   - `<food-app-cart-sidebar>` - a newer "All carts" slide-over overlay (class `cs-panel
 *     cs-open` when open), restaurant-level summary only (name, price, a generic "Add" stepper)
 *     - no item name text anywhere in it, CONFIRMED by dumping its full innerText. A 2026-09-16
 *     probe found this tag permanently `display:none` (a hidden mobile-drawer duplicate back
 *     then); it's since become the real, visible, functioning checkout entry point - CONFIRMED
 *     by clicking its "Go to checkout" button and landing on a working /checkout page with the
 *     correct order summary. proceedToCheckout() below targets this one.
 */
public class CartPage extends BasePage {

    private static final String EMPTY_BASKET_TEXT = "Your cart is empty";
    private static final String SIDEBAR = "food-app-cart";
    // CONFIRMED live (2026-11-03): the checkout button's own visible copy changed at least twice
    // now ("PROCEED TO SECURE CHECKOUT" -> "Continue to Checkout" -> "Go to checkout") -
    // matching its icon component's name instead (an svg icon library identifier, not display
    // copy) so a future wording-only redesign doesn't break this again. Scoped inside the "All
    // carts" overlay tag (not matched page-wide) since nothing else guarantees this icon name is
    // unique elsewhere - see the class javadoc for why this is a different tag from SIDEBAR above.
    private static final String CART_OVERLAY = "food-app-cart-sidebar";
    private static final String CHECKOUT_BUTTON_SELECTOR = CART_OVERLAY + " button:has(lucide-icon[name='ArrowRight'])";

    public CartPage(Page page) {
        super(page);
    }

    private Locator sidebar() {
        return page.locator(SIDEBAR);
    }

    public boolean isEmpty() {
        return sidebar().getByText(EMPTY_BASKET_TEXT).count() > 0;
    }

    public boolean containsItem(String itemName) {
        return sidebar().getByText(itemName).count() > 0;
    }

    // Any button whose name says "checkout" ("Continue to Checkout", "Go to checkout", ...), on either cart surface
    private static final Pattern CHECKOUT_TEXT = Pattern.compile("checkout", Pattern.CASE_INSENSITIVE);

    /**
     * FIXED (2026-11-18, failed E2E run 20261118-152146): the slide-over overlay's checkout button is always in the
     * DOM, but while the overlay is closed it sits off-screen, so a plain `.first().click()` on it retried 61 times
     * ("element is outside of the viewport") and timed out - while the in-page basket right next to it showed a
     * perfectly clickable "Continue to Checkout". Both surfaces are now candidates and the first one the user could
     * actually see and click wins.
     */
    public CheckoutPage proceedToCheckout() {
        reachableCheckoutButton().click();
        page.waitForLoadState();
        return new CheckoutPage(page);
    }

    private Locator reachableCheckoutButton() {
        Locator candidates = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(CHECKOUT_TEXT))
                .or(page.locator(CHECKOUT_BUTTON_SELECTOR));
        long deadline = System.currentTimeMillis() + 15_000;
        do {
            int count = candidates.count();
            for (int i = 0; i < count; i++) {
                if (isOnScreen(candidates.nth(i))) {
                    return candidates.nth(i);
                }
            }
            page.waitForTimeout(250);
        } while (System.currentTimeMillis() < deadline);
        return candidates.first();      // nothing on screen: the click fails with Playwright's own, accurate message
    }

    /** Has a size and sits horizontally inside the window (a closed slide-over is translated past the edge). */
    private static boolean isOnScreen(Locator element) {
        try {
            return Boolean.TRUE.equals(element.evaluate("e => { const r = e.getBoundingClientRect();"
                    + " return r.width > 0 && r.height > 0 && r.right > 0 && r.left < window.innerWidth; }"));
        } catch (PlaywrightException detachedWhileChecking) {
            return false;
        }
    }

    private static final String NO_OFFERS_TEXT = "No offers available for this order";
    private static final String APPLY_COUPON_TOGGLE = "APPLY COUPON";

    /**
     * Read-only: expands the "APPLY COUPON" panel if it's collapsed, reports whether a coupon
     * is already applied or any offer is available, then leaves it alone - never types a promo
     * code or clicks an offer/Apply itself (no confirmed code/offer to apply against, and
     * guessing at that interaction risks corrupting the order total). See
     * AdminCreatedRestaurantOrderLifecycleTest for the caller.
     */
    public String couponStatus() {
        String status = readCouponStatus();
        // short label for the sheet; the long text above stays what the tests see
        utils.CustomerOrderLog.promo(status.startsWith("no coupon applied") ? "None (no offers available)"
                : status.startsWith("coupon panel open") ? "None (no code entered)" : "Unknown");
        return status;
    }

    private String readCouponStatus() {
        boolean alreadyExpanded = page.getByPlaceholder("ENTER PROMO CODE").isVisible()
                || sidebar().getByText(NO_OFFERS_TEXT).isVisible();
        if (!alreadyExpanded) {
            Locator toggle = page.locator(":visible").filter(new Locator.FilterOptions().setHasText(APPLY_COUPON_TOGGLE)).first();
            if (toggle.count() > 0) {
                toggle.click();
                page.waitForTimeout(500);
            }
        }
        if (sidebar().getByText(NO_OFFERS_TEXT).isVisible()) {
            return "no coupon applied (no offers available for this order)";
        }
        if (page.getByPlaceholder("ENTER PROMO CODE").isVisible()) {
            return "coupon panel open, no offer text found (promo code field empty/untouched)";
        }
        return "could not determine coupon panel state";
    }
}
