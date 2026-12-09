# WingRDPad FX

> 📖 日本語版はこちら / For the Japanese version, please see [README.ja.md](./README.ja.md).

A WingRDP-specific Input app with a freely arrangeable pad layout for the LG Wing second screen.

It connects to WingRDP Display over TCP (`127.0.0.1:3390`) using newline-delimited JSON, the same channel as other custom Input clients.

## Features

- **20 × 24 grid layout**: the top two rows are the system row; the remaining 22 × 20 area is the placeable canvas
- **Operation / Settings screens**: editing is only available in Settings; the operation screen is fixed during use
- **Parts**: trackpad (with optional right-edge scroll strip) and freely sized key buttons
- **Key assignments**: up to 3 keys per button (system keys or A–Z / 0–9), sent VN-style with modifier down/up handling
- **Layout presets**: save the current arrangement under a name, switch layouts, and delete layouts
- **JSON backup/sharing**: export/restore **all presets**, or output only the currently selected preset as shareable JSON; files are written/read with Android's file picker, and invalid JSON does not replace current presets
- **WingRDP communication**: sends key/mouse/scroll events and applies `config` values (language, cursor/scroll speed, natural scroll, scroll inertia)
- **Language**: follows the WingRDP Display language setting; English by default, Japanese on Japanese devices

## Controls

### Operation screen

| Area | Behavior |
| --- | --- |
| Status lamp | Green: connected, Red: reconnecting, Gray: connecting |
| Preset | Switch layouts |
| Settings | Open the settings/editor screen |

Key buttons send their assignments when tapped. The trackpad supports 1-finger movement/tap, long-press hold, 2-finger tap/drag scrolling, bottom left/right click buttons, and (for the scroll variant) a right-edge scroll strip.

### Settings screen

Editing happens only here:

- Add parts from the parts list by dragging them onto the canvas
- Move placed parts by dragging; overlapping drops snap to the nearest free position
- Drag a part onto the Add button (which turns into Delete during the drag) to delete it
- Tap the small vertical-dots badge at a key button's top-left to assign up to 3 keys
- Use Preset Edit to save the current layout under a name or delete the selected layout
- **JSON backup**: choose Backup all presets / Restore all presets. The JSON includes every preset, its components/key assignments, and the active preset name. Restore replaces all current presets. Choose a file through the system file picker or copy output from Share selected preset. Share selected preset outputs only the currently selected preset. Both outputs include name/layout info as applicable. Invalid JSON leaves current presets unchanged. **Import shared preset** accepts the share format and adds or overwrites only that named preset while preserving the others.

## Key assignments

Each key button can hold up to three entries. Each entry is either a system key (Enter, Space, Esc, F1–F12, arrows, PageUp/PageDown/Home/End, Ctrl/Shift/Alt, mouse clicks, wheel up/down, etc.) or a single alphanumeric character (`A`–`Z`, `0`–`9`).

Sending follows the WingRDPad VN convention: modifiers go down first, ordinary keys are pressed/released in order, then modifiers are released.

## Installation

1. Download `WingRDPad-FX.apk` from [Releases](https://github.com/KAKURITU-P/WingRDPad-FX/releases/tag/V1.0.0)
2. Install it on your Android device
3. Start WingRDP Display and connect an RDP session
4. Start WingRDPad FX

## Build

Requirements: JDK 17, Android SDK 34.

```powershell
.\gradlew.bat assembleRelease
```

Generated APK: `app\build\outputs\apk\release\WingRDPad-FX.apk`

Distribution builds are signed with the same official release key as WingRDP, using `WINGRDP_RELEASE_*` values in the gitignored `local.properties`.

## Related projects

WingRDPad FX (Vol.2 / FLX UI) is a child project of [WingRDP](https://github.com/KAKURITU-P/WingRDP), the parent project. WingRDP ships the Display app and the official Input app together and defines the input protocol/`config`; this app is a freely arrangeable generic custom Input client that connects over TCP.

Its sister project is [WingRDPad VN](https://github.com/KAKURITU-P/WingRDPad-VN) (Vol.1), a visual-novel-specialized custom Input. Both custom Inputs are developed and released independently of WingRDP releases, while sharing the same official release signing key for distribution builds.

## License

WingRDPad FX is available under the [Apache License 2.0](LICENSE). WingRDP itself is also licensed under the Apache License 2.0 and is treated as a third-party component/license in the notices; see `LICENSE` for both copyright notices.

## Notes

- This app does not work standalone; the WingRDP Display local input server must be running.
- The layout is designed for the LG Wing second screen.
