# Run from the repository root with the normal Rust and JDK tools on PATH.
param([switch]$Wasi)
$ErrorActionPreference='Stop'
$target='target/texture-build'
$assets='android/src/main/assets/textures'
$raw=Join-Path $target ('solves-'+[guid]::NewGuid())
$roots=Get-Content "$assets/roots.tsv"
$build=@('build','--release','--locked','--target-dir',$target,'-p','solver','--example','android_textures','--no-default-features')
if ($Wasi) { $build+=@('--target','wasm32-wasip1') }
cargo @build
if ($LASTEXITCODE) { throw 'Solver build failed' }
foreach ($row in $roots) {
    $depth,$board,$iterations,$gap=$row.Split("`t")
    if ($Wasi) {
        node android/tools/solve-textures.mjs "$target/wasm32-wasip1/release/examples/android_textures.wasm" $raw $depth $iterations $board
    } else {
        & "$target/release/examples/android_textures" $raw $depth $iterations $board
    }
    if ($LASTEXITCODE) { throw "Solve failed at $depth BB on $board" }
}
$src=Get-ChildItem android/src/main/java/org/gtopen/coach/core -Filter '*.java' | Select-Object -ExpandProperty FullName
javac --release 17 -encoding UTF-8 -d "$target/classes" $src android/tools/PackTextures.java android/checks/BookChecks.java
if ($LASTEXITCODE) { throw 'Packer build failed' }
java -cp "$target/classes" org.gtopen.coach.core.PackTextures $raw "$raw/tables"
if ($LASTEXITCODE) { throw 'Packing failed' }
java -cp "$target/classes" org.gtopen.coach.core.BookChecks "$raw/tables"
if ($LASTEXITCODE) { throw 'Table checks failed' }
Copy-Item "$raw/tables/*.tsv" -Destination $assets
Write-Host "Texture tables updated. Raw outputs remain under $raw."
