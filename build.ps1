param([switch]$SourcesOnly, [switch]$IncludeLocalCli)
$ErrorActionPreference = 'Stop'
$sources = @(
    'Lang','English','Ink','GuideText','Reply','ProjectFiles','AtlasData',
    'SourceIndex','ProjectNotes','NoteTrail','GuidePolicy','GuideEvidence','GuidePacket',
    'GuideDraft','GuideDesk','GuidePass','GuideActions','GuideRevision','NoteLayer',
    'NoteConversion','ReadingLens','ReviewNotes','Session','Models','CodexLogin',
    'EditorContext','EditorQuestions','EditorRequest','HabitatSettings'
) | ForEach-Object { "src/$_.java" }
if ($SourcesOnly) { return $sources }
& "$PSScriptRoot/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    foreach ($ide in 'IntelliJ IDEA','PyCharm') {
        $homeDir = "$env:LOCALAPPDATA\Programs\$ide"
        $classes = Join-Path $stage $ide
        & "$homeDir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "$homeDir\lib\*" -d $classes @sources
        if ($LASTEXITCODE) { throw "Compilation failed for $ide" }
    }
    # Both packages use the same plugin ID. Release builds must be independent of the build machine.
    [xml]$descriptor = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'src/META-INF/plugin.xml'))
    foreach ($attribute in $descriptor.SelectNodes('//@class | //@implementation | //@serviceImplementation | //@factoryClass | //@instance')) {
        if ($attribute.Value.StartsWith('habitat.')) {
            $file = $attribute.Value.Replace('.','/') + '.class'
            if (-not (Test-Path -LiteralPath "$stage/PyCharm/$file")) { throw "Missing plugin class $file" }
        }
    }
    New-Item -ItemType Directory -Path "$stage/lang/META-INF" -Force | Out-Null
    [IO.File]::WriteAllText("$stage/lang/META-INF/habitat-en", "en")
    $english = Join-Path $stage 'Habitat-English.jar'
    & jar.exe cf $english -C "$stage/PyCharm" habitat -C src META-INF -C "$stage/lang" META-INF/habitat-en
    if ($LASTEXITCODE) { throw 'English packaging failed' }
    if ($IncludeLocalCli) {
        # Optional fallback for a private installation of the Chinese build.
        $cli = Get-Command codex.exe -ErrorAction SilentlyContinue
        if ($cli -and $cli.Source.StartsWith("$env:ProgramFiles\WindowsApps\OpenAI.Codex_", [StringComparison]::OrdinalIgnoreCase)) {
            [IO.File]::WriteAllText("$stage/PyCharm/habitat/local-cli.txt", $cli.Source)
        }
    }

    # Publish only a complete package. On failure the previous installable JAR stays in place.
    $candidate = Join-Path $stage 'Habitat.jar'
    & jar.exe cf $candidate -C "$stage/PyCharm" habitat -C src META-INF
    if ($LASTEXITCODE) { throw 'Packaging failed' }
    foreach ($package in @($candidate,$english)) {
        $outputJar = Join-Path $PWD.Path ("build/" + [IO.Path]::GetFileName($package))
        if ([IO.File]::Exists($outputJar)) {
            $backupJar = $package + '.previous'
            [IO.File]::Replace($package, $outputJar, $backupJar)
        } else {
            [IO.File]::Move($package, $outputJar)
        }
    }
}
if (Test-Path -LiteralPath "$PSScriptRoot/vscode/package.json") {
    & python -B "$PSScriptRoot/scripts/package_vscode.py"
    if ($LASTEXITCODE) { throw 'VSIX packaging failed' }
}
