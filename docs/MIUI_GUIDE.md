# Keeping RelayTrax running on a Xiaomi (MIUI) phone

RelayTrax uses only the normal Android mechanisms: a visible notification, a foreground service and a
manifest SMS receiver. It does not use root, accessibility tricks or hidden settings, and it cannot
promise to run forever. MIUI is aggressive about stopping background apps, so a few settings in the
system, which only you can change, make a real difference.

The app shows what it can read under **Settings > Permissions and diagnostics**. Anything the
system does not let an app read is shown as "unknown".

## Settings to check

Names differ a little between MIUI versions. Open **Settings > Apps > Manage apps > RelayTrax**.

1. **Autostart**: turn it on. This lets the app be woken after a restart or by an incoming SMS.
   The app cannot read this switch, so it will always say "unknown".
2. **Battery saver** (or "Battery & performance"): choose **No restrictions** for RelayTrax.
   The app can tell whether battery optimization is on and shows it in diagnostics.
3. **Notifications**: allow them, and keep the "Monitoring status" channel on. If notifications are
   off the app refuses to start monitoring, because the notification is the proof that it is running.
4. **Permissions**: SMS (receive), Call logs, Phone, and, only if you want contact names in call
   summaries, Contacts. If the system shows "Restricted settings", allow them in the app info menu.
5. **Recent apps**: pin RelayTrax in the recent-apps list (a lock icon). Swiping it away or using a
   "clean memory" tool can stop it.

## What to expect

- **Start monitoring** shows the notification first. If the notification is blocked, nothing starts.
- **Stop** is always on the notification and on the dashboard, and works from any state.
- **After a restart** monitoring stays off unless you turned on "Start monitoring after the phone
  restarts" in Settings and monitoring was running before. On Android 15 and later the system does not
  allow a restart to start this kind of service, so the app stays off and says so.
- **Android 14 and later** limit how long this kind of service may run. When the limit is reached
  the service stops and is **not** restarted. SMS notices keep working, because they are delivered by
  the system to the app directly. Call summaries then become delayed: the app checks the call log
  about every 15 minutes and the notification says "partly working".
- **Force-stopping** the app in system settings stops everything until you open it again. That is
  the system's rule and the app does not try to get around it.
- If a message could not be confirmed as delivered, the history says "Needs review" and the app
  never resends it by itself.

## What has and has not been verified

Software tests cover the state machine, the policies, the receivers' parsing rules and the manifest.
**Behaviour on a real phone has not been verified yet**: how long it keeps running with the screen
off, what MIUI does with the settings above, force-stop, restart and the 15-minute call check. Until
that is recorded in `docs/evidence/P08.md`, treat reliability on your phone as unproven and test it
yourself with the synthetic send before relying on it.
