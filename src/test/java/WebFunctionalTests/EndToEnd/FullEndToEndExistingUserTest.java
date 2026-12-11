package WebFunctionalTests.EndToEnd;

import static init.BaseRunner.existingCustomerPhone;

/**
 * The full end-to-end flow of {@link EndToEndTest} (same phases, same dependencies, its own customer_track row) with an
 * existing customer.
 */
public class FullEndToEndExistingUserTest extends EndToEndTest {

    @Override
    protected String customerPhone() {
        return existingCustomerPhone();
    }
}
