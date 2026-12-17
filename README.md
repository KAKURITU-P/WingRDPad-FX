# WingRDPad FX

[日本語](README.ja.md) | [Portal](https://kakuritu-p.github.io/W2IN-Family/)

A WingRDP custom Input app with a freely editable pad layout for the LG Wing second screen. Place trackpad and key buttons on a grid to build a control panel that fits your PC workflow.

- **Good for**: LG Wing + WingRDP users who want to design their own operation panel layout.
- **What you get**: 20x24 grid editor, trackpad/key parts, per-button key assignments, layout presets, and JSON export/import.

## Get started

- **Download**: [Latest release](https://github.com/KAKURITU-P/WingRDPad-FX/releases/latest)
- **Direct download**: [WingRDPad-FX.apk](https://github.com/KAKURITU-P/WingRDPad-FX/releases/latest/download/WingRDPad-FX.apk)
- **Requirements**: LG Wing (swivel mode / second screen) + WingRDP Display
- **License**: Apache License 2.0

Install the APK on your LG Wing and select/start it as the custom Input app from WingRDP Display settings.

## Overview

WingRDPad FX connects to WingRDP Display's local input server (`127.0.0.1:3390`) and sends key/mouse/scroll events as newline-delimited JSON. It provides an editable 20x24 grid layout with trackpad and key-button parts.

<img src="docs/images/native-preview.webp" alt="WingRDPad FX preview" width="320">

*Freely arrangeable pad layout on the LG Wing second screen.*

## Key features

- **20 x 24 grid layout**: top 2 rows are system rows; remaining area is the placeable canvas.
- **Operation / Settings screens**: editing is available in Settings; operation screen is fixed during use.
- **Parts**: trackpad (optional right-edge scroll strip) and freely sized key buttons.
- **Key assignments**: up to 3 keys per button (system keys or A-Z / 0-9), with modifier down/up handling.
- **Layout presets**: save/switch/delete named layouts.
- **JSON backup/sharing**: export/restore all presets, or export only the selected preset; uses Android file picker and rejects invalid JSON.
- **Language**: follows WingRDP Display `config.uiLanguage`.

## Compatibility

| Item | Details |
| --- | --- |
| Device | LG Wing (second screen / swivel mode) |
| Host app | WingRDP Display (custom Input / local TCP input channel) |
| Connection | TCP `127.0.0.1:3390`, newline-delimited JSON |
| Language | Japanese / English (from Display config) |

## Usage

1. Install WingRDPad FX and set it as the custom Input app in WingRDP Display.
2. Open WingRDP and connect; the FX Input appears on the second screen.
3. Use the operation screen for input. Open Settings to edit layout, assign keys, and manage presets/JSON.

## Security and limitations

- **Local TCP channel**: uses WingRDP Display local input server (`127.0.0.1:3390`); local compatibility channel, not an authenticated public interface.
- **Device-specific**: designed for LG Wing second-screen usage with WingRDP.
- **Data import**: invalid JSON import does not replace current presets.

## Related projects

- [WingRDP](https://github.com/KAKURITU-P/WingRDP)
- [WingRDPad VN](https://github.com/KAKURITU-P/WingRDPad-VN)
- [W2In-Pads](https://github.com/KAKURITU-P/W2In-Pads) (W2IN package ports)
- [W2IN Family portal](https://kakuritu-p.github.io/W2IN-Family/)

## Documentation and development

- [LICENSE](LICENSE)

## License and notices

Apache License 2.0. See [LICENSE](LICENSE).
