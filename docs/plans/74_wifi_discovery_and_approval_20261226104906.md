# Android MCP: find the phone by scanning, approve once

**Goal:** install the plugin, tap Allow once on the phone, and never enter an address or token.

**Test first (I stop and tell you if it fails)**
- Does the Redmi answer a Wi-Fi scan with its screen off for 30 minutes?
- Result: asking the whole network at once was answered in 4 of 17 rounds, asking each address directly in 17 of 17. The plugin does both.

**Phone app** (your fork, new branch on top of `feat/learned-actions`)
- **Mobile data:** connections that arrive over it are refused in every option, before anything is read. Wi-Fi, hotspot, tethering and VPN such as Tailscale are allowed.
- With Auto-discovery, the server isn't tied to one address, so a changed address or a Wi-Fi drop doesn't stop it. Specific IP still depends on its address.
- **Binding address** in Settings → General becomes a dropdown with four options:
  - **Auto-discovery** (new, the default for new installs): listens on all networks and announces the phone, so the plugin finds it.
  - **Localhost**, **Network** and **Specific IP**: listen as they do today, with no announcement.
- Below the dropdown it shows where the phone can be reached now, e.g. `192.168.0.102`. The adb setting stays and also accepts `auto_discovery`.
- The app's internet tunnels keep working.
- **Announcement** (Auto-discovery only): the phone announces its device name, a permanent ID and its port, only while the server runs.
- **Device name:** you can rename the device in Settings → General. It starts as the phone's model. The new name shows up in scans, and approvals stay valid because they are tied to the permanent ID, not the name.
- **Device Slug** is hidden with Auto-discovery, because the plugin drops it from the tool names. It stays for the other three options, where it still sets them, e.g. `android_redmi_tap`.
- **HTTPS** is always on with Auto-discovery, with the app's own certificate. The other options keep today's HTTPS switch.
- **Approval:** the phone shows the computer's name and a 6-digit code, with Allow and Deny. The code comes from the certificate and random numbers from both sides, so a fake phone can't prepare a match. It reuses the app's existing approval screen, opened from a notification or from the pending requests card on the Server screen.
- One address on the network can have 3 open requests, so a single device can't block the others.
- Each approved computer gets its own token. They are listed under Settings → Access → **Approved devices**, where you can remove them. Today's shared token and OAuth stay for the other options.
- **Notification:** shown while the server runs, with the address and a **Stop** button. After Stop, the server stays off until you start it.
- The approval request is a notification of its own, not grouped with the running server.
- When the server is started from the app, Android asks to allow notifications.
- With Auto-discovery the shared token is hidden in Connection Info on the Server screen, because approved computers don't use it.
- Switching to Auto-discovery shows today's network warning.

**Plugin** (`ai-tools`, new pull request)
- A Python script without extra packages scans, connects and passes the tools through. It replaces the address and token settings.
- Pairing happens in a Claude session through two MCP tools. `list_devices` scans and shows which phones are paired. `pair_device` asks a phone for approval and returns the 6-digit code at once, so Claude can show it. After Allow, you tell Claude that the codes matched, it calls `pair_device` again, and the phone's tools appear in the session. Nothing is used before that, because a fake phone could approve itself.
- A paired phone connects by itself in later sessions. With several, Claude lists them, you choose, and the plugin remembers.
- It checks the phone's certificate before sending the token. If that changed, it sends nothing and asks for approval again.
- If the phone doesn't answer the scan, it tries the last address that worked, then the phone's VPN address. The phone tells the plugin that address while connected, so Tailscale works away from home without typing anything.
- Tool names no longer contain the device name: `run_action`, not `android_redmi_run_action`.

**Checklist**
- [x] Screen-off scan test
- [x] App: dropdown, refuse mobile data (with tests for each kind of network), notification with Stop
- [x] App: announcement, device name, HTTPS, approval
- [x] Plugin script with `list_devices` and `pair_device`, with tests for a fake phone, a changed address and several phones
- [ ] Full checks and docs, then push both branches and open the plugin's pull request
- [x] Install on the Redmi. Test approval, Stop, a rename, a changed address and the Automate action
- [ ] After you merge: update the plugin, switch the Redmi to Auto-discovery for good, then remove the old `android-redmi` entry and the old token
