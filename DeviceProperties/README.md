# DeviceProperties

One file per real phone used over adb (the driver app in the real-driver tests).

| File | Phone |
|---|---|
| `infinix-x6725.properties` | Infinix X6725, Android 15 |

## Use a phone

Set it in `TestData.properties`:

```properties
device.profile=infinix-x6725
```

or for one run only: `mvn test "-Ddevice.profile=<name>" "-DsuiteXmlFile=test-suites/<suite>.xml"`.
An empty value (`-Ddevice.profile=`) uses no profile, so the single attached phone is picked.

Values in the profile win over `TestData.properties`; a `-Dkey=value` option wins over both.

## Add another phone

1. Plug it in with USB debugging on and read its serial with `adb devices`.
2. Copy `infinix-x6725.properties` to `<name>.properties` and change `android.device.name` and `android.platform.version`.
3. Set `device.profile=<name>`.

## Before a real-driver run

- Phone unlocked and screen kept awake (Settings > Developer options > Stay awake).
- Animation scales on (1x), not off.
- Driver app installed and logged in.
