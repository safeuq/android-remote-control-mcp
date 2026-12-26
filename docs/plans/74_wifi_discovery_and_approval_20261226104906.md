# Android MCP: find the phone by scanning, approve once

**Goal:** install the plugin, tap Allow once on the phone, and never enter an address or token.

**Test first (I stop and tell you if it fails)**
- Does the Redmi answer a Wi-Fi scan with its screen off for 30 minutes?

**Phone app** (your fork, new branch on top of `feat/learned-actions`)
- **Networks:** connections that arrive over mobile data are always refused, before anything is read. Everything else is allowed: Wi-Fi, hotspot, tethering, VPN such as Tailscale.
- The server listens all the time and isn't tied to one address, so a changed address or a Wi-Fi drop doesn't stop it.
- **Settings:** Localhost, Network and Specific IP are removed. "Binding address" only shows where the phone can be reached now, e.g. `192.168.0.102`. The adb setting for it goes too.
- The app's internet tunnels keep working.
- **Announcement:** the phone announces its device name, a permanent ID and its port, only while the server runs.
- **Device name:** you can rename the device in Settings → General. It starts as the phone's model. The new name shows up in scans, and approvals stay valid because they are tied to the permanent ID, not the name.
- **HTTPS always on**, with the app's own certificate.
- **Approval:** the phone shows the computer's name and a 6-digit code, with Allow and Deny. The code comes from the certificate and random numbers from both sides, so a fake phone can't prepare a match.
- Each computer gets its own token. Approved computers are listed under Settings → Access, where you can remove them.
- **Notification:** shown while the server runs, with the address and a **Stop** button. After Stop, the server stays off until you start it.
- The app isn't allowed to show notifications on the Redmi yet, so I would allow that over adb.

**Plugin** (`ai-tools`, new pull request)
- A Python script without extra packages scans, connects and passes the tools through. It replaces the address and token settings.
- One phone: connects by itself. Several: Claude lists them, you choose, and it remembers.
- It checks the phone's certificate before sending the token. If that changed, it sends nothing and asks for approval again.
- If the phone doesn't answer the scan, it tries the last address that worked, then the phone's VPN address. The phone tells the plugin that address while connected, so Tailscale works away from home without typing anything.
- Tool names no longer contain the device name: `run_action`, not `android_redmi_run_action`.

**Checklist**
- [ ] Screen-off scan test
- [ ] App: refuse mobile data (with tests for each kind of network), settings, notification with Stop
- [ ] App: announcement, device name, HTTPS, approval
- [ ] Plugin script, with tests for a fake phone, a changed address and several phones
- [ ] Full checks and docs, then push both branches and open the plugin's pull request
- [ ] Install on the Redmi. Test approval, Stop, a rename, a changed address and the Automate action
- [ ] After you merge: update the plugin, then remove the old `android-redmi` entry and the old token
