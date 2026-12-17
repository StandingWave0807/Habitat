param([switch]$SourcesOnly)
$ErrorActionPreference = 'Stop'
$sources = @(
    'MapWindow','Session','Models','CodexLogin','FirstRun','ModelPicker','LiveEdit','Presence','AtlasData','SourceIndex','NodeDetails',
    'Atlas','AtlasEditorProvider','Ink','Workbench','ProjectBook','Intent','ThreadBar','TaskMemory','FeatureTask',
    'FeatureDeck','FeatureScope','FeatureFlow','EditorEvents','ProjectFiles','FileReview',
    'GuideDraft','GuideDesk','ReadingLens','Lesson','Conversations','GuidePolicy','IdeTool','ProjectBridge','ProjectNotes','NoteLayer','NoteConversion','Acceptance','Verification','Experience'
) | ForEach-Object { "src/$_.java" }
if ($SourcesOnly) { return $sources }
& "$PSScriptRoot/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    foreach ($ide in 'IntelliJ IDEA','PyCharm') {
        $homeDir = "$env:LOCALAPPDATA\Programs\$ide"
        $classes = Join-Path $stage $ide
        & "$homeDir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "$homeDir\lib\*;$homeDir\plugins\platform-testRunner-plugin\lib\modules\*" -d $classes @sources
        if ($LASTEXITCODE) { throw "Compilation failed for $ide" }
    }
    $cli = Get-Command codex.exe -ErrorAction SilentlyContinue
    if ($cli -and $cli.Source.StartsWith("$env:ProgramFiles\WindowsApps\OpenAI.Codex_", [StringComparison]::OrdinalIgnoreCase)) {
        [IO.File]::WriteAllText("$stage/PyCharm/habitat/local-cli.txt", $cli.Source)
    }

    # Publish only a complete package. On failure the previous installable JAR stays in place.
    $candidate = Join-Path $stage 'Habitat.jar'
    & jar.exe cf $candidate -C "$stage/PyCharm" habitat -C src META-INF
    if ($LASTEXITCODE) { throw 'Packaging failed' }
    $outputJar = Join-Path $PWD.Path 'build/Habitat.jar'
    if ([IO.File]::Exists($outputJar)) {
        $backupJar = Join-Path $stage 'Habitat.previous.jar'
        [IO.File]::Replace($candidate, $outputJar, $backupJar)
    } else {
        [IO.File]::Move($candidate, $outputJar)
    }
}
