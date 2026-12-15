param([Parameter(Mandatory=$true)][string]$Lab,[switch]$IdeaTest,[switch]$LiveCodex)
if(!$LiveCodex){throw "Live Codex test disabled. Use test.ps1 for offline checks."}
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$Lab=(Resolve-Path -LiteralPath $Lab).Path
if((Split-Path -Leaf $Lab) -notmatch '^pair-[0-9a-f]{8}$' -or !(Test-Path "$Lab/events.txt") -or !(Select-String "$Lab/events.txt" -Pattern 'ms PASS$' -Quiet)){throw "Need a completed sample from Lab.ps1"}
if(Get-Process -Id ([int](Get-Content "$Lab/pid")) -ErrorAction SilentlyContinue){throw "Wait for the lab IDE to close"}
if(Test-Path "$Lab/reopen.txt"){throw "Reuse only a fresh Lab test"}
$dest=New-Item -ItemType Directory "$Lab/recheck/META-INF"
$ide="$env:LOCALAPPDATA\Programs\PyCharm"
& "$ide/jbr/bin/javac.exe" -proc:none -cp "build/Habitat.jar;$ide/lib/*" -d "$Lab/recheck" tests/Reopen.java tests/Capture.java
if($LASTEXITCODE){throw 'compile'}
Copy-Item build/Habitat.jar "$Lab/plugins/Habitat/lib/Habitat.jar"
(Get-Content src/META-INF/plugin.xml -Raw).Replace('</extensions>','<postStartupActivity implementation="habitat.Reopen"/></extensions>')|Set-Content "$dest/plugin.xml"
jar.exe uf "$Lab/plugins/Habitat/lib/Habitat.jar" -C "$Lab/recheck" habitat -C "$Lab/recheck" META-INF/plugin.xml
if($LASTEXITCODE){throw 'package'}
& "$PSScriptRoot/Launch.ps1" $Lab -IdeaTest:$IdeaTest -LiveCodex:$LiveCodex
