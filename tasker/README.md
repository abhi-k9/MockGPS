# Tasker integration

Use one serialized Tasker task per credential. The [version 3 API](../docs/AUTOMATION.md) describes commands, delay, approval and recovery. Manual confirmation is the default. For unattended starts, prepare the session in MockGPS while it is visible and choose **Allow simulation**. After a reboot or process restart, reopen MockGPS and send fresh observations.

This sample uses `sendBroadcast`. It cannot read an acknowledgement or the state returned by `status`. For a verified reply, use an [ordered broadcast](../docs/AUTOMATION.md#android-caller-example).

## Configure a single dispatcher

1. In MockGPS, create a credential in **Settings → Integration credentials** with **Read status** and **Submit readiness**. Grant **Force real / keep stopped** if you need `stop`. Copy the credential privately. Set Tasker global `%MockGPSReady` to `0` while configuring.
2. Set `%MockGPSToken` to that credential. For a newly issued credential only, initialize `%MockGpsSeq` to `0`. Keep the existing counter when retaining a credential. Losing the counter requires revoking and reissuing the credential in MockGPS before reseeding. Remove or disable old senders first.
3. Create one Tasker task named **MockGPS Dispatch**. Use collision handling **Abort Existing Task** and avoid Wait or dialog actions. Add a **JavaScriptlet** action containing [dispatch.js](dispatch.js).
4. After that action, continue only if `%mgps_ready` equals `1`. Add a **Java Function** action returning a local `Intent` object from `Intent.parseUri(%mgps_uri, 0)`, then another Java Function calling `CONTEXT.sendBroadcast(Intent)` with that object. Using `parseUri` preserves the required `int` and `long` extras; a sender that converts these fields to strings will be rejected.
5. Set `%MockGPSReady` to `1`. Invoke the dispatcher with **Perform Task**, passing a command in parameter 1. Try `status` and `unknown`, then `stop` if allowed. Open **Settings → Diagnostics** in MockGPS to check the last accepted command and last rejection.

Keep the credential and generated URI out of logs, screenshots, exports and shared backups. Tasker owns storage of its variables; MockGPS cannot protect another application's backup files. Revoke the credential if it may have been disclosed. The sample intentionally does not initialize globals, reset counters, or select a profile context.

## Connect your profiles

Pass the current profile outcome to the same dispatcher.

| Profile outcome | Parameter 1 |
| --- | --- |
| Current context permits a simulation request | `request_simulation` |
| Current context blocks simulation | `pause` |
| Context unavailable, permissions missing, or automation just restarted | `unknown` |
| Explicit user action to remain stopped | `stop` |
| Check delivery in MockGPS diagnostics | `status` |
| Select an approved saved location | `select_preset` (preset UUID in parameter 2) |

For preset selection, grant the credential preset-selection permission and approve the saved location in MockGPS. Copy its ID from Saved locations and pass it as parameter 2. Selection stops injection and clears source agreement; follow it with fresh readiness commands. The dispatcher never accepts raw coordinates.

Derive commands from the current context immediately before dispatch. Do not queue or replay old observations. Reconcile after Tasker startup, device restart or monitoring changes; silence is not permission to simulate. With both intent automation and app shortcuts enabled, every enabled readiness source must agree before a request can proceed. Source observations expire across application recovery.

Gaps in sequence numbers are safe. A reused or decreasing sequence is rejected. The sample clears previous output before reading inputs and stops before counter exhaustion. A failed counter write must abort the task. A status query leaves the counter unchanged.

## Verify on your device

Use the [device checklist](../docs/AUTOMATION.md#check-on-your-device). Confirm Tasker passes the primitive types, serializes calls and stops on a JavaScriptlet error.

The JavaScript has local contract tests (`node scripts/test-tasker-dispatch.cjs`). Import and execution in Tasker require device verification.
