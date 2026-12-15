# Run from the project root. Only the directory created by this invocation is disposable.
param([Parameter(Mandatory)][scriptblock]$Action)
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)
try {
    $root = Join-Path $PWD.Path 'build'
    if (!(Test-Path -LiteralPath $root)) {
        New-Item -ItemType Directory -Path $root | Out-Null
    }
    $build = Get-Item -LiteralPath $root -Force
    if (!$build.PSIsContainer -or ($build.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Expected a local build directory at $root"
    }
    $leaf = '.stage-' + (New-Guid).ToString('N')
    $scratch = New-Item -ItemType Directory -Path (Join-Path $root $leaf)
    try {
        & $Action $scratch.FullName
    } finally {
        $resolved = (Resolve-Path -LiteralPath $scratch.FullName).ProviderPath
        if ((Split-Path -Parent $resolved) -ne $root -or (Split-Path -Leaf $resolved) -ne $leaf -or
            ((Get-Item -LiteralPath $root -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            ((Get-Item -LiteralPath $resolved -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) -or
            (Get-ChildItem -LiteralPath $resolved -Force -Recurse -Attributes ReparsePoint)) {
            throw "Unsafe staging path, left untouched: $resolved"
        }
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
} finally {
    Pop-Location
}
