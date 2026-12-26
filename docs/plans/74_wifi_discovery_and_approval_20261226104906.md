# Android MCP: find the phone by scanning, approve once

**Goal:** install the plugin, tap Allow once on the phone, and never enter an address or token.

**Test first (I stop and tell you if it fails)**
- Does the Redmi answer a Wi-Fi scan with its screen off for 30 minutes?

**Phone app** (your fork, new branch on top of `feat/learned-actions`)
- **Wi-Fi only:** the server uses the phone's current Wi-Fi address. It restarts when the address changes and waits when there is no Wi-Fi.
- **Settings:** Localhost, Network and Specific IP are removed. "Binding address" only shows `Wi-Fi only (192.168.0.102)`. The adb setting for it goes too.
- This also ends access over a VPN such as Tailscale. The internet tunnels keep working. Automated tests keep a test-only override.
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
- If the phone doesn't answer the scan, it tries the last address that worked.
- Tool names no longer contain the device name: `run_action`, not `android_redmi_run_action`.

**Checklist**
- [ ] Screen-off scan test
- [ ] App: Wi-Fi only, settings, notification with Stop
- [ ] App: announcement, device name, HTTPS, approval
- [ ] Plugin script, with tests for a fake phone, a changed address and several phones
- [ ] Full checks and docs, then push both branches and open the plugin's pull request
- [ ] Install on the Redmi. Test approval, Stop, a rename, a changed address and the Automate action
- [ ] After you merge: update the plugin, then remove the old `android-redmi` entry and the old token
