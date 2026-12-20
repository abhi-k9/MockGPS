# Architecture

MockGPS has one Android app module. Pure Kotlin policy and provider interfaces keep the important decisions testable without an emulator; Android adapters own service admission, storage and IPC.

| Boundary | Responsibility |
| --- | --- |
| `MainActivity`, `OverrideActivity`, secondary panels | Visible local consent, map, settings and timer controls. Display intention and observed injection separately. |
| `ControlCenter` | Serialize inputs and effects on the main looper; persist decisions before starting, stopping or scheduling work. Reject stale generations after cleanup. |
| `Policy`, `SourceAgreement` | Determine mode, desired state, source agreement and minimum delay. All configured readiness sources must agree. Safety observations invalidate older Ready evidence. |
| `PendingStart`, `RequestDelivery` | `PendingStart` decides when a request needs cleanup or a delay. `RequestDelivery` cancels stale Android alarms, schedules the next check and posts a confirmation when needed. Repeated Ready observations leave active injection alone. |
| `PolicyStore` | Persist mode, delay, generation, default credential counters and an interrupted-timer marker. Live injection, readiness and alarms require fresh evidence in each process. |
| `OverridePolicy` | Monotonic timed overlay above ordinary readiness. Capture the policy to resume and continue applying source updates underneath. Force real and session limits take priority. |
| `SessionDeadline` | Private alarm and process callback; recheck current elapsed deadlines on delivery. Use optional exact-alarm access when granted, otherwise disclose inexact expiry. |
| `CommandAuth`, `IntegrationClients`, `AutomationShortcuts` | Strict typed requests, revocable capabilities, scopes, durable replay counters and independent one-use shortcut authority. No caller-supplied identity is trusted. |
| `LocationPresets`, `RoutePlayback` | Bounded private data. Presets need individual approval before scoped automation selection. Imported route metadata and document identifiers are discarded. |
| `ProviderEngine`, `AndroidProviderPort` | Journal ownership before provider creation; confirm both providers accepted updates; attempt removal even after partial failure. Preserve uncertain cleanup for recovery. |
| `MockLocationService` | Non-sticky foreground lifetime and serialized fix publication. Check expiry before each update. No idle location polling. |
| `MockGpsWidgets`, `WidgetPresentation` | Two private widget providers render reported state through RemoteViews. Coalesced updates follow policy changes. Immutable PendingIntents use existing private stop/timer receivers or open visible controls; no periodic polling or background start admission. |
| `AutomationAlerts`, `EventHistory` | Optional coordinate-free feedback and bounded process-local event codes. Presentation never determines policy or cleanup success. |

A visible local action admits a location foreground service. Opted-in unattended automation can retain it idle between requests; a timed override can also retain its explicitly admitted session until restoration. Receivers and alarms never recreate a missing service. If restoration cannot use an admitted session, no injection starts. Process death/reboot does not restore injection or pending requests; an interrupted timed override additionally selects Keep stopped.

The policy distinguishes selected mode, desired simulation, service admission, provider readiness, accepted injection and cleanup. None proves that other apps have discarded cached locations. While visible and stopped, the app can observe a fresh non-mock location sample timestamped after cleanup and report that observation separately, without retaining its coordinates.

## When a request is safe to run

`MockGpsReceiver` checks the action and the exact extra types. `CommandAuth` checks the token, observation time and per-credential sequence. `ControlCenter` checks permissions, consumes the counter and combines readiness across enabled sources. A status query consumes no counter. Approval and its wall-clock cutoff are written together. Even a higher sequence from a different sender cannot revive a request observed before or during that consent change.

A stop first invalidates the current generation. Cleanup then attempts both providers. If either removal is uncertain, `PolicySnapshot.afterCleanup` clears any pending start, override and session deadline. A failed write or failed cleanup cannot authorize another start. The next process uses the provider journal for recovery. The replay counter survives damage to unrelated settings. An unreadable counter requires credential rotation.

## Follow a manual start to the first fix

1. In [MainActivity](../app/src/main/java/dev/burixon/mockgps/MainActivity.kt), **Allow simulation** selects Auto. **Start simulation** calls `ControlCenter.manualStart`. In [Policy](../app/src/main/java/dev/burixon/mockgps/core/Policy.kt), the `ManualStart` event records the intent to simulate and assigns a generation to the request.
2. [ControlCenter.begin](../app/src/main/java/dev/burixon/mockgps/ControlCenter.kt) checks activity focus, the selected point, and precise location permission. It cleans up old providers, persists the new start, and passes the generation to the service. If the user taps Stop before Android delivers the intent, the generation check discards that start.
3. [MockLocationService](../app/src/main/java/dev/burixon/mockgps/MockLocationService.kt) promotes itself to the foreground. [ProviderEngine.start](../app/src/main/java/dev/burixon/mockgps/engine/ProviderEngine.kt) records ownership of each provider before asking Android to add and enable it. That record lets the next process clean up after an interruption.
4. The service publishes the first fix to the GPS and network providers. After both accept it, `ControlCenter.serviceInjected` commits the observed state and the screen shows **Simulating location**. **Stop simulation** calls `forceReal`, advances the generation, and removes the owned providers.

## How launcher shortcuts are refreshed

`AutomationShortcuts` keeps consent and one-use tokens on the main looper with `ControlCenter`. Turning shortcuts off or changing unattended approval revokes the old tokens immediately. One worker queries and updates Android’s `ShortcutManager`. App resume and shortcut launches can share a refresh already in progress. A shortcut launch hands the refresh to a private broadcast receiver so Android keeps the process active after the invisible activity finishes.

The worker returns the tokens that Android installed. The main looper saves them only if consent and token use are still at the same revision. If either changed during publication, it discards the reply and refreshes the launcher again. This keeps a saved shortcut from regaining access after revocation. An ordinary resume preserves valid shortcuts and their tokens.

## Follow a route from import to cleanup

1. `MainActivity` opens the document picker and disables the playback menu during import. `RoutePanel` opens the granted content URI on its worker and cancels pending reads on destruction. `GpxRoute.read` limits the stream to 1 MiB before decoding UTF-8. Parsing rejects DTDs and external entities and limits depth, elements and points. `GpxRoute.parse` reads points and their direct elevation elements, then validates the geometry. Extension subtrees count toward the input limits.
2. `RoutePlayback.Import` encodes the points on the worker. The main thread discards the result if the activity has closed. Otherwise it stops the current session and commits the new points with playback disabled and the old speed cleared. When the user confirms a speed, `ControlCenter.enableRoute` reloads the current route, resets readiness, selects Keep stopped and saves the origin and speed in metres per second.
3. `MockLocationService.startInjection` loads one `RoutePlan` for the admitted session. The plan computes cumulative segment distances once. On each tick, `RoutePlan.at` uses elapsed time and a binary search for the first waypoint ahead of the travelled distance. Repeated waypoints have equal distances. The outgoing leg determines the heading at a turn.
4. The service checks session expiry before publishing a fix. When playback reaches the endpoint, it sends a stationary fix at the final altitude to both providers. Successful publication triggers Force real and provider cleanup. Publication failure follows the existing service error path.

## Follow a state change to the UI

`ControlCenter.save` persists the transition, schedules its deadline, then notifies listeners on the main thread. The resumed activities render the snapshot. Only a visible, changing countdown schedules another UI update. Expiry and provider cleanup belong to `SessionDeadline` and the service. The main screen renders source names separately so countdown ticks skip that work. It releases its genuine-location subscription when simulation starts or the activity pauses. The diagnostic preview reads command history on demand. A status query or invalid command updates that history without refreshing the notification, tiles, widgets or activities.

`PolicySnapshot.nextSessionDeadline` selects the earlier of the override and the maximum duration. The session limit wins ties because it selects Keep stopped. `SessionDeadline` keeps the awake-process callback scheduled if Android rejects an alarm and retries registration on the next scheduling request. An explicit End action also checks the limit before restoring a session, since an alarm can arrive late after sleep.

The service rebuilds its ongoing notification only when the visible status or action identity changes. Timer actions carry the override ID so an old button cannot adjust a later timer.

The main screen passes the selected point and injection state to `LocationMap`. Changing the point updates the GeoJSON source. Starting or stopping injection changes the marker color. A style reload reattaches the layers and redraws the current selection even if the point stayed the same.

MapLibre renders HTTPS OpenFreeMap data. [MapRenderer](../app/src/main/java/dev/burixon/mockgps/MapRenderer.kt) selects Vulkan by default. The dual-engine SDK loads one native library for the lifetime of the process, so selection must happen before the first `MapLibre.getInstance` call.

Some Android images advertise Vulkan even when the driver returns zero devices. If Android reports Vulkan 1.0.3 or newer, a [small native check](../app/src/main/jni/vulkan_probe.c) creates a Vulkan instance, counts devices and destroys the instance. If the feature, probe or device is unavailable, the app selects OpenGL and logs one `MAP_OPENGL_*` reason in Logcat and the in-app event history. This check cannot recover from a later driver failure on the render thread. Run the [map rendering test](DEVELOPMENT.md#check-android-17-compatibility) with both engines when updating MapLibre.

Genuine location samples remain in memory and are used while the map is visible. Selected coordinates, presets, route points and map camera settings remain app-private and are excluded from backup and device transfer.
