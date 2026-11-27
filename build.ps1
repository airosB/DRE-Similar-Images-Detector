<#
.SYNOPSIS
    ビルドに使うJDKとAntをプロジェクト内の .tools に用意して、Antを実行する。

.DESCRIPTION
    JDKとAntはバージョンを固定してダウンロードし、ハッシュ値を照合してから展開する。
    PCにインストール済みのJavaやAnt、環境変数のJAVA_HOMEは使わない。
    引数はそのままAntに渡す。引数が無いときはWindows用の配布物を作る。

.EXAMPLE
    .\build.ps1
    .\build.ps1 build-all
    .\build.ps1 clean make-win32-distribution
#>

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$AntArgs = @(if ($args.Count -gt 0) { $args } else { 'make-win32-distribution' })

$Root = $PSScriptRoot
$ToolsDir = Join-Path $Root '.tools'
$DownloadDir = Join-Path $ToolsDir 'downloads'

# バージョンを上げるときは、Name、Url、Hashをまとめて書き換える
$Jdk = @{
    Name      = 'jdk8u514-b01'
    Url       = 'https://github.com/adoptium/temurin8-binaries/releases/download/jdk8u514-b01/OpenJDK8U-jdk_x64_windows_hotspot_8u514b01.zip'
    Algorithm = 'SHA256'
    Hash      = 'c26f8d03fdebd096851fd1affedf1bffea065073931caa898ea4af64d06e8a47'
    Check     = 'bin\javac.exe'
}
$Ant = @{
    Name      = 'apache-ant-1.10.18'
    Url       = 'https://archive.apache.org/dist/ant/binaries/apache-ant-1.10.18-bin.zip'
    Algorithm = 'SHA512'
    Hash      = 'f86d7b263bc7c6903a91532943f1c8ecccc17dd999851a796617e79795908d7a666cbe999b9ecf06735cc7e830f50dca9f49b37bb5f6f02a0a3803cd22b558b0'
    Check     = 'bin\ant.bat'
}

function Install-Tool($Tool) {
    $toolHome = Join-Path $ToolsDir $Tool.Name
    if (Test-Path (Join-Path $toolHome $Tool.Check)) {
        return $toolHome
    }

    New-Item -ItemType Directory -Force -Path $DownloadDir | Out-Null
    $zip = Join-Path $DownloadDir (Split-Path $Tool.Url -Leaf)
    if (-not (Test-Path $zip)) {
        Write-Host "ダウンロード中: $($Tool.Url)"
        Invoke-WebRequest -Uri $Tool.Url -OutFile "$zip.part" -UseBasicParsing
        Move-Item -Force "$zip.part" $zip
    }

    $actual = (Get-FileHash -Path $zip -Algorithm $Tool.Algorithm).Hash
    if ($actual -ne $Tool.Hash) {
        Remove-Item -Force $zip
        throw "$($Tool.Name) のハッシュ値が一致しません。ダウンロードしたファイルは削除しました。"
    }

    # 展開が途中で止まっても半端なフォルダーが残らないよう、作業用フォルダーに展開してから移す
    Write-Host "展開中: $($Tool.Name)"
    $staging = Join-Path $ToolsDir '_extract'
    if (Test-Path $staging) { Remove-Item -Recurse -Force $staging }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    [IO.Compression.ZipFile]::ExtractToDirectory($zip, $staging)
    if (Test-Path $toolHome) { Remove-Item -Recurse -Force $toolHome }
    Move-Item (Join-Path $staging $Tool.Name) $toolHome
    Remove-Item -Recurse -Force $staging

    if (-not (Test-Path (Join-Path $toolHome $Tool.Check))) {
        throw "$($Tool.Name) を展開しましたが、$($Tool.Check) が見つかりません。"
    }
    return $toolHome
}

$jdkHome = Install-Tool $Jdk
$antHome = Install-Tool $Ant

# 呼び出し元のPowerShellに環境変数の変更が残らないよう、終わったら元に戻す
$saved = @{ JAVA_HOME = $env:JAVA_HOME; ANT_HOME = $env:ANT_HOME; Path = $env:Path }
$exitCode = 1
Push-Location $Root
try {
    $env:JAVA_HOME = $jdkHome
    $env:ANT_HOME = $antHome
    $env:Path = "$jdkHome\bin;$antHome\bin;$($saved.Path)"
    & (Join-Path $antHome 'bin\ant.bat') @AntArgs
    $exitCode = $LASTEXITCODE
}
finally {
    Pop-Location
    $env:JAVA_HOME = $saved.JAVA_HOME
    $env:ANT_HOME = $saved.ANT_HOME
    $env:Path = $saved.Path
}
exit $exitCode
