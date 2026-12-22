# Private study data

The source branch excludes generated study tables, indexes and archives. Keep data in a separate private repository. Never place access credentials in this source tree or the Android package. Earlier public sample releases can remain available through Git history.

## Phone access

Use **Connect private library** in the coach. Follow [GitHub's fine-grained token instructions](https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/managing-your-personal-access-tokens) on the phone. Select only the study repository, grant **Contents → Read-only** and choose an expiry date. Keep the default metadata access. Avoid any other permissions. Paste the token into the app on the phone. The setup checks the owner, repository name, ID, private visibility and ability to read the catalogue. It cannot determine which other repositories the token might access.

The app sends authenticated GET requests only to the GitHub REST API and refuses redirects. The credential is encrypted with an Android Keystore key. Disconnecting removes local credentials. It leaves already downloaded studies on this device. To end access on a lost device, revoke the token on GitHub.

## Build inputs

Use a private GitHub repository with a main branch. Keep its working copy outside this source repository or in ignored output. On a fresh checkout, restore the following folders before building.

| Private repository | Local build path |
| --- | --- |
| `v1/` | `android/packs/v1/` |
| `bundled/textures/` | `android/src/main/assets/textures/` |
| `bundled/study/` | `android/study/` |

Add `-PstudyRepo=OWNER/REPOSITORY -PstudyId=NUMERIC_ID` to the Gradle command. These two build settings select the repository. Authentication happens only on the phone. The `online` and `expanded` directories are read on demand and stay outside the APK.

## Automatic campaign uploads

Run `android/tools/sync-studies.py` on the solving computer with Python 3.11, JDK 21, Git and the expanded campaign's Python environment. It needs a clean, separate checkout of the private data repository on main, a working Git credential helper for GitHub, and the numeric ID of that private repository. The Android token is separate and needs only read access.

From the GTOpen checkout, set `$campaign`, `$privateCheckout`, `$ownerAndRepo` and `$numericId` to the local campaign directory, private checkout path, GitHub owner/repository and its numeric ID. Run the dry check before starting a new publisher.

```powershell
$options = @('--work', $campaign, '--source', $privateCheckout, '--repo', $ownerAndRepo, '--id', $numericId)
python android/tools/sync-studies.py @options --dry-run --state output/publisher-smoke
if ($LASTEXITCODE) { throw 'Resolve the verification error before publishing' }
python android/tools/sync-studies.py @options --interval 600
```

The publisher runs independently of the solver. It checks every ten minutes by default. A changing snapshot can wait until the next check. It reads completed model checkpoints, complete three-player ZIPs and committed SQLite results. It filters failed convergence checks, verifies card and table structure, checks SHA-256 digests, and decodes tables with the Android readers. Expanded pages retain stronger previously published examples. These checks detect inconsistencies and damage. They cannot establish that a simplified game reproduces full tournament strategy.

The publisher requires the exact HTTPS origin, repository ID, owner, private visibility, main branch and write access. It verifies GitHub metadata before synchronising and again just before every push. Each upload is one fast-forward commit of verified data and an aggregate progress file. Failed validation leaves the previous version available. The publisher checks the remote commit after a push. It never stages the source project or raw campaign folders.

- `online/` receives changed heads-up decision pages as batches are saved. Bundled BTN examples with separate ranges keep their own keys. Complete models and the final campaign snapshot also update the optional `v1/` ZIPs.
- `three/` holds a compressed, verified three-player texture table and index. The first interim update waits for at least 144 source flops.
- `expanded/` receives changed scenario manifests and pages as the extension saves results. Other scenarios stay in the library.
- `sync/progress.json` records aggregate coverage for idempotent retries. Keep the same campaign and repository together.

Use `publisher/status.json` and `publisher/last-upload.json` in the campaign directory to inspect progress. The active private checkout is `publisher/database`. An empty `publisher/CHECK` file wakes the next scan. An empty `publisher/STOP` file stops uploads without interrupting the solver. To resume, remove that marker and restart the same command. Keep the host awake while solving and uploading. Previously published data remains available with the PC off. The publisher exits after final exports or the retry window, which ends 24 hours after the original solve deadline.

To test the publication guards without a network, run `python android/tools/check-private-sync.py`. The expansion test `python android/tools/check-stage-expanded.py --classes PATH --sample PATH` takes compiled publisher classes and a completed example-trees folder. It uses disposable copies.

## Prepare future data manually

Use the completed local exports after reviewing their error and convergence reports. From the source checkout root, set `$release` to the base release directory, `$expanded` to the directory of scenario ZIPs and `$stage` to a fresh local output directory. Use JDK 21. Each command must succeed before continuing.

```powershell
$ErrorActionPreference = 'Stop'
$classes = 'output/private-tools'
$core = Get-ChildItem android/src/main/java/org/gtopen/coach/core -Filter '*.java' | Select-Object -ExpandProperty FullName
javac --release 17 -encoding UTF-8 -d $classes $core android/tools/PublishStudies.java android/tools/PublishExpanded.java android/checks/RemoteStudiesChecks.java
if ($LASTEXITCODE) { throw 'Compilation failed' }
java -Xmx768m -cp $classes org.gtopen.coach.core.PublishStudies "$stage/online" --release $release --button 12 android/src/main/assets/textures --button 20 android/src/main/assets/textures --button 30 android/src/main/assets/textures
if ($LASTEXITCODE) { throw 'Base generation failed' }
java -Xmx768m -cp $classes org.gtopen.coach.core.RemoteStudiesChecks "$stage/online"
if ($LASTEXITCODE) { throw 'Base verification failed' }
java -Xmx768m -cp $classes org.gtopen.coach.core.PublishExpanded "$stage/expanded" $expanded
if ($LASTEXITCODE) { throw 'Expansion generation failed' }
```

The generators validate the Android data before writing their indexes. Each online page contains its lookup key and a GTB1 table. Each expanded study has a catalogue entry, a manifest and one file per texture. File names use SHA-256. Clients validate size, digest, structure and limits before use.

Verify the receiving repository is private and matches the app's repository ID before updating it. Copy new objects and replace each complete index together. Preserve objects referenced by earlier cached catalogues. Use the base export's index and matching ZIPs for optional full-pack updates in `v1`. Keep unfinished exports, hand histories, logs, APKs and credentials out of both repositories. The generation commands above never upload files.
