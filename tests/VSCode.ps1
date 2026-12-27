#requires -Version 7.4
param([Parameter(Mandatory=$true)][string]$Parent, [string]$CodePath)
$ErrorActionPreference = 'Stop'
$repo = Split-Path $PSScriptRoot -Parent
if (-not $CodePath) {
    $cmd = (Get-Command code.cmd -CommandType Application -ErrorAction Stop).Source
    $CodePath = Join-Path (Split-Path (Split-Path $cmd -Parent) -Parent) 'Code.exe'
}
$code = (Resolve-Path -LiteralPath $CodePath).Path
$install = Split-Path $code -Parent
$cli = Get-ChildItem -Path "$install\*\resources\app\out\cli.js","$install\resources\app\out\cli.js" -File -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName
if (-not $cli) { throw 'Unable to locate the VS Code CLI.' }
$version = (Get-Content -Raw "$repo\vscode\package.json" | ConvertFrom-Json).version
$vsix = (Resolve-Path "$repo\build\Habitat-$version.vsix").Path
$homePath = Join-Path (Resolve-Path -LiteralPath $Parent).Path ('vs-habitat-' + [Guid]::NewGuid().ToString('N').Substring(0,10))
New-Item -ItemType Directory -Path $homePath | Out-Null
foreach ($dir in @('profile','data\User','extensions','harness','Luma\.habitat','Luma\images')) {
    New-Item -ItemType Directory -Path "$homePath\$dir" -Force | Out-Null
}
foreach ($file in @('app.py','storage.py','test_loader.py','images\__init__.py','images\loader.py','images\network.py','.habitat\project.hab','.habitat\atlas.json')) {
    Copy-Item -LiteralPath "$repo\example-luma\$file" -Destination "$homePath\Luma\$file"
}
@{ 'workbench.startupEditor'='none'; 'security.workspace.trust.enabled'=$false; 'update.mode'='none';
   'telemetry.telemetryLevel'='off'; 'extensions.autoCheckUpdates'=$false; 'extensions.autoUpdate'=$false;
   'habitat.codexPath'="$homePath\no-codex.exe"; 'habitat.language'='zh'; 'chat.disableAIFeatures'=$true
} | ConvertTo-Json | Set-Content -Encoding utf8NoBOM "$homePath\data\User\settings.json"
'{"name":"habitat-tests","publisher":"local","version":"0.0.1","engines":{"vscode":"^1.100.0"},"main":"./index.js","activationEvents":["*"]}' |
    Set-Content -Encoding utf8NoBOM "$homePath\harness\package.json"
'exports.activate = () => {};' | Set-Content -Encoding utf8NoBOM "$homePath\harness\index.js"
$envConfig = @{ ELECTRON_RUN_AS_NODE='1'; VSCODE_IPC_HOOK_CLI=$null; VSCODE_PORTABLE=$null; CODEX_HOME="$homePath\profile" }
$isolated = "--user-data-dir=""$homePath\data"" --extensions-dir=""$homePath\extensions"" --disable-telemetry --disable-updates"
Write-Output $homePath
$installProcess = Start-Process -FilePath $code -ArgumentList """$cli"" $isolated --install-extension ""$vsix"" --force" -Environment $envConfig -WindowStyle Hidden -Wait -PassThru -RedirectStandardOutput "$homePath\install.txt" -RedirectStandardError "$homePath\install.err"
Get-Content "$homePath\install.txt"
if ($installProcess.ExitCode) { Get-Content "$homePath\install.err"; throw "VSIX installation failed ($($installProcess.ExitCode))." }
$envConfig.ELECTRON_RUN_AS_NODE=$null
$testArgs = "--new-window $isolated --skip-welcome --skip-release-notes --disable-workspace-trust --disable-gpu --extensionDevelopmentPath=""$homePath\harness"" --extensionTestsPath=""$PSScriptRoot\vscode.integration.js"" ""$homePath\Luma"""
$process = Start-Process -FilePath $code -ArgumentList $testArgs -Environment $envConfig -WindowStyle Hidden -PassThru -RedirectStandardOutput "$homePath\host.txt" -RedirectStandardError "$homePath\host.err"
$process.Id | Set-Content "$homePath\pid"
if (-not $process.WaitForExit(100000)) { throw "Test timed out in $homePath (PID $($process.Id))" }
$lines = Get-Content -LiteralPath "$homePath\result.txt"
$lines
if ($process.ExitCode -ne 0 -or $lines[-1] -ne 'PASS') { throw "VS Code test failed. See $homePath." }
