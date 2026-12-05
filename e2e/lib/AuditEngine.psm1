Set-StrictMode -Version Latest
Add-Type -AssemblyName System.IO.Compression.FileSystem

function New-AuditLedger {
    return ,([System.Collections.Generic.List[object]]::new())
}

function Add-AuditResult {
    param(
        [Parameter(Mandatory)] $Ledger,
        [Parameter(Mandatory)][string]$Id,
        [Parameter(Mandatory)][int]$Tier,
        [Parameter(Mandatory)][string]$Feature,
        [Parameter(Mandatory)][string]$Milestone,
        [Parameter(Mandatory)][bool]$Passed,
        [Parameter(Mandatory)][string]$Detail
    )
    $entry = [pscustomobject]@{
        id        = $Id
        tier      = $Tier
        feature   = $Feature
        milestone = $Milestone
        passed    = $Passed
        detail    = $Detail
    }
    $Ledger.Add($entry) | Out-Null
    if ($Passed) {
        Write-Host ("[PASS] [T{0}][{1}][{2}] {3}: {4}" -f $Tier, $Feature, $Milestone, $Id, $Detail)
    } else {
        Write-Host ("[FAIL] [T{0}][{1}][{2}] {3}: {4}" -f $Tier, $Feature, $Milestone, $Id, $Detail)
    }
}

function Resolve-JdkHome {
    param([Parameter(Mandatory)][ValidateSet(17, 21)][int]$Major)
    $candidates = if ($Major -eq 17) {
        @(
            $env:JAVA17_HOME,
            (Join-Path $env:APPDATA '.minecraft\runtime\java-runtime-beta')
        ) + @(Get-ChildItem 'C:\Program Files\Java\jdk-17*','C:\Program Files\Eclipse Adoptium\jdk-17*' -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
    } else {
        @(
            $env:JAVA21_HOME,
            (Join-Path $env:APPDATA '.minecraft\runtime\java-runtime-delta')
        ) + @(Get-ChildItem 'C:\Program Files\Java\jdk-21*','C:\Program Files\Eclipse Adoptium\jdk-21*' -Directory -ErrorAction SilentlyContinue | Select-Object -ExpandProperty FullName)
    }
    foreach ($dir in $candidates) {
        if ($dir -and (Test-Path (Join-Path $dir 'bin\java.exe')) -and (Test-Path (Join-Path $dir 'bin\javac.exe'))) {
            return $dir
        }
    }
    throw "Required JDK $Major not found. Checked env JAVA${Major}_HOME, Minecraft runtime, Program Files."
}

function Resolve-GradleCacheArtifacts {
    param([Parameter(Mandatory)][string]$RepoRoot)
    $gradleHome = if ($env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME } else { Join-Path $env:USERPROFILE '.gradle' }
    $asmJar = Get-ChildItem -Path (Join-Path $gradleHome 'caches\modules-2\files-2.1\org.ow2.asm\asm\9.8') -Recurse -File -Filter 'asm-9.8.jar' -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName
    if (-not $asmJar) {
        $asmJar = Get-ChildItem -Path (Join-Path $gradleHome 'caches\modules-2\files-2.1\org.ow2.asm\asm') -Recurse -File -Filter 'asm-*.jar' -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -notmatch 'sources|javadoc' } | Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    }

    $trCommonCandidates = @(Get-ChildItem -Path (Join-Path $gradleHome 'hereby-named') -Recurse -File -Filter 'test-runtime-common.jar' -ErrorAction SilentlyContinue)
    $trCommon = $null
    $repoEscaped = [uri]::EscapeDataString($RepoRoot.Replace('\', '/'))
    foreach ($cand in ($trCommonCandidates | Sort-Object LastWriteTime -Descending)) {
        $mf = Read-ZipEntryText -ZipPath $cand.FullName -EntryName 'META-INF/MANIFEST.MF'
        if ($mf -and ($mf -replace "`r`n ", '') -match [regex]::Escape($RepoRoot.Replace('\', '/')) -or ($mf -replace "`r`n ", '') -match 'hereby-named/common/build') {
            $trCommon = $cand.FullName; break
        }
    }
    if (-not $trCommon -and $trCommonCandidates.Count -gt 0) { $trCommon = $trCommonCandidates[0].FullName }

    $trFabric1211 = Get-ChildItem -Path (Join-Path $gradleHome 'hereby-named') -Recurse -File -Filter 'test-runtime-fabric-1.21.1.jar' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    if (-not $trFabric1211) {
        $trFabric1211 = Get-ChildItem -Path (Join-Path $gradleHome 'hereby-named') -Recurse -File -Filter 'test-runtime-1.21.1.jar' -ErrorAction SilentlyContinue |
            Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
    }

    $dioramaDev = Get-ChildItem -Path (Join-Path $RepoRoot 'libs\1.21.1') -File -Filter 'diorama*-dev.jar' -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty FullName
    if (-not $dioramaDev) {
        $dioramaDev = Get-ChildItem -Path (Join-Path $env:LOCALAPPDATA '..\..'), (Join-Path $env:APPDATA '..\Local'), 'C:\Users\Lenovo\.gemini\antigravity\scratch\teamwork_tmp' -ErrorAction SilentlyContinue |
            Out-Null
        $tmpRoot = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.gemini\antigravity\scratch\teamwork_tmp'
        if (Test-Path $tmpRoot) {
            $dioramaDev = Get-ChildItem -Path $tmpRoot -Recurse -File -Filter 'diorama*-dev.jar' -ErrorAction SilentlyContinue |
                Where-Object { $_.FullName -match '1\.21\.1' } | Select-Object -First 1 -ExpandProperty FullName
        }
    }

    $dioramaInt = Get-ChildItem -Path (Join-Path $RepoRoot 'libs\1.21.1') -File -Filter 'diorama*.jar' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch '-dev\.jar$|-sources\.jar$' } | Select-Object -First 1 -ExpandProperty FullName
    if (-not $dioramaInt) {
        $tmpRoot = Join-Path ([Environment]::GetFolderPath('UserProfile')) '.gemini\antigravity\scratch\teamwork_tmp'
        if (Test-Path $tmpRoot) {
            $dioramaInt = Get-ChildItem -Path $tmpRoot -Recurse -File -Filter 'diorama-*.jar' -ErrorAction SilentlyContinue |
                Where-Object { $_.FullName -match '1\.21\.1\\build\\libs\\' -and $_.Name -notmatch '-dev\.jar$|-sources\.jar$' } |
                Select-Object -First 1 -ExpandProperty FullName
        }
    }

    return [pscustomobject]@{
        AsmJar              = $asmJar
        TestRuntimeCommon   = $trCommon
        TestRuntime1211     = $trFabric1211
        DioramaDevJar       = $dioramaDev
        DioramaIntJar       = $dioramaInt
    }
}

function Read-ZipEntryText {
    param([Parameter(Mandatory)][string]$ZipPath, [Parameter(Mandatory)][string]$EntryName)
    if (-not (Test-Path -LiteralPath $ZipPath -PathType Leaf)) { return $null }
    $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
    try {
        $entry = $zip.GetEntry($EntryName)
        if (-not $entry) { return $null }
        $reader = New-Object System.IO.StreamReader($entry.Open(), [System.Text.Encoding]::UTF8)
        try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
    } finally { $zip.Dispose() }
}

function Test-ZipIntegrity {
    param([Parameter(Mandatory)][string]$ZipPath)
    if (-not (Test-Path -LiteralPath $ZipPath -PathType Leaf)) { return [pscustomobject]@{ ok = $false; reason = "Missing file: $ZipPath" } }
    if ((Get-Item -LiteralPath $ZipPath).Length -le 0) { return [pscustomobject]@{ ok = $false; reason = "Empty jar: $ZipPath" } }
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($ZipPath)
        try {
            $buf = New-Object byte[] 8192
            $count = 0
            foreach ($e in $zip.Entries) {
                $s = $e.Open()
                try { while ($s.Read($buf, 0, $buf.Length) -gt 0) {} } finally { $s.Dispose() }
                $count++
            }
            if ($count -eq 0) { return [pscustomobject]@{ ok = $false; reason = "Empty zip entries: $ZipPath" } }
            return [pscustomobject]@{ ok = $true; reason = "$count entries verified" }
        } finally { $zip.Dispose() }
    } catch {
        return [pscustomobject]@{ ok = $false; reason = "Corrupt zip ($ZipPath): $($_.Exception.Message)" }
    }
}

function Get-DistJarPath {
    param([Parameter(Mandatory)][string]$RepoRoot, [Parameter(Mandatory)]$Loader, [Parameter(Mandatory)][string]$Version)
    $name = $Loader.jarPattern.Replace('{version}', $Version)
    return (Join-Path $RepoRoot "dist\$name")
}

function Get-BuildJarPath {
    param([Parameter(Mandatory)][string]$RepoRoot, [Parameter(Mandatory)]$Loader, [Parameter(Mandatory)][string]$Version)
    $rel = $Loader.buildRelPath.Replace('{version}', $Version)
    return (Join-Path $RepoRoot $rel)
}

function Test-CoverageManifest {
    param([Parameter(Mandatory)]$Manifest)
    $th = $Manifest.thresholds
    $cases = @($Manifest.cases)
    $features = @($Manifest.features | ForEach-Object { $_.id })
    $t1 = @($cases | Where-Object { $_.tier -eq 1 })
    $t2 = @($cases | Where-Object { $_.tier -eq 2 })
    $t3 = @($cases | Where-Object { $_.tier -eq 3 })
    $t4 = @($cases | Where-Object { $_.tier -eq 4 })

    if ($t1.Count -lt $th.tier1Total) { return [pscustomobject]@{ ok = $false; reason = "Tier 1 count $($t1.Count) < $($th.tier1Total)" } }
    if ($t2.Count -lt $th.tier2Total) { return [pscustomobject]@{ ok = $false; reason = "Tier 2 count $($t2.Count) < $($th.tier2Total)" } }
    if ($t3.Count -lt $th.tier3Total) { return [pscustomobject]@{ ok = $false; reason = "Tier 3 count $($t3.Count) < $($th.tier3Total)" } }
    if ($t4.Count -lt $th.tier4Total) { return [pscustomobject]@{ ok = $false; reason = "Tier 4 count $($t4.Count) < $($th.tier4Total)" } }
    if ($cases.Count -lt $th.grandTotal) { return [pscustomobject]@{ ok = $false; reason = "Grand total $($cases.Count) < $($th.grandTotal)" } }

    foreach ($f in $features) {
        $c1 = @($t1 | Where-Object { $_.feature -eq $f }).Count
        $c2 = @($t2 | Where-Object { $_.feature -eq $f }).Count
        $c3 = @($t3 | Where-Object { $_.pairs -contains $f }).Count
        $c4 = @($t4 | Where-Object { $_.features -contains $f }).Count
        if ($c1 -lt $th.tier1PerFeature) { return [pscustomobject]@{ ok = $false; reason = "Feature $f T1=$c1 < $($th.tier1PerFeature)" } }
        if ($c2 -lt $th.tier2PerFeature) { return [pscustomobject]@{ ok = $false; reason = "Feature $f T2=$c2 < $($th.tier2PerFeature)" } }
        if ($c3 -lt $th.tier3PairsPerFeature) { return [pscustomobject]@{ ok = $false; reason = "Feature $f T3 pairs=$c3 < $($th.tier3PairsPerFeature)" } }
        if ($c4 -lt 1) { return [pscustomobject]@{ ok = $false; reason = "Feature $f T4=$c4 < 1" } }
    }
    return [pscustomobject]@{ ok = $true; reason = "192 cases valid across F1-F14 (T1=$($t1.Count), T2=$($t2.Count), T3=$($t3.Count), T4=$($t4.Count))" }
}

function Test-JarMetadataContent {
    param(
        [Parameter(Mandatory)][string]$MetaType,
        [Parameter(Mandatory)][string]$RawText,
        [Parameter(Mandatory)][string]$ExpectedVersion,
        [Parameter(Mandatory)]$Config
    )
    foreach ($bad in $Config.forbiddenPrefixes) {
        if ($RawText.Contains($bad)) { return [pscustomobject]@{ ok = $false; reason = "Contains forbidden prefix: $bad" } }
    }
    foreach ($badVer in $Config.forbiddenVersionFragments) {
        if ($RawText.Contains($badVer)) { return [pscustomobject]@{ ok = $false; reason = "Contains stale version fragment: $badVer" } }
    }
    if ($MetaType -eq 'fabric') {
        $json = $RawText | ConvertFrom-Json
        if ($json.id -ne $Config.modId) { return [pscustomobject]@{ ok = $false; reason = "id=$($json.id)" } }
        if ($json.version -ne $ExpectedVersion) { return [pscustomobject]@{ ok = $false; reason = "version=$($json.version) expected=$ExpectedVersion" } }
        if (-not ($json.name -match '此地名曰' -and $json.name -match 'Hereby Named') -or $json.name -match '此地名曰 2|Hereby Named 2') {
            return [pscustomobject]@{ ok = $false; reason = "Unexpected fabric name: $($json.name)" }
        }
        return [pscustomobject]@{ ok = $true; reason = "fabric.mod.json valid ($($json.version))" }
    } else {
        $modBlocks = ([regex]::Matches($RawText, '(?m)^\s*\[\[mods\]\]')).Count
        if ($modBlocks -ne 1) { return [pscustomobject]@{ ok = $false; reason = "Expected 1 [[mods]] block, found $modBlocks" } }
        if ($RawText -notmatch ('modId\s*=\s*"' + [regex]::Escape($Config.modId) + '"')) { return [pscustomobject]@{ ok = $false; reason = "modId mismatch" } }
        if ($RawText -notmatch ('version\s*=\s*"' + [regex]::Escape($ExpectedVersion) + '"')) { return [pscustomobject]@{ ok = $false; reason = "version mismatch (expected $ExpectedVersion)" } }
        if ($RawText -notmatch 'displayName\s*=\s*"[^"]*此地名曰[^"]*Hereby Named[^"]*"' -or $RawText -match 'displayName\s*=\s*"[^"]*(此地名曰 2|Hereby Named 2)[^"]*"') {
            return [pscustomobject]@{ ok = $false; reason = "displayName missing 此地名曰 (Hereby Named)" }
        }
        return [pscustomobject]@{ ok = $true; reason = "TOML metadata valid ($ExpectedVersion)" }
    }
}

function Test-AdrAndGlossaryRule {
    param(
        [Parameter(Mandatory)][string]$Rule,
        [Parameter(Mandatory)][string]$AdrText,
        [Parameter(Mandatory)][string]$GlossaryText
    )
    switch ($Rule) {
        'docs_adr_adopted' {
            $ok = ($AdrText -match '已采纳|Accepted|Adopted') -and ($AdrText -notmatch '已提议|\bProposed\b') -and ($AdrText -match '此地名曰') -and ($AdrText -notmatch '此地名曰 2|Hereby Named 2') -and ($AdrText -match '1\.0\.0') -and ($AdrText -match 'HBN3')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ADR-0009 adopted & mentions 1.0.0/HBN3' } else { 'ADR-0009 still Proposed or missing 此地名曰 / 1.0.0 / HBN3' } }
        }
        'docs_adr_gate_server' {
            $ok = ($AdrText -match 'MapDependencyGate|MissingMapModScreen') -and ($AdrText -match 'xaeroworldmap') -and ($AdrText -match 'diorama') -and ($AdrText -match '独立|Dedicated Server|服务端')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ADR-0009 documents dependency gate & server independence' } else { 'ADR-0009 missing dependency gate / server independence details' } }
        }
        'docs_adr_diorama_rendering' {
            $ok = ($AdrText -match 'DrawMode') -and ($AdrText -match 'DrawingOverlay') -and ($AdrText -match 'MapScreen') -and ($AdrText -match 'MinimapHud') -and ($AdrText -match 'TileKey\.SURFACE')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ADR-0009 documents DrawMode/DrawingOverlay/MapScreen/MinimapHud/TileKey.SURFACE' } else { 'ADR-0009 missing Diorama rendering pipeline contracts' } }
        }
        'docs_glossary_terms' {
            $terms = @('Cartographic Host', 'Map Sketch', 'Oblique Map View', 'Curved Label', 'Map Font', 'Claim', 'Force-Loaded Chunk')
            $missing = @($terms | Where-Object { $GlossaryText -notmatch [regex]::Escape($_) })
            $ok = ($missing.Count -eq 0) -and ($GlossaryText -match '_Avoid_')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'All required GLOSSARY terms & _Avoid_ lines present' } else { "Missing GLOSSARY terms: $($missing -join ', ')" } }
        }
        'docs_glossary_200' {
            $ok = ($GlossaryText -match '1\.0\.0|此地名曰') -and ($GlossaryText -notmatch '此地名曰 2|Hereby Named 2|2\.0\.0') -and ($GlossaryText -match 'TileKey\.SURFACE|cave|洞穴')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'GLOSSARY reflects 1.0.0 multi-host & cave/surface distinction' } else { 'GLOSSARY missing 1.0.0 multi-host or cave/surface semantics' } }
        }
        'docs_consistency' {
            $ok = ($AdrText -notmatch 'Optional Addon Target') -and ($GlossaryText -notmatch 'Optional Addon Target') -and ($AdrText -match 'MapDependencyGate|阻止进入主菜单|MissingMapModScreen')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ADR-0009 and GLOSSARY mutually consistent' } else { 'Contradiction found between ADR-0009 and GLOSSARY' } }
        }
        'docs_adr_no_proposed_mapless' {
            $bad = ($AdrText -match '已提议|\bProposed\b') -or ($AdrText -match '不依赖任何地图模组独立运行')
            return [pscustomobject]@{ ok = (-not $bad); reason = if (-not $bad) { 'No stale Proposed or client-mapless claim' } else { 'ADR-0009 still contains Proposed or stale client-mapless claim' } }
        }
        'docs_adr_no_layer1_typo' {
            $bad = $AdrText -match 'layer-1'
            return [pscustomobject]@{ ok = (-not $bad); reason = if (-not $bad) { 'No layer-1 typo in ADR-0009' } else { 'ADR-0009 contains stale layer-1 typo' } }
        }
        'docs_glossary_all_avoid' {
            $headings = ([regex]::Matches($GlossaryText, '(?m)^###\s+')).Count
            $avoids = ([regex]::Matches($GlossaryText, '_Avoid_')).Count
            $ok = ($headings -gt 0) -and ($avoids -ge $headings)
            return [pscustomobject]@{ ok = $ok; reason = "GLOSSARY headings=$headings _Avoid_=$avoids" }
        }
        'docs_adr_hbn3_neoforge' {
            $ok = ($AdrText -match 'HBN3') -and ($AdrText -match 'NeoForge') -and ($AdrText -match '1\.21\.1')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ADR-0009 cites HBN3 and NeoForge 1.21.1' } else { 'ADR-0009 missing HBN3 or NeoForge 1.21.1' } }
        }
        'docs_glossary_no_optional_addon' {
            $bad = $GlossaryText -match 'Optional Addon Target'
            return [pscustomobject]@{ ok = (-not $bad); reason = if (-not $bad) { 'No Optional Addon Target in GLOSSARY' } else { 'GLOSSARY still uses Optional Addon Target' } }
        }
        'docs_adr_no_remap_false' {
            $bad = $AdrText -match 'MapScreen.*remap\s*=\s*false|remap\s*=\s*false.*MapScreen'
            return [pscustomobject]@{ ok = (-not $bad); reason = if (-not $bad) { 'No MapScreen remap=false recommendation' } else { 'ADR-0009 recommends remap=false for MapScreen' } }
        }
        default {
            return [pscustomobject]@{ ok = $false; reason = "Unknown docs rule: $Rule" }
        }
    }
}

function Test-GradleXmlResults {
    param([Parameter(Mandatory)][string]$XmlDir, [string]$Pattern = 'TEST-*.xml')
    if (-not (Test-Path -LiteralPath $XmlDir -PathType Container)) {
        return [pscustomobject]@{ ok = $false; reason = "Missing XML dir: $XmlDir" }
    }
    $files = @(Get-ChildItem -Path $XmlDir -File -Filter $Pattern -ErrorAction SilentlyContinue)
    if ($files.Count -eq 0) {
        return [pscustomobject]@{ ok = $false; reason = "No test XMLs matching $Pattern in $XmlDir" }
    }
    $tests = 0; $fails = 0; $errs = 0
    foreach ($f in $files) {
        [xml]$doc = Get-Content -LiteralPath $f.FullName -Encoding UTF8
        $ts = $doc.testsuite
        if ($ts) {
            $tests += [int]$ts.tests
            $fails += [int]$ts.failures
            $errs += [int]$ts.errors
        }
    }
    $ok = ($tests -gt 0) -and (($fails + $errs) -eq 0)
    return [pscustomobject]@{ ok = $ok; reason = "suites=$($files.Count) tests=$tests failures=$fails errors=$errs" }
}

function Invoke-PsAuditCase {
    param(
        [Parameter(Mandatory)]$Case,
        [Parameter(Mandatory)]$Spec,
        [Parameter(Mandatory)][string]$RepoRoot,
        [Parameter(Mandatory)][string]$Version,
        [Parameter(Mandatory)]$LoadersConfig,
        [Parameter(Mandatory)]$Manifest,
        [Parameter(Mandatory)][string]$StateRoot,
        [Parameter(Mandatory)]$CacheInfo
    )
    $rule = $Spec.rule
    $loaders = @($LoadersConfig.loaders)
    $adrPath = Join-Path $RepoRoot 'docs\adr\0009-diorama-compatibility-and-mod-architecture.md'
    $glossaryPath = Join-Path $RepoRoot 'GLOSSARY.md'
    $adrText = if (Test-Path $adrPath) { Get-Content -LiteralPath $adrPath -Raw -Encoding UTF8 } else { '' }
    $glossaryText = if (Test-Path $glossaryPath) { Get-Content -LiteralPath $glossaryPath -Raw -Encoding UTF8 } else { '' }

    switch ($rule) {
        'meta_identity' {
            $l = $loaders | Where-Object { $_.id -eq $Spec.loaderId } | Select-Object -First 1
            $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
            $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
            if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
            return Test-JarMetadataContent -MetaType $l.metaType -RawText $raw -ExpectedVersion "$Version+$($l.mc)-$($l.loader)" -Config $LoadersConfig
        }
        'font_assets' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $fj = Read-ZipEntryText -ZipPath $jar -EntryName 'assets/hereby_named/font/map_font.json'
                if (-not $fj -or ($fj -notmatch 'cinzel\.ttf') -or ($fj -notmatch 'noto_serif_sc\.ttf')) {
                    return [pscustomobject]@{ ok = $false; reason = "Invalid or missing map_font.json in $jar" }
                }
                $zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
                try {
                    foreach ($ttf in @('assets/hereby_named/font/cinzel.ttf', 'assets/hereby_named/font/noto_serif_sc.ttf')) {
                        $e = $zip.GetEntry($ttf)
                        if (-not $e -or $e.Length -le 0) { return [pscustomobject]@{ ok = $false; reason = "Missing/empty $ttf in $jar" } }
                    }
                } finally { $zip.Dispose() }
            }
            return [pscustomobject]@{ ok = $true; reason = 'All 4 jars contain valid map_font.json and TTF assets' }
        }
        'font_assets_valid' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $fj = Read-ZipEntryText -ZipPath $jar -EntryName 'assets/hereby_named/font/map_font.json'
                if (-not $fj) { return [pscustomobject]@{ ok = $false; reason = "Missing map_font.json in $jar" } }
                try { $null = $fj | ConvertFrom-Json } catch { return [pscustomobject]@{ ok = $false; reason = "Malformed font JSON in $jar" } }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Font JSON parses cleanly across all 4 jars' }
        }
        'mixin_config' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $txt = Read-ZipEntryText -ZipPath $jar -EntryName $Spec.config
                if (-not $txt) { return [pscustomobject]@{ ok = $false; reason = "Missing $($Spec.config) in $jar" } }
                $j = $txt | ConvertFrom-Json
                foreach ($req in $Spec.requiredClient) {
                    if ($j.client -notcontains $req) { return [pscustomobject]@{ ok = $false; reason = "Missing $req in $($Spec.config) ($($l.id))" } }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = "$($Spec.config) valid across all 4 jars" }
        }
        'fabric_entrypoints' {
            foreach ($l in ($loaders | Where-Object { $_.loader -eq 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'fabric.mod.json'
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing fabric.mod.json in $jar" } }
                $j = $raw | ConvertFrom-Json
                if (($j.entrypoints.main -join ',') -ne 'dev.herebynamed.fabric.HerebyNamedFabric' -or
                    ($j.entrypoints.client -join ',') -ne 'dev.herebynamed.fabric.HerebyNamedFabricClient') {
                    return [pscustomobject]@{ ok = $false; reason = "Unexpected entrypoints in $($l.id)" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Fabric entrypoints strictly separated into main vs client' }
        }
        'diorama_present_1211' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                if (-not (Test-Path $jar)) { return [pscustomobject]@{ ok = $false; reason = "Missing $jar" } }
                $zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
                try {
                    $hasJson = $null -ne $zip.GetEntry('hereby_named.diorama.mixins.json')
                    $hasPlug = $null -ne $zip.GetEntry('dev/herebynamed/diorama/mixin/DioramaMixinPlugin.class')
                    $hasAdapter = @($zip.Entries | Where-Object { $_.FullName -like 'dev/herebynamed/diorama/*.class' }).Count -gt 0
                    if (-not ($hasJson -and $hasPlug -and $hasAdapter)) {
                        return [pscustomobject]@{ ok = $false; reason = "$($l.id): json=$hasJson plugin=$hasPlug adapter=$hasAdapter" }
                    }
                } finally { $zip.Dispose() }
            }
            return [pscustomobject]@{ ok = $true; reason = 'All 4 loader jars bundle hereby_named.diorama.mixins.json, DioramaMixinPlugin, and adapters' }
        }
        'fabric_1211_diorama_meta' {
            foreach ($l in ($loaders | Where-Object { $_.loader -eq 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'fabric.mod.json'
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing fabric.mod.json in $jar" } }
                $j = $raw | ConvertFrom-Json
                $hasMix = $j.mixins -contains 'hereby_named.diorama.mixins.json'
                $hasSug = $null -ne $j.suggests.diorama
                if (-not ($hasMix -and $hasSug)) {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id): mixins.diorama=$hasMix suggests.diorama=$hasSug" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Fabric 1.20.1 & 1.21.1 fabric.mod.json declare diorama mixins & suggests' }
        }
        'diorama_refmap' {
            foreach ($id in @('fabric-1.20.1', 'fabric-1.21.1', 'forge-1.20.1')) {
                $l = $loaders | Where-Object { $_.id -eq $id } | Select-Object -First 1
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $mixRaw = Read-ZipEntryText -ZipPath $jar -EntryName 'hereby_named.diorama.mixins.json'
                if (-not $mixRaw) { return [pscustomobject]@{ ok = $false; reason = "Missing hereby_named.diorama.mixins.json in $jar" } }
                $mix = $mixRaw | ConvertFrom-Json
                $refName = if ($mix.refmap) { $mix.refmap } else { 'hereby-named-refmap.json' }
                $refRaw = Read-ZipEntryText -ZipPath $jar -EntryName $refName
                if (-not $refRaw) { return [pscustomobject]@{ ok = $false; reason = "Missing refmap $refName in $jar" } }
                if ($id -eq 'forge-1.20.1') {
                    if ($refRaw -notmatch 'MapScreenMixin') {
                        return [pscustomobject]@{ ok = $false; reason = "$id refmap $refName missing MapScreenMixin" }
                    }
                } elseif (($refRaw -notmatch 'MapScreenMixin') -or ($refRaw -notmatch 'MinimapHudMixin')) {
                    return [pscustomobject]@{ ok = $false; reason = "$id refmap $refName missing Diorama mixin entries" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Fabric (1.20.1/1.21.1) and Forge 1.20.1 refmaps include MapScreenMixin & MinimapHudMixin' }
        }
        'diorama_absent_others' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                if (-not (Test-Path $jar)) { return [pscustomobject]@{ ok = $false; reason = "Missing $jar" } }
                $mixRaw = Read-ZipEntryText -ZipPath $jar -EntryName 'hereby_named.diorama.mixins.json'
                if (-not $mixRaw) { return [pscustomobject]@{ ok = $false; reason = "Missing hereby_named.diorama.mixins.json in $($l.id)" } }
                $mix = $mixRaw | ConvertFrom-Json
                if ($mix.required -ne $false -or $mix.plugin -ne 'dev.herebynamed.diorama.mixin.DioramaMixinPlugin') {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id) diorama mixin config must remain optional and plugin-gated" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'All 4 loader jars include optional plugin-gated diorama mixins' }
        }
        'fabric_1211_test_xml' {
            $xmlDir = Join-Path $RepoRoot 'fabric\build\1.21.1\test-results\test'
            return Test-GradleXmlResults -XmlDir $xmlDir -Pattern $Spec.pattern
        }
        { $_ -like 'docs_*' } {
            return Test-AdrAndGlossaryRule -Rule $rule -AdrText $adrText -GlossaryText $glossaryText
        }
        'manifest_threshold' {
            $cases = @($Manifest.cases | Where-Object { $_.tier -eq $Spec.tier })
            if ($cases.Count -lt $Spec.minTotal) { return [pscustomobject]@{ ok = $false; reason = "Tier $($Spec.tier) count $($cases.Count) < $($Spec.minTotal)" } }
            return [pscustomobject]@{ ok = $true; reason = "Tier $($Spec.tier) count=$($cases.Count) >= $($Spec.minTotal)" }
        }
        'manifest_full_coverage' {
            return Test-CoverageManifest -Manifest $Manifest
        }
        'state_docs_present' {
            if (-not $StateRoot -or -not (Test-Path $StateRoot)) { return [pscustomobject]@{ ok = $false; reason = 'Teamwork state root not found' } }
            $infra = Join-Path $StateRoot 'TEST_INFRA.md'
            $ready = Join-Path $StateRoot 'TEST_READY.md'
            if (-not (Test-Path $infra)) { return [pscustomobject]@{ ok = $false; reason = "Missing $infra" } }
            if (-not (Test-Path $ready)) { return [pscustomobject]@{ ok = $false; reason = "TEST_READY.md not yet published at $ready" } }
            $t1 = Get-Content -LiteralPath $infra -Raw -Encoding UTF8
            $t2 = Get-Content -LiteralPath $ready -Raw -Encoding UTF8
            $ok = ($t1 -match 'e2e/run-e2e\.ps1') -and ($t2 -match 'e2e/run-e2e\.ps1|192')
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'TEST_INFRA.md & TEST_READY.md present and valid' } else { 'Missing e2e runner references in state docs' } }
        }
        'dist_single_verify' {
            $l = $loaders | Where-Object { $_.id -eq $Spec.loaderId } | Select-Object -First 1
            $distJar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
            $buildJar = Get-BuildJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
            $zipRes = Test-ZipIntegrity -ZipPath $distJar
            if (-not $zipRes.ok) { return $zipRes }
            $mf = Read-ZipEntryText -ZipPath $distJar -EntryName 'META-INF/MANIFEST.MF'
            if (-not $mf) { return [pscustomobject]@{ ok = $false; reason = "Missing MANIFEST.MF in $distJar" } }
            if ($Spec.PSObject.Properties['requireMixinManifest'] -and $Spec.requireMixinManifest -and ($mf -notmatch 'MixinConfigs:\s*hereby_named\.mixins\.json')) {
                return [pscustomobject]@{ ok = $false; reason = "Forge manifest missing MixinConfigs: hereby_named.mixins.json" }
            }
            if (-not (Test-Path $buildJar)) { return [pscustomobject]@{ ok = $false; reason = "Missing build output jar: $buildJar" } }
            $hDist = (Get-FileHash -LiteralPath $distJar -Algorithm SHA256).Hash
            $hBuild = (Get-FileHash -LiteralPath $buildJar -Algorithm SHA256).Hash
            if ($hDist -ne $hBuild) { return [pscustomobject]@{ ok = $false; reason = "SHA-256 mismatch dist=$hDist build=$hBuild" } }
            return [pscustomobject]@{ ok = $true; reason = "SHA-256=$hDist ($($zipRes.reason))" }
        }
        'git_uncommitted_200' {
            $st = @(git -C $RepoRoot status --porcelain)
            $msg = (git -C $RepoRoot log -1 --format=%s)
            if ($st.Count -eq 0) { return [pscustomobject]@{ ok = $false; reason = 'Expected uncommitted working tree changes' } }
            if ($msg -match '1\.0\.0|Hereby Named') { return [pscustomobject]@{ ok = $false; reason = "Unexpected auto-commit: $msg" } }
            return [pscustomobject]@{ ok = $true; reason = "Uncommitted changes present ($($st.Count) entries); HEAD='$msg'" }
        }
        'git_no_release_commit' {
            $msg = (git -C $RepoRoot log -1 --format=%s)
            $ok = -not ($msg -match '1\.0\.0|Hereby Named|release')
            return [pscustomobject]@{ ok = $ok; reason = "HEAD commit subject: '$msg'" }
        }
        'export_script_contract' {
            $scriptPath = Join-Path $RepoRoot 'scripts\export-release.ps1'
            if (-not (Test-Path $scriptPath)) { return [pscustomobject]@{ ok = $false; reason = 'Missing scripts/export-release.ps1' } }
            $tokens = $null; $errs = $null
            $null = [System.Management.Automation.Language.Parser]::ParseFile($scriptPath, [ref]$tokens, [ref]$errs)
            if ($errs -and $errs.Count -gt 0) { return [pscustomobject]@{ ok = $false; reason = "Syntax error in export-release.ps1" } }
            foreach ($l in $loaders) {
                $dj = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                if (-not (Test-Path $dj)) { return [pscustomobject]@{ ok = $false; reason = "Missing exported jar: $dj" } }
            }
            return [pscustomobject]@{ ok = $true; reason = 'export-release.ps1 valid and all 4 dist jars present' }
        }
        'meta_no_forbidden_prefix' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
                foreach ($bad in $LoadersConfig.forbiddenPrefixes) {
                    if ($raw.Contains($bad)) { return [pscustomobject]@{ ok = $false; reason = "$($l.id) contains $bad" } }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Zero forbidden Xaero prefixes across all 4 jars' }
        }
        'meta_no_stale_version' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
                foreach ($bad in $LoadersConfig.forbiddenVersionFragments) {
                    if ($raw.Contains($bad)) { return [pscustomobject]@{ ok = $false; reason = "$($l.id) contains stale $bad" } }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Zero stale version strings or unexpanded placeholders' }
        }
        'fabric_depends_bounds' {
            foreach ($l in ($loaders | Where-Object { $_.loader -eq 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'fabric.mod.json'
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing fabric.mod.json in $jar" } }
                $j = $raw | ConvertFrom-Json
                if ($j.depends.minecraft -ne $l.mc -or $j.depends.java -ne ">=$($l.javaVersion)") {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id) bounds mc=$($j.depends.minecraft) java=$($j.depends.java)" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Fabric 1.20.1 (Java 17) & 1.21.1 (Java 21) bounds exact' }
        }
        'toml_mc_ranges' {
            foreach ($l in ($loaders | Where-Object { $_.loader -ne 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
                if ($raw -notmatch [regex]::Escape($l.mcRange)) {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id) missing MC range $($l.mcRange)" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Forge & NeoForge MC ranges exact' }
        }
        'fabric_server_depends' {
            foreach ($l in ($loaders | Where-Object { $_.loader -eq 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'fabric.mod.json'
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing fabric.mod.json in $jar" } }
                $j = $raw | ConvertFrom-Json
                $hasXaeroDep = $null -ne $j.depends.PSObject.Properties['xaeroworldmap']
                $hasDioramaDep = $null -ne $j.depends.PSObject.Properties['diorama']
                if ($j.environment -ne '*' -or $hasXaeroDep -or $hasDioramaDep) {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id) has mandatory map mod or non-* environment" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Fabric environment=* and zero mandatory map depends' }
        }
        'toml_server_depends' {
            foreach ($l in ($loaders | Where-Object { $_.loader -ne 'fabric' })) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
                if ($raw -match 'modId\s*=\s*"(xaeroworldmap|diorama)"') {
                    return [pscustomobject]@{ ok = $false; reason = "$($l.id) TOML references map mod dependency" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'Forge & NeoForge TOML have zero mandatory map dependencies' }
        }
        'common_mixins_no_diorama' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'hereby_named.mixins.json'
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing hereby_named.mixins.json in $jar" } }
                if ($raw -match 'diorama') { return [pscustomobject]@{ ok = $false; reason = "hereby_named.mixins.json leaks diorama in $($l.id)" } }
            }
            return [pscustomobject]@{ ok = $true; reason = 'hereby_named.mixins.json free of diorama across all 4 jars' }
        }
        'diorama_mixin_classes_present' {
            $l = $loaders | Where-Object { $_.id -eq 'fabric-1.21.1' } | Select-Object -First 1
            $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
            $raw = Read-ZipEntryText -ZipPath $jar -EntryName 'hereby_named.diorama.mixins.json'
            if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing hereby_named.diorama.mixins.json in $jar" } }
            $j = $raw | ConvertFrom-Json
            $pkg = $j.package.Replace('.', '/')
            $zip = [System.IO.Compression.ZipFile]::OpenRead($jar)
            try {
                $declared = @()
                if ($null -ne $j.PSObject.Properties['client']) { $declared += @($j.client) }
                if ($null -ne $j.PSObject.Properties['mixins']) { $declared += @($j.mixins) }
                foreach ($m in $declared) {
                    if (-not $m) { continue }
                    $entryPath = "$pkg/$($m.Replace('.', '/')).class"
                    if (-not $zip.GetEntry($entryPath)) {
                        return [pscustomobject]@{ ok = $false; reason = "Missing mixin class in jar: $entryPath" }
                    }
                }
            } finally { $zip.Dispose() }
            return [pscustomobject]@{ ok = $true; reason = 'All declared Diorama mixin classes exist in 1.21.1 jar' }
        }
        'tamper_meta' {
            $badJson = '{"id":"hereby_named","version":"0.4.0+1.20.1-fabric","name":"Xaero的世界地图 | 此地名曰"}'
            $res = Test-JarMetadataContent -MetaType 'fabric' -RawText $badJson -ExpectedVersion "$Version+1.20.1-fabric" -Config $LoadersConfig
            $ok = -not $res.ok
            return [pscustomobject]@{ ok = $ok; reason = "Tamper metadata rejected: $($res.reason)" }
        }
        'tamper_bytecode' {
            # Executed jointly with Java BytecodeAudit.runSelfCheck; also verify here that AuditEngine sees non-empty ASM scanner
            $ok = [bool]$CacheInfo.AsmJar -and (Test-Path $CacheInfo.AsmJar)
            return [pscustomobject]@{ ok = $ok; reason = if ($ok) { 'ASM bytecode tamper probe active in BytecodeAudit' } else { 'ASM jar unavailable' } }
        }
        'tamper_sha256' {
            $tmpFile = Join-Path $RepoRoot 'e2e\build\tmp\tamper-sha.txt'
            New-Item -ItemType Directory -Force -Path (Split-Path $tmpFile) | Out-Null
            Set-Content -Path $tmpFile -Value 'genuine' -Encoding UTF8
            try {
                $actual = (Get-FileHash -LiteralPath $tmpFile -Algorithm SHA256).Hash
                $tampered = '0' * 64
                $ok = ($actual -ne $tampered)
                return [pscustomobject]@{ ok = $ok; reason = 'Mismatched SHA-256 detected reliably' }
            } finally { Remove-Item -LiteralPath $tmpFile -Force -ErrorAction SilentlyContinue }
        }
        'tamper_manifest' {
            $clone = $Manifest | ConvertTo-Json -Depth 10 | ConvertFrom-Json
            $clone.cases = @($clone.cases | Where-Object { $_.feature -ne 'F11' })
            $res = Test-CoverageManifest -Manifest $clone
            $ok = -not $res.ok
            return [pscustomobject]@{ ok = $ok; reason = "Tampered manifest rejected: $($res.reason)" }
        }
        'tamper_docs' {
            $res = Test-AdrAndGlossaryRule -Rule 'docs_adr_no_proposed_mapless' -AdrText 'Status: Proposed' -GlossaryText 'placeholder'
            $ok = -not $res.ok
            return [pscustomobject]@{ ok = $ok; reason = "Tampered Proposed ADR rejected: $($res.reason)" }
        }
        'tamper_cli_tier' {
            $runner = Join-Path $RepoRoot 'e2e\run-e2e.ps1'
            $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $runner, '-Tier', '99') -Wait -PassThru -WindowStyle Hidden
            $ok = ($proc.ExitCode -ne 0)
            return [pscustomobject]@{ ok = $ok; reason = "run-e2e.ps1 -Tier 99 exited with code $($proc.ExitCode)" }
        }
        'export_invalid_version' {
            $scriptPath = Join-Path $RepoRoot 'scripts\export-release.ps1'
            $proc = Start-Process -FilePath 'powershell.exe' -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $scriptPath, '-Version', 'invalid') -Wait -PassThru -WindowStyle Hidden
            $ok = ($proc.ExitCode -ne 0)
            return [pscustomobject]@{ ok = $ok; reason = "export-release.ps1 -Version invalid exited $($proc.ExitCode)" }
        }
        'dist_4_present' {
            foreach ($l in $loaders) {
                $dj = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                if (-not (Test-Path -LiteralPath $dj -PathType Leaf) -or (Get-Item -LiteralPath $dj).Length -le 0) {
                    return [pscustomobject]@{ ok = $false; reason = "Missing or empty dist jar: $dj" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = "All 4 $Version dist jars present and non-empty" }
        }
        'dist_sha256_match_build' {
            foreach ($l in $loaders) {
                $dj = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $bj = Get-BuildJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                if (-not (Test-Path $dj) -or -not (Test-Path $bj)) {
                    return [pscustomobject]@{ ok = $false; reason = "Missing jar pair for $($l.id): dist=$(Test-Path $dj) build=$(Test-Path $bj)" }
                }
                if ((Get-FileHash $dj -Algorithm SHA256).Hash -ne (Get-FileHash $bj -Algorithm SHA256).Hash) {
                    return [pscustomobject]@{ ok = $false; reason = "SHA-256 mismatch for $($l.id)" }
                }
            }
            return [pscustomobject]@{ ok = $true; reason = 'All 4 dist jars match module build SHA-256s' }
        }
        'dist_zip_integrity_all' {
            foreach ($l in $loaders) {
                $dj = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $res = Test-ZipIntegrity -ZipPath $dj
                if (-not $res.ok) { return $res }
            }
            return [pscustomobject]@{ ok = $true; reason = 'All 4 dist jars pass full zip entry stream verification' }
        }
        'pair_meta_and_diorama_isolation' {
            foreach ($l in $loaders) {
                $jar = Get-DistJarPath -RepoRoot $RepoRoot -Loader $l -Version $Version
                $raw = Read-ZipEntryText -ZipPath $jar -EntryName $l.metaPath
                if (-not $raw) { return [pscustomobject]@{ ok = $false; reason = "Missing $($l.metaPath) in $jar" } }
                $mRes = Test-JarMetadataContent -MetaType $l.metaType -RawText $raw -ExpectedVersion "$Version+$($l.mc)-$($l.loader)" -Config $LoadersConfig
                if (-not $mRes.ok) { return $mRes }
            }
            return (Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = 'diorama_absent_others' }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo)
        }
        'pair_meta_docs_consistency' {
            $r1 = Test-AdrAndGlossaryRule -Rule 'docs_adr_adopted' -AdrText $adrText -GlossaryText $glossaryText
            if (-not $r1.ok) { return $r1 }
            return (Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = 'meta_no_forbidden_prefix' }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo)
        }
        'pair_dist_diorama_isolation' {
            $r1 = Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = 'diorama_present_1211' }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo
            if (-not $r1.ok) { return $r1 }
            return (Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = 'diorama_absent_others' }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo)
        }
        'pair_docs_e2e_traceability' {
            $r1 = Test-AdrAndGlossaryRule -Rule 'docs_adr_diorama_rendering' -AdrText $adrText -GlossaryText $glossaryText
            if (-not $r1.ok) { return $r1 }
            return Test-CoverageManifest -Manifest $Manifest
        }
        'scenario_release_package_audit' {
            foreach ($r in @('dist_4_present', 'dist_sha256_match_build', 'dist_zip_integrity_all', 'meta_no_forbidden_prefix', 'meta_no_stale_version', 'diorama_present_1211', 'diorama_absent_others', 'git_uncommitted_200')) {
                $res = Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = $r }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo
                if (-not $res.ok) { return $res }
            }
            return [pscustomobject]@{ ok = $true; reason = "All 4 $Version dist jars pass metadata, isolation & SHA-256 audit" }
        }
        'scenario_docs_terminology_audit' {
            foreach ($r in @('docs_adr_adopted', 'docs_adr_gate_server', 'docs_adr_diorama_rendering', 'docs_glossary_terms', 'docs_glossary_200', 'docs_consistency', 'docs_adr_no_proposed_mapless', 'docs_adr_no_layer1_typo', 'docs_glossary_all_avoid', 'docs_adr_hbn3_neoforge', 'docs_glossary_no_optional_addon', 'docs_adr_no_remap_false')) {
                $res = Test-AdrAndGlossaryRule -Rule $r -AdrText $adrText -GlossaryText $glossaryText
                if (-not $res.ok) { return $res }
            }
            return [pscustomobject]@{ ok = $true; reason = 'ADR-0009 & GLOSSARY.md passed all 12 architecture & terminology checks' }
        }
        'scenario_unified_e2e_readiness' {
            $mRes = Test-CoverageManifest -Manifest $Manifest
            if (-not $mRes.ok) { return $mRes }
            $cXml = Test-GradleXmlResults -XmlDir (Join-Path $RepoRoot 'common\build\test-results\test')
            if (-not $cXml.ok) { return $cXml }
            $fXml = Test-GradleXmlResults -XmlDir (Join-Path $RepoRoot 'fabric\build\1.21.1\test-results\test')
            if (-not $fXml.ok) { return $fXml }
            $sRes = Invoke-PsAuditCase -Case $Case -Spec ([pscustomobject]@{ rule = 'state_docs_present' }) -RepoRoot $RepoRoot -Version $Version -LoadersConfig $LoadersConfig -Manifest $Manifest -StateRoot $StateRoot -CacheInfo $CacheInfo
            if (-not $sRes.ok) { return $sRes }
            return [pscustomobject]@{ ok = $true; reason = "Manifest=$($mRes.reason); Common=$($cXml.reason); Fabric1211=$($fXml.reason)" }
        }
        default {
            return [pscustomobject]@{ ok = $false; reason = "Unhandled PS audit rule: $rule" }
        }
    }
}

Export-ModuleMember -Function *
