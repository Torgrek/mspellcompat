$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$testRoot = Join-Path $root 'tests/biolith-fast-search'
$outRoot = Join-Path ([System.IO.Path]::GetTempPath()) ("mspell-biolith-test-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $outRoot | Out-Null

try {
    $sources = @()
    $sources += Get-ChildItem -Path (Join-Path $testRoot 'stubs') -Recurse -Filter '*.java' | ForEach-Object { $_.FullName }
    $sources += @(
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeNodeDistance.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeTargetArray.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeSearchCache.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/mixin/biolith/MixinBiolithClimateRTreeFastSearch.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/compat/biolith/BiolithTargetPointArrayCache.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchCacheLifecycle.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/compat/biolith/BiolithSearchResultCache.java'),
        (Join-Path $root 'src/main/java/com/misp/mspellcompat/compat/biolith/BiolithRTreeFastSearch.java'),
        (Join-Path $testRoot 'BiolithRTreeFastSearchTest.java')
    )

    & javac --release 21 -Xlint:all -d $outRoot @sources
    if ($LASTEXITCODE -ne 0) { throw "javac failed with exit code $LASTEXITCODE" }

    & java -cp $outRoot BiolithRTreeFastSearchTest
    if ($LASTEXITCODE -ne 0) { throw "Biolith test failed with exit code $LASTEXITCODE" }
}
finally {
    Remove-Item -LiteralPath $outRoot -Recurse -Force -ErrorAction SilentlyContinue
}
