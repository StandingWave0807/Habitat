# Run from the Habitat checkout. Only the disposable IDE profiles use synthetic Codex messages.
param([switch]$ResumeBuild)
$ErrorActionPreference='Stop'
Push-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
try {
    foreach ($tool in 'python.exe','jar.exe') {
        Get-Command $tool -CommandType Application -ErrorAction Stop | Out-Null
    }
    $java=Join-Path $env:LOCALAPPDATA 'Programs/IntelliJ IDEA/jbr/bin'
    if ($ResumeBuild) {
        Write-Host '[1/3] Resuming after offline regression; refreshing map fixtures only'
        & python.exe -B docs/architecture.py
        if ($LASTEXITCODE) { throw 'Failed to refresh map fixtures' }
    } else {
        Write-Host '[1/3] Offline regression and map checks'
        & "$PSScriptRoot/../test.ps1" -WithMap
    }
    Write-Host '[2/3] Build the plugin for the isolated IDEs'
    & "$PSScriptRoot/../build.ps1"
    $parent=Join-Path ([IO.Path]::GetTempPath()) ('habitat-199-'+[guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $parent | Out-Null
    Write-Host "[3/3] Isolated IDE logs and screenshots: $parent"
    foreach ($app in 'PyCharm','IDEA','Luma','Reading') {
        $options=@{Parent=$parent;IdeaTest=($app -in 'IDEA','Reading');Reading=($app -eq 'Reading');Luma=($app -eq 'Luma')}
        $launch=@(& "$PSScriptRoot/OfflineProject.ps1" @options)
        $folder=[string]$launch[-2]
        $processId=[int]$launch[-1]
        Write-Host "$app - $folder (PID $processId)"
        $process=Get-Process -Id $processId -ErrorAction SilentlyContinue
        if ($process -and !$process.WaitForExit(180000)) {
            throw "IDE did not exit within 180 seconds. Check $folder/result.txt and $folder/log/idea.log"
        }
        if (Test-Path -LiteralPath "$folder/result.txt") {
            Get-Content -LiteralPath "$folder/result.txt" -Encoding UTF8 -Tail 10
        }
        $name=Split-Path -Leaf $folder
        & python.exe -E -B "$PSScriptRoot/CheckOffline.py" $parent $java "$app=$name"
        if ($LASTEXITCODE) { throw "Acceptance failed for $app. Inspect $folder" }
    }
    if ($ResumeBuild) {
        Write-Host 'Habitat 1.9.9 stages 2-3 PASS (offline regression not rerun)'
    } else {
        Write-Host 'Habitat 1.9.9 automated acceptance PASS'
    }
} finally {
    Pop-Location
}