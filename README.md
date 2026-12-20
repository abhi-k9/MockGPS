# MockGPS

An Android location simulator with a map, a persistent foreground notification, and optional automation. Pick a point, start simulation, and stop it whenever you need real location again.

Requires Android 10 or newer. Built with Kotlin, Material Components, and MapLibre. MockGPS preserves Android's mock-location indicators; it does not conceal simulated locations from other apps.

## Get started

1. Download the APK from [Releases](https://github.com/abhi-k9/MockGPS/releases).
2. Enable Android **Developer options**, then select **MockGPS** as the mock location app.
3. Open MockGPS and allow precise location. Allow notifications to see ongoing status and confirmation requests.
4. Select a point on the map or enter coordinates using your keyboard’s decimal separator or a decimal point. Tap **Allow simulation**, then **Start simulation**.
5. Tap **Stop simulation** to return to **Keep stopped** (Force real). This removes the mock providers. A fresh GPS fix may take longer.

Use a separate location client to verify the result. Stop an older simulator before changing which app provides mock locations. Debug and release APKs have different signers and cannot update each other in place.

## Controls

- **Keep stopped** (Force real in widgets and the API) stops simulation, cancels timers and pending requests, and prevents automation from restarting it.
- **Allow simulation** (Auto) permits manual starts and fresh automation requests. A paused integration blocks manual starts. A new pause or unknown observation stops an ordinary session.
- **Temporary override** simulates or stops for a chosen duration. On expiry the app applies any automation updates received during the timer. The **MockGPS timer** Quick Settings tile opens the timer controls. The notification offers −5/+5 minute adjustments when it shows the override countdown.
- The **MockGPS mode** tile switches between Keep stopped and Allow simulation.

Automation is optional and off by default. For [Tasker](tasker/README.md) or another intent sender, configure a private credential. For a compatible launcher or routine host, enable **Settings → App shortcuts** and reopen its action picker. The [automation guide](docs/AUTOMATION.md) explains approval, permissions and recovery.

## Home-screen widgets

Long-press the home screen and choose **Widgets → MockGPS**. Both widgets offer Force real, timer controls and a header that opens the app. **MockGPS compact** shows the last reported status and time. **MockGPS detailed** adds the mode, automation readiness and next deadline. Its adjustment buttons appear when the override expires before any session limit.

Widgets refresh when state changes. Launchers can retain an old report or countdown after a force stop. Check the timestamp and open the app to verify current status. Neither widget shows locations, route data, credentials or integration names.

## Unattended automation and change alerts

**Settings → Unattended automation** is off by default. Enable it explicitly while MockGPS is open to prepare a foreground automation session. In **Allow simulation**, a fresh request from every enabled source can then start simulation after the configured minimum delay without another tap. **Keep stopped** still blocks starts.

The session keeps Android's required ongoing notification even while waiting; no background-location permission is requested. After process death or a device reboot, reopen MockGPS to prepare the session and send fresh requests. The saved setting alone does not mean automation is armed. If the session is unavailable when a delay finishes, the request falls back to manual confirmation.

Choose **Settings → Change alerts** for routine starts and stops: toast (the default for a new installation), notification, both, or neither. Existing choices are preserved. Routine notifications expire after 15 seconds. Errors and required actions have a separate switch under **Quiet notification profile**.

The quiet profile uses toast changes and one compact ongoing status notification with no app badge. **Ongoing status channel settings** opens Android’s controls; choose **Minimize** if your device offers it. Android’s own mock-location notice is controlled by the system and cannot be merged with the app’s notification. Silencing sound alone may leave the status-bar icon visible.

## Saved locations, timers and routes

Open **Saved locations** to save up to 50 named points. Choose a saved name and tap **Use location** to center the map on it. Copying coordinates preserves their full precision even when the screen rounds them to six decimal places. Automation can select only presets approved individually by you, using a credential with preset-selection permission. Separate integration credentials have independent permissions, counters and revocation. See the [API reference](docs/AUTOMATION.md#integration-credentials).

Set **Maximum simulation duration** to switch to **Keep stopped** when a session reaches its limit. The countdown starts with the first confirmed fix. Reconfirming the same duration, request delay or fixed point keeps your current session and pending requests intact. The app distinguishes provider cleanup from observing a fresh non-mock fix in this app; it cannot verify other apps’ cached locations.

Open **Settings → Route playback → Import GPX route** and choose a UTF-8 file. Reopen **Route playback**, enable it and enter a speed in km/h. Tap **Allow simulation**, then **Start route playback**. The map marks the starting point. Selecting a fixed point disables playback, even if you pick the starting point again.

Routes supply altitude and the current heading on each leg. Playback publishes a stationary fix at the final waypoint, then selects **Keep stopped**. Only one continuous track segment or route is accepted (2–2000 points, up to 1 MiB). Importing or enabling playback stops the current session. Start playback separately when ready. Each new session plays from the beginning.

Timers use elapsed time, so changing the clock does not change their duration. Allow **alarms and reminders** for precise expiry during sleep; otherwise Android may deliver expiry late. Before publishing a fix, the service checks elapsed deadlines regardless of alarm delivery. A stopped override may resume late while Android is asleep. Process death, reboot or application replacement cancels interrupted timers and keeps simulation stopped. See [timer behavior](docs/AUTOMATION.md#temporary-overrides).

## Privacy

No account, analytics, remote control server, or background-location permission is required. MockGPS saves selected coordinates, presets, an optional imported route, the last map view and settings locally, with backup and device transfer disabled. The online map uses OpenFreeMap; map requests disclose your network address and requested map area to that service. Genuine fixes stay in memory. Notifications and automation status omit coordinates and credentials. Diagnostic reports contain only bounded, process-local event codes and state; preview the report before sharing it. Labels, coordinates, routes, credentials and device identifiers are excluded.

## Development

To build MockGPS from source, follow the [developer guide](docs/DEVELOPMENT.md). It walks through the first debug build, installing it on an emulator, and running a simulation. The [architecture guide](docs/ARCHITECTURE.md) follows a start request from the button tap to the first accepted location.

For signing and distribution, see [release signing](docs/RELEASING.md). For security reports and the app’s trust boundaries, see [security](SECURITY.md).

Licensed under [GPL-3.0](LICENSE). Derived from [MockGPS2](https://github.com/abhi-k9/MockGPS2) and [BuriXon-code/MockGPS](https://github.com/BuriXon-code/MockGPS). See [attribution](ATTRIBUTION.md).
