package utils;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Collects, for the test that is running right now, what the customer web flow did: the phone it logged in with,
 * the restaurant, every food added, the promo/coupon state, payment and delivery choices, the order id,
 * and the whole customer-driver chat. The page objects and driver chat call the static methods below as they act.
 *
 * When the test ends, {@link CustomerOrderSheetListener} takes the entry with {@link #take()} and saves it as ONE row
 * in the Google Sheet's "customer_track" tab ({@link #HEADERS} is that row's column order). A test that never touched
 * the customer web (an admin or API test) leaves the entry empty and no row is written - except for a {@link PhasedFlow},
 * which always gets its row, with every phase listed in "Phase Results" and its result in "Phase Status".
 *
 * Per test = per thread: the entry lives in a ThreadLocal, so parallel tests do not mix. Every method here is safe to
 * call from anywhere and never throws - logging must not be able to fail a test.
 */
public final class CustomerOrderLog {

    /**
     * Column order of a NEW "customer_track" tab (the order you arranged in the sheet): when, which test, its phases,
     * who, where, what, promo, chat, which order, did it pass - everything else after.
     *
     * An existing tab keeps whatever order its header row has: GoogleSheetsUtil writes every row BY HEADER NAME, so
     * columns you drag around in the sheet stay where you put them. A name missing from the sheet is inserted right after
     * the column that precedes it here (at the end if the sheet lacks that one too).
     */
    public static final List<String> HEADERS = List.of(
            "Date & Time", "Test", "Phase Results", "Phase Status", "Customer Phone", "Restaurant", "Food Added",
            "Promo / Coupon",
            "Driver Conversation", "Order ID", "Result",
            "Order Notes", "Duration (s)", "Failure Reason");

    /** Column widths in pixels for a new tab, same order as {@link #HEADERS}. */
    public static final List<Integer> WIDTHS = List.of(
            150, 280, 340, 95, 150, 170, 290, 190,
            380, 95, 85,
            220, 85, 320);

    /** Columns with one line per phase that must stay side by side, so their lines are never wrapped. */
    public static final List<String> LINE_PER_PHASE = List.of("Phase Results", "Phase Status");

    /** Zero-based index of the "Result" column in a new tab (it gets the green/red colouring). */
    public static final int RESULT_COLUMN = HEADERS.indexOf("Result");

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_CELL = 4000;

    private static final ThreadLocal<Entry> CURRENT = ThreadLocal.withInitial(Entry::new);

    private CustomerOrderLog() {
    }

    /** What one test did on the customer web. */
    public static final class Entry {
        String phone;
        String restaurant;
        String promo;
        String notes;
        String orderId;
        final List<String> foods = new ArrayList<>();
        final List<String> conversation = new ArrayList<>();

        /** Merges a later phase's entry into this one: newer single values win, foods and chat lines are appended in order. */
        void absorb(Entry later) {
            phone = later.phone != null ? later.phone : phone;
            restaurant = later.restaurant != null ? later.restaurant : restaurant;
            promo = later.promo != null ? later.promo : promo;
            notes = later.notes != null ? later.notes : notes;
            orderId = later.orderId != null ? later.orderId : orderId;
            foods.addAll(later.foods);
            conversation.addAll(later.conversation);
        }

        /** True once anything customer-side was recorded. */
        public boolean hasData() {
            return phone != null || restaurant != null || !foods.isEmpty() || orderId != null || !conversation.isEmpty();
        }
    }

    // ---------- recording (called by the page objects) ----------

    /** The phone number the customer logged in with. */
    public static void phone(String phone) {
        String value = clean(phone);
        if (value != null) {
            CURRENT.get().phone = value;
        }
    }

    /** The restaurant's name as shown on its menu page. Replaces any earlier hint. */
    public static void restaurant(String name) {
        String value = clean(name);
        if (value != null) {
            CURRENT.get().restaurant = value;
        }
    }

    /** A restaurant name known from the search/list click; kept only until the menu page gives the real title. */
    public static void restaurantIfUnknown(String name) {
        if (CURRENT.get().restaurant == null) {
            restaurant(name);
        }
    }

    /** One food added to the cart, with its quantity, chosen size/options and the per-item note. */
    public static void food(String name, int quantity, List<String> options, String instructions) {
        String item = clean(name);
        if (item == null) {
            return;
        }
        StringBuilder line = new StringBuilder().append(Math.max(1, quantity)).append(" x ").append(item);
        if (options != null && !options.isEmpty()) {
            line.append(" (").append(String.join(", ", options)).append(')');
        }
        String note = clean(instructions);
        if (note != null) {
            line.append(" - note: ").append(note);
        }
        CURRENT.get().foods.add(line.toString());
    }

    /** The promo/coupon state seen or chosen on the cart (the latest one wins). */
    public static void promo(String text) {
        String value = clean(text);
        if (value != null) {
            CURRENT.get().promo = value;
        }
    }

    /** The checkout "Delivery Instructions" text. */
    public static void notes(String text) {
        String value = clean(text);
        if (value != null) {
            CURRENT.get().notes = value;
        }
    }

    public static void orderId(String id) {
        String value = clean(id);
        if (value != null) {
            CURRENT.get().orderId = value;
        }
    }

    /** A chat message the customer sent to the driver. */
    public static void customerSaid(String text) {
        chat("Customer", text);
    }

    /** A chat message the driver sent to the customer. */
    public static void driverSaid(String text) {
        chat("Driver", text);
    }

    private static void chat(String who, String text) {
        String value = clean(text);
        if (value != null) {
            CURRENT.get().conversation.add(clock() + " " + who + ": " + value);
        }
    }

    // ---------- reading (called by the listener) ----------

    /** Hands over this thread's entry and starts a fresh one for the next test. */
    public static Entry take() {
        Entry entry = CURRENT.get();
        CURRENT.remove();
        return entry;
    }

    /** The row for one finished test, in {@link #HEADERS} order. Every cell is plain text. */
    public static List<Object> toRow(Entry entry, String testName, String result, List<String> phases,
                                     List<String> phaseStatuses, String failure, long startMillis, long endMillis) {
        Map<String, Object> cells = new HashMap<>();
        cells.put("Date & Time", format(startMillis, DATE_TIME));
        cells.put("Test", testName);
        cells.put("Customer Phone", text(entry.phone));
        cells.put("Restaurant", text(entry.restaurant));
        cells.put("Food Added", cell(String.join("\n", entry.foods)));
        cells.put("Promo / Coupon", text(entry.promo));
        cells.put("Driver Conversation", cell(String.join("\n", entry.conversation)));
        cells.put("Order ID", text(entry.orderId));
        cells.put("Result", result);
        cells.put("Phase Results", cell(String.join("\n", phases)));
        cells.put("Phase Status", cell(String.join("\n", phaseStatuses)));
        cells.put("Order Notes", text(entry.notes));
        cells.put("Duration (s)", String.valueOf(Math.max(0, (endMillis - startMillis) / 1000)));
        cells.put("Failure Reason", cell(failure == null ? "" : failure));

        List<Object> row = new ArrayList<>();
        for (String header : HEADERS) {
            row.add(cells.get(header));
        }
        return row;
    }

    // ---------- helpers ----------

    private static String text(String value) {
        return value == null ? "" : cell(value);
    }

    /** Sheets cells hold 50,000 characters; keep well below that so one long chat cannot fail the whole row. */
    private static String cell(String value) {
        return value.length() <= MAX_CELL ? value : value.substring(0, MAX_CELL) + " ...(cut)";
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.replaceAll("\\s+", " ").trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String clock() {
        return LocalTime.now().format(CLOCK);
    }

    private static String format(long millis, DateTimeFormatter formatter) {
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(formatter);
    }
}
