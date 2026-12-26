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

[`android_open_file`](intents.md#android_open_file) is recorded too, and its path can hold a parameter, so one action can open a different file at every run.

Coordinate gestures, intents, links, opening or closing apps, the home and recents buttons, clipboard writes, opening a notification, shell commands, SMS and calls are refused while recording, and reading tools work as usual without becoming steps. There is one recording at a time and it takes in the calls of every connected client, while a wrong turn that succeeded is a step too, so drop it with `android_learn_cancel` and start again.

## Running an action

`android_run_action` restarts the app at its first screen, so unsaved edits in it are lost, then for each step it waits until the screen is still and exactly one node matches, for up to 10 seconds, and calls the tool that was recorded. It stops at the first step that fails, telling its number and leaving the app on that screen, and it never repeats a step that ran. When all the steps ran but the result is not on screen, read the screen before running it again, because the task may have been done.

To repair an action after the app changed, call `android_learn_start` with the same `name`, values for all its `parameters` and `from_step`, the number of the step that failed, then do the rest of the task from the screen shown and save it again.

A step works only while its tool is turned on in Settings, MCP Tools, and an action never does what the tools it is made of could not do.

## Tools

| Tool | Parameters | Result |
|---|---|---|
| `android_learn_start` | `name`, of lowercase letters, digits and underscores, `description` and `package_id` for a new action, `parameters`, optional, an object of example values, `from_step`, optional, to repair a saved action | A confirmation |
| `android_learn_save` | `verify_by`, one of `text`, `content_desc`, `resource_id` and `class_name`, `verify_value`, matched when contained, ignoring case | The recorded steps, by tool and selector criteria |
| `android_learn_cancel` | | A confirmation |
| `android_list_actions` | `package_id`, optional | A JSON array of actions with `name`, `description`, `package_id` and `parameters` |
| `android_run_action` | `name`, `arguments`, an object with a value for each parameter | A confirmation, or the step that failed and why |
| `android_delete_action` | `name` | A confirmation |

## What is stored

Each action is a JSON file in the private storage of the app, which Android backups leave out. It holds labels read from the screen and text typed while learning, with the example values replaced by the parameters, and with [Privacy Mode](../guides/privacy-mode.md) on it holds the real text in place of the placeholders, since those are forgotten when the app restarts, while no tool ever returns it.

Labels are saved as they are on screen, so an action learned in one language of the app does not run in another, and it may need a repair on a device whose layout differs, such as a tablet.
