# Intents

These three tools send Android intents, which is how apps start each other's screens and services, so a model can open a settings page, a deep link or an app-specific action directly instead of navigating to it, where `android_send_intent` gives full control over the intent, `android_open_uri` opens a URI the way a tap on a link does, and `android_open_file` gives the URI of a file of the phone, for `android_send_intent` to open it in an app.

## `android_send_intent`

Sends an intent that starts an activity, sends a broadcast or starts a service, which covers opening a specific settings page or triggering an action of an app, and returns `Intent sent successfully: type=<type>, action=<action>`.

| Parameter | Type | Default | Description |
|---|---|---|---|
| `type` | string | | `activity`, `broadcast` or `service` |
| `action` | string | | The intent action, such as `android.intent.action.VIEW` |
| `data` | string | | The data URI of the intent, which can be the one [`android_open_file`](#android_open_file) returned |
| `component` | string | | The target as `package/class`, such as `com.example.app/com.example.app.MyActivity` |
| `package` | string | | The target package, like `am -p`, which lets a broadcast reach a receiver declared in that app's manifest without its class name |
| `extras` | object | | The extras, with their types taken from the JSON values |
| `extras_types` | object | | The type of some extras, by key, as `string`, `int`, `long`, `float`, `double` or `boolean` |
| `flags` | array of strings | | Names of intent flags, such as `FLAG_ACTIVITY_CLEAR_TOP` |

The type of an extra follows its JSON value, so a string becomes a `String`, an integer an `Int`, or a `Long` when it does not fit, a decimal a `Double`, a boolean a `Boolean` and an array of strings a `StringArrayList`, while `extras_types` sets the type of a key explicitly, and an activity always gets `FLAG_ACTIVITY_NEW_TASK` added to the flags it is given.

```json
{ "type": "activity", "action": "android.settings.WIFI_SETTINGS" }
```

```json
{
  "type": "activity",
  "action": "android.intent.action.VIEW",
  "data": "https://example.com",
  "extras": { "referrer": "mcp", "count": 42 },
  "extras_types": { "count": "long" },
  "flags": ["FLAG_ACTIVITY_CLEAR_TOP"]
}
```

```json
{ "type": "broadcast", "action": "com.example.app.ACTION_REFRESH", "package": "com.example.app" }
```

The call fails with invalid params when `type` is missing or unknown, `component` is not in the `package/class` form, a flag or a type in `extras_types` is unknown, or an extra cannot be converted, and with an action failed error when no app handles the intent, Android denies it, or Android refuses to start a service from the background.

Some targets require a permission from the app that sends the intent, such as the clock app, which sets an alarm or a timer (`android.intent.action.SET_ALARM`, `android.intent.action.SET_TIMER`) only for an app that holds `com.android.alarm.permission.SET_ALARM`, which Android Remote Control MCP declares and Android grants at install. When Android denies an intent, the error names the permission the target requires and says what can be done about it: a permission Android grants at install that the app does not declare is likely a bug of the app, to report on its GitHub issues, a permission the user grants that the app holds but the user has not granted can be granted in the app's Settings, Permissions, a permission the app does not request can be asked for on the GitHub issues, and a permission reserved to system apps or to the app that defines it cannot be given to any other app, while a component that is not exported, or a broadcast only the system may send, gets its own error, and any other denial keeps the generic one.

```json
{
  "type": "activity",
  "action": "android.intent.action.SET_ALARM",
  "extras": { "android.intent.extra.alarm.HOUR": 7, "android.intent.extra.alarm.MINUTES": 30, "android.intent.extra.alarm.SKIP_UI": true }
}
```

## `android_open_uri`

Opens a URI with Android's view action, which covers web addresses, `tel:`, `mailto:`, `geo:` and `content://` URIs, deep links and app schemes such as `whatsapp://send?phone=...`, and returns `URI opened successfully: <uri>`.

| Parameter | Type | Default | Description |
|---|---|---|---|
| `uri` | string | | The URI to open |
| `package_name` | string | | The app that must open it, such as `com.android.chrome` |
| `mime_type` | string | | The type of the content, useful with `content://` URIs |

```json
{ "uri": "content://media/external/images/1", "mime_type": "image/jpeg" }
```

The call fails with invalid params when `uri` is missing, and with an action failed error when no app can open the URI or Android denies it, a denial being explained as for `android_send_intent`.

## `android_open_file`

Returns the URI of a file of the shared storage, such as `content://com.danielealbano.androidremotecontrolmcp.sharedfiles/shared/Download/Charge%20alarm.flo`, and opens nothing itself: `android_send_intent` opens the file with that URI as its `data`. It reaches the files outside the [storage locations](files.md) and those another app made too, except the ones under `Android/data` and `Android/obb`, which Android keeps to their own apps. It exists only in this fork.

| Parameter | Type | Default | Description |
|---|---|---|---|
| `path` | string | | The path in the shared storage, such as `Download/report.pdf` |
| `mime_type` | string | by the extension | The type of the file, for an app that opens only its own type, which `android_send_intent` then puts in the intent |

First get the URI:

```json
{ "path": "Download/Charge alarm.flo" }
```

Then send it to the app with `android_send_intent`:

```json
{
  "type": "activity",
  "action": "android.intent.action.VIEW",
  "data": "content://com.danielealbano.androidremotecontrolmcp.sharedfiles/shared/Download/Charge%20alarm.flo",
  "package": "com.llamalab.automate"
}
```

The app gets read access to that file and nothing else. The intent must name it in `package` or `component`, and is refused with a flag that gives more: `FLAG_GRANT_WRITE_URI_PERMISSION`, `FLAG_GRANT_PERSISTABLE_URI_PERMISSION` or `FLAG_GRANT_PREFIX_URI_PERMISSION`. Only a URI that `android_open_file` returned is taken, exactly as it returned it, and only until Android Remote Control MCP restarts, after which the file has to be opened again. With [Privacy Mode](../guides/privacy-mode.md) on, the URI holds the placeholders that were in `path`, and still leads to the real file.

The tool needs Android's All files access, and nobody is asked for it before the tool is used: a call without it opens Android's page for it on the phone, or shows a notification that opens it when the phone is locked, and fails with a permission error that tells which of the two happened, so switch the access on and call the tool again. What that access means for the other tools is in the [security guide](../guides/security.md#all-files-access).

The call fails with invalid params when `path` is missing or the path leaves the shared storage, and with an action failed error when there is no such file.

## Security

`android_send_intent` can start any exported activity, send any broadcast and start any service of the phone, so authentication is what keeps it away from strangers, and since `flags` accepts every intent flag, `FLAG_GRANT_READ_URI_PERMISSION` and `FLAG_GRANT_WRITE_URI_PERMISSION` included, a call can also give the target app temporary access to a URI. The server log keeps only the scheme and the host of the URIs these tools receive, as in `https://example.com/...`, so their paths and queries never end up in the log. The tool refuses the URIs of the files of the app itself, except a URI that `android_open_file` returned, which gives one app one file, for reading only.
