# 🍔 Food Project Using Java and Playwright

**Java 17 · Maven · Playwright 1.47 · TestNG 7.10** — one project that drives the whole Food Project platform:
customer web app, restaurant portal, super-admin portal and the driver side (API or the real Android app over adb).

> ### ⚡ Highlights
> - **One project, one `src`** — the old `admin-portal-automation` project is merged in (pages → `src/main/java/pages`, helpers → `src/main/java/utils`, tests → `src/test/java`).
> - **Full end-to-end flow in one test** — admin creates a restaurant → restaurant adds category and food → customer orders → restaurant and driver complete it → restaurant is switched off and suspended. Run it with a **random new customer** or an **existing customer**.
> - **Every customer run is tracked in a Google Sheet** (`customer_track` tab): phone, restaurant, food, promo, driver chat, order id, result, time.
> - **Bring your own settings** — copy `TestData.properties.example` to `TestData.properties` and add your own Google service-account key; neither is stored in the repo (see §4).
> - **Fail-fast by default** — the run stops at the first failure and prints one copy-ready error block. The phased flows (full end-to-end, real driver) instead skip only the phases that depend on the failed one (§5.1).

---

## Contents

1. [Overview](#1-overview)
2. [Quick start](#2-quick-start)
3. [Project structure](#3-project-structure)
4. [Configuration](#4-configuration)
5. [Running tests](#5-running-tests)
6. [Google Sheet tracking](#6-google-sheet-tracking)
7. [Reading the terminal output](#7-reading-the-terminal-output)
8. [Validation flows — the bug-report suite](#8-validation-flows--the-bug-report-suite)
9. [What's real vs. still a stub](#9-whats-real-vs-still-a-stub)
10. [Reports & artifacts](#10-reports--artifacts)
11. [Known flakiness](#11-known-flakiness)
12. [Tools: Codegen and Docker](#12-tools-codegen-and-docker)

---

## 1. Overview

| System | URL | What's automated |
|---|---|---|
| **Customer web app** | `dev-food.example.com` | Login (phone + OTP), search, cart, checkout, order tracking, rider chat |
| **Restaurant portal** (web-restaurant) | `dev-foodadmin.example.com` | Login, Live Orders (accept / ready / cancel / extend prep), menu, discounts, Accepting Orders toggle |
| **Super-admin portal** | `dev-admin.example.com` | Create restaurant (+ category, food), activate / deactivate, suspend |
| **Driver side** | `dev-api.example.com` (API) · real Android app (adb) | Accepted → Arrived → PickedUp → Delivered (+ photo proof), driver chat |

The systems are exercised **together**: a real order flows customer → restaurant → driver in one run.

**Prerequisites**

- Java 17+ and Maven 3.9+
- Playwright's Chromium (one-time install, §2)
- Your own URLs and logins in `TestData.properties` (copy it from `TestData.properties.example`)
- *Only for the real-driver tests:* a USB-attached Android phone with the driver app (`com.example.driver`) and `adb`

---

## 2. Quick start

```bash
# 0. create your settings file, then fill in your own URLs and logins
cp TestData.properties.example TestData.properties

# 1. build once and install the Playwright browser
mvn clean install
mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="install chromium"

# 2. BOTH full end-to-end flows, one after the other (random new customer, then existing customer)
#    = test-suites/0-fullEndToEndAll.xml
mvn test

# only the flow with a RANDOM new customer
mvn test "-DsuiteXmlFile=test-suites/0-fullEndToEnd.xml"

# only the same flow with an EXISTING customer (01700000001)
mvn test "-DsuiteXmlFile=test-suites/0-fullEndToEndExistingUser.xml"
```

> **Always run from the repo root.** Everything (`TestData.properties`, `DataSource/`, `google-credentials.json`, `target/`) is resolved relative to it. In IntelliJ: *Run → Edit Configurations → Working directory* = `$PROJECT_DIR$`.
>
> **PowerShell:** quote every `-D` argument exactly as shown.

Set `headless=false` (in `TestData.properties`) to watch the browser.

---

## 3. Project structure

```
food-project-java-playwright  (ONE Maven project)
│
├── pom.xml                       dependencies + surefire; plain `mvn test` runs 0-fullEndToEndAll.xml, -DsuiteXmlFile= picks another
├── TestData.properties           (not in git) ALL settings: URLs, logins (customer / restaurant / admin), driver token, headless flag,
│                                 Google Sheet id + tabs, upload file names, restaurant API URLs
├── TestData.properties.example   template for the above
├── google-credentials.json       (not in git) your Google service-account key (Sheets logging)
│
├── DataSource/                   CSV test data: riderlist, driverlist, customers, restaurants
├── DeviceProperties/             one .properties file per real phone (serial, driver app); picked by device.profile
├── Docker/                       Dockerfile, docker-compose.yml
├── test-scripts/                 startup-local.sh · startup-jenkins.sh · startup-docker.sh ·
│                                 startup-fullEndToEnd-existing-user.sh
├── test-suites/                  TestNG suite XMLs, one per run type (see §5)
│
├── src/main/java/               everything the tests call (no @Test here)
│   ├── foodAPIs/                backend API clients
│   │   ├── headerManager.java
│   │   ├── authModule/AuthAPI.java            STUB
│   │   ├── orderModule/OrderAPI.java          STUB
│   │   └── driverModule/                      DriverAPI · DriverChat (MQTT) · PlaceholderProofPhotos
│   ├── pages/                   page objects
│   │   ├── MobilePages/DriverFoodApp.java     the real driver Android app over adb
│   │   └── WebPages/
│   │       ├── customerPages/                 Home, Login, RestaurantMenu, Cart, Checkout, OrderTracking
│   │       ├── webrestaurantPages/            WebRestaurantLogin, LiveOrders, AddFoodItem, CreateDiscount,
│   │       │                                  MenuManagement, RestaurantPortal
│   │       └── adminPortalPages/              Food Project super-admin portal
│   │           ├── AdminPortalBasePage / AdminPortalLoginPage / RestaurantsListPage / RestaurantOverviewPage
│   │           └── BasePage / LoginPage / CreateRestaurantPage / MenuManagementPage / RestaurantLoginPage
│   │                                          (the restaurant-creation flow, merged from admin-portal-automation)
│   └── utils/                   helpers
│       ├── ConfigReader                       reads TestData.properties (the only config reader; -Dkey=value wins)
│       ├── Preflight                          fail-fast environment check
│       ├── AdminCreatedRestaurant             hand-off file target/last-created-restaurant.properties
│       ├── RestaurantApi · RestaurantActivationApi · RestaurantData · CategoryData
│       ├── GoogleSheetsUtil · SheetScenario · SheetResultListener · GSheetUpdate (stub)
│       ├── CustomerOrderLog · CustomerOrderSheetListener      customer_track tracking (§6)
│       ├── Steps · PerformanceLog · ExtentReportListener
│       ├── RetryAnalyzer
│       ├── AdbDevice · DriverAppLog · MqttListener · MqttConsoleCapture
│       └── BugReport · BugWatcher · NetworkErrorCapture · ConsoleLogListener
│
├── src/test/java/               the tests
│   ├── init/                    BaseRunner (base class + shared test data and create flows) ·
│   │                            TestRunner (run a suite from code)
│   ├── APITests/                AuthApiTest, DriverCalling, FoodDriverApiCrashTest, FoodRiderApiDiscovery
│   └── WebFunctionalTests/
│       ├── AuthTests/           customer login
│       ├── CustomerJourney/     search → order, item variations
│       ├── EndToEnd/            11 full flows (incl. EndToEndTest + FullEndToEndExistingUserTest)
│       ├── ValidationFlows/     11 negative-path / bug-report tests (§8)
│       ├── WebPortal/           restaurant portal: AddFoodItem, CreateDiscount, Navigation
│       └── AdminPortal/         admin flow: AdminLogin, CreateRestaurant, RestaurantLogin, AddCategory,
│                                CreateFood, CreateTenRestaurants
│
├── resources/                   test resources (set as testResources in pom.xml)
│   ├── META-INF/services/org.testng.ITestNGListener     auto-registered listeners (below)
│   ├── allure.properties        where the Allure raw results go
│   └── files/ · test-images/    upload fixtures (logo, cover, documents, food photos)
│
├── target/                      build output (gitignored); last-created-restaurant.properties lives here
├── allure-reports/              one Allure HTML file per run (not committed)
├── reports/ · bug_results/      Extent reports and bug logs
```

**Auto-registered listeners** (`META-INF/services`, active for every run): `ConsoleLogListener` (timestamped, coloured output + fail-fast) · `SheetResultListener` (Pass/Fail into the *Scenario* tab) · `CustomerOrderSheetListener` (the *customer_track* tab).

**Where do I change…**

| Task | Where |
|---|---|
| A new customer / restaurant / admin page | `src/main/java/pages/WebPages/<area>Pages/` |
| A new helper | `src/main/java/utils/` |
| A new admin-flow test | `src/test/java/WebFunctionalTests/AdminPortal/` (extend `init.BaseRunner`, `super(Portal.ADMIN)`) |
| Any other new test | the matching `WebFunctionalTests/*` folder; for one browser window extend `init.BaseRunner` with `super(Portal.CUSTOMER)` or `super(Portal.RESTAURANT)` |
| **Test data**: customer phones (new / existing), new restaurant, category and food, ready-made restaurants, order texts, map point | `src/test/java/init/BaseRunner.java` |
| The last created restaurant, category and food | global variable `init.BaseRunner.lastRestaurant`: after every create run its values are **written into `BaseRunner.java`** (the `LAST-CREATED` block, so that file shows as changed in git) and into `target/last-created-restaurant.properties`. Saved by the admin suite **and** the end-to-end flows; once suspended it is marked `suspended=true` and the real-driver test asks for a new one |
| The steps that create a restaurant, category or food | `init.BaseRunner` (`fillNewRestaurantForm`, `completeRestaurantSetup`, `createCategory`, `createFood`) |
| URLs, logins (incl. admin), driver token, headless, sheet id, upload files | `TestData.properties` |
| Which tests a run executes | `test-suites/*.xml` |

---

## 4. Configuration

One settings file, one reader. (The old `admin-config.properties` / `AdminConfig` are gone; everything they held is in `TestData.properties`.)

| File | Read by | Holds |
|---|---|---|
| `TestData.properties` (repo root) | `utils.ConfigReader` | customer / restaurant / driver URLs and logins, `test.user.otp`, `existing.user.phone`, delivery coordinates, MQTT broker, **super-admin login** (`admin.portal.*`), **Google Sheet id and tabs**, upload file names, restaurant API URLs, `browser` / `headless` |
| `DeviceProperties/<name>.properties` | `utils.ConfigReader` | the real phone for the real-driver tests; used when `device.profile=<name>`, and wins over `TestData.properties` |
| `google-credentials.json` (repo root) | `utils.GoogleSheetsUtil` | Google service-account key (its path is `google.credentials.path`) |

Any key can be overridden for one run with `-Dkey=value`; the `-D` value wins over the file, for every key.

Key settings in `TestData.properties`:

```properties
base.url=https://dev-food.example.com              # customer web app
restaurant.admin.url=https://dev-foodadmin.example.com
driver.api.base.url=http://dev-api.example.com
driver.auth.token=<JWT>                            # a real driver session token, no "Bearer " prefix
test.user.otp=1234                                 # fixed dev OTP
existing.user.phone=01700000001                    # the customer for the "existing user" flow
admin.portal.url / .email / .password              # the super-admin portal login
google.sheet.id / .scenario.tab / .customer.tab    # Google Sheet used for tracking (see §6)
file.logo / .cover / .doc / .food                  # admin-flow upload files in resources/files
headless=false
```

> ⚠️ **Security note.** `TestData.properties` and `google-credentials.json` are listed in `.gitignore`; never commit them.
> The URLs in this repository are `example.com` placeholders — point them at your own environment.

**Sheet access:** the Google Sheet must be shared (Editor) with the `client_email` inside `google-credentials.json`.

**Fail-fast environment check.** The admin-created-restaurant tests run `utils.Preflight` first and report everything that
is wrong in one numbered list (`[PREFLIGHT] N problem(s) …`). Run it by hand with `java -cp target/classes utils.Preflight`
(or `… utils.Preflight suspend`).

---

## 5. Running tests

Plain `mvn test` runs `0-fullEndToEndAll.xml`: the new-user flow, then the existing-user flow. A failed phase in the
first flow does not stop the second (see §5.1). `0-fullEndToEnd.xml` and `0-fullEndToEndExistingUser.xml` run one alone.

Two equivalent ways to pick one suite (both take a path relative to the repo root):

```bash
# Maven surefire (preferred; the same command everywhere)
mvn test "-DsuiteXmlFile=test-suites/<suite>.xml"

# Through TestRunner
mvn "-Dsuite=test-suites/<suite>.xml" "-Dexec.mainClass=init.TestRunner" "-Dexec.classpathScope=test" exec:java
```

The helper scripts wrap the same thing: `./test-scripts/startup-local.sh [suite]`, `startup-jenkins.sh` (CI, forces headless),
`startup-docker.sh`, and `startup-fullEndToEnd-existing-user.sh [-Dheadless=true] [-Dexisting.user.phone=…]`.

### 5.1 ⭐ Full end-to-end flow (one test, 12 phases)

`EndToEndTest` is one class with 12 phases, run in order in one browser with three windows (admin, restaurant, customer).
A failed phase skips **only the phases that need what it should have produced**; all others still run and the failed one
is reported as failed. The restaurant is still switched off at the end.

| # | Phase | Who | What happens |
|---|---|---|---|
| 1 | `adminCreatesRestaurant` | Admin | logs in, creates the restaurant, verifies and activates it through the APIs |
| 2 | `restaurantAddsCategoryAndFood` | Restaurant | new restaurant logs in, adds a category and a food, Accepting Orders confirmed ON |
| 3 | `customerPlacesOrder` | Customer | logs in, orders the new food with Special + Delivery Instructions |
| 4 | `restaurantAcceptsOrder` | Restaurant | accepts the order into *Preparing* |
| 5 | `driverAcceptsAndArrives` | Driver (API) | accepts and arrives while the restaurant is still preparing |
| 6 | `customerChatsWithDriver` | Customer ↔ Driver | four customer messages, driver replies `ok` |
| 7 | `restaurantMarksReady` | Restaurant | marks *Ready for Pickup* |
| 8 | `customerSeesDriverComing` | Customer ↔ Driver | driver's `I am coming` arrives live in the open chat |
| 9 | `driverPicksUpAndDelivers` | Driver (API) | PickedUp → Delivered with photo proof; both instruction notes checked |
| 10 | `restaurantTurnsAcceptingOrdersOff` | Restaurant | Accepting Orders OFF, re-checked after reload |
| 11 | `activationTurnedOff` | Admin API | restaurant activation turned OFF |
| 12 | `adminSuspendsRestaurant` | Admin | suspends the restaurant from the Food Admin Management portal |

**What each phase needs**

| Phase | Runs only if | So a failure there… |
|---|---|---|
| 1 | – | skips everything that needs the restaurant |
| 2 | restaurant created and activated (1) | skips ordering (3–9) |
| 3 | new food on an open restaurant (2) | skips 4–9; if only the tracking page failed, just the chats (6, 8) |
| 4 | order placed (3) | skips the driver and Ready phases (5–9) |
| 5 | order accepted (4) | skips what needs the driver; chat still runs if the driver accepted |
| 6 chat | driver assigned (5) + tracking page (3) | **stops nothing** |
| 7 | order accepted (4) | skips delivery (9) |
| 8 chat | driver assigned (5) + tracking page (3) | **stops nothing** |
| 9 | driver arrived (5) + order Ready (7) | stops nothing |
| 10 | restaurant logged in (2) | stops nothing |
| 11, 12 | restaurant exists (1) | stops nothing |

Steps no later phase needs (saving rows to the sheet, checking the saved restaurant) are *soft*: the phase carries on and is
marked failed at its end. Every phase appears by name in the **Allure report** (a failed one with its reason as the test's
description). In the Google Sheet the whole test is **one row** of `customer_track`, with every phase's Pass / Fail / Skipped
(§6). A phase summary is printed when the flow ends.

| Run | Suite | Customer |
|---|---|---|
| **Random new user** | `test-suites/0-fullEndToEnd.xml` | a fresh `011` + 8 random digits every run (OTP `1234`) |
| **Existing user** | `test-suites/0-fullEndToEndExistingUser.xml` | `existing.user.phone` (default `01700000001`) |

`FullEndToEndExistingUserTest` extends the main test and only overrides `customerPhone()`, so every fix to the main flow
applies to both. Options: `-Dheadless=true`, `-Dslowmo.ms=400`, `-Dexisting.user.phone=01XXXXXXXXX`.

> **Existing-user caveats.** The backend locks a number after a few logins (*"Too many attempts … wait 24 hours"*), and an
> existing user can carry an old cart, a saved address or past orders. Do not run this one in a loop — note that every plain
> `mvn test` runs it.

### 5.2 Admin flow (create a restaurant, category and food)

| Suite | Tests (in order) |
|---|---|
| `test-suites/adminE2E.xml` | `CreateRestaurantTest` → `RestaurantLoginTest` → `AddCategoryTest` → `CreateFoodTest` (Extent report in `reports/`) |
| `test-suites/adminLogin.xml` | `AdminLoginTest` + `RestaurantLoginTest` |

`CreateFoodTest` writes **`target/last-created-restaurant.properties`** — the hand-off file the "admin-created restaurant"
tests below read (`AdminCreatedRestaurant.latest()`). `mvn clean` deletes it.

### 5.3 Order lifecycle tests (`WebFunctionalTests/EndToEnd/`)

| # | Test class | Flow | Suite |
|---|---|---|---|
| 1 | `OrderLifecycleTest` | customer orders → restaurant accepts and marks Ready → driver Accepted → Arrived → PickedUp → Delivered | `orderLifecycle.xml` |
| 2 | `OrderLifecycleDriverInLoopTest` | driver accepts and arrives **while the restaurant is still Preparing**; Ready comes after | `orderLifecycleDriverInLoop.xml` |
| 3 | `OrderLifecycleChatTest` | as #1 plus **customer ↔ driver chat** (4 customer messages, driver `ok` / `I am coming`) | `orderLifecycleChat.xml` |
| 4 | `RestaurantCancelsFromPreparingAllReasonsTest` | restaurant cancels from Preparing once per cancel reason (4 full cycles) | `restaurantCancelsFromPreparing.xml` |
| 5 | `RestaurantAndDriverSeeCustomerInstructionsTest` | Special Instructions reach the restaurant, Delivery Instructions reach the driver | `customerInstructions.xml` |
| 6 | `AdminCreatedRestaurantOrderLifecycleTest` | creates a restaurant through the admin suite, runs the lifecycle, then Accepting Orders OFF and activation OFF | `adminCreatedRestaurantOrderLifecycle.xml` |
| 7 | `AdminCreatedRestaurantSuspendTest` | suspends the most recently created restaurant from the admin portal | `adminCreatedRestaurantSuspend.xml` |
| 8 | `AdminCreatedRestaurantCreateTest` | step 1 of the "fresh restaurant" chain: runs `adminE2E.xml` as a child Maven process | `adminCreatedRestaurantCreateThenRealDriver.xml` |
| 9 | `AdminCreatedRestaurantRealDriverTest` | orders from the last-created restaurant with the **real driver app** on the phone (adb); 14 phases, same rules as §5.1 | `adminCreatedRestaurantRealDriver.xml` |

Combined suites: `adminCreatedRestaurantOrderThenSuspend.xml` (#6 then #7) and
`adminCreatedRestaurantCreateThenRealDriver.xml` (#8, #9, #7). Run the real-driver suite **before** the suspend suite — a
suspended restaurant cannot take orders.

> The child process runs `mvn test -DsuiteXmlFile=test-suites/adminE2E.xml` **without** `clean` (a `clean` would delete the
> `target/` the parent JVM runs from); the test deletes the stale hand-off file itself first.

### 5.4 Other suites

| Suite | What it does |
|---|---|
| `test-suites/testng.xml` | customer login + search-and-order |
| `test-suites/smoke.xml` | fast customer-only subset |
| `test-suites/webRestaurant.xml` | restaurant-portal smoke: logs in and walks the sidebar tabs |
| `test-suites/validationFlows.xml` | the negative-path / bug-report suite (§8) |

### 5.5 Run options

| Flag | Effect |
|---|---|
| `-Dheadless=true` | no visible browser (full E2E flows and the admin flow; other suites: set `headless` in `TestData.properties`) |
| `-Dslowmo.ms=400` | slow every Playwright action (full E2E flows) |
| `-Dfail.continue=true` | do **not** stop at the first failure (default: the run stops where the problem is; the phased flows of §5.1 never stop the whole run) |
| `-Dtest.retry=true` | retry a failed `@Test` up to 4 times (default: **off**, a failure is printed and the run stops) |
| `-Dexisting.user.phone=…` | the customer for the existing-user flow |
| `-Dcustomer.sheet.enabled=false` | do not write to the `customer_track` tab |
| `-Dmqtt.full=true` · `-Dno.color=true` · `-Dno.unicode=true` | console output options (§7) |

---

## 6. Google Sheet tracking

All sheet work uses **one spreadsheet** (`google.sheet.id` in `TestData.properties`):

| Tab | Written by | Content |
|---|---|---|
| `Scenario` | `SheetResultListener` | Pass / Fail per `@SheetScenario` test |
| `Credentials` | the admin flow | each restaurant created, with its category and food |
| **`customer_track`** | `CustomerOrderSheetListener` | **one row per customer flow** (below) |

### `customer_track` — what each run saves

| Column | Source |
|---|---|
| **Date & Time** | start of the flow |
| **Test** | test class (or `Class.method` for single tests) |
| **Phase Results** | phased flows only, one line per phase: `Phase 01 - Admin creates the restaurant` |
| **Phase Status** | short column next to it, same lines: `✅ Pass` · `❌ Fail` · `⏭️ Skipped` |
| **Customer Phone** | the number entered on the login page |
| **Restaurant** | the menu page title (or the name clicked in search) |
| **Food Added** | one line per add: `1 x Cheese Burger (L) - note: no onions` |
| **Promo / Coupon** | the cart's coupon panel: `None (no offers available)` / `None (no code entered)` |
| **Driver Conversation** | timestamped lines: `11:02:14 Customer: …` / `11:02:15 Driver: ok` |
| **Order ID** | confirmation modal / tracking page |
| **Result** | `Pass` (green) · `Fail` (red) · `Skipped` · `Retry` |
| Order Notes | checkout "Delivery Instructions" |
| Duration (s) | length of the flow |
| Failure Reason | why it failed, for failures. Phased flows: the first failed phase (or set-up step) and its reason |

How it behaves:

- **One row per flow.** A class whose phases depend on each other (the full E2E) is merged into one row written when the class
  finishes; every other test writes its own row. Admin-only and API tests write no row. The phased flows (§5.1, real driver)
  always write their row, even when they break before the customer part.
- **The sheet is the boss of the column order.** Rows are written *by header name*, so columns you drag around stay where you
  put them, a column added by hand stays blank, and a name the code needs but the sheet lacks is inserted after its
  neighbour (or added at the end).
- **Formatting is applied once**, when the tab or a new column is created (bold frozen header, filter, wrapped cells, widths, green/red Result).
  Later changes you make by hand are never overwritten.
- **Safe by design.** A Sheets problem prints `[WARN] Could not save the customer data …` and never fails a test; after three
  failed saves in a row it stops trying for the run. Disable with `-Dcustomer.sheet.enabled=false`.
- **Values are plain text** (phone numbers keep their leading zero).

What it can and cannot capture: promo is the *state* of the coupon panel (no test types a code yet — call
`CustomerOrderLog.promo("CODE")` where one is applied); chat is captured through the page objects, `DriverChat` and the real
driver app, not text typed by hand.

---

## 7. Reading the terminal output

`utils/ConsoleLogListener` prefixes every line with the wall-clock time, a status icon and (in a colour terminal) colour, for every run.

```
[03:23:11 PM] > [TEST] START  OrderLifecycleTest.customerToRestaurantToDriverAcceptance
[03:23:35 PM] + [CUSTOMER] Logged in as 01123773500
[03:23:49 PM] + [CUSTOMER] Order placed: #025-D78
[03:24:22 PM] * [MQTT] <- [CUSTOMER] 025-D78 | Preparing | "Preparing your food"
[03:24:22 PM] + [RESTAURANT] Order #025-D78 accepted and marked Ready for Pickup (uuid=04763188-..., pin=0018)
[03:24:22 PM] + [DRIVER] Order #025-D78 -> Accepted
[03:24:50 PM] + [DRIVER] Order #025-D78 -> Delivered (photo proof uploaded)
[03:24:50 PM] * [MQTT] <- [CUSTOMER] 025-D78 | Completed | "Order Completed"
[03:24:50 PM] [SHEET] Customer data saved to the Google Sheet (OrderLifecycleTest.customerToRestaurantToDriverAcceptance, Pass)
[03:24:50 PM] + [TEST] PASSED OrderLifecycleTest.customerToRestaurantToDriverAcceptance (99.0s)
```

| Prefix | Meaning |
|---|---|
| `[TEST] START / PASSED / FAILED / SKIPPED` | running test (`Class.method`) and duration |
| `[CUSTOMER]` `[RESTAURANT]` `[DRIVER]` `[RESULT]` | test steps (green) |
| `[ADMIN]` · `[ADMIN-API]` | admin-side steps · the activation PATCH, its HTTP status and reply |
| `[MQTT] <- [ROLE] order, status, "title"` | the real MQTT push the customer / restaurant web app received (magenta) |
| `[SHEET]` · `[WARN]` | customer data saved to the sheet · a non-fatal problem |
| `[LOGIN]` · `Retrying …` | slow login / retry notice (yellow) |
| `[FAILED] ===== ERROR LOG … =====` | copy-ready error block with the full cause chain |

MQTT lines come from `utils/MqttConsoleCapture`, which decodes the PUBLISH packets on each page's MQTT WebSocket, so the payload
printed is what the app really received. The driver is API-only (or the phone), so web pages show no driver MQTT lines.

**Error log.** On a failure the listener prints one block with the full cause chain (TestNG/JDK/Maven frames trimmed). Copy
everything between the two markers; the same text is appended to `target/error-log.txt` (`mvn clean` removes it).

Symbols fall back to ASCII when the console is not UTF-8 (`chcp 65001` for `▶ ✔ ✖ ⚠ ›`).

---

## 8. Validation flows — the bug-report suite

`test-suites/validationFlows.xml` (`WebFunctionalTests/ValidationFlows/`) is a separate suite of negative-path tests, each
built by reproducing a real reported issue live first, then locking the observed behaviour into an assertion. Some assert
**correct** behaviour (regression guards); a few assert the **current confirmed bug** on purpose — those are *supposed* to
fail until the product bug is fixed. Screenshot evidence is saved to `target/bug-evidence/` on every run.

```bash
mvn test "-DsuiteXmlFile=test-suites/validationFlows.xml"
```

| Test | Checks | Expected |
|---|---|---|
| `GpsOutsideServiceAreaTest` | GPS far outside Dhaka (Cox's Bazar) tries to order | ✅ blocked with "Restaurant is unavailable" |
| `RestaurantNotAcceptingOrdersTest` | restaurant "Not Accepting Orders" *before* the item is added | ❌ **confirmed bug**: order still places, no warning |
| `MenuItemNotAvailableTest` | item "Not Available" *before* being added | ❌ **confirmed bug**: order still places, no warning |
| `NoValidationMessageOnCheckoutTest` | item added **first**, restaurant offline **after** | ❌ same confirmed bug, different order |
| `RestaurantCancelsOrderTest` | restaurant cancels while the customer's tracking page is open | ✅ reaches the customer live (~8s); also documents a stale "Cancel Order" button |
| `CancelOrderModalBrokenTest` | customer clicks their own "Cancel Order" | ❌ **confirmed bug**: nothing happens (missing Lucide icon crashes the toast) |
| `CartBadgeOnLocationChangeTest` | delivery location changes with an item in the cart | ✅ basket stays anchored, "outside delivery zone" shown; reported badge bug **not** reproduced |
| `RestaurantExtendPrepTimeTest` | restaurant "Need More Time" (+20 min) | ✅ customer's delivery window shifts |
| `DriverCancelBeforeAcceptTest` | unassigned driver cancels | ✅ rejected, 400 "Invalid user" |
| `DriverCancelAfterAcceptTest` / `DriverCancelAfterArrivedTest` | driver cancels after Accepted / Arrived | ✅ allowed, order returns to the pool |

> Four of these are **designed to fail** — the failure *is* the bug report. Don't loosen the assertion; fix the product bug, then update it.

---

## 9. What's real vs. still a stub

**Confirmed against real traffic / real UI (safe to build on)**

- Customer login (phone + OTP), search → cart → checkout → place order, tracking and rider chat (`pages/WebPages/customerPages/*`)
- Restaurant login, Live Orders accept / ready / cancel / extend-prep, pickup PIN (`webrestaurantPages/*`)
- Super-admin: create restaurant, activate / deactivate (`PATCH /services/admin/api/restaurant-activation`), suspend
- `DriverAPI` — every status transition, the photo-proof upload and the delivery PIN, each confirmed by a real capture
- `MqttListener` / `MqttConsoleCapture` — MQTT v5 over WebSocket (`wss://dev-mqtt.example.com/mqtt`), topics and auth derived from the web session

**Still stubs (throw `UnsupportedOperationException`)** — `foodAPIs/authModule/AuthAPI.java`, `foodAPIs/orderModule/OrderAPI.java`, `utils/GSheetUpdate.java`.

**Known UI gap (not a test bug):** the restaurant portal's Dashboard tab renders generic placeholder content.

---

## 10. Reports & artifacts

| What | Where |
|---|---|
| Surefire XML / HTML | `target/surefire-reports` |
| Extent report (customer suites) | `target/ExtentReport/index.html` |
| Extent report (admin flow) | `reports/E2E-Report-<time>.html` |
| Allure report (every run) | `allure-reports/<test names>_<date>_<time>.html` |
| Allure raw results (latest run) | `target/allure-results` |
| Failure screenshots + Playwright traces | `target/test-artifacts` |
| Bug-evidence screenshots | `target/bug-evidence/issueN_*.png` |
| Error log | `target/error-log.txt` |
| Admin-flow step timings | `target/performance/` |

```bash
mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="show-trace target/test-artifacts/<name>_trace.zip"
```

**Allure report.** Built automatically when a run ends, passed or failed; the terminal prints `ALLURE REPORT: <path>`.
It is one HTML file named after the tests that ran, for example
`allure-reports/EndToEnd_FullEndToEndExistingUser_2026-11-30_15-06-14.html` (more than three test classes:
`<first>_and_<n>_more_…`), so open it by double-click. It shows test results, steps, failure screenshots and traces.
The first run downloads the Allure tool into `.allure/` (needs the internet).

```bash
mvn test -Dallure.report=false    # run without building the report
mvn allure:report                 # build it by hand from the latest results (target/allure-report/index.html)
```

---

## 11. Known flakiness

- **Login race (fixed).** `HomePage.openLogin()` waits for the network to settle and `LoginPage.enterOtp()` restarts if the OTP boxes re-render.
- **Slow OTP step under heavy use.** The dev backend's OTP step can time out occasionally (rate limiting or a slow render). The login mechanics are fine; this is transient. A fresh random phone is used per attempt, and `-Dtest.retry=true` retries (off by default).
- **Slow dev portals.** `dev-foodadmin.example.com` sometimes never fires `load` within 30s; `WebRestaurantLogin` and `RestaurantActivationApi` wait for `DOMCONTENTLOADED` (60s) and retry once. A `500` from `POST /services/admin/api/login` is the server, not the credentials — rerun after a minute.
- **Fixed-number login limit.** The existing-user flow reuses one number; the backend's *"wait 24 hours"* limit applies to it.

---

## 12. Tools: Codegen and Docker

Record locators for a screen that isn't covered yet:

```bash
mvn exec:java -Dexec.mainClass=com.microsoft.playwright.CLI -Dexec.args="codegen https://dev-food.example.com"
```

Run the suite in Docker (no local Java / Maven / browsers):

```bash
./test-scripts/startup-docker.sh
# or
cd Docker && docker compose up --build
```
