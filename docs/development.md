# 開発ガイド

subfeed-browserはKotlinとAndroid標準View、GeckoViewで実装しています。ソースを取得し、リポジトリへ移動します。

```sh
git clone https://github.com/miyabisun/subfeed-browser.git
cd subfeed-browser
```

以降のコマンドは、このディレクトリで実行してください。
使い方は[README](../README.md)、アプリ自身の画面の設計は[DESIGN.md](../DESIGN.md)を参照してください。

## 構成

| 場所 | 内容 |
| --- | --- |
| `app/src/main/kotlin/` | アプリ本体。`Route.kt` がアドレスの振り分け（一覧が開くGoogleの窓をアプリの中で開く判断を含む）、`Keep.kt` が一覧のどこまでをYouTubeの上に残すかと、一覧が移ったときに前へ出すかの判断、`Stage.kt` がYouTubeのページからの求め（動画に画面全体を渡す、戻る）の読み取り、`Choices.kt` がページの選択欄の並べ方、`Reload.kt` が開けなかったページを読み込み直す判断、`Pull.kt` が引っ張って読み直してよいかの判断、`PullLayout.kt` がその操作と表示、`Browser.kt` がエンジンと画面（一覧、YouTube、一覧が開いた窓）、`MainActivity.kt` が表示とダイアログ |
| `app/src/main/assets/extension/` | 内蔵の拡張。`feed.js` が一覧との取り決め（動画を開く合図、残す部分の下端と、そこからはみ出して開いた部分の下端の報告）、`stage.js` が電話の横向きで動画に画面全体を渡すかと、動画・コメント欄・印の配置の判断、`invitation.js` がアプリへの誘導だけのダイアログを閉じるかの判断、`handle.js` がアドレスの形（`@%E3%81%82`）のまま出ているチャンネルのハンドルを、読める文字（`@あ`）に戻すかの判断、`youtube.css` がYouTubeから取り除く部分と、戻るの印、電話の横向きの配置、`comments.js` が動画の右の空いた列にコメント欄を開くかの判断と、欄が開いている間にYouTubeがページへ掛ける操作の禁止（`inert`）を外すか戻すかの判断、`pull.js` がプレイヤーの上から始まる指の動きをページの側で引き取る（アプリに引っ張りとして渡さない）かの判断、`youtube.js` が再生の開始、リンクを持たない「アプリを開く」への目印、ロゴを「戻る」に置き換えて押下をアプリへ伝える処理、ハンドルの書き換え、コメント欄を開く操作、プレイヤーの上の指の動きを引き取る操作、電話の横向きの配置と印 |
| `app/src/test/kotlin/` | JVMの単体テスト |
| `app/src/test/js/` | 拡張の判断（`comments.js`・`pull.js`・`stage.js`・`invitation.js`・`handle.js`）のテスト。Node.jsのテストランナーで動かします |
| `app/src/androidTest/` | 端末で動かすテストと、一覧の代わりをするページ（`assets/feed.html`） |
| `gradle/libs.versions.toml` | 依存の版。GeckoViewの版はここだけに書きます |
| `gradle.properties` | アプリの版（`appVersion`） |

YouTubeから取り除く部分を増やすには、`youtube.css` にセレクタを足します。
拡張はアプリの起動のたびに入れ直すので、拡張の `manifest.json` の版を上げる必要はありません。

## ビルドと検証

JDK 17、[Android SDK Command-line Tools](https://developer.android.com/studio#command-tools)、
Node.js 22以降（整形の検査のPrettierと、拡張の判断のテストが使います）を用意します。
Gradle、Android Gradle Plugin、Kotlinの版はリポジトリの設定を使います。SDKの場所に合わせてパスを置き換えてください。

```sh
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
sdkmanager --licenses
sdkmanager 'platforms;android-37.2' 'build-tools;36.0.0' 'platform-tools'
./gradlew verify
```

`verify` は、整形の検査（ktlintとPrettier）、Android lint、単体テスト（JVMとNode.js）、debugビルドをまとめて実行します。
commitの前に通してください。整形は `./gradlew spotlessApply` で直せます。

debugビルドの出力は `app/build/outputs/apk/debug/app-debug.apk`、package IDは `dev.miyabisun.subfeedbrowser` です。
debugビルドでは、ページのコンソール出力がlogcatに出て、Firefoxのリモートデバッグを使えます。

GeckoView 160は、Android Gradle Plugin内蔵のKotlinより新しいkotlin-stdlibと、compileSdk 37.2を求めます。
そのため、ルートの `build.gradle.kts` でKotlinのGradle pluginを上げています。
GeckoViewを上げるときは、求められるKotlinとcompileSdkも確かめてください。

## 端末で動かすテスト

`app/src/androidTest/` のテストは、テストの中に立てたサーバーの擬似の一覧ページを使います。
ページは、本物の一覧が送るのと同じ合図を送るだけです。動画は本物のYouTubeを開くので、端末にネットワーク接続が必要です。
テストはどこにもログインしません。

終了時に、端末からアプリが削除されます。設定やログインも消えるので、普段使うアプリが入った端末では実行しないでください。
PCのエミュレーター（x86_64、Android 16以上）なら、`-Pabi=x86_64` でエンジンを切り替えて実行できます。
複数の端末がつながっているときは、必ず `ANDROID_SERIAL` で対象を指定してください。指定しないと、すべての端末で実行されます。

```sh
ANDROID_SERIAL=emulator-5554 ./gradlew -Pabi=x86_64 :app:connectedDebugAndroidTest
```

arm64の実機では `-Pabi` を付けません。配布するAPKもarm64だけです。

確かめる内容は次のとおりです。

- 一覧の合図で動画を開き、戻ると一覧が読み込み直されず、同じ位置にあること。繰り返せること。
- 一覧が目印を付けたヘッダーの下にYouTubeの画面が出て、ヘッダーの高さが変わると追従し、目印が無くなると全面に出ること。
  ヘッダーの下にメニューが開くと、その下端までYouTubeの画面が下がり、閉じると戻ること。
- ヘッダーへの本物のタッチが一覧のページに届き、YouTubeの画面は閉じないこと。一覧が別のアドレスへ移ると、一覧が前に出ること。
- 一覧のページが開くGoogleの窓が、アプリの中の窓で開き、既定のブラウザへ渡らないこと。
  戻るで閉じると元の画面（一覧、または開いていた動画）に戻ること。
- 一覧のページの選択欄を押すと選択肢が出て、選んだ結果がページへ届くこと。選ばずに閉じると元のままなこと。
- 電話の大きさの端末を横向きにすると、動画のページがヘッダーの無い全面に出て、縦へ戻すとヘッダーの下に戻ること
  （電話の大きさの端末でだけ動きます）。
- YouTubeのページの先頭で下へ引くと、同じページを読み直し、戻る先が増えず、ヘッダーが残ること。
  読み進めた位置で引いても読み直さないこと。Googleのログインのページでは読み直さないこと。
- 一覧の画面で下へ引いた操作が一覧のページに届き、アプリが一覧を読み直さないこと。
- YouTubeへの通常のリンクも、YouTubeの画面で開くこと。
- YouTube以外のアドレス、形の違うメッセージ、`intent:`・`vnd.youtube:` のリンクでは何も起きないこと。
- 新しいタブで開くほかのサイトへのリンクが、既定のブラウザへ渡ること。
- 初回にURLを尋ね、開けないアドレスを断ること。
- 一覧に届かないときに、通信の確認の案内、再試行、URLの変更を出すこと。
- 一覧に届かなかった後、届くようになると、アプリへ戻ったときとネットワークが変わったときに、何も押さずに一覧が出ること。
  届かないままなら1回だけ試して、失敗の画面に留まること。届かない一覧は、擬似の一覧を止めて作ります。
- YouTubeの画面で開けなかった動画も同じように読み込み直し、一覧は読み込み直さないこと。
- 表示できている一覧は、アプリへ戻っても、ネットワークが変わっても読み込み直さないこと。
- 一覧のURLを保存すると、同じURLでも読み込み直すこと。

テストは、ネットワークの変化をアプリへ直接知らせます。端末の通信設定は変えません。
本物の切り替えで読み込み直すことは、エミュレーターの機内モードで確かめられます。
ページがキャッシュから出ないよう、`Cache-Control: no-store` を返す一覧を使ってください。

再生が始まること、YouTubeから取り除いた部分、全画面と回転は、実機の画面で確かめます。
引っ張って読み直す操作は、動画のページ、プレイヤーの上（縦向きと、右に列が空く横向き）、Shorts、全画面でも画面で確かめます。
ヘッダーを残す表示は、全画面、縦・横、キーボードを出した状態（YouTubeの検索、Googleのログインの入力欄）も画面で確かめます。
横向きのタブレットの幅の動画のページは、右の列にコメント欄が開くこと、✕で閉じた後は開き直さないこと、
コメント欄の中を下へ引いても読み直さないこと、縦向きでは開かないことを画面で確かめます。
コメント欄が開いたまま、動画の下の高評価・チャンネル登録・「もっと見る」が押せること
（未ログインなら、高評価を押すとログインの案内が出ます）も確かめます。

電話の横向きは、電話の大きさのエミュレーター（1080x2424など）か実機で、動画が高さいっぱいに見切れずに出ること、
帯の印（戻る、高評価、コメント）が動画に重ならないこと、コメントの印でコメント欄が右に開いて閉じること、
コメント欄がスクロールすること、戻るの印で一覧に帰ることを画面で確かめます。
カメラの切り欠きのある端末では、コメント欄を開いたときに動画が切り欠きの帯を避けることも見ます。
YouTubeの左上の「←」と、一覧のメニューを動画の上に開く動きは、縦向きでも確かめます。

動画のタイトルの下のハンドルは、日本語などASCII以外の文字を含むハンドルのチャンネルの動画で、
`@%E3%82…` ではなく読める文字で出ることを画面で確かめます。YouTubeの中で別の動画へ移った後も見ます。

ログイン中のYouTubeは、関連動画の上にチップの帯を持つページを配ります。そのページで、端末を横へ回して縦へ戻した後と、
キーボードを開いて閉じた後に、動画のタイトルがプレイヤーの下に隠れないことを画面で確かめます。
未ログインではこの帯が配られないので、ページのデータ（関連動画の節の `header.relatedChipCloudRenderer`）へ帯を足して確かめます。

## ADBでのインストール

PCへ[Android SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools)を導入し、
端末の開発者向けオプションでUSBデバッグかワイヤレスデバッグを有効にして、PCとつなぎます。
[リリース](https://github.com/miyabisun/subfeed-browser/releases/latest)からAPKと `SHA256SUMS` を同じフォルダーへ保存します。
以下の `X.Y.Z` は取得した版、`DEVICE_SERIAL` は `adb devices -l` で確かめた端末の識別子へ置き換えてください。

```sh
sha256sum -c SHA256SUMS
adb -s DEVICE_SERIAL install -r subfeed-browser-vX.Y.Z.apk
adb -s DEVICE_SERIAL shell am start -n dev.miyabisun.subfeedbrowser/.MainActivity
```

- `SHA256SUMS` の確認と `adb install -r` による更新は、同じリリース鍵で署名されたAPK同士でデータ（ログインと設定）を保ったまま上書きします。
- 普段の端末更新は、アプリ内の設定画面にある **「新バージョンの確認」**（GitHub Releases の最新 APK を SHA-256 検証して `PackageInstaller` で上書き）を使います。

## リリース

リリースの署名済み APK はタグ契機の GitHub Actions（`.github/workflows/release.yml`）でビルドし、GitHub Releases へ公開します。

1. `gradle.properties` の `appVersion` を新しいバージョンへ更新して commit し、`vX.Y.Z` タグを push します。
   `versionCode` は `主×1000000 + 副×1000 + patch` で `appVersion` から自動生成されます。
2. GitHub Actions が専用リリース鍵で署名した `subfeed-browser-vX.Y.Z.apk` と `SHA256SUMS` を検証・生成し、GitHub Release を公開します。

## GeckoView の月次更新

GeckoView の stable バージョンは隔週火曜（および途中のセキュリティ修正）に Mozilla Maven（`https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/maven-metadata.xml`）へ公開されます。

### 1. GitHub Actions による自動更新

`.github/workflows/update-geckoview.yml` が毎月 15 日（12:00 JST / 03:00 UTC、手動起動 `workflow_dispatch` も可）に次を実行します。

1. `scripts/check-geckoview.py --apply --bump-patch --json` で Mozilla Maven の最新 stable を確認し、新しいバージョンがあれば `gradle/libs.versions.toml` の `geckoview` を更新し、`gradle.properties` の `appVersion` の patch を 1 つ上げる（最新なら何もしない）。
2. `main` へ push する前に署名済みリリース APK（`:app:assembleRelease`）のビルド・署名検証・`SHA256SUMS` 生成を通す。
3. ビルド検証に通ったら `main` へ commit（`chore: update GeckoView to ...`・`release: vX.Y.Z`）とタグを push し、更新内容と自動生成 changelog を載せた GitHub Release（署名済み APK + `SHA256SUMS`）を公開する。

```sh
# 手動確認のみ
python3 scripts/check-geckoview.py

# gradle/libs.versions.toml の geckoview 行だけを更新
python3 scripts/check-geckoview.py --apply

# geckoview 更新と gradle.properties の patch +1 を同時適用
python3 scripts/check-geckoview.py --apply --bump-patch

# ユニットテスト
python3 -B scripts/test-check-geckoview.py
```

### 2. ビルド失敗時の手動追従

GeckoView の新しいバージョンが Kotlin バージョンや `compileSdk` の引き上げ、または API 変更を要求した場合は、自動更新ワークフローが `main` を更新せずに失敗します。その場合は手元で次を行います。

1. `python3 scripts/check-geckoview.py --apply` で `gradle/libs.versions.toml` の `geckoview` を最新 stable へ上げる。
2. 新しい GeckoView が求める Kotlin バージョンや `compileSdk` に合わせて `gradle/libs.versions.toml` / `app/build.gradle.kts` / `.github/actions/build-release-apk/action.yml` を追従する。
3. `./gradlew verify` を通す（整形・Android lint・JVM/Node 単体テスト・debug ビルド）。
4. `main` へ commit・push し、`bump-tag patch` でタグを push して Release APK CI の成功を確認する。

### 3. Y700 とスマホへの配布

- Y700・スマホともに、アプリ内設定画面（アイコン長押し →「フィードURL」）または一覧ページ右上メニューの **「新バージョンの確認」** から GitHub Releases の最新署名済み APK を上書きインストールする。同一の専用リリース鍵で署名されており、ログインと設定はそのまま維持される。PC 接続時のみ補助手段として `adb -s <SERIAL> install -r subfeed-browser-vX.Y.Z.apk` を使う。
- 更新後の動作確認で未読一覧を消費しないよう、動画の再生・戻る・ログイン維持は**視聴履歴**から確認する。
