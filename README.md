# android_vendor_genie

Genie's own code: everything Genie adds to LineageOS lives here. It is synced
to `vendor/genie` by the [Genie manifest](https://github.com/genie-rom/android),
which has build instructions.

## How it hooks in

LineageOS's `common.mk` inherits `vendor/extra/product.mk` when that file
exists. The manifest copies [`extra/product.mk`](extra/product.mk) there, and it
inherits [`genie.mk`](genie.mk). That pulls Genie into every LineageOS product
without patching LineageOS.

## Layout

| Path | What it is |
|---|---|
| `genie.mk` | Product config: packages, sepolicy, properties, boot animation |
| `extra/product.mk` | The hook LineageOS inherits (copied to `vendor/extra/`) |
| `AgentCore/` | The Genie app (`dev.agent.core`), a privileged system app |
| `agentd/` | Native root daemon in its own SELinux domain: runs allowlisted programs as root for AgentCore over `/dev/socket/agentd` |
| `sepolicy/` | SELinux policy for `agentd` and its socket |
| `bootanimation/` | Genie boot animation, its generator script and source logo |

### AgentCore

- `AssistActivity`: long-press power (Genie holds the assistant role). Records
  speech, transcribes it, and runs the agent.
- `AgentLoop`: the agent loop over the OpenAI Responses API, with tools.
- `RealtimeSession`: the live voice conversation; it hands phone work to
  `AgentLoop` and calls quick tools itself.
- `assets/tools.json`: every tool the models can call, as data. Each entry names
  a primitive and fills in its inputs; adding a tool built from an existing
  primitive needs no Java.
- `tools/`: `Toolbox` (the tools one model may use, and the risk rule),
  `ToolCatalog` (reads `tools.json`), `Template` (fills arguments in).
- `tools/primitives/`: the mechanisms tools are built from: `screen`
  (accessibility: read, tap, type, scroll, back, home, open apps), `intent`,
  `settings`, `shell` (as the system uid, or as root through agentd),
  `camera`, `notifications`, `triggers`.
- `notifications/`: `NotificationListener` records every notification in
  `NotificationLog` (SQLite, one week), so the agent can say what came in.
- `triggers/`: things Genie does later, or when a notification or call comes
  in. `Triggers` matches events on the phone (notifications, `CallWatcher`,
  exact alarms through `TriggerReceiver`) and `TriggerRunner` runs a match's
  task unattended, with only the tools the trigger was given.
- `agentd/AgentdClient`: talks to agentd.
- `Screen`, `GenieAccessibilityService`: read the screen and act on it.
- `Gate`: the confirmation gate. Risky actions (send, pay, book, confirm,
  delete, post) need the user's approval.
- `SettingsActivity`, `QrScanActivity`: API key and model settings; the key can
  be scanned from a QR code.
- `HomeActivity`, `GenieOrbView`: Genie's home screen.
- `mode/`: agent mode and hand mode (`Mode`), the slider that switches to
  hand mode (`ModeSlider`), and the ways back by hand: a Quick Settings tile
  (`AgentModeTile`) and an app icon (`AgentModeActivity`). Agent mode hides the shade and navigation and covers
  apps with the orb (`OrbCover`); hand mode is an ordinary phone with the
  launcher as home. The screen going off returns to agent mode.

The agent uses OpenAI models with the user's own API key, stored on the device.
No key ships with the build.

## Local developer settings

`genie.mk` includes an optional, git-ignored `local.mk` for per-machine
settings, for example a dev phone's adb key:

```make
PRODUCT_ADB_KEYS := vendor/genie/local/adb_keys
```

## License

Apache License 2.0, see [LICENSE](LICENSE).
