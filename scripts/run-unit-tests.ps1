# Jnna 单元测试跑法（唯一入口）
#
# 为什么需要这个脚本：仓库路径可能含非 ASCII 字符。Gradle 给测试 worker 传的 classpath
# 参数文件此时会被按 GBK 解码，结果是每个测试类都 ClassNotFoundException
# （报错形如 "Could not execute test class ... ClassNotFoundException"，看起来像合并回归，
#  实际与代码无关）。因此测试必须在纯 ASCII 路径的 git worktree 里跑。
#
# 另一条硬要求：JDK 21。Robolectric 对 targetSdk 36 要求 Java 21（17 会报
# "Android SDK 36 requires Java 21"），且 compose-markdown 依赖是 Java 21 字节码
# （UnsupportedClassVersionError: class file version 65.0）。JDK 17 只会产出假失败。
#
# 用法（在本仓库根目录执行）：
#  pwsh -File scripts\run-unit-tests.ps1 # 全量
#  pwsh -File scripts\run-unit-tests.ps1 -TestFilter "*TunnelConfigBuilderTest"
#  pwsh -File scripts\run-unit-tests.ps1 -JavaHome C:\path\to\jdk-21
#
# 输出：末行打印 "tests=N failures=M" 与失败清单，并与基线（2585 / 5）对比。

param(
    [string]$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path,
    [string]$WorktreePath = "C:\jnna-test",
    [string]$JavaHome = "",
    [string]$TestFilter = "",
    [int]$BaselineTests = 2679,
    [int]$BaselineFailures = 5
)

$ErrorActionPreference = "Stop"

function Fail($msg) { Write-Host "ERROR: $msg" -ForegroundColor Red; exit 1 }

# --- 0. worktree 路径必须是纯 ASCII ---
if ($WorktreePath -match '[^\x20-\x7E]') {
    Fail "WorktreePath 必须是纯 ASCII 路径，当前为 '$WorktreePath'"
}

# --- 1. 定位 git（PATH 里通常没有；Visual Studio 自带一份） ---
$git = (Get-Command git -ErrorAction SilentlyContinue).Source
if (-not $git) {
    $candidates = @(
        "E:\Microsoft Visual Studio\18\Insiders\Common7\IDE\CommonExtensions\Microsoft\TeamFoundation\Team Explorer\Git\cmd\git.exe",
        "C:\Program Files\Git\cmd\git.exe",
        "C:\Program Files (x86)\Git\cmd\git.exe"
    )
    $git = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
}
if (-not $git) { Fail "找不到 git.exe，请先设置 PATH 或安装 Git" }

# --- 2. 定位 JDK 21 ---
function Get-JavaMajor($exe) {
    try {
        $out = & $exe -version 2>&1 | Out-String
        if ($out -match 'version "(\d+)') { return [int]$Matches[1] }
    } catch { }
    return 0
}

$jdkCandidates = @()
if ($JavaHome) { $jdkCandidates += $JavaHome }
if ($env:JAVA_HOME) { $jdkCandidates += $env:JAVA_HOME }
$jdkCandidates += Get-ChildItem -Path "$env:LOCALAPPDATA\Temp" -Filter "jdk-21*" -Directory -Recurse -Depth 3 -ErrorAction SilentlyContinue |
    ForEach-Object { $_.FullName }
$jdkCandidates += @(
    "C:\Program Files\Android\Android Studio\jbr",
    "C:\Program Files\Eclipse Adoptium\jdk-21",
    "C:\Program Files\Java\jdk-21"
)

$jdk21 = $null
foreach ($c in $jdkCandidates) {
    if (-not $c) { continue }
    $exe = Join-Path $c "bin\java.exe"
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    if ((Get-JavaMajor $exe) -eq 21) { $jdk21 = $c; break }
}
if (-not $jdk21) {
    Fail "找不到 JDK 21。请用 -JavaHome 指定，或把 Temurin 21 解压到 %LOCALAPPDATA%\Temp\jdk-21*"
}
Write-Host "JDK 21 : $jdk21"
Write-Host "git    : $git"

# --- 3. 准备 ASCII worktree，并同步到主仓当前 HEAD ---
Push-Location $RepoRoot
try {
    $headSha = (& $git rev-parse HEAD).Trim()
} finally { Pop-Location }

$wtExists = Test-Path -LiteralPath (Join-Path $WorktreePath ".git")
if (-not $wtExists) {
    if (Test-Path -LiteralPath $WorktreePath) { Fail "$WorktreePath 已存在但不是 git worktree，请先手工清理" }
    & $git -C $RepoRoot worktree add --detach $WorktreePath $headSha | Out-Null
    Write-Host "已创建 worktree: $WorktreePath @ $($headSha.Substring(0,7))"
} else {
    $wtHead = (& $git -C $WorktreePath rev-parse HEAD).Trim()
    if ($wtHead -ne $headSha) {
        & $git -C $WorktreePath checkout --detach $headSha 2>&1 | Out-Null
        Write-Host "worktree 已切到主仓 HEAD: $($headSha.Substring(0,7))（原 $($wtHead.Substring(0,7))）"
    } else {
        Write-Host "worktree 已与主仓 HEAD 一致: $($headSha.Substring(0,7))"
    }
}

# worktree 里需要 local.properties（sdk.dir 等），它是 gitignored 的
$wtLocalProps = Join-Path $WorktreePath "local.properties"
if (-not (Test-Path -LiteralPath $wtLocalProps)) {
    $src = Join-Path $RepoRoot "local.properties"
    if (-not (Test-Path -LiteralPath $src)) { Fail "主仓缺 local.properties（sdk.dir），无法构建" }
    Copy-Item -LiteralPath $src -Destination $wtLocalProps
    Write-Host "已从主仓复制 local.properties"
}

# --- 4. 跑测试 ---
$env:JAVA_HOME = $jdk21
$env:Path = "$jdk21\bin;$env:Path"

$gradleArgs = @(":app:testFdroidDebugUnitTest", "--console=plain")
if ($TestFilter) { $gradleArgs += @("--tests", $TestFilter) }

Push-Location $WorktreePath
try {
    & ".\gradlew.bat" @gradleArgs
    $exit = $LASTEXITCODE
} finally { Pop-Location }

# --- 5. 汇总（Gradle 的退出码会因历史遗留失败而为 1，以 XML 统计为准） ---
$resultsDir = Join-Path $WorktreePath "app\build\test-results\testFdroidDebugUnitTest"
$xmlFiles = Get-ChildItem -LiteralPath $resultsDir -Filter "*.xml" -Recurse -ErrorAction SilentlyContinue
if (-not $xmlFiles) { Fail "没有测试结果 XML，构建可能在编译阶段就失败了（看上面的 Gradle 输出）" }

$tests = 0; $failures = 0; $errors = 0; $skipped = 0; $failedList = @()
foreach ($f in $xmlFiles) {
    [xml]$x = Get-Content -LiteralPath $f.FullName -Raw
    $s = $x.testsuite
    $tests += [int]$s.tests; $failures += [int]$s.failures
    $errors += [int]$s.errors; $skipped += [int]$s.skipped
    foreach ($tc in $s.testcase) {
        if ($tc.failure -or $tc.error) { $failedList += ("{0} :: {1}" -f $tc.classname, $tc.name) }
    }
}

Write-Host ""
Write-Host "==== 单测结果 ====" -ForegroundColor Cyan
Write-Host ("tests={0} failures={1} errors={2} skipped={3}" -f $tests, $failures, $errors, $skipped)
if ($failedList.Count -gt 0) {
    Write-Host "-- 失败用例 --"
    $failedList | Sort-Object | ForEach-Object { Write-Host "  $_" }
}

$testsDelta = $tests - $BaselineTests
$failDelta = $failures - $BaselineFailures
if ($TestFilter) {
    Write-Host "（定向运行，不做基线对比；全量基线 $BaselineTests / $BaselineFailures）"
} else {
    Write-Host ("基线对比：tests {0:+0;-0;0} / failures {1:+0;-0;0}（基线 {2} / {3}）" -f $testsDelta, $failDelta, $BaselineTests, $BaselineFailures)
}
if ($failDelta -gt 0) {
    Write-Host "存在新增失败，逐个核对上面清单" -ForegroundColor Red
    exit 1
}
Write-Host "无新增失败" -ForegroundColor Green
exit 0
