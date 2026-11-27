# DRE Similar Images Detector

fork from: https://sourceforge.net/projects/dresimimg/

## ビルド

Windows上のPowerShellから実行する。

```powershell
.\build.ps1
```

`distribution\dre-1.0.2-win32\` に、SourceForgeで配布されていたWindows版と同じ構成のファイル一式ができる。`dre.x64.exe` で起動する。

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
.\build.ps1 '-Dversion=1.0.3' make-win32-distribution
```

`-D` で始まる引数は、クォートで囲む。囲まないと、PowerShellが `.` の位置で引数を2つに分けてしまう。

| ターゲット | 内容 |
| --- | --- |
| `build-all` | 本体とパッケージをコンパイルする（`build.xml` の既定） |
| `make-win32-distribution` | Windows版の配布物を作る（`build.ps1` の既定） |
| `make-all-zip` | 全プラットフォームの配布物とzipを作る |
| `clean` | `bin\`、`distribution\`、パッケージ内の `.class` を消す |

### 動作確認

GUIを起動せずに、コンソールから比較を実行できる。`--package=` には `packages\` の下のファイル名を指定する。

```powershell
cd distribution\dre-1.0.2-win32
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

## 既知の差分と制限

- 元の配布物はJDK 6でビルドされている。JDK 8でビルドすると、`dre.core.jar` と `pixeldup.jar` に中身が空の `$1.class` が3つ増える。新しいjavacが作る目印用のクラスで、動作には影響しない。
- macOS版とLinux版の起動用ファイルは残っていない。`make-macosx-distribution` と `make-linux-distribution` はjarまでは作るが、そのままでは配布できない。
- `manifest\dre.app.macosx.x86.manifest` は `swt-3.7.1-cocoa-macosx-x86.jar` を参照しているが、`lib\` にあるのは `swt-3.7.1-cocoa-macosx.jar` である。
