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

## Prepare future data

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
