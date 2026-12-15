param([string]$sandbox,[switch]$IdeaTest,[switch]$LiveCodex)
if(!$LiveCodex){throw "Live Codex test disabled. Use test.ps1 for offline checks."}
$ErrorActionPreference='Stop'
$ide="$env:LOCALAPPDATA\Programs\PyCharm"
if($IdeaTest){$ide="$env:LOCALAPPDATA\Programs\IntelliJ IDEA"}
$launch=(Get-Content "$ide\product-info.json" -Raw|ConvertFrom-Json).launch[0]
$root=$sandbox.Replace('\','/')
foreach($d in "config/options","system","plugins","log","sample"){New-Item -ItemType Directory -Force "$root/$d"|Out-Null}
if($IdeaTest){Copy-Item example-java/*.java "$root/sample"}else{Copy-Item example/*.py "$root/sample"}
$cp=($launch.bootClassPathJarNames|ForEach-Object{"$ide/lib/$_"}) -join ';'
$opts=@(Get-Content "$ide/$($launch.vmOptionsFilePath)" | Where-Object {$_ -match '^-'})
$opts+=$launch.additionalJvmArguments|ForEach-Object {$_.Replace('%IDE_HOME%',$ide)}
if($IdeaTest){$opts+="-Dhabitat.sample=java"}
$opts+=@("-Didea.config.path=$root/config","-Didea.system.path=$root/system","-Didea.plugins.path=$root/plugins","-Didea.log.path=$root/log","-Dhabitat.lab=$root","-DhabitatLiveCodex=true","-XX:ActiveProcessorCount=2","-Didea.is.internal=false","-Dide.experimental.ui.onboarding=false","-Didea.initially.ask.config=false","-Dide.no.platform.update=true","-Didea.suppress.statistics.report=true","-Didea.trust.all.projects=false","-classpath",$cp,'com.intellij.idea.Main',"$root/sample")
$opts|ForEach-Object {'"'+$_.Replace('\','/').Replace('"','')+'"'}|Set-Content -Encoding utf8NoBOM "$root/args"
$proc=Start-Process -FilePath "$ide/jbr/bin/java.exe" -ArgumentList "@$root/args" -WorkingDirectory "$ide/bin" -RedirectStandardError "$root/err" -RedirectStandardOutput "$root/stdout" -WindowStyle Hidden -PassThru
$proc.Id|Set-Content "$root/pid"
$proc.Id



