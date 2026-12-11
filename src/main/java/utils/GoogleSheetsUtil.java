package utils;

import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.sheets.v4.Sheets;
import com.google.api.services.sheets.v4.SheetsScopes;
import com.google.api.services.sheets.v4.model.*;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.GoogleCredentials;

import java.io.FileInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scenario tab:    Feature | Scenario | Results | Is Automated? | Last Checked Time
 * Credentials tab: Name | Email | Password | Created Time | Restaurant ID | Restaurant Category | Restaurant Food
 * customer_track tab: one row per test that used the customer web - columns in CustomerOrderLog.HEADERS
 *                     (created, with its header row, the first time it is needed)
 */
public class GoogleSheetsUtil {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss");
    private static GoogleSheetsUtil instance;

    private final Sheets service;
    private final String spreadsheetId;
    private final String scenarioTab;
    private final String credentialsTab;
    private final String customerTab;
    private boolean customerTabReady;
    private List<String> customerColumns;          // header row of the tab as the sheet has it, set by ensureCustomerTab

    private GoogleSheetsUtil() {
        this.spreadsheetId = ConfigReader.get("google.sheet.id");
        this.scenarioTab = ConfigReader.get("google.sheet.scenario.tab");
        this.credentialsTab = ConfigReader.get("google.sheet.credentials.tab");
        this.customerTab = ConfigReader.get("google.sheet.customer.tab", "customer_track");
        this.service = buildService();
    }

    public static synchronized GoogleSheetsUtil getInstance() {
        if (instance == null) {
            instance = new GoogleSheetsUtil();
        }
        return instance;
    }

    private Sheets buildService() {
        try (FileInputStream in = new FileInputStream(ConfigReader.get("google.credentials.path"))) {
            GoogleCredentials credentials = GoogleCredentials.fromStream(in)
                    .createScoped(Collections.singletonList(SheetsScopes.SPREADSHEETS));
            return new Sheets.Builder(
                    GoogleNetHttpTransport.newTrustedTransport(),
                    GsonFactory.getDefaultInstance(),
                    new HttpCredentialsAdapter(credentials))
                    .setApplicationName("Food-Project-Java-Playwright")
                    .build();
        } catch (IOException | GeneralSecurityException e) {
            throw new RuntimeException("Could not initialise Google Sheets service. Check google-credentials.json", e);
        }
    }

    // ---------- Scenario tab ----------

    /** Updates Results / Is Automated? / Last Checked Time for the matching row, or appends a new row. */
    public void recordResult(String feature, String scenario, String result) {
        List<List<Object>> rows = read(scenarioTab + "!A2:B");
        int sheetRow = -1;
        for (int i = 0; i < rows.size(); i++) {
            List<Object> r = rows.get(i);
            if (r.size() >= 2
                    && feature.equalsIgnoreCase(r.get(0).toString().trim())
                    && scenario.equalsIgnoreCase(r.get(1).toString().trim())) {
                sheetRow = i + 2; // data starts on row 2
                break;
            }
        }
        String now = LocalDateTime.now().format(TIME_FMT);
        if (sheetRow == -1) {
            append(scenarioTab + "!A:E", List.of(feature, scenario, result, "Yes", now));
        } else {
            write(scenarioTab + "!C" + sheetRow + ":E" + sheetRow, List.of(result, "Yes", now));
        }
    }

    // ---------- Credentials tab ----------

    public List<List<Object>> readCredentials() {
        return read(credentialsTab + "!A2:E");
    }

    // The row also holds the restaurant ID (column E)
    public void appendCredential(String name, String email, String password, String restaurantId) {
        append(credentialsTab + "!A:E",
                List.of(name, email, password, LocalDateTime.now().format(TIME_FMT), restaurantId));
    }

    /** Next free bot number, based on the automatedbot<N>@example.com emails already in the Credentials tab. */
    public int nextBotNumber() {
        Pattern pattern = Pattern.compile("^automatedbot(\\d+)@example\\.com$", Pattern.CASE_INSENSITIVE);
        int max = 0;
        for (List<Object> row : readCredentials()) {
            if (row.size() > 1) {
                Matcher m = pattern.matcher(row.get(1).toString().trim());
                if (m.matches()) {
                    max = Math.max(max, Integer.parseInt(m.group(1)));
                }
            }
        }
        return max + 1;
    }

    // One restaurant row from the Credentials tab. It also holds the sheet row
    public record RestaurantCredential(int row, String name, String email, String password, String restaurantId) { }

    // The last restaurant saved in the Credentials tab
    public RestaurantCredential lastCredential() {
        List<List<Object>> rows = readCredentials();
        for (int i = rows.size() - 1; i >= 0; i--) {
            List<Object> row = rows.get(i);
            if (!cell(row, 1).isEmpty() && !cell(row, 2).isEmpty()) {
                // the data starts on sheet row 2, so the sheet row is the index + 2
                return new RestaurantCredential(i + 2, cell(row, 0), cell(row, 1), cell(row, 2), cell(row, 4));
            }
        }
        throw new IllegalStateException("The Credentials tab has no restaurant yet");
    }

    private static String cell(List<Object> row, int index) {
        return index < row.size() ? row.get(index).toString().trim() : "";
    }

    // Next free category number, one more than the highest "Automated Food Burger <N>" in column F
    public int nextCategoryNumber() {
        Pattern pattern = Pattern.compile("Automated Food Burger (\\d+)", Pattern.CASE_INSENSITIVE);
        int max = 0;
        for (List<Object> row : read(credentialsTab + "!F2:F")) {
            if (!row.isEmpty()) {
                Matcher m = pattern.matcher(row.get(0).toString());
                while (m.find()) {
                    max = Math.max(max, Integer.parseInt(m.group(1)));
                }
            }
        }
        return max + 1;
    }

    // Saves the category next to the restaurant's row (column F)
    public void saveCategory(int row, String categoryName) {
        addToCredentialCell("F", row, categoryName);
    }

    // NEW: the last category saved on a restaurant's row (column F). Several are comma separated, so take the last one
    public String lastCategoryName(int row) {
        List<List<Object>> current = read(credentialsTab + "!F" + row);
        String cell = (current.isEmpty() || current.get(0).isEmpty()) ? "" : current.get(0).get(0).toString().trim();
        if (cell.isEmpty()) {
            throw new IllegalStateException("No category saved on sheet row " + row + ". Run the category test first");
        }
        String[] parts = cell.split(",");
        return parts[parts.length - 1].trim();
    }

    // NEW: next free food number, one more than the highest "Cheese Automated Burger <N>" in column G
    public int nextFoodNumber() {
        Pattern pattern = Pattern.compile("Cheese Automated Burger (\\d+)", Pattern.CASE_INSENSITIVE);
        int max = 0;
        for (List<Object> row : read(credentialsTab + "!G2:G")) {
            if (!row.isEmpty()) {
                Matcher m = pattern.matcher(row.get(0).toString());
                while (m.find()) {
                    max = Math.max(max, Integer.parseInt(m.group(1)));
                }
            }
        }
        return max + 1;
    }

    // NEW: saves the food next to the restaurant's row (column G)
    public void saveFood(int row, String foodName) {
        addToCredentialCell("G", row, foodName);
    }

    // Puts text in a column of a restaurant's row. If the cell already has something, the text is added after a comma.
    public void addToCredentialCell(String column, int row, String text) {
        String range = credentialsTab + "!" + column + row;
        List<List<Object>> current = read(range);
        String existing = (current.isEmpty() || current.get(0).isEmpty()) ? "" : current.get(0).get(0).toString().trim();
        write(range, List.of(existing.isEmpty() ? text : existing + ", " + text));
    }

    // ---------- customer_track tab ----------

    /**
     * Adds one row to the customer_track tab. {@code row} is in CustomerOrderLog.HEADERS order; it is written BY HEADER
     * NAME into the column order the sheet has right now, so columns moved around in the sheet stay where they were
     * put, and a column the code does not know (one added by hand) is left blank.
     *
     * Written as plain text (RAW), so a phone number like 01712345678 keeps its leading zero and nothing starting with
     * "=" or "+" is turned into a formula.
     */
    public synchronized void appendCustomerOrder(List<Object> row) {
        ensureCustomerTab();
        List<Object> inSheetOrder = new ArrayList<>();
        for (String column : customerColumns) {
            int known = CustomerOrderLog.HEADERS.indexOf(column);
            inSheetOrder.add(known >= 0 ? row.get(known) : "");
        }
        append(quote(customerTab) + "!A:A", inSheetOrder, "RAW");
    }

    /**
     * Gets the customer_track tab ready, once per run, without writing a data row:
     *  - tab missing, or empty: it is created with the header row (CustomerOrderLog.HEADERS) and formatted;
     *  - tab already there: its header row is read and kept as it is - the sheet is the boss of the column order. Any
     *    header name the code needs but the sheet lacks is inserted after the column that precedes it in
     *    CustomerOrderLog.HEADERS, or added at the end.
     * Formatting is applied only to a new tab or a newly added column, so colours, widths and filters you change by
     * hand are never overwritten.
     */
    public synchronized void ensureCustomerTab() {
        if (customerTabReady) {
            return;
        }
        try {
            prepareCustomerTab(customerTab);
        } catch (IOException e) {
            throw new RuntimeException("Could not prepare the \"" + customerTab + "\" tab in the Google Sheet", e);
        }
        customerTabReady = true;
    }

    private void prepareCustomerTab(String tab) throws IOException {
        Spreadsheet spreadsheet = service.spreadsheets().get(spreadsheetId)
                .setFields("sheets(properties(sheetId,title))").execute();
        Integer sheetId = null;
        if (spreadsheet.getSheets() != null) {
            for (Sheet candidate : spreadsheet.getSheets()) {
                if (tab.equals(candidate.getProperties().getTitle())) {
                    sheetId = candidate.getProperties().getSheetId();
                }
            }
        }
        boolean newTab = sheetId == null;
        if (newTab) {
            Request addTab = new Request().setAddSheet(new AddSheetRequest().setProperties(new SheetProperties().setTitle(tab)));
            BatchUpdateSpreadsheetResponse created = service.spreadsheets().batchUpdate(spreadsheetId,
                    new BatchUpdateSpreadsheetRequest().setRequests(List.of(addTab))).execute();
            sheetId = created.getReplies().get(0).getAddSheet().getProperties().getSheetId();
        }

        List<String> columns = new ArrayList<>();
        if (!newTab) {
            List<List<Object>> headerRow = read(quote(tab) + "!1:1");
            if (!headerRow.isEmpty()) {
                for (Object name : headerRow.get(0)) {
                    columns.add(String.valueOf(name).trim());
                }
            }
        }

        if (columns.isEmpty()) {                                  // new, or empty, tab: the default layout
            columns.addAll(CustomerOrderLog.HEADERS);
            write(quote(tab) + "!A1:" + columnLetter(columns.size()) + "1", new ArrayList<Object>(columns));
            applyCustomerTabLayout(sheetId, columns.size());
        } else {                                                  // existing tab: keep its order, add what is missing
            for (int known = 0; known < CustomerOrderLog.HEADERS.size(); known++) {
                String needed = CustomerOrderLog.HEADERS.get(known);
                if (!columns.contains(needed)) {
                    int before = known == 0 ? -1 : columns.indexOf(CustomerOrderLog.HEADERS.get(known - 1));
                    addCustomerColumn(tab, sheetId, columns, needed, before < 0 ? columns.size() : before + 1);
                }
            }
        }
        customerColumns = columns;
    }

    /** Adds one missing column at the zero-based position, moving the columns from there on to the right. */
    private void addCustomerColumn(String tab, int sheetId, List<String> columns, String name, int position)
            throws IOException {
        List<Request> requests = new ArrayList<>();
        if (position < columns.size()) {
            requests.add(new Request().setInsertDimension(new InsertDimensionRequest().setRange(new DimensionRange()
                    .setSheetId(sheetId).setDimension("COLUMNS").setStartIndex(position).setEndIndex(position + 1))));
        }
        requests.add(columnWidth(sheetId, position, CustomerOrderLog.WIDTHS.get(CustomerOrderLog.HEADERS.indexOf(name))));
        requests.add(headerStyle(sheetId, position, position + 1));
        requests.add(cellStyle(sheetId, position, position + 1, wrapStrategy(name)));
        service.spreadsheets().batchUpdate(spreadsheetId, new BatchUpdateSpreadsheetRequest().setRequests(requests)).execute();
        columns.add(position, name);
        write(quote(tab) + "!" + columnLetter(position + 1) + "1", List.of(name));
    }

    /**
     * First formatting of a new tab: header row dark and bold, first row frozen, a filter on the header, wrapped
     * top-aligned cells, column widths, and the Result column green for Pass and red for Fail.
     */
    private void applyCustomerTabLayout(int sheetId, int columns) throws IOException {
        List<Request> requests = new ArrayList<>();

        requests.add(new Request().setUpdateSheetProperties(new UpdateSheetPropertiesRequest()
                .setProperties(new SheetProperties().setSheetId(sheetId).setGridProperties(new GridProperties().setFrozenRowCount(1)))
                .setFields("gridProperties.frozenRowCount")));

        requests.add(headerStyle(sheetId, 0, columns));
        requests.add(cellStyle(sheetId, 0, columns, "WRAP"));

        for (int column = 0; column < columns; column++) {
            requests.add(columnWidth(sheetId, column, CustomerOrderLog.WIDTHS.get(column)));
            String name = CustomerOrderLog.HEADERS.get(column);
            if (CustomerOrderLog.LINE_PER_PHASE.contains(name)) {
                requests.add(cellStyle(sheetId, column, column + 1, wrapStrategy(name)));
            }
        }

        requests.add(new Request().setSetBasicFilter(new SetBasicFilterRequest().setFilter(new BasicFilter()
                .setRange(new GridRange().setSheetId(sheetId).setStartRowIndex(0).setStartColumnIndex(0).setEndColumnIndex(columns)))));

        requests.add(resultRule(sheetId, "Pass", color(0.85f, 0.94f, 0.85f), color(0.11f, 0.37f, 0.13f), 0));
        requests.add(resultRule(sheetId, "Fail", color(0.96f, 0.80f, 0.80f), color(0.72f, 0.11f, 0.11f), 1));

        service.spreadsheets().batchUpdate(spreadsheetId, new BatchUpdateSpreadsheetRequest().setRequests(requests)).execute();
    }

    /** Dark, bold header cells for the columns from..to (zero-based, to excluded). */
    private static Request headerStyle(int sheetId, int from, int to) {
        return new Request().setRepeatCell(new RepeatCellRequest()
                .setRange(new GridRange().setSheetId(sheetId).setStartRowIndex(0).setEndRowIndex(1)
                        .setStartColumnIndex(from).setEndColumnIndex(to))
                .setCell(new CellData().setUserEnteredFormat(new CellFormat()
                        .setBackgroundColor(color(0.17f, 0.24f, 0.31f))
                        .setTextFormat(new TextFormat().setBold(true).setForegroundColor(color(1f, 1f, 1f)))
                        .setVerticalAlignment("MIDDLE")))
                .setFields("userEnteredFormat(backgroundColor,textFormat,verticalAlignment)"));
    }

    /** Cells are wrapped, except where one line per phase has to stay level with the column next to it. */
    private static String wrapStrategy(String column) {
        return CustomerOrderLog.LINE_PER_PHASE.contains(column) ? "CLIP" : "WRAP";
    }

    /** Top-aligned data cells for the columns from..to (zero-based, to excluded). */
    private static Request cellStyle(int sheetId, int from, int to, String wrap) {
        return new Request().setRepeatCell(new RepeatCellRequest()
                .setRange(new GridRange().setSheetId(sheetId).setStartRowIndex(1).setStartColumnIndex(from).setEndColumnIndex(to))
                .setCell(new CellData().setUserEnteredFormat(new CellFormat()
                        .setWrapStrategy(wrap).setVerticalAlignment("TOP")))
                .setFields("userEnteredFormat(wrapStrategy,verticalAlignment)"));
    }

    private static Request columnWidth(int sheetId, int column, int pixels) {
        return new Request().setUpdateDimensionProperties(new UpdateDimensionPropertiesRequest()
                .setRange(new DimensionRange().setSheetId(sheetId).setDimension("COLUMNS")
                        .setStartIndex(column).setEndIndex(column + 1))
                .setProperties(new DimensionProperties().setPixelSize(pixels))
                .setFields("pixelSize"));
    }

    /** Colours the Result cell when it equals the given text. */
    private static Request resultRule(int sheetId, String equalsText, Color background, Color text, int index) {
        GridRange range = new GridRange().setSheetId(sheetId).setStartRowIndex(1)
                .setStartColumnIndex(CustomerOrderLog.RESULT_COLUMN).setEndColumnIndex(CustomerOrderLog.RESULT_COLUMN + 1);
        ConditionalFormatRule rule = new ConditionalFormatRule()
                .setRanges(List.of(range))
                .setBooleanRule(new BooleanRule()
                        .setCondition(new BooleanCondition().setType("TEXT_EQ")
                                .setValues(List.of(new ConditionValue().setUserEnteredValue(equalsText))))
                        .setFormat(new CellFormat().setBackgroundColor(background)
                                .setTextFormat(new TextFormat().setBold(true).setForegroundColor(text))));
        return new Request().setAddConditionalFormatRule(new AddConditionalFormatRuleRequest().setRule(rule).setIndex(index));
    }

    private static Color color(float red, float green, float blue) {
        return new Color().setRed(red).setGreen(green).setBlue(blue);
    }

    /** A tab name in A1 notation: quoted, so spaces work. */
    private static String quote(String tab) {
        return "'" + tab.replace("'", "''") + "'";
    }

    /** 1 -> A, 26 -> Z, 27 -> AA */
    private static String columnLetter(int number) {
        StringBuilder letters = new StringBuilder();
        for (int n = number; n > 0; n = (n - 1) / 26) {
            letters.insert(0, (char) ('A' + (n - 1) % 26));
        }
        return letters.toString();
    }

    // ---------- Low-level helpers ----------

    private List<List<Object>> read(String range) {
        try {
            ValueRange res = service.spreadsheets().values().get(spreadsheetId, range).execute();
            return res.getValues() == null ? new ArrayList<>() : res.getValues();
        } catch (IOException e) {
            throw new RuntimeException("Failed to read " + range, e);
        }
    }

    private void write(String range, List<Object> row) {
        try {
            ValueRange body = new ValueRange().setValues(List.of(row));
            service.spreadsheets().values().update(spreadsheetId, range, body)
                    .setValueInputOption("USER_ENTERED").execute();
        } catch (IOException e) {
            throw new RuntimeException("Failed to write " + range, e);
        }
    }

    private void append(String range, List<Object> row) {
        append(range, row, "USER_ENTERED");
    }

    private void append(String range, List<Object> row, String valueInputOption) {
        try {
            ValueRange body = new ValueRange().setValues(List.of(row));
            service.spreadsheets().values().append(spreadsheetId, range, body)
                    .setValueInputOption(valueInputOption)
                    .setInsertDataOption("INSERT_ROWS").execute();
        } catch (IOException e) {
            throw new RuntimeException("Failed to append to " + range, e);
        }
    }
}