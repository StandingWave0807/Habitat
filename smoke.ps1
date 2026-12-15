param([switch]$LiveCodex)
$ErrorActionPreference = 'Stop'
& "$PSScriptRoot/test.ps1"
if (!$LiveCodex) { Write-Output 'Offline checks only. No Codex session requested.'; return }

# The offline checks have already disposed of their classes.
& "$PSScriptRoot/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    $dir = "$env:LOCALAPPDATA\Programs\PyCharm"
    $cp = "build/Habitat.jar;$dir\lib\intellij.libraries.gson.jar;$stage"
    & "$dir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp $cp -d $stage tests/SessionTest.java
    if ($LASTEXITCODE) { throw 'Session test compilation failed' }
    & "$dir\jbr\bin\java.exe" -DhabitatLiveCodex=true -cp $cp habitat.SessionTest (Get-Command codex.exe).Source
    if ($LASTEXITCODE) { throw 'Session test failed' }
}
