# On-demand practice tables

Turn on **Online practice lookup** in the coach. The app still checks the offline library immediately. A separate background task requests one decision page for a supported heads-up, chip EV practice decision. The phone matches the board texture, latest street change and hand group locally. GitHub receives a request for the public index or a hashed file, which can identify the study being requested. No cards, hand histories or player names are sent.

The first catalogue includes 192 pages. The dedicated BTN versus BB single-raise models at 12 and 20 BB come from the included training data. The shared 20 BB early opener versus BB, late opener versus BB and late opener versus BB in a three-bet pot each use a snapshot of 48 solved flops. The shared late opener model and the dedicated button model have different ranges. Their keys remain distinct even when both have the same scenario ID. Absent pages, unmatched hand groups and failed downloads leave the local analysis available.

Each line of `index.tsv` contains the model and page key, compressed byte count and SHA-256 digest separated by tabs. The app fetches `<digest>.gtz`. Unpacking gzip yields the key, one line feed and a GTB1 decision table. The app checks size, hash, key, street and codec integrity before caching the page. It refreshes the catalogue after an hour when a lookup is requested. The phone can retain up to 12 MiB of recent pages and index data. Android may reclaim cached files. Full downloaded packs and bundled tables remain separate.

## Rebuild from a completed campaign

Run from the repository root in PowerShell with JDK 21. Set `$release` to the campaign's completed `release` folder containing `index.tsv` and its SHA-named ZIPs. The example reads only completed study artifacts. It does not start or modify a campaign.

```powershell
$release = 'C:\path\to\campaign\release'
$classes = 'target/online-tools'
$build = 'target/online-publication'
$core = Get-ChildItem android/src/main/java/org/gtopen/coach/core -Filter '*.java' | Select-Object -ExpandProperty FullName
javac --release 17 -encoding UTF-8 -d $classes $core android/tools/PublishStudies.java android/checks/RemoteStudiesChecks.java
if ($LASTEXITCODE) { throw 'Compile failed' }
java -Xmx768m -cp $classes org.gtopen.coach.core.PublishStudies $build --release $release --button 12 android/src/main/assets/textures --button 20 android/src/main/assets/textures --button 30 android/src/main/assets/textures
if ($LASTEXITCODE) { throw 'Publication build failed' }
```

Use a fresh output folder for each build. For an individual exported campaign model, replace `--release $release` with one or more `--model MODEL_ID TABLE_DIRECTORY` pairs. The directory must contain the TSV files exported by `PackTextures --export` for that model. Reserve `--button` for the dedicated BTN charts. The generator validates hashes on release archives, round-trips the tables, and checks each generated page using the Android reader.

Copy the generated `.gtz` files to `android/packs/online/` before replacing `index.tsv`. Keep previously referenced hashes available while cached indexes expire. Run the following offline checks on the staged catalogue before publishing. They expect dedicated 12 and 20 BB button pages and the shared 20 BB late opener versus BB single-raise and three-bet pages.

```powershell
Push-Location android
try {
    java -Xmx768m -cp ../target/online-tools org.gtopen.coach.core.RemoteStudiesChecks
    if ($LASTEXITCODE) { throw 'Catalogue checks failed' }
} finally {
    Pop-Location
}
```

The generator writes local files only. The Android reader uses `android/packs/online/` on the `codex/android-tournament-coach` branch of `stevenp-hash/GTOpen`. Publish only the catalogue and synthetic page files. Keep raw solves, checkpoints and personal data outside this folder.
