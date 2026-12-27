param([switch]$WithMap, [string]$PreviewDirectory)
$ErrorActionPreference = 'Stop'
$cases = @(
    'TypographyTest','ReadingTest','GuideQualityTest','GuidePacketTest','ProjectFilesTest',
    'IdentityTest','ModelsTest','LoginTest','NoteConversionTest','MapLinksTest',
    'EditorLayoutTest','EditorSurfaceTest'
)
$testSources = @($cases + @('EnglishTest','OfflineChannel') | ForEach-Object { "tests/$_.java" })
$sources = @(& "$PSScriptRoot/build.ps1" -SourcesOnly)
& "$PSScriptRoot/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    if ($WithMap) {
        & python -B docs/architecture.py
        if ($LASTEXITCODE) { throw 'Failed to prepare map' }
    }
    & python -I -B "$PSScriptRoot/tests/recover_guides_test.py"
    if ($LASTEXITCODE) { throw 'Historical note recovery checks failed' }
    if ((Test-Path -LiteralPath "$PSScriptRoot/tests/vscode.test.js") -and (Get-Command node.exe -ErrorAction SilentlyContinue)) {
        & node.exe --test --test-concurrency=1 tests/vscode.test.js tests/vscode.reader.test.js
        if ($LASTEXITCODE) { throw 'VS Code offline checks failed' }
    }
    if ($PreviewDirectory) {
        $lumaEnglish = Join-Path $stage 'Luma'
        & python -I -B scripts/luma_english.py $lumaEnglish
        if ($LASTEXITCODE) { throw 'English preview fixture failed' }
    }
    foreach ($name in 'PyCharm','IntelliJ IDEA') {
        Write-Output "Offline checks on $name"
        $dir = "$env:LOCALAPPDATA\Programs\$name"
        $classes = Join-Path $stage $name
        & "$dir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "$dir\lib\*" -d $classes @sources
        if ($LASTEXITCODE) { throw "Source compilation failed for $name" }
        $cp = "$classes;$dir\lib\*;$PSScriptRoot\src"
        & "$dir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp $cp -d $classes @testSources
        if ($LASTEXITCODE) { throw 'Test compilation failed' }
        $flags = @('-XX:ActiveProcessorCount=2','-Djava.awt.headless=true','-DhabitatOffline=true')
        foreach ($language in 'zh','en') {
            $run = if ($language -eq 'en') { @('EnglishTest','EditorSurfaceTest') } else { $cases }
            if ($PreviewDirectory -and $name -eq 'IntelliJ IDEA' -and $language -eq 'en') {
                $run += 'EditorLayoutTest'
            }
            foreach ($test in $run) {
                $extra = @()
                if ($WithMap -and $test -eq 'MapLinksTest') { $extra = @('build/map') }
                if ($PreviewDirectory -and $name -eq 'IntelliJ IDEA' -and $test -in 'EditorLayoutTest','EditorSurfaceTest') {
                    $extra = @($PreviewDirectory)
                    if ($language -eq 'en' -and $test -eq 'EditorLayoutTest') {
                        $extra = @((Join-Path $PreviewDirectory 'en'), $lumaEnglish)
                    }
                }
                & "$dir\jbr\bin\java.exe" @flags "-Dhabitat.language=$language" -cp $cp "habitat.$test" @extra
                if ($LASTEXITCODE) { throw "Test failed: $test ($language)" }
            }
        }
    }
}
