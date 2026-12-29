# Learned actions

These six tools save a task inside an app as one action, so an agent works out the taps and the typing once and afterwards does the same task, with other values, through a single call of `android_run_action`, without reading the screen at every step. They exist only in this fork.

## Learning an action

1. Call `android_learn_start` with a name, a description, the package of the app and the `parameters`, each with the example value that you are going to use, and the app is restarted at its first screen.
2. Do the task with the [node](node-actions.md), [typing](text-input.md) and key tools, reading the screen as usual, and every one of these calls that succeeds is recorded as a step.
3. Call `android_learn_save` with a selector of a node that is on screen now and that is there only when the task worked, which every later run checks for at the end.

```json
{
  "name": "set_flow_description",
  "description": "Set the description of an Automate flow",
  "package_id": "com.llamalab.automate",
  "parameters": { "flow": "Test flow", "text": "Example description" }
}
```

A step never keeps a `node_id` or a position, since both change with the screen: it keeps a selector that matches that node and no other. A label holding one of the example values comes first, with the value replaced by its parameter, then the selector given in the call, the resource id, the description and the text of the node, and at last the ones of the nodes inside it, and when none of them is unique on screen the call is refused before the node is touched. Example values need at least 3 characters and must all differ, because a shorter or repeated one would be found in labels that have nothing to do with it.

### Opening a file

[`android_open_file`](intents.md#android_open_file) is recorded too, and so is the `android_send_intent` that opens the file it returned. The path can hold a parameter, so one action can open a different file at every run. Call both as usual, and they are saved like this:

```json
[
  {
    "tool": "open_file",
    "arguments": { "path": "Download/{flow}.flo" },
    "output": "file_uri"
  },
  {
    "tool": "send_intent",
    "arguments": {
      "type": "activity",
      "action": "android.intent.action.VIEW",
      "data": "{file_uri}",
      "package": "com.llamalab.automate"
    }
  }
]
```

What the first step returns is kept under the name in `output` for the rest of the run, and takes the place of `{file_uri}` in the second. The names are given by the recording: `file_uri`, then `file_uri_2` for another file. Any other intent is refused while recording, and so is one with `extras`. To repair such an action from the second step on, call `android_open_file` with the same path again to get the URI: it is not recorded twice.

### What is refused

Coordinate gestures, other intents, links, opening or closing apps, the home and recents buttons, clipboard writes, opening a notification, shell commands, SMS and calls are refused while recording, and reading tools work as usual without becoming steps. There is one recording at a time and it takes in the calls of every connected client, while a wrong turn that succeeded is a step too, so drop it with `android_learn_cancel` and start again.

### Steps that are not always needed

An app may show something only at times, such as a warning that asks to accept before it goes on. Learn the action while the app shows it, and name that step in `optional_steps` of `android_learn_save`, by its number, with the option that allows it:

```json
{
  "verify_by": "text",
  "verify_value": "is running",
  "optional_steps": { "4": "accept" }
}
```

`android_list_actions` then gives `accept` in the `options` of the action, and a run does one of three things at that step:

| What the app shows | `accept` | What happens |
|---|---|---|
| The warning | `"true"` | The step is done |
| The warning | Left out or `"false"` | The run stops with an error and the warning stays untouched |
| The screen of the next step | Any | The step is skipped |

The run tells the two screens apart by their nodes, and skips the step only after the node of the next one has been there for about a second without the warning, so a warning that comes up later than that is missed and the following step fails or acts without it. Therefore an optional step and the step after it must each act on a node, and when the optional step is the last one the `verify` node takes the place of the next. Choose an option for a warning only after reading what the warning says.

### The title

Give `android_learn_save` a `title`, such as `Delete a flow`: it is what people see in the Apps tab, while agents keep using the `name`. An action saved without one is shown as `<Untitled>`, and a repair that gives none keeps the title the action had.

## Running an action

`android_run_action` restarts the app at its first screen, so unsaved edits in it are lost, then for each step it waits until the screen is still and exactly one node matches, for up to 10 seconds, and calls the tool that was recorded. It stops at the first step that fails, telling its number and leaving the app on that screen, and it never repeats a step that ran. When all the steps ran but the result is not on screen, read the screen before running it again, because the task may have been done.

### When several nodes match

Two contacts may have the same name, and so may two chats of one of them. Any step can take the number of the match to act on, under a name that you choose in `index_steps` of `android_learn_save`:

```json
{
  "verify_by": "text",
  "verify_value": "Message sent",
  "index_steps": { "2": "which_contact", "5": "which_chat" }
}
```

`android_list_actions` then gives both names in the `indexes` of the action. Leave them out at first: with a single match on screen the step just uses it, and with several it stops before it touches anything, with an error that lists them from the top of the screen down, each row once, with its texts:

```text
2 match, and this step touched nothing. Run the action again with 'which_contact' set to the number of the one you mean. [...]
0: Anna, Work
1: Anna, Family
```

Run the action again with the number among its `arguments`:

```json
{
  "name": "open_chat",
  "arguments": { "contact": "Anna", "chat": "Trip", "which_contact": "1" }
}
```

Only what is on screen is counted, since a run does not scroll, so a match further down the list is not in the error and has no number. The order can change, for example after a row is deleted, so leave the number out again before the next run. A step that scrolls to a node takes no number, and a step saved without a name in `index_steps` stops at several matches too, but cannot be told which one.

To add names to an action that is already saved, open the screen its task ends on, call `android_learn_start` with `from_step` one more than its number of steps, and save it again with `index_steps`: no step is recorded again.

To repair an action after the app changed, call `android_learn_start` with the same `name`, values for all its `parameters` and `from_step`, the number of the step that failed, then do the rest of the task from the screen shown and save it again. With `from_step` 1 the whole action is recorded again, and the old version stays until it is saved. Steps that are kept also keep their option and index, while the ones recorded again lose them, and `android_learn_start` names those so that you can give them in `optional_steps` and `index_steps` again.

A step works only while its tool is turned on in Settings, MCP Tools, and an action never does what the tools it is made of could not do.

## The Apps tab

The Apps tab of the app lists the saved actions under the app each belongs to. Tap an app to open its list, and an action to read its steps, the values it takes and the sign that it worked.

- The switch of an action, or the one of its app for all of them, turns it off for agents: `android_list_actions` leaves it out, and running it, recording it again or deleting it is refused. While an app is off, no new action can be learned in it either.
- An app that is not on the device, such as after an import, shows its package name. Its actions stay saved, and work once the app is installed.
- A long press starts selecting, and a long press on another row adds every row in between. The selected actions can be deleted or exported to one JSON file.
- Import actions, in the menu, shows the actions of such a file to choose from. Those already saved start unselected, since importing replaces them, and everything imported starts switched off, so read the steps before turning it on. A file is refused as a whole when it holds a step that could not have been recorded, such as a shell command.

An exported file holds the same labels and text as a saved action, so read it before giving it to someone else.

## Tools

| Tool | Parameters | Result |
|---|---|---|
| `android_learn_start` | `name`, of lowercase letters, digits and underscores, `description` and `package_id` for a new action, `parameters`, optional, an object of example values, `from_step`, optional, to repair a saved action | A confirmation |
| `android_learn_save` | `verify_by`, one of `text`, `content_desc`, `resource_id` and `class_name`, `verify_value`, matched when contained, ignoring case, `optional_steps`, optional, an object with the option of each step that is not always needed, `index_steps`, optional, an object with the name for the number of the match of each step that may have several, `title`, optional, a short name for people | The recorded steps, by tool and selector criteria |
| `android_learn_cancel` | | A confirmation |
| `android_list_actions` | `package_id`, optional | A JSON array of the actions that are not switched off, with `name`, `title` when there is one, `description`, `package_id`, `parameters` and, when it has some, `options` and `indexes` |
| `android_run_action` | `name`, `arguments`, an object with a value for each parameter and `"true"` or `"false"` for the options, and for the indexes the number of the match to act on, counted from 0, such as `"1"` | A confirmation, or the step that failed and why |
| `android_delete_action` | `name` | A confirmation |

## What is stored

Each action is a JSON file in the private storage of the app, which Android backups leave out, and the names of the actions and apps that are switched off are in a file next to them. It holds labels read from the screen and text typed while learning, with the example values replaced by the parameters, and with [Privacy Mode](../guides/privacy-mode.md) on it holds the real text in place of the placeholders, since those are forgotten when the app restarts, while no tool ever returns it.

Labels are saved as they are on screen, so an action learned in one language of the app does not run in another, and it may need a repair on a device whose layout differs, such as a tablet.
