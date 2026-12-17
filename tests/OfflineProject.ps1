# Disposable IDE test with synthetic protocol messages only.
param([Parameter(Mandatory=$true)][string]$Parent,[switch]$IdeaTest,[switch]$Luma,[switch]$Reading)
if($Reading -and (!$IdeaTest -or $Luma)){throw "The Habitat reading fixture requires IDEA"}
if($IdeaTest -and $Luma){throw "Luma uses PyCharm"}
$ErrorActionPreference="Stop"
Set-Location (Split-Path $PSScriptRoot)
$ide="$env:LOCALAPPDATA\Programs\PyCharm"
if($IdeaTest){$ide="$env:LOCALAPPDATA\Programs\IntelliJ IDEA"}
$sandbox=Join-Path (Resolve-Path -LiteralPath $Parent) ("offline-"+[guid]::NewGuid().ToString("N").Substring(0,10))
$lib=New-Item -ItemType Directory -Path "$sandbox/plugins/Habitat/lib" -Force
$stage=New-Item -ItemType Directory -Path "$sandbox/classes/META-INF" -Force
& "$ide/jbr/bin/javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "build/Habitat.jar;$ide/lib/*" -d "$sandbox/classes" tests/OfflineProject.java tests/OfflineChannel.java tests/Capture.java
if($LASTEXITCODE){throw 'Fixture compilation failed'}
Copy-Item build/Habitat.jar "$lib/Habitat.jar"
$descriptor=[IO.File]::ReadAllText((Join-Path $PWD.Path 'src/META-INF/plugin.xml'),[Text.Encoding]::UTF8)
$descriptor=$descriptor.Replace('factoryClass="habitat.MapWindow"','factoryClass="habitat.OfflineProject"').Replace('</extensions>','<postStartupActivity implementation="habitat.OfflineProject"/></extensions>')
[IO.File]::WriteAllText("$stage/plugin.xml",$descriptor,[Text.UTF8Encoding]::new($false))
jar.exe uf "$lib/Habitat.jar" -C "$sandbox/classes" habitat -C "$sandbox/classes" META-INF/plugin.xml
if($LASTEXITCODE){throw 'Fixture packaging failed'}
New-Item -ItemType Directory -Path "$sandbox/config/options" -Force|Out-Null
$sample=[System.IO.Path]::GetFullPath("$sandbox/sample")
$escaped=[System.Security.SecurityElement]::Escape($sample)
"<application><component name='Trusted.Paths'><option name='TRUSTED_PROJECT_PATHS'><map><entry key='$escaped' value='true'/></map></option></component></application>"|Set-Content "$sandbox/config/options/trusted-paths.xml"
$sandbox
$launch=(Get-Content "$ide\product-info.json" -Raw|ConvertFrom-Json).launch[0]
$root=$sandbox.Replace('\','/')
foreach($d in "config/options","system","plugins","log","sample"){New-Item -ItemType Directory -Force "$root/$d"|Out-Null}
$fixture=if($IdeaTest){"example-java"}else{"example"}
New-Item -ItemType Directory "$root/sample/.habitat" | Out-Null
if($Reading){
    New-Item -ItemType Directory "$root/sample/src" | Out-Null
    Copy-Item -LiteralPath "build/map/.habitat/atlas.json","build/map/.habitat/project.hab" -Destination "$root/sample/.habitat"
    Copy-Item src/*.java -Exclude Pair.java -Destination "$root/sample/src/"
    New-Item -ItemType Directory "$root/sample/tests" | Out-Null
    Copy-Item -LiteralPath tests/AtlasTest.java,tests/LoginTest.java -Destination "$root/sample/tests/"
}elseif($Luma){
    New-Item -ItemType Directory "$root/sample/images" | Out-Null
    Copy-Item -LiteralPath "example-luma/.habitat/atlas.json","example-luma/.habitat/project.hab" -Destination "$root/sample/.habitat"
    Copy-Item example-luma/*.py "$root/sample"
    Copy-Item example-luma/images/*.py "$root/sample/images"
}else{
    Copy-Item -LiteralPath "build/map/$fixture/.habitat/atlas.json" -Destination "$root/sample/.habitat/atlas.json"
    if($IdeaTest){Copy-Item example-java/*.java "$root/sample"}else{Copy-Item example/*.py "$root/sample"}
}
if(!$Luma){
    $blank=if($IdeaTest){"Blank.java"}else{"blank.py"}
    New-Item -ItemType File -Path "$root/sample/$blank" | Out-Null
}
$cp=($launch.bootClassPathJarNames|ForEach-Object{"$ide/lib/$_"}) -join ';'
$opts=@(Get-Content "$ide/$($launch.vmOptionsFilePath)" | Where-Object {$_ -match '^-'})
$opts+=$launch.additionalJvmArguments|ForEach-Object {$_.Replace('%IDE_HOME%',$ide)}
if($Luma){$opts+="-Dhabitat.sample=luma"}
if($Reading){$opts+="-Dhabitat.sample=reading"}elseif($IdeaTest){$opts+="-Dhabitat.sample=java"}
$opts+=@("-Didea.config.path=$root/config","-Didea.system.path=$root/system","-Didea.plugins.path=$root/plugins","-Didea.log.path=$root/log","-Dhabitat.offlineFixture=$root","-DhabitatOffline=true","-DhabitatLiveCodex=false","-XX:ActiveProcessorCount=2","-Didea.is.internal=false","-Dide.experimental.ui.onboarding=false","-Didea.initially.ask.config=false","-Dide.no.platform.update=true","-Didea.suppress.statistics.report=true","-Didea.trust.all.projects=false","-classpath",$cp,'com.intellij.idea.Main',"$root/sample")
if($opts -contains "-DhabitatLiveCodex=true" -or $opts -notcontains "-DhabitatOffline=true"){throw "Requires offline mode"}
$arguments=@($opts|ForEach-Object {'"'+$_.Replace('\','/').Replace('"','')+'"'})
[IO.File]::WriteAllLines("$root/args",[string[]]$arguments,[Text.UTF8Encoding]::new($false))
$previousCli=$env:HABITAT_CODEX
$previousHome=$env:CODEX_HOME
try {
    $env:HABITAT_CODEX="$root/no-cli.exe"
    $env:CODEX_HOME="$root/empty"
    $proc=Start-Process -FilePath "$ide/jbr/bin/java.exe" -ArgumentList ('"@'+$root+'/args"') -WorkingDirectory "$ide/bin" -RedirectStandardError "$root/err" -RedirectStandardOutput "$root/stdout" -WindowStyle Hidden -PassThru
} finally {
    $env:HABITAT_CODEX=$previousCli
    $env:CODEX_HOME=$previousHome
}
$proc.Id|Set-Content "$root/pid"
$proc.Id



