# WingRDPad FX

> 📖 For the English version, please see [README.md](./README.md).

WingRDP用のInputアプリで、LG Wingセカンドスクリーンで自由に配置をカスタマイズできる汎用パッドです。

WingRDP Displayのローカル入力サーバー（`127.0.0.1:3390`）へTCP接続し、改行区切りJSONでキーやマウス操作を送信します。

## 主な機能

- **20 × 24グリッド配置**: 上2行がシステム行、残り縦22 × 横20が配置可能エリア
- **操作画面／設定画面**: 編集は設定画面でのみ可能。操作画面は使用中に固定
- **部品**: トラックパッド（右端スクロール帯付きも選択可能）と、サイズを選べるキー用ボタン
- **キー割り当て**: 1ボタンにつき最大3キーまで組み合わせて送信可能
- **レイアウトプリセット**: 現在の配置を名前を付けて保存・切替・削除できる
- **WingRDP通信**: キー／マウス／スクロールを送信し、Displayからの `config`（言語、カーソル／スクロール速度、自然スクロール、スクロール慣性）を適用
- **言語**: WingRDP Displayの表示言語設定に従う（日本語端末では日本語、それ以外は英語を既定）

## 操作

### 操作画面

| 場所 | 動作 |
| --- | --- |
| 状態ランプ | 緑: 接続中、赤: 再接続中、グレー: 接続処理中 |
| プリセット | レイアウトを切り替え |
| 設定 | 設定・編集画面を開く |

キー用ボタンをタップすると割り当てが送信されます。トラックパッドは1本指移動／タップ、長押し保持、2本指タップ（右クリック）、2本指ドラッグ（スクロール）、下部左右クリック、右端スクロール帯（帯付きの場合）に対応します。

### 設定画面

編集はここでのみ行います。

- 部品LISTからドラッグして部品を追加（追加中はLISTが半透明になり、裏側にも配置できます）
- 配置済み部品をドラッグで移動（重なった場合は一番近い空き場所へ吸着）
- 部品を「追加」ボタン（ドラッグ中は「削除」表示）へ持っていって離すと削除
- キー部品の左上「⋮」から最大3キーの組み合わせを割り当て
- プリセット編集で現在の配置を名前を付けて保存／選択中の配置を削除

## キー割り当て

各キー用ボタンには最大3つまで設定できます。各項目は特殊キー（Enter、Space、Esc、F1〜F12、矢印、PageUp/PageDown/Home/End、Ctrl/Shift/Alt、左右クリック、ホイール上下など）か、英数字1文字（`A`〜`Z`、`0`〜`9`）です。

送信はWingRDPad VNと同じく「修飾down → 通常キーdown/up → 修飾up」の順序です。

## インストール

1. [Releases](https://github.com/KAKURITU-P/WingRDPad-FX/releases/tag/V1.0.0) から `WingRDPad-FX.apk` をダウンロードします
2. Android端末にインストールします
3. WingRDP Displayを起動し、RDPセッションを接続します
4. WingRDPad FXを起動します

## ビルド

前提: JDK 17、Android SDK 34。

```powershell
.\gradlew.bat assembleRelease
```

生成されるAPK: `app\build\outputs\apk\release\WingRDPad-FX.apk`

配布用ビルドはWingRDPと同じ正規release署名鍵で署名されます。署名情報はGit管理対象外の `local.properties` の `WINGRDP_RELEASE_*` から読み込まれます。

## 姉妹プロジェクト

WingRDPad FX（Vol.2 / FLX UI）は、親プロジェクトである [WingRDP](https://github.com/KAKURITU-P/WingRDP) の子プロジェクトです。WingRDPはDisplayアプリと公式Inputアプリを一緒にリリースし、入力プロトコル／`config` を定義します。本アプリはそれにTCPで接続する、自由に配置をカスタマイズできる汎用カスタムInputです。

姉妹プロジェクトには、ビジュアルノベル専用の [WingRDPad VN](https://github.com/KAKURITU-P/WingRDPad-VN)（Vol.1）があります。どちらのカスタムInputもWingRDP本体のリリースとは独立して開発・リリースされますが、配布ビルドの署名鍵はWingRDPと同じ正規鍵を共用しています。

## ライセンス

WingRDPad FXは [Apache License 2.0](LICENSE) で公開されています。WingRDP自体もApache License 2.0でライセンスされており、ライセンス表記上はサードパーティコンポーネント／サードパーティライセンスとして扱います。両方の著作権表示は `LICENSE` を参照してください。

## 注意事項

- 本アプリ単体では動作しません。WingRDP Display側でローカル入力サーバーが起動している必要があります。
- レイアウトはLG Wingセカンドスクリーンでの利用を想定しています。
