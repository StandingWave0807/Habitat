param([Parameter(Mandatory=$true)][string]$Parent,[switch]$IdeaTest,[switch]$ScopeTest,[switch]$LiveCodex)
if(!$LiveCodex){throw "Live Codex test disabled. Use test.ps1 for offline checks."}
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$lab=Join-Path (Resolve-Path $Parent) ('pair-'+[guid]::NewGuid().ToString('N').Substring(0,8))
$lib=New-Item -ItemType Directory -Path "$lab/plugins/Habitat/lib" -Force
$stage=New-Item -ItemType Directory -Path "$lab/classes/META-INF" -Force
$ide="$env:LOCALAPPDATA\Programs\PyCharm"
$entry=if($ScopeTest){'ScopeLab'}else{'Lab'}
& "$ide/jbr/bin/javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "build/Habitat.jar;$ide/lib/*" -d "$lab/classes" "tests/$entry.java" tests/Capture.java
if($LASTEXITCODE){throw 'compile'}
Copy-Item build/Habitat.jar "$lib/Habitat.jar"
(Get-Content src/META-INF/plugin.xml -Raw).Replace('</extensions>','<postStartupActivity implementation="habitat.TO_REPLACE"/></extensions>').Replace("habitat.TO_REPLACE","habitat.$entry")|Set-Content "$stage/plugin.xml"
jar.exe uf "$lib/Habitat.jar" -C "$lab/classes" habitat -C "$lab/classes" META-INF/plugin.xml
if($LASTEXITCODE){throw 'package'}
New-Item -ItemType Directory "$lab/config/options" -Force|Out-Null
$sample=[System.IO.Path]::GetFullPath("$lab/sample")
$escaped=[System.Security.SecurityElement]::Escape($sample)
"<application><component name='Trusted.Paths'><option name='TRUSTED_PROJECT_PATHS'><map><entry key='$escaped' value='true'/></map></option></component></application>"|Set-Content "$lab/config/options/trusted-paths.xml"
if($ScopeTest){
 foreach($subdir in "examples","tests","build"){New-Item -ItemType Directory -Path "$sample/$subdir" | Out-Null}
 if($IdeaTest){
    'class Trial { public static void main(String[] args) { System.out.println("Demo only"); } }' |Set-Content "$sample/examples/Trial.java"
    'class PriceTest { void check() { assert Price.total(3) == 21; } }' |Set-Content "$sample/tests/PriceTest.java"
 }else{
    'print("Demo only")' |Set-Content "$sample/examples/trial.py"
    'from price import total' , 'def test_price(): assert total(3) == 21' |Set-Content "$sample/tests/test_price.py"
 }
 'ignored'|Set-Content "$sample/build/temp.py"
 'not for sharing'|Set-Content "$sample/secrets.py"
}
$lab
& "$PSScriptRoot/Launch.ps1" $lab -IdeaTest:$IdeaTest -LiveCodex:$LiveCodex


