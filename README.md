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
- プログレッシブJPEGの読み込みを速くした（[プログレッシブJPEGの読み込み](#プログレッシブjpegの読み込み)）。比較パッケージは、ImageIOの代わりに `ImageDecoder` で画像を読む。
- 読み込みにかかった時間の内訳をログに出せるようにした（[読み込みの計測](#読み込みの計測)）。
- LLSで、JPEGを8×8画素のブロックごとの平均の明るさ（DC成分）だけから読むようにした（[LLSのJPEGの読み込み](#llsのjpegの読み込み)）。LLSの値と距離は、以前と少し変わる。
- LLSとpixeldupのキャッシュの読み書きを作り直した（[キャッシュ](#キャッシュ)）。pixeldupは以前のキャッシュをそのまま使える。LLSは値が変わったため、新しい表に保存する。
- 読み込みと比較を行うスレッドの優先度を「通常以下」にした（`WholeTask.WORKER_THREAD_PRIORITY`）。読み込み中も、ほかのアプリの操作が先に動くようにするため。プロセスの優先度は変えていない。
- 画像の読み込みや比較に失敗したときのログに、元の例外のクラスとメッセージも出すようにした（`ExceptionDescriber`）。
- 結果の画面のファイルの一覧で、右クリックから「含まれるフォルダを開く」を選べるようにした（`SimilarEntrySelectPage.openContainingFolder`）。Explorerが開き、そのファイルが選択された状態になる。zipの中のファイルでは、zipファイルが選択される。macOSでは `open -R` で同じように開き、Linuxではフォルダーを開くだけになる。macOSとLinuxでは試していない。
- Windows上でビルドできるようにした（[ビルド](#ビルド)）。`build.ps1` を追加し、`build.xml`、`.classpath`、`manifest\` を書き換えた。
- 元のリポジトリに無かったアイコンと配布物の材料を、SourceForgeで配布されていた1.0.2のWindows版から取り出して追加した（`res\icon\`、`dist-resources\`）。
- バージョンの表記を変えた（`Application.VERSION`、`build.xml` の `version`）。

比較パッケージ（`packages\`）の距離の計算と、同梱のマニュアルは変えていない。LLSの縮小と正規化の手順も変えていないが、JPEGでは縮小の元にする画像がDC成分から作った縦横1/8の画像に変わった。ライセンスはオリジナルと同じGPL v3である。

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

### 読み込みの計測

画像の読み込みにかかった時間の内訳を、ログに出せる（`jp.thisnor.dre.core.LoadProfiler`）。システムプロパティの `dre.loadProfile` を `true` にするか、環境変数の `DRE_LOAD_PROFILE` を `1` にすると有効になる。読み込みが終わったところで、`[load-profile]` で始まる行がまとめて出る。比較の工程は計測しない。

```powershell
cd distribution\dre-1.0.2-webpmod1-win32
..\..\.tools\jdk8u514-b01\bin\java.exe -Ddre.loadProfile=true -jar dre.app.win32.x64.jar --package=lls --num-threads=8 C:\path\to\images
```

コンソールから実行するときは、スレッド数の既定が1になる。GUIと比べるときは `--num-threads=` でそろえる。GUIで計測するときは、環境変数を設定したPowerShellから `dre.x64.exe` を起動する。この場合、ログはGUIのログ欄に出る。

```powershell
$env:DRE_LOAD_PROFILE = '1'
.\dre.x64.exe
```

出る行は次のとおり。

| 行 | 内容 |
| --- | --- |
| `phases` | 工程ごとの経過時間。`resolve-path` はファイルの列挙、`measurer-init` はキャッシュのデータベースの準備、`load-target` と `load-storage` は画像の読み込み |
| `per file` | 1枚あたりの所要時間の合計、平均、パーセンタイル、最大 |
| `stage` | 比較パッケージの処理ごとの回数、合計、平均、最大と、1枚あたりの所要時間の合計に対する割合 |
| `parallelism` | `busy/wall` は読み込み中に平均で何スレッドが動いていたか。`cpu/busy` は動いていた時間のうちCPUを使っていた割合で、低いほどI/Oやロックを待っている |
| `thread` | スレッドごとの枚数、処理時間、CPU時間、経過時間 |
| `throughput` | 読んだバイト数とデコードした画素数、それぞれの1秒あたりの量 |
| `memory` | 読み込み中のGCの回数と時間、ヒープの最大使用量 |
| `imageio` | ImageIOが一時ファイルを使う設定か、その置き場所 |
| `slowest files` | 時間のかかった上位10件と、その処理ごとの内訳 |

処理（`stage`）の名前は比較パッケージの中で付けている。LLSとpixeldupでは、`cache-lookup`（キャッシュの検索）、`open`（ファイルを開く）、`decode`（デコード）、`cache-store`（キャッシュへの書き込み）が共通で、そのほかにLLSは `grayscale` と `reduce`、pixeldupは `to-bgr` と `hash` がある。

`decode` の内訳として、次の処理が出る。いずれも `decode` に含まれる。

| 処理 | 内容 |
| --- | --- |
| `decode.read` | ファイルから読むのを待っていた時間。回数はファイルの数ではなく、読み込みの呼び出しの回数になる |
| `decode.swt` | SWTで読んだ画像（[プログレッシブJPEGの読み込み](#プログレッシブjpegの読み込み)） |
| `decode.imageio` | ImageIOで読んだ画像 |
| `decode.swt-failed` | SWTで読もうとして失敗し、ImageIOで読み直した画像。SWTにかかった時間だけが入る |
| `decode.dc` | LLSで、DC成分だけを読んだJPEG（[LLSのJPEGの読み込み](#llsのjpegの読み込み)）。これに当たった画像には `grayscale` が出ない |

キャッシュに当たったファイルは、`cache-lookup` だけで終わる。2回目以降の実行で内訳を見るときは、キャッシュを使わない設定にするか、`cache\` を消してから実行する。最後の64件未満のキャッシュの書き込みは、比較が終わったあとに行うため計測に含まれない。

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

## プログレッシブJPEGの読み込み

JDKのJPEGリーダーは、プログレッシブJPEGを読むとき、スキャンごとに画像全体を作り直す。このため、同じ画像をベースラインのJPEGで保存したものに比べて、デコードに8～10倍の時間がかかる。Webで配布されているJPEGには、プログレッシブのものも多い。

SWTのJPEGデコーダーは、最後に1回だけ画像を作るので、プログレッシブJPEGでも遅くならない。比較パッケージは `jp.thisnor.dre.core.ImageDecoder` で画像を読み、次の条件をすべて満たすJPEGだけをSWTで読む。それ以外の画像と、SWTで読めなかった画像は、これまでどおりImageIOで読む。

- プログレッシブ（SOF2）で、精度が8bit
- 色の成分が3つで、成分のIDが1、2、3
- 輝度のサンプリングが1x1、2x1、2x2のいずれかで、色差は1x1
- Adobeのマーカー（APP14）が無い
- ICCプロファイルが無いか、TwelveMonkeysの `ColorProfiles.isCS_sRGB` がsRGBとみなすプロファイルか、下に書いた「sRGB IEC61966-2.1」のプロファイルである

試験に使ったJPEG 95枚（うちプログレッシブ93枚）のすべてで、SWTで読んだ画像がImageIOで読んだ画像とバイト単位で一致することを確かめた。20スレッドで同時に読んでも結果は変わらなかった。LLSとpixeldupの比較の結果も、変更の前後で一致した。

ICCプロファイル「sRGB IEC61966-2.1」（3144バイト、古くからあるsRGBのプロファイル）は、`ColorProfiles.isCS_sRGB` ではsRGBとみなされない。しかし、このプロファイル付きの13枚（うちプログレッシブ12枚）で、SWTで読んだ画像がImageIOと一致したため、SWTで読む対象に加えている。名前が同じで中身の違うプロファイルを通さないように、バイト列のSHA-256で見分けている（`ImageDecoder.isKnownSRGBProfile`）。

このプロファイルについては、すべての画像で一致する保証はない。プロファイルからJavaのsRGBへの変換を `ColorConvertOp` で全色について試すと、色の成分の0.37%が1だけずれた。それでも13枚が一致した理由は、TwelveMonkeysの中での扱いを調べ切れておらずわかっていない。ずれるとしても1段階なので、LLSの結果には影響しないと考えている。pixeldupでは、ImageIOで読んだときのキャッシュと、ハッシュが合わなくなる画像が出るおそれがある。

## キャッシュ

LLSとpixeldupは、画像を変換した結果を、ファイルのパスと更新日時ごとに `cache\` のSQLiteのファイルへ保存する。2回目からは、パスと更新日時が一致すれば画像を読まずにキャッシュを使う。読み書きは `jp.thisnor.dre.core.MeasureCache` で行う。

元の作りでは、1件ごとにデータベースへ接続して検索し、64件たまるたびに、そのとき処理していたスレッドが書き込んでいた。複数のスレッドの読み書きがぶつかると、次のことが起きていた。

- 書き込みがロックで失敗して、その回の分が保存されない
- 検索がロックで失敗すると、キャッシュが無いものとして読み直し、同じパスと更新日時の行がもう1件増える。行が2件以上あるファイルは毎回キャッシュに外れる扱いになっていたため、そのファイルは以後ずっと読み直しになる
- キャッシュを開けなかったときに何もログに出さず、キャッシュを使わずに全部読み直す
- 途中で止めると、書き込み待ちの分（最大63件）が保存されない

このため、次のように変えた。

- 開いたときに表の中身をすべてメモリに読み込み、検索はメモリ上で行う。22万件ほどのキャッシュで、読み込みは0.6秒ほどだった
- 書き込みは1つの接続で、同時に1つのスレッドだけが行う。書き込む前に同じパスと更新日時の行を消すので、行が重ならない
- 同じパスと更新日時の行が以前から重なっているときは、最後に書かれた行を使う
- キャッシュを開けなかったときと、保存できなかったときは、ログ欄に出す（`MeasureLog`）
- 途中で止めたときや失敗したときも、書き込み待ちの分を保存する

表の形（パス、更新日時、データの3列）は元のままなので、pixeldupは以前のキャッシュをそのまま使える。

LLSは、JPEGをDC成分から読むようにして値が変わったため、同じファイル（`cache\jp.thisnor.dre.lls.cache.sqlite3`）の中の新しい表 `tb_lls_cache_v2` に保存する。以前の値と混ぜると、作り方の違う値どうしを比べることになるため。以前の表 `tb_lls_cache` は消さずに残してあり、使わない。このため、更新したあと最初の実行では、すべての画像を読み直す。

## LLSのJPEGの読み込み

LLSは、画像をグレースケールにして縦横8×8まで縮め、その64個の値で画像を比べる。縮める前の画像は、元の解像度である必要はない。

JPEGは、画像を8×8画素のブロックに分けて保存しており、ブロックごとの平均の明るさ（DC成分）を別に持っている。このため、DC成分だけを読めば、逆DCTや色の変換をしなくても、縦横1/8の明るさの画像が手に入る。プログレッシブJPEGでは、DC成分は最初の方のスキャンにまとまっているので、残りのスキャンは中身を見ずに飛ばせる。LLSは、この1/8の画像を、これまでと同じ手順で8×8に縮める（`JpegDcReader`）。

DC成分で読むのは、次の条件をすべて満たすJPEGである。それ以外の画像と、DC成分を読めなかった画像は、これまでどおり画像全体をデコードする。

- ハフマン符号のベースライン、拡張、プログレッシブ（SOF0、SOF1、SOF2）で、精度が8bit
- 色の成分が1つ（グレースケール）か、3つで最初の成分が輝度（Adobeのマーカーや成分のIDでRGBと指定されていない）
- ICCプロファイルが無いか、[プログレッシブJPEGの読み込み](#プログレッシブjpegの読み込み)と同じ基準でsRGBとして扱える

画像の外にはみ出した端のブロックは、はみ出した部分を保存したソフトが埋めた値が平均に入り、実際の画素とかけ離れることがある。このため、端のブロックはすぐ内側のブロックの値で置き換えている。

JPEG 95枚とwebp、PNG各1枚の計97枚で、次のことを確かめた。

- 1スレッドで、ファイルをメモリに置いた状態の読み込みが、28.3秒から1.35秒になった。8スレッドの読み込みは、4.6秒ほどから0.6秒になった
- 同じ画像の、以前のLLSの値とDC成分から作った値の距離は、中央値が8、最大が27だった。しきい値の既定値は100である
- 97枚のすべての組み合わせ（4656組）で、距離の変化は平均1.6、最大13だった。しきい値100で似ていると判定される組（2組）は変わらなかった

距離が最大13変わるので、しきい値の近くにある組は、判定が入れ替わることがある。

## 既知の差分と制限

- TwelveMonkeysのjarはJava 8向けにビルドされているため、実行にはJava 8以降が必要になる。元の配布物はJava 6でも動いた。
- 元の配布物はJDK 6でビルドされている。JDK 8でビルドすると、`dre.core.jar` と `pixeldup.jar` に中身が空の `$1.class` が3つ増える。新しいjavacが作る目印用のクラスで、動作には影響しない。
- macOS版とLinux版の起動用ファイルは残っていない。`make-macosx-distribution` と `make-linux-distribution` はjarまでは作るが、そのままでは配布できない。
- `manifest\dre.app.macosx.x86.manifest` は `swt-3.7.1-cocoa-macosx-x86.jar` を参照しているが、`lib\` にあるのは `swt-3.7.1-cocoa-macosx.jar` である。
