param([switch]$WithMap)
$ErrorActionPreference = 'Stop'
$sources = @(& "$PSScriptRoot/build.ps1" -SourcesOnly)
& "$PSScriptRoot/scripts/Invoke-BuildStage.ps1" {
    param($stage)
    if ($WithMap) {
        & python -B docs/architecture.py
        if ($LASTEXITCODE) { throw 'Failed to prepare map' }
    }
    foreach ($name in 'PyCharm','IntelliJ IDEA') {
        Write-Output "Offline checks on $name"
        $dir = "$env:LOCALAPPDATA\Programs\$name"
        $classes = Join-Path $stage $name
        & "$dir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp "$dir\lib\*;$dir\plugins\platform-testRunner-plugin\lib\modules\*" -d $classes @sources
        if ($LASTEXITCODE) { throw "Source compilation failed for $name" }
        $cp = "$classes;$dir\lib\*;$dir\plugins\platform-testRunner-plugin\lib\modules\*"
        & "$dir\jbr\bin\javac.exe" -J-XX:ActiveProcessorCount=2 -proc:none -encoding UTF-8 -cp $cp -d $classes tests/ReadingTest.java tests/GuideQualityTest.java tests/StreamTest.java tests/FollowTest.java tests/SessionTest.java tests/AtlasTest.java tests/DecisionTest.java tests/ProjectFilesTest.java tests/IdentityTest.java tests/ModelsTest.java tests/LoginTest.java tests/MapLinksTest.java tests/OfflineChannel.java tests/FeatureTest.java tests/PairTest.java tests/Capture.java tests/Studio.java tests/StudioChannel.java tests/StudioBudgetTest.java
        if ($LASTEXITCODE) { throw 'Test compilation failed' }
        foreach ($test in 'ReadingTest','GuideQualityTest','StreamTest','FollowTest','AtlasTest','ProjectFilesTest','IdentityTest','ModelsTest','LoginTest','MapLinksTest','FeatureTest','PairTest','StudioBudgetTest') {
            $extra = @()
            if ($WithMap -and $test -eq 'FeatureTest') { $extra = @('build/map') }
            if ($WithMap -and $test -eq 'MapLinksTest') { $extra = @('build/map',"build/map/Habitat-map-$name.png") }
            & "$dir\jbr\bin\java.exe" -XX:ActiveProcessorCount=2 "-Djava.awt.headless=true" "-DhabitatOffline=true" -cp $cp "habitat.$test" @extra
            if ($LASTEXITCODE) { throw "Test failed: $test" }
        }
    }
}
