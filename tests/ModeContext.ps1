# Local protocol check. The responder accepts synthetic data only, on loopback.
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
& "$project/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    $ide = "$env:LOCALAPPDATA\Programs\IntelliJ IDEA"
    $cp = "$project\build\Habitat.jar;$ide\lib\*;$stage"
    & "$ide\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp $cp -d $stage tests/ModeProbe.java
    if ($LASTEXITCODE) { throw 'Fixture compilation failed' }
    $version = & codex.exe --version
    $result = & python -B tests/ModeContext.py $stage "$ide\jbr\bin\java.exe" $cp
    if ($LASTEXITCODE) { throw 'Offline protocol check failed' }
    Write-Output $version
    Write-Output $result
}
