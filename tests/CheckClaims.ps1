#requires -Version 7.4
# Build first. No model traffic. Both adapters write into the same disposable stage.
param([switch]$Details, [string]$Idea = (Join-Path $env:LOCALAPPDATA 'Programs\IntelliJ IDEA'))
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$cases = Join-Path $PSScriptRoot 'claims'
$version = (Get-Content "$root/vscode/package.json" -Raw | ConvertFrom-Json).version
$jar = Join-Path $root 'build/Habitat.jar'
$vsix = Join-Path $root "build/Habitat-$version.vsix"
$limits = [ordered]@{challenge=8; paraphrase=8; novel=12; 'held-out'=16}
# These were not detected by 2.11.0. Keep misses visible. Do not penalize improvements.
$unresolved = 'middle.py','range_sum.py','display.py','catalog.py','take_two.py','enabled.py'
& python -I -B "$cases/witnesses.py"
if ($LASTEXITCODE) { throw 'Input/output check failed' }
& "$root/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    [IO.Compression.ZipFile]::ExtractToDirectory($vsix, $stage)
    & "$Idea/jbr/bin/javac.exe" -J-XX:ActiveProcessorCount=1 -proc:none -encoding UTF-8 -cp "$jar;$Idea/lib/*" -d $stage "$cases/ClaimCases.java"
    if ($LASTEXITCODE) { throw 'Claim test compilation failed' }
    foreach ($group in $limits.Keys) {
        $file = Join-Path $cases "$group.json"
        $jb = @(& "$Idea/jbr/bin/java.exe" -XX:ActiveProcessorCount=1 -Xmx256m '-DhabitatOffline=true' '-DhabitatLiveCodex=false' '-Dhabitat.language=zh' -cp "$stage;$jar;$Idea/lib/*" habitat.ClaimCases $file $stage)
        if ($LASTEXITCODE) { throw "$group failed in the JetBrains package" }
        $vs = @(& node "$cases/cases.js" $file $stage)
        if ($LASTEXITCODE) { throw "$group failed in the VS Code package" }
        if ($jb.Count -ne $limits[$group] -or $vs.Count -ne $jb.Count -or (Compare-Object $jb $vs -CaseSensitive -SyncWindow 0)) {
            throw "$group has missing or inconsistent results"
        }
        $rows = @($jb | ConvertFrom-Csv -Delimiter ([char]9) -Header file,correct,incorrect)
        $warn = @($rows | Where-Object correct -eq 'advised')
        $blocked = @($rows | Where-Object correct -eq 'blocked')
        $quiet = @($rows | Where-Object incorrect -eq 'accepted')
        $review = @($rows | Where-Object incorrect -eq 'advised')
        $rejected = @($rows | Where-Object incorrect -eq 'blocked')
        if ($Details) { $jb }
        "$group ($($rows.Count) pairs) | correct: $($warn.Count) flagged, $($blocked.Count) blocked | incorrect: $($rejected.Count) blocked, $($review.Count) flagged, $($quiet.Count) missed"
        if ($quiet.Count) { "  Missed: $($quiet.file -join ', ')" }
        if ($blocked.Count -or $rows.Count -ne $quiet.Count + $review.Count + $rejected.Count -or
            ($quiet | Where-Object { $group -ne 'held-out' -or $_.file -notin $unresolved })) {
            throw "$group has a new silent error or rejected a correct description"
        }
    }
}
