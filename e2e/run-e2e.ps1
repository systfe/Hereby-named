param(
    [string]$Tier = 'All',
    [string]$Version = '1.0.0',
    [switch]$SkipGradle,
    [switch]$SelfCheck,
    [string]$ReportJson = '',
    [string]$StateRoot = ''
)

$ErrorActionPreference = 'Stop'
if ($Tier -notin @('1', '2', '3', '4', 'All', 'all')) {
    Write-Error "Invalid -Tier '$Tier'. Allowed values: 1, 2, 3, 4, All."
    exit 1
}

$RepoRoot = Split-Path -Parent $PSScriptRoot
Import-Module (Join-Path $PSScriptRoot 'lib\AuditEngine.psm1') -Force

$BuildDir = Join-Path $PSScriptRoot 'build'
$ClassesDir = Join-Path $BuildDir 'classes'
New-Item -ItemType Directory -Force -Path $BuildDir, $ClassesDir | Out-Null

if (-not $ReportJson) {
    $ReportJson = Join-Path $BuildDir 'e2e-report.json'
} elseif (-not [System.IO.Path]::IsPathRooted($ReportJson)) {
    $ReportJson = Join-Path $RepoRoot $ReportJson
}

if (-not $StateRoot) {
    if ($env:HEREBY_TEAMWORK_ROOT -and (Test-Path $env:HEREBY_TEAMWORK_ROOT)) {
        $StateRoot = $env:HEREBY_TEAMWORK_ROOT
    } else {
        $brainGlob = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.gemini\antigravity\brain\*\scratch\.agents\teamwork'
        $StateRoot = Get-ChildItem -Path $brainGlob -Directory -ErrorAction SilentlyContinue |
            Where-Object { Test-Path (Join-Path $_.FullName 'TEST_INFRA.md') } |
            Sort-Object LastWriteTime -Descending |
            Select-Object -First 1 -ExpandProperty FullName
    }
}

$Jdk17 = Resolve-JdkHome -Major 17
$Jdk21 = Resolve-JdkHome -Major 21
$CacheInfo = Resolve-GradleCacheArtifacts -RepoRoot $RepoRoot

$LoadersPath = Join-Path $PSScriptRoot 'data\loaders.json'
$ManifestPath = Join-Path $PSScriptRoot 'data\coverage_manifest.json'
$StaticPath = Join-Path $PSScriptRoot 'data\tier1_2_static.json'
$ScenariosPath = Join-Path $PSScriptRoot 'data\tier3_4_scenarios.json'

$LoadersConfig = Get-Content -LiteralPath $LoadersPath -Raw -Encoding UTF8 | ConvertFrom-Json
$Manifest = Get-Content -LiteralPath $ManifestPath -Raw -Encoding UTF8 | ConvertFrom-Json
$StaticData = Get-Content -LiteralPath $StaticPath -Raw -Encoding UTF8 | ConvertFrom-Json
$ScenariosData = Get-Content -LiteralPath $ScenariosPath -Raw -Encoding UTF8 | ConvertFrom-Json

$Ledger = New-AuditLedger
$GradleCommonRan = $false
$GradleCommonOk = $false
$GradleFabric1211Ran = $false
$GradleFabric1211Ok = $false
$Gradlew = Join-Path $RepoRoot 'gradlew.bat'

$NeedTier1 = $SelfCheck -or ($Tier -eq 'All') -or ($Tier -eq 'all') -or ($Tier -eq '1')
$NeedTier4 = (-not $SelfCheck) -and (($Tier -eq 'All') -or ($Tier -eq 'all') -or ($Tier -eq '4'))

if (-not $SkipGradle -and ($NeedTier1 -or $NeedTier4)) {
    Write-Host "===> Running Gradle :common:test (JDK 17: $Jdk17)..."
    & $Gradlew ("-Dorg.gradle.java.home=$Jdk17") ':common:test' '--console' 'plain'
    $GradleCommonRan = $true
    $GradleCommonOk = ($LASTEXITCODE -eq 0)
    $CacheInfo = Resolve-GradleCacheArtifacts -RepoRoot $RepoRoot

    if (-not $SelfCheck) {
        Write-Host "===> Running Gradle 1.21.1 :fabric:test (JDK 21: $Jdk21)..."
        & $Gradlew ("-Dorg.gradle.java.home=$Jdk21") '-Pminecraft_version=1.21.1' ':fabric:test' '--console' 'plain'
        $GradleFabric1211Ran = $true
        $GradleFabric1211Ok = ($LASTEXITCODE -eq 0)
        $CacheInfo = Resolve-GradleCacheArtifacts -RepoRoot $RepoRoot
    }
}

# Compile e2e/src/** using JDK 21 javac
$CommonClassesDir = Join-Path $RepoRoot 'common\build\classes\java\main'
if (-not (Test-Path $CommonClassesDir) -or -not $CacheInfo.TestRuntimeCommon) {
    throw "Missing common compiled classes ($CommonClassesDir) or test-runtime-common.jar ($($CacheInfo.TestRuntimeCommon)). Run without -SkipGradle first."
}
if (-not $CacheInfo.AsmJar) {
    throw "Missing asm-9.8.jar in Gradle cache."
}

$JavaSources = @(Get-ChildItem -Path (Join-Path $PSScriptRoot 'src') -Recurse -File -Filter '*.java' | Select-Object -ExpandProperty FullName)
$CompileCp = (@($CommonClassesDir, $CacheInfo.AsmJar, $CacheInfo.TestRuntimeCommon) -join ';')
$JavacExe = Join-Path $Jdk21 'bin\javac.exe'
$JavaExe = Join-Path $Jdk21 'bin\java.exe'

Write-Host "===> Compiling e2e/src/** to e2e/build/classes (JDK 21)..."
& $JavacExe '-proc:none' '-encoding' 'UTF-8' '-d' $ClassesDir '-cp' $CompileCp @JavaSources
if ($LASTEXITCODE -ne 0) {
    throw "Failed to compile e2e Java harness (exit $LASTEXITCODE)"
}

$JvmOutJson = Join-Path $BuildDir 'jvm-results.json'
if (Test-Path $JvmOutJson) { Remove-Item -LiteralPath $JvmOutJson -Force }

$RunCp = (@($ClassesDir, $CommonClassesDir, $CacheInfo.AsmJar, $CacheInfo.TestRuntimeCommon) -join ';')
$JavaArgs = @(
    '-cp', $RunCp,
    'dev.herebynamed.e2e.E2eRunner',
    '--tier', $Tier,
    '--version', $Version,
    '--repoRoot', $RepoRoot,
    '--loadersJson', $LoadersPath,
    '--scenariosJson', $ScenariosPath,
    '--outJson', $JvmOutJson
)
if ($SelfCheck) { $JavaArgs += '--selfCheck' }
if ($CacheInfo.DioramaDevJar) { $JavaArgs += @('--dioramaDevJar', $CacheInfo.DioramaDevJar) }
if ($CacheInfo.DioramaIntJar) { $JavaArgs += @('--dioramaIntJar', $CacheInfo.DioramaIntJar) }
if ($CacheInfo.TestRuntime1211) { $JavaArgs += @('--fabric1211RuntimeJar', $CacheInfo.TestRuntime1211) }

Write-Host "===> Executing JVM E2E probes..."
& $JavaExe @JavaArgs
$JvmExit = $LASTEXITCODE

if (-not (Test-Path $JvmOutJson)) {
    throw "E2eRunner failed to produce $JvmOutJson (exit $JvmExit)"
}
$JvmRaw = Get-Content -LiteralPath $JvmOutJson -Raw -Encoding UTF8 | ConvertFrom-Json
$JvmResults = if ($JvmRaw -is [System.Array]) { $JvmRaw } else { @($JvmRaw) }
foreach ($r in $JvmResults) {
    if ($null -ne $r -and $null -ne $r.PSObject.Properties['id']) {
        $Ledger.Add($r) | Out-Null
    }
}

if ($SelfCheck) {
    # Validate coverage manifest (192 cases) and execute PS tamper fixtures T2-F13-01,03,04,05,06 + :common:test
    foreach ($id in @('T1-F13-01', 'T1-F13-02', 'T1-F13-03', 'T1-F13-04', 'T1-F13-05', 'T2-F13-01', 'T2-F13-03', 'T2-F13-04', 'T2-F13-05', 'T2-F13-06')) {
        $c = $Manifest.cases | Where-Object { $_.id -eq $id } | Select-Object -First 1
        $spec = $StaticData.psChecks.$id
        $res = Invoke-PsAuditCase -Case $c -Spec $spec -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot ($StateRoot -as [string]) -CacheInfo $CacheInfo
        Add-AuditResult -Ledger $Ledger -Id $c.id -Tier $c.tier -Feature $c.feature -Milestone $c.milestone -Passed ([bool]$res.ok) -Detail $res.reason
    }
    $xmlRes = Test-GradleXmlResults -XmlDir (Join-Path $RepoRoot 'common\build\test-results\test')
    $cOk = $xmlRes.ok -and ((-not $GradleCommonRan) -or $GradleCommonOk)
    Add-AuditResult -Ledger $Ledger -Id 'T1-F03-06' -Tier 1 -Feature 'F3' -Milestone 'M1' -Passed $cOk -Detail $xmlRes.reason
} else {
    $SelectedTiers = if ($Tier -match '^(All|all)$') { @(1, 2, 3, 4) } else { @([int]$Tier) }

    if ($SelectedTiers -contains 1) {
        $xmlCommon = Test-GradleXmlResults -XmlDir (Join-Path $RepoRoot 'common\build\test-results\test')
        $cOk = $xmlCommon.ok -and ((-not $GradleCommonRan) -or $GradleCommonOk)
        Add-AuditResult -Ledger $Ledger -Id 'T1-F03-06' -Tier 1 -Feature 'F3' -Milestone 'M1' -Passed $cOk -Detail $xmlCommon.reason

        $xmlFab = Test-GradleXmlResults -XmlDir (Join-Path $RepoRoot 'fabric\build\1.21.1\test-results\test')
        $fOk = $xmlFab.ok -and ((-not $GradleFabric1211Ran) -or $GradleFabric1211Ok)
        Add-AuditResult -Ledger $Ledger -Id 'T1-F06-06' -Tier 1 -Feature 'F6' -Milestone 'M2' -Passed $fOk -Detail $xmlFab.reason
    }

    $PsCases = @($Manifest.cases | Where-Object { ($SelectedTiers -contains $_.tier) -and $_.channel -eq 'ps' })
    foreach ($c in $PsCases) {
        $spec = if ($c.tier -le 2) { $StaticData.psChecks.($c.id) } else { $ScenariosData.psChecks.($c.id) }
        if (-not $spec) {
            Add-AuditResult -Ledger $Ledger -Id $c.id -Tier $c.tier -Feature $c.feature -Milestone $c.milestone -Passed $false -Detail "Missing PS rule spec for $($c.id)"
            continue
        }
        $res = Invoke-PsAuditCase -Case $c -Spec $spec -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot ($StateRoot -as [string]) -CacheInfo $CacheInfo
        Add-AuditResult -Ledger $Ledger -Id $c.id -Tier $c.tier -Feature $c.feature -Milestone $c.milestone -Passed ([bool]$res.ok) -Detail $res.reason
    }

    # Verify manifest completeness for selected tiers (no missing or duplicate IDs)
    $expectedIds = @($Manifest.cases | Where-Object { $SelectedTiers -contains $_.tier } | Select-Object -ExpandProperty id)
    $actualIds = @($Ledger | Select-Object -ExpandProperty id)
    foreach ($eid in $expectedIds) {
        if ($actualIds -notcontains $eid) {
            $mc = $Manifest.cases | Where-Object { $_.id -eq $eid } | Select-Object -First 1
            Add-AuditResult -Ledger $Ledger -Id $eid -Tier $mc.tier -Feature $mc.feature -Milestone $mc.milestone -Passed $false -Detail "Case $eid was not executed"
        }
    }
}

$Total = $Ledger.Count
$PassedCount = @($Ledger | Where-Object { $_.passed }).Count
$FailedCount = $Total - $PassedCount

$ByTier = [ordered]@{}
foreach ($t in ($Ledger | Group-Object tier | Sort-Object { [int]$_.Name })) {
    $p = @($t.Group | Where-Object { $_.passed }).Count
    $ByTier["T$($t.Name)"] = [pscustomobject]@{ total = $t.Count; passed = $p; failed = ($t.Count - $p) }
}
$ByMilestone = [ordered]@{}
foreach ($m in ($Ledger | Group-Object milestone | Sort-Object Name)) {
    $p = @($m.Group | Where-Object { $_.passed }).Count
    $ByMilestone[$m.Name] = [pscustomobject]@{ total = $m.Count; passed = $p; failed = ($m.Count - $p) }
}

$Report = [pscustomobject]@{
    timestamp = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
    mode      = if ($SelfCheck) { 'SelfCheck' } else { "Tier-$Tier" }
    version   = $Version
    skipGradle = [bool]$SkipGradle
    summary   = [pscustomobject]@{
        total       = $Total
        passed      = $PassedCount
        failed      = $FailedCount
        byTier      = $ByTier
        byMilestone = $ByMilestone
    }
    cases     = @($Ledger)
}
$Report | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $ReportJson -Encoding UTF8

Write-Host ""
Write-Host "================ E2E SUMMARY ($($Report.mode)) ================"
Write-Host "Total: $Total | Passed: $PassedCount | Failed: $FailedCount"
Write-Host ("By Tier: " + (($ByTier.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value.passed)/$($_.Value.total)" }) -join ', '))
Write-Host ("By Milestone: " + (($ByMilestone.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value.passed)/$($_.Value.total)" }) -join ', '))
Write-Host "Report: $ReportJson"

if ($FailedCount -eq 0 -and $Total -gt 0) {
    exit 0
}
exit 1
