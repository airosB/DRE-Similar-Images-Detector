# DRE Similar Images Detector [webp mod]

これは、jp.thisnor（Thisnor）さんが作成したDRE Similar Images Detector 1.0.2を、第三者が改変した非公式のフォークである。オリジナルの作者はこのフォークに関わっていない。

- オリジナルの配布元: https://sourceforge.net/projects/dresimimg/
- フォーク元のバージョン: 1.0.2（2012年10月2日）

このフォークの不具合や要望は、オリジナルの作者ではなく、このリポジトリのIssuesに送ってほしい。配布物に同梱しているマニュアル（`manual\index.ja.html`）はオリジナルのままで、そこに書かれている連絡先はオリジナルの作者のものである。このフォークについての問い合わせには使わないこと。

### バージョンの表記

フォーク元のバージョンに `[webp mod N]` を付けて表す。ウィンドウのタイトルには `1.0.2 [webp mod 1]` と表示され、配布物のフォルダー名とzip名は `dre-1.0.2-webpmod1-win32` のようになる。

### オリジナルからの変更範囲

- webp画像を読めるようにした（[webpの読み込み](#webpの読み込み)）。対象の拡張子の既定値に `webp` を加え、TwelveMonkeys ImageIOのjarとライセンス文を追加した。
- CMYKのJPEGを読めるようにした（[CMYKのJPEGの読み込み](#cmykのjpegの読み込み)）。TwelveMonkeys ImageIOのJPEGプラグインのjarを追加した。
- 画像の読み込みや比較に失敗したときのログに、元の例外のクラスとメッセージも出すようにした（`ExceptionDescriber`）。
- Windows上でビルドできるようにした（[ビルド](#ビルド)）。`build.ps1` を追加し、`build.xml`、`.classpath`、`manifest\` を書き換えた。
- 元のリポジトリに無かったアイコンと配布物の材料を、SourceForgeで配布されていた1.0.2のWindows版から取り出して追加した（`res\icon\`、`dist-resources\`）。
- バージョンの表記を変えた（`Application.VERSION`、`build.xml` の `version`）。

画像の比較方式（`packages\`）と同梱のマニュアルは変えていない。ライセンスはオリジナルと同じGPL v3である。

## ビルド

Windows上のPowerShellから実行する。

```powershell
.\build.ps1
```

`distribution\dre-1.0.2-webpmod1-win32\` に、SourceForgeで配布されていたWindows版と同じ構成のファイル一式ができる。`dre.x64.exe` で起動する。

`build.ps1` は、ビルドに使うJDKとAntをプロジェクト内の `.tools\` にダウンロードしてから、Antを実行する。PCにインストール済みのJavaやAnt、環境変数の `JAVA_HOME` は使わない。2回目以降はダウンロード済みのものを使う。

| ツール | バージョン |
| --- | --- |
| JDK | Eclipse Temurin 8u514-b01（Windows x64） |
| Apache Ant | 1.10.18 |

ダウンロードしたファイルは、`build.ps1` に書いてあるハッシュ値と照合してから展開する。バージョンを上げるときは、`build.ps1` の `Name`、`Url`、`Hash` をまとめて書き換える。

実行ポリシーのためにスクリプトを実行できないときは、次のように実行する。

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

### Antのターゲット

`build.ps1` に渡した引数は、そのままAntに渡る。

```powershell
.\build.ps1 build-all                        # コンパイルだけ
.\build.ps1 clean make-win32-distribution    # 作り直す
.\build.ps1 '-Dversion=1.0.2-webpmod2' make-win32-distribution
```

`-D` で始まる引数は、クォートで囲む。囲まないと、PowerShellが `.` の位置で引数を2つに分けてしまう。

`-Dversion` で変わるのは配布物のフォルダー名とzip名だけで、ウィンドウのタイトルに出るバージョンは変わらない。バージョンを上げるときは、`src\jp\thisnor\dre\app\Application.java` の `VERSION` もあわせて書き換える。

| ターゲット | 内容 |
| --- | --- |
| `build-all` | 本体とパッケージをコンパイルする（`build.xml` の既定） |
| `make-win32-distribution` | Windows版の配布物を作る（`build.ps1` の既定） |
| `make-all-zip` | 全プラットフォームの配布物とzipを作る |
| `clean` | `bin\`、`distribution\`、パッケージ内の `.class` を消す |

### 動作確認

GUIを起動せずに、コンソールから比較を実行できる。`--package=` には `packages\` の下のファイル名を指定する。

```powershell
cd distribution\dre-1.0.2-webpmod1-win32
..\..\.tools\jdk8u514-b01\bin\java.exe -jar dre.app.win32.x64.jar --package=pixeldup C:\path\to\images
```

## ファイル構成

| パス | 内容 |
| --- | --- |
| `src\` | 本体（`jp.thisnor.dre.core`、`jp.thisnor.dre.app`） |
| `packages\` | 比較方式ごとのパッケージ（`bindup`、`lls`、`pixeldup`） |
| `lib\` | 依存ライブラリ。配布物の `lib\` にもここからコピーする |
| `res\icon\` | GUIのアイコン |
| `manifest\` | 各jarのマニフェスト |
| `dist-resources\common\` | 全プラットフォームの配布物に入れるファイル（マニュアル） |
| `dist-resources\win32\` | Windows版の配布物に入れるファイル（起動用のexe） |

`res\icon\` と `dist-resources\` は、元のリポジトリに含まれていなかったため、SourceForgeで配布されていた1.0.2のWindows版から取り出したものである。`dre.x64.exe` と `dre.x86.exe` はLaunch4jで作られた起動用のexeで、設定ファイルは残っていない。同じフォルダーの `dre.app.win32.x64.jar`（または `x86`）を起動する。

## webpの読み込み

JDKのImageIOとSWT 3.7.1はwebpを読めないため、[TwelveMonkeys ImageIO](https://github.com/haraldk/TwelveMonkeys) 3.15.3のwebpプラグインを `lib\` に入れている。使っているjarは `imageio-webp`、`imageio-core`、`imageio-metadata`、`common-lang`、`common-io`、`common-image` の6つで、Maven Centralから取得してSHA-1を照合した。

ImageIOのプラグインとして登録されるので、比較パッケージと画像サイズの取得はそのままwebpを読める。プレビューとファイル一覧の画像情報はSWTで読んでいるため、SWTが読めない形式のときはImageIOで読んでSWTの形式に変換する（`ImageUtils.loadImage`）。

バージョンを上げるときは、`lib\` のjar、`manifest\dre.app.*.manifest` の `Class-Path`、`.classpath`、`license\twelvemonkeys-*\`、`build.xml` のライセンス文のコピーをまとめて書き換える。

## CMYKのJPEGの読み込み

Photoshopなどで保存した、色をCMYKやYCCKで持つJPEGは、Java 8のImageIOでは `javax.imageio.IIOException: Incompatible color conversion` になり読めない。比較パッケージでは `Failed in reading` のエラーになっていた。

このため、TwelveMonkeys ImageIO 3.15.3のJPEGプラグイン `imageio-jpeg` を `lib\` に入れている。Maven Centralから取得してSHA-1を照合した。依存するjarはwebpプラグインと同じで、追加はこの1つだけである。ImageIOに登録されると、JDK標準のJPEGリーダーより優先して使われ、埋め込まれたICCプロファイルを使ってRGBに変換する。

## 既知の差分と制限

- TwelveMonkeysのjarはJava 8向けにビルドされているため、実行にはJava 8以降が必要になる。元の配布物はJava 6でも動いた。
- 元の配布物はJDK 6でビルドされている。JDK 8でビルドすると、`dre.core.jar` と `pixeldup.jar` に中身が空の `$1.class` が3つ増える。新しいjavacが作る目印用のクラスで、動作には影響しない。
- macOS版とLinux版の起動用ファイルは残っていない。`make-macosx-distribution` と `make-linux-distribution` はjarまでは作るが、そのままでは配布できない。
- `manifest\dre.app.macosx.x86.manifest` は `swt-3.7.1-cocoa-macosx-x86.jar` を参照しているが、`lib\` にあるのは `swt-3.7.1-cocoa-macosx.jar` である。
