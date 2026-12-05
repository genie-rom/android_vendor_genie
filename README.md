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
| `agentd/` | Native agent daemon, started by init as root in its own SELinux domain (early: it starts and idles) |
| `sepolicy/` | SELinux policy for `agentd` |
| `bootanimation/` | Genie boot animation, its generator script and source logo |

### AgentCore

- `AssistActivity`: long-press power (Genie holds the assistant role). Records
  speech, transcribes it, and runs the agent.
- `AgentLoop`: the agent loop over the OpenAI Responses API, with tools.
- `PhoneTools`, `Screen`, `GenieAccessibilityService`: read the screen and act
  on it (tap, type, scroll, back, home, open apps).
- `Gate`: the confirmation gate. Risky actions (send, pay, book, confirm,
  delete, post) need the user's approval.
- `SettingsActivity`, `QrScanActivity`: API key and model settings; the key can
  be scanned from a QR code.
- `HomeActivity`, `GenieOrbView`: Genie's home screen.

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
