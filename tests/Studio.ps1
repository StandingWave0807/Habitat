# Isolated acceptance only. Live mode requires a separate authorization for that single project and budget.
param([Parameter(Mandatory=$true)][string]$Parent,[switch]$IdeaTest,[switch]$LiveCodex)
if($LiveCodex -and -not $IdeaTest){throw "Live acceptance uses one fixed IntelliJ IDEA project"}
$ErrorActionPreference="Stop"
Set-Location (Split-Path $PSScriptRoot)
$ide="$env:LOCALAPPDATA\Programs\PyCharm"
if($IdeaTest){$ide="$env:LOCALAPPDATA\Programs\IntelliJ IDEA"}
$sandbox=Join-Path (Resolve-Path -LiteralPath $Parent) ("studio-"+[guid]::NewGuid().ToString("N").Substring(0,10))
if($LiveCodex){
    $sandbox=Join-Path (Resolve-Path -LiteralPath $Parent) "studio-110-live"
    if(Test-Path -LiteralPath $sandbox){throw "Integration already reserved. No retry."}
    if($env:HABITAT_ACCEPTANCE_110 -cne 'one-thread-two-turns'){throw "Explicit authorization required"}
    New-Item -ItemType Directory -Path $sandbox|Out-Null
    New-Item -ItemType File -Path "$sandbox/authorized.once"|Out-Null
}
$lib=New-Item -ItemType Directory -Path "$sandbox/plugins/Habitat/lib" -Force
$stage=New-Item -ItemType Directory -Path "$sandbox/classes/META-INF" -Force
& "$ide/jbr/bin/javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "build/Habitat.jar;$ide/lib/*;$ide/plugins/platform-testRunner-plugin/lib/modules/*" -d "$sandbox/classes" tests/Studio.java tests/Capture.java tests/OfflineChannel.java tests/StudioChannel.java
if($LASTEXITCODE){throw 'Fixture compilation failed'}
Copy-Item build/Habitat.jar "$lib/Habitat.jar"
$descriptor=[IO.File]::ReadAllText((Join-Path $PWD.Path 'src/META-INF/plugin.xml'),[Text.Encoding]::UTF8)
$descriptor=$descriptor.Replace('factoryClass="habitat.MapWindow"','factoryClass="habitat.Studio"').Replace('</extensions>','<configurationType implementation="habitat.Studio$Type"/><programRunner implementation="habitat.Studio$Runner"/><postStartupActivity implementation="habitat.Studio"/></extensions>')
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
foreach($d in ".habitat","src","src/META-INF","tests","example-luma","example-luma/images","example-luma/.habitat"){
    New-Item -ItemType Directory -Force "$root/sample/$d"|Out-Null
}
Copy-Item -LiteralPath build/map/.habitat/atlas.json -Destination "$root/sample/.habitat/"
Copy-Item -LiteralPath example-luma/.habitat/atlas.json,example-luma/.habitat/project.hab -Destination "$root/sample/example-luma/.habitat/"
Copy-Item example-luma/*.py "$root/sample/example-luma/"
Copy-Item example-luma/images/*.py "$root/sample/example-luma/images/"
Copy-Item src/*.java -Exclude Pair.java -Destination "$root/sample/src/"
Copy-Item src/META-INF/plugin.xml "$root/sample/src/META-INF/"
Copy-Item tests/*Test.java -Exclude StudioBudgetTest.java -Destination "$root/sample/tests/"
Copy-Item -LiteralPath tests/guide-cases.json -Destination "$root/sample/tests/"
Copy-Item -LiteralPath tests/OfflineChannel.java -Destination "$root/sample/tests/"
Copy-Item -LiteralPath build.ps1 -Destination "$root/sample/"
New-Item -ItemType Directory -Path "$root/sample/scripts" | Out-Null
Copy-Item -LiteralPath scripts/Invoke-BuildStage.ps1 -Destination "$root/sample/scripts/"
(Get-Content -LiteralPath test.ps1 -Raw).Replace(" tests/Studio.java tests/StudioChannel.java tests/StudioBudgetTest.java","").Replace(",'StudioBudgetTest'","") | Set-Content "$root/sample/test.ps1" -Encoding utf8
Copy-Item -LiteralPath tests/StudioVerify.py -Destination "$root/"
Copy-Item -LiteralPath build/Habitat.jar -Destination "$root/product.jar"
$python=(Get-Command python.exe).Source
$cp=($launch.bootClassPathJarNames|ForEach-Object{"$ide/lib/$_"}) -join ';'
$opts=@(Get-Content "$ide/$($launch.vmOptionsFilePath)" | Where-Object {$_ -match '^-'})
$opts+=$launch.additionalJvmArguments|ForEach-Object {$_.Replace('%IDE_HOME%',$ide)}
$opts+=@("-Dhabitat.studio=$root","-Dstudio.python=$python","-Dstudio.ide=$ide")
$environment=@{HABITAT_CODEX="$root/no-cli.exe";CODEX_HOME="$root/empty"}
if($LiveCodex){
    $opts+=@("-DhabitatLiveCodex=true","-DhabitatOffline=false")
    $environment=@{HABITAT_CODEX=(Get-Command codex.exe -CommandType Application).Source}
}else{
    $opts+=@("-DhabitatLiveCodex=false","-DhabitatOffline=true")
}
$opts+=@("-Didea.config.path=$root/config","-Didea.system.path=$root/system","-Didea.plugins.path=$root/plugins","-Didea.log.path=$root/log","-XX:ActiveProcessorCount=2","-Didea.is.internal=false","-Dide.experimental.ui.onboarding=false","-Didea.initially.ask.config=false","-Dide.no.platform.update=true","-Didea.suppress.statistics.report=true","-Didea.trust.all.projects=false","-classpath",$cp,'com.intellij.idea.Main',"$root/sample")
if(!$LiveCodex -and ($opts -contains "-DhabitatLiveCodex=true" -or $opts -notcontains "-DhabitatOffline=true")){throw "Requires offline mode"}
$opts|ForEach-Object {'"'+$_.Replace('\','/').Replace('"','')+'"'}|Set-Content -Encoding utf8NoBOM "$root/args"
$proc=Start-Process -FilePath "$ide/jbr/bin/java.exe" -ArgumentList "@$root/args" -WorkingDirectory "$ide/bin" -RedirectStandardError "$root/err" -RedirectStandardOutput "$root/stdout" -Environment $environment -WindowStyle Hidden -PassThru
$proc.Id|Set-Content "$root/pid"
$proc.Id



