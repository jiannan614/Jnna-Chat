# Builds app/libs/libbox.aar from source (决定 Z, docs/网络代理与隧道URI-施工交接.md §10.6.1).
#
# The AAR is committed so a normal Gradle build needs no network and no Go toolchain; this script is
# the record of how that binary was produced, and how to reproduce it.
#
#   LOCKED_TAG   sing-box release the engine is built from
#   GO           Go toolchain root (1.23/1.24 both work for this tag)
#   NDK          Android NDK (gomobile drives its clang)
#
# Windows note: gomobile's environ() panics on the "=::=::\" pseudo-variable every Windows process
# inherits, so the tool is launched with a hand-built environment instead of the inherited one.
# That is why this script does not simply call gomobile.

param(
    [string]$LockedTag = 'v1.14.9',
    [string]$GoRoot = $env:GO_ROOT,
    [string]$NdkHome = $env:ANDROID_NDK_HOME,
    [string]$WorkDir = "$env:TEMP\libbox-build",
    [string]$Target = 'android/arm64'
)

$ErrorActionPreference = 'Stop'
$go = Join-Path $GoRoot 'bin\go.exe'
$gopath = Join-Path $env:TEMP 'gopath'
New-Item -ItemType Directory -Force -Path $WorkDir | Out-Null

$env:GOPROXY = 'https://goproxy.cn,direct'
$env:GOPATH = $gopath
$env:GOSUMDB = 'off'
$env:GOTOOLCHAIN = 'local'
$env:GOFLAGS = '-mod=mod'

# 1. Fetch the pinned module and record its checksum.
Push-Location $WorkDir
if (-not (Test-Path 'go.mod')) { & $go mod init libboxbuild | Out-Null }
$module = & $go mod download -json "github.com/sagernet/sing-box@$LockedTag" | ConvertFrom-Json
Write-Output "module $($module.Version) sum $($module.Sum)"

# 2. Copy it out of the read-only module cache into a writable tree.
$src = Join-Path $WorkDir "sing-box-$LockedTag"
if (-not (Test-Path $src)) {
    Copy-Item -LiteralPath (Join-Path $gopath "pkg\mod\github.com\sagernet\sing-box@$LockedTag") `
        -Destination $src -Recurse -Force
    Get-ChildItem $src -Recurse -File | ForEach-Object { $_.IsReadOnly = $false }
}
Pop-Location

# 3. Install the gomobile fork sing-box builds against.
& $go install github.com/sagernet/gomobile/cmd/gomobile@latest
$gomobile = Join-Path $gopath 'bin\gomobile.exe'

# 4. Bind, with a clean environment (see the note at the top).
$cleanEnv = @{
    PATH             = "$GoRoot\bin;$gopath\bin;$env:JAVA_HOME\bin;C:\Windows\system32;C:\Windows"
    JAVA_HOME        = $env:JAVA_HOME
    SystemRoot       = 'C:\Windows'
    windir           = 'C:\Windows'
    COMSPEC          = 'C:\Windows\system32\cmd.exe'
    TEMP             = $env:TEMP
    TMP              = $env:TEMP
    USERPROFILE      = $env:USERPROFILE
    HOME             = $env:USERPROFILE
    LOCALAPPDATA     = $env:LOCALAPPDATA
    APPDATA          = $env:APPDATA
    GOPATH           = $gopath
    GOPROXY          = $env:GOPROXY
    GOSUMDB          = 'off'
    GOTOOLCHAIN      = 'local'
    GOFLAGS          = '-mod=mod'
    ANDROID_NDK_HOME = $NdkHome
}

$psi = [System.Diagnostics.ProcessStartInfo]::new()
$psi.FileName = $gomobile
$psi.WorkingDirectory = $src
$psi.UseShellExecute = $false
$psi.RedirectStandardOutput = $true
$psi.RedirectStandardError = $true
foreach ($key in $cleanEnv.Keys) { $psi.Environment[$key] = $cleanEnv[$key] }
foreach ($arg in @('bind', '-v', "-target=$Target", '-androidapi=24',
        # with_utls is mandatory: REALITY and every uTLS fingerprint are compiled out without it and
        # the engine then refuses the config at start-up ("uTLS is required by reality").
        # with_grpc swaps the lite gRPC transport for the full one, which is what real nodes expect.
        # with_clash_api is mandatory too, and for a less obvious reason: libbox always passes a
        # platform log writer into box.New, which sets needClashAPI, so without the tag *every*
        # NewService fails with "create clash-server: clash api is not included in this build".
        # QUIC / WireGuard / v2ray-api / ACME / DHCP / Tailscale stay out: the configurations this
        # app generates never reference them (see TunnelConfigBuilder).
        '-tags=with_utls,with_grpc,with_clash_api',
        '-ldflags=-s -w -checklinkname=0', '-o', (Join-Path $WorkDir 'libbox.aar'),
        './experimental/libbox')) {
    $psi.ArgumentList.Add($arg)
}

$process = [System.Diagnostics.Process]::Start($psi)
$stdout = $process.StandardOutput.ReadToEndAsync()
$stderr = $process.StandardError.ReadToEndAsync()
$process.WaitForExit()
Write-Output $stdout.Result
Write-Output $stderr.Result
if ($process.ExitCode -ne 0) { throw "gomobile bind failed with $($process.ExitCode)" }

# 5. Install and print what a reviewer needs to verify.
Copy-Item (Join-Path $WorkDir 'libbox.aar') (Join-Path $PSScriptRoot '..\app\libs\libbox.aar') -Force
$installed = Join-Path $PSScriptRoot '..\app\libs\libbox.aar'
Write-Output "installed $((Get-Item $installed).Length) bytes"
Write-Output "sha256 $((Get-FileHash $installed -Algorithm SHA256).Hash)"
