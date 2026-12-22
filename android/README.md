# GTOpen Coach for Android

## Study by board texture

Version 8 includes **all 70 heads-up tournament packs**, the wider button-versus-big-blind library and a separate three-player study. All work offline from first use. The app opens saved frequencies by texture without running a fresh solve.

**Connect private library** lets the phone read hosted studies while the PC is off. Use **Open GitHub** to create a fine-grained token for only the private study repository, with **Contents → Read-only**. Enter it on the phone. The app verifies the private repository name and numeric ID and checks access to the catalogue. It encrypts the token with an Android Keystore key. You can disconnect or replace the token from the coach. Revoke lost or unused tokens in GitHub settings.

**Online practice lookup** fetches a matching decision table in the background during a heads-up chip EV drill. Offline results remain available immediately. The first [private library](packs/online/README.md) has 2,352 decision pages across 70 shared and three dedicated models. Initial timing depends on the network. The app verifies each page and caches up to 12 MiB. The host sees the requested files, which can identify a study. Cards, hand groups and histories stay on the phone. The coach uses its own simulated table.

The active coach, texture browser and three-player study can refresh from the private library every five minutes with online practice enabled. The expanded browser checks for updates while viewing an online page. Each uses a verified local or previously loaded result while waiting. Full offline pack replacement remains optional. The [private publisher](packs/online/README.md) checks campaign results separately from the Android app.

**Expanded strategies · Bets & raises** includes 72 example pages across 12 scenarios. Choose **Online strategies** to fetch a catalogue, then one scenario manifest and the selected texture. Up to 8 MiB of compressed files are reused during the session. Choose the street, texture, acting player and prior actions. Compare bets of 33%, 50%, 75% and 125% of the pot and one raise to 2.5 times the bet. The stack caps each action. Each game solves just the selected betting round with the other streets checked through. **Import strategy ZIP** is also available offline.

Tap **Positions & board textures**. Use **Open** for the initial raiser and **Call** or **3-bet** for the responding player. Choose a starting stack, street, earlier bets and the seat making the current decision. Tap the mint texture name to browse by board height, pairing, suits and connectedness. On the turn and river, the second line describes what the new card changed. Compare the full range with groups such as top pair, overpairs and flush draws. The percentages on each row show the action mix.

**Practise this spot** deals a legal illustration of a saved hand group on the selected texture. The specific cards can fall outside the example ranges. **New hand** repeats the drill with another illustration. **Exit spot** resumes the standard button drill. In this training simulation the opponent calls bets and checks or bets randomly when both actions are available. It checks after calling an in-position bet. The saved frequencies come from the solver. Subsequent board cards are random and may leave the saved library.

### Update the offline library

Tap **Check private packs for updates** after connecting the private library. The app compares the 70 bundled packs with the private catalogue. Tap **Update** to download only changed packs. GitHub receives HTTPS requests for the catalogue and selected files.

The app checks each pack's byte count, SHA-256 and table structure before replacing it. A failed transfer leaves the previous version available. To undo an update, open the matching spot and choose **Downloaded copy · Restore original**, then **Restore included version**. Every position sharing that pack returns to the included version. The separate three-player study and wider BTN versus BB tables ship with the APK.

### Heads-up scenarios

The 432 choices cover every opener and later responder at a nine-handed table, with two players reaching the flop. Choose a single-raised or three-bet pot and 8, 12, 20, 30, 50 or 100 BB. These are six discrete stack settings. The heads-up model excludes intervening callers, squeezes and limps. A short-stack non-all-in three-bet example assumes the players reached the flop. It does not recommend that preflop line.

| Model detail | Assumption |
| --- | --- |
| Open | 2.2 BB with a 1 BB ante and 0.5/1 blinds |
| Three-bet | At 8 BB, to 4.4 BB in either position. Otherwise to 6.6 BB in position or 7.5 BB out of position. The opener calls. |
| Ranges | Seven templates per pot type. UTG through LJ and HJ through BTN each face a non-blind, SB or BB. SB versus BB is separate. See [the inputs](tools/build-packs.py). |
| Depth sharing | A single-raised pot starts at most 6.9 BB. Half-pot bets on all three streets cost 3.5 starting pots per player. Even 30 BB covers all three, so the identical 30 BB betting tree also serves 50 and 100 BB for the same fixed ranges. Three-bet pots use separate solves at all six depths. |
| Board samples | Each included pack covers eight representative flops. The app groups boards by texture, hand type, street and betting history. Missing examples are labelled. |

The original BTN versus BB library remains bundled and takes priority at 12, 20 and 30 BB in single-raised pots. This keeps the wider set of examples for those spots.

In **Chip EV** practice at 12, 20 or 30 BB, raise to **2.2 BB** preflop. A matching postflop decision shows a saved mix automatically. **All hands** opens the corresponding table. **Estimate EV** switches to the separate equity model below. Outside the library, including limped pots, raises versus leads, preflop and bubble mode, the coach labels the estimate. A replay can open a texture for comparison with a training line. The replay's action and stack history do not establish a match.

When a supported heads-up chip EV practice hand has no matching saved mix, the phone automatically runs a small regret-matching calculation for the actual cards. **Analyse my cards** also runs it for a saved mix. **Back to texture mix** restores the table. Try **Wide**, **Standard** and **Tight** to see how the suggested mix changes with assumptions about the opponent.

The on-device estimate models one betting round with a check or bet, then a fold or call. It uses 96 sampled holdings per seat, eliminates blocked combinations and applies 96 CFR+ iterations. Position, pot type and observed previous streets influence the sample weights. Unknown lines use a prior without those action adjustments. The method samples runouts and checks through all remaining streets. It excludes raises, multiple opponents and ICM. The percentages are approximate frequencies. They do not measure confidence or establish convergence. Use **Study board** for a separate solver calculation with a configurable betting tree.

The wider BTN versus BB set includes 42 representative flops at 20 BB and 16 each at 12 and 30 BB. Each [GTOpen solve](../crates/solver/examples/android_textures.rs) in that set starts with a button open, folded small blind, big blind call and 1 BB ante. The pot is 5.9 BB with the starting effective depth less 2.2 BB behind. Both heads-up libraries use fixed example ranges. Bets are half pot capped at the remaining stack. There are no postflop raises, and the out-of-position player checks after calling a postflop bet. The model uses chip EV without rake, ICM or bounties.

The wider set uses 56 iterations. The 70 packs start at 36 iterations, retrying at 72 or 144 if measured exploitability exceeds 1% of the initial pot. The solver covers all legal runouts. The export retains every turn and three deterministic river samples per turn where decisions remain. [The packer](tools/PackTextures.java) averages each action by the reach of both players, correcting for blocked cards. It drops negligible weights and groups by the same [classifier](src/main/java/org/gtopen/coach/core/Texture.java) as the app. Samples reflect the selected boards without weighting by real-world flop prevalence. Exact play may differ with kickers, blockers, ranges or sizing choices. The reported exploitability describes only each original restricted game. It cannot measure the error introduced by grouping.

### Three-player pots

Tap **Three-player pots · BTN vs SB vs BB**, choose a street and texture, then select the acting seat. Each row shows that player's **whole range** after the listed actions. **Solve details** explains the assumptions. The included [study](study/three.tsv) starts from 144 flops. Twelve turns per flop and three rivers per sampled turn give 7,056 boards across all streets, grouped into 681 textures with 12 decisions per group.

The [three-player solver](../crates/solver/examples/android_three.rs) used 20 BB stacks and fixed ranges. BTN opens to 2.2 BB, both blinds call and BB posts a separate 1 BB ante. The selected street allows one 3.8 BB bet into 7.6 BB with no raises. All other streets check through. Every study depth from 8 to 100 BB can cover this bet, so the app uses this one model across depths. Each board contributes equally to its group. The gap measures average best-response gain across the three seats for the original chip EV game, before texture grouping.

### How the APK stores the tables

[BundlePacks](tools/BundlePacks.java) checks the catalogue and legal decision pages against the app's scenarios. The [GTB1 codec](src/main/java/org/gtopen/coach/core/TextureCodec.java) reconstructs all 2,352 heads-up decision pages byte for byte, including 2,232 pack pages and 120 wider BTN versus BB pages. The 70 ZIPs occupy 7,235,414 bytes in compact form, down from 13,654,620 published bytes. These figures cover only those ZIPs. Each opened pack gets a private, seekable copy on the phone. The original catalogue lets older downloads with the same published checksum count as current.

### Rebuild the saved tables on a PC

To regenerate the wider BTN versus BB tables, run `./android/tools/rebuild-textures.ps1` from the repository root with Rust and JDK 21 on PATH. For the portable WebAssembly build, install the `wasm32-wasip1` Rust target and Node 24 and pass `-Wasi`. The [root list](src/main/assets/textures/roots.tsv) specifies stack, flop, iterations and measured exploitability in thousandths of one percent of pot. The script checks the resulting tables before copying them into the Android assets. Allow several GB for build files and raw solves. Standard solver builds keep mimalloc enabled.

### Rebuild the 70-pack catalogue

From the repository root use Python 3.10+, JDK 21 and the Rust toolchain above. These commands use the portable Node 24 runner. The default two workers limit memory use. Increase `--jobs` according to available RAM and CPU.

```powershell
rustup target add wasm32-wasip1
cargo build --locked --release --target wasm32-wasip1 --example android_textures -p solver --no-default-features
python android/tools/build-packs.py --wasm target/wasm32-wasip1/release/examples/android_textures.wasm --jobs 2
Set-Location android
.\gradlew.bat coachChecks compactPacks
java -cp build/checks org.gtopen.coach.core.ScenarioChecks packs/v1
java -Xmx768m -cp build/checks org.gtopen.coach.core.PackStoreChecks packs/v1 build/generated/study-data/packs
```

Alternatively build the native example without the target flag and pass its executable path with `--native`. The generator stores intermediate results in `target/texture-packs`. Reuse that directory to resume, or choose a fresh `--work` path when changing inputs. It writes one ZIP per content hash and a tab-separated catalogue of model ID, byte count and SHA-256. The catalogue is replaced only after all workers complete.

### Expand the library with a 24-hour CPU run

Run these commands from the repository root with Python 3.10+, JDK 21, Node 24 and Rust on PATH. Use eight workers on a machine with at least eight logical processors and enough free memory. Lower `--jobs` on a smaller machine. The [campaign](tools/solve-campaign.py) takes the directory containing both WebAssembly examples.

```powershell
rustup target add wasm32-wasip1
cargo build --locked --release --target wasm32-wasip1 -p solver --no-default-features --example android_textures --example android_three
python android/tools/solve-campaign.py --work output/solve-24h --wasm target/wasm32-wasip1/release/examples --jobs 8 --hours 24
```

Follow progress in `output/solve-24h/status.json`. The run saves heads-up checkpoints in `models` and completed three-player batches in `three`. To pause, create an empty file called `STOP` in the work directory. Active batches finish before the process exits and the paused run skips export. To resume, remove the marker and rerun the same Python command. The original deadline in `plan.json` still applies, including time spent paused. Choose a new work directory for a fresh 24-hour window.

On completion, look in the work directory for `release/index.tsv`, its matching heads-up ZIPs and `release/three.tsv` if any three-player batches completed. Check `status.json` for errors and unconverged boards before using the results. Solving alone writes locally. A separate private publisher can check and distribute the saved results without replacing the APK.

### Radeon acceleration on the PC

The optional [OpenCL kernels](tools/opencl) accelerate the fixed games above. They were tested on Windows with an RX 9070 XT (`gfx1201`). They do not change the Android solver or the desktop application's CUDA support. Use the current WebAssembly builds from the preceding commands. In a Python environment with an OpenCL driver, install `numpy` and `pyopencl`. List device names with the first command. Use the exact discrete GPU name in the following commands.

```powershell
python -c "import pyopencl as cl; print([(d.name, d.global_mem_size) for p in cl.get_platforms() for d in p.get_devices()])"
python android/tools/opencl/verify_heads.py gfx1201 target/wasm32-wasip1/release/examples/android_textures.wasm target/texture-packs
python android/tools/opencl/verify_three.py output/solve-24h/three gfx1201 --count 32
python android/tools/solve-campaign.py --work output/solve-24h --wasm target/wasm32-wasip1/release/examples --jobs 8 --heads-device gfx1201 --three-device gfx1201
```

The heads-up comparison needs the raw results from the earlier catalogue build in the final argument. The three-player comparison needs at least eight completed CPU flop batches. Pause the CPU run as described above before resuming on the GPU. The controller keeps the original deadline and existing checkpoints. If there are too few three-player reference boards, it continues those games on CPU. Check the device and error fields in `status.json`.

For heads-up play, Rust supplies the actual legal holdings and weights. OpenCL runs alternating discounted CFR over all legal turns and rivers. GTOpen imports the average strategies, rebuilds the tree and measures both best responses on CPU, with no suit shortcuts. Only results at or below 1% of pot enter the study data. Individual frequencies can differ from CPU runs. In a test of one board per model across all 70 models, the mean absolute difference in the first betting frequency was 0.024 percentage points. That test only measures the opening decision on the selected boards.

For three players, the kernel computes exact runout equities for each compatible triple of hands and keeps folded hands as blockers. It solves the single-round flop game, then checks the mean best-response gain. The controller compares flop decisions against saved CPU examples at startup. Separate three-player turn and river games stay on CPU because some GPU frequencies diverged in testing. A device error falls back to CPU. The full desktop solver, arbitrary menus and larger multiway games are outside the scope of this accelerator.

### Use the time left after the primary run

Build the menu example with the same toolchain and install NumPy and PyOpenCL in the campaign environment. Start the following controller in another terminal after the primary campaign has written its plan and status files. Replace `gfx1201` with the tested OpenCL device name on your PC.

```powershell
cargo build --locked --release --target wasm32-wasip1 -p solver --no-default-features --example android_menu
python android/tools/expand-campaign.py --work output/solve-24h --wasm target/wasm32-wasip1/release/examples --device gfx1201
```

The controller waits for all primary boards and a successful export. It keeps the original deadline, checks both STOP files and stops solving when less than 8 GiB of disk space remains. It cycles through 84 heads-up and 24 three-player models across six stack sizes. Each flop gets one sampled turn and river. It saves separate games on all three streets, filtering out results whose mean best-response gain exceeds 1% of the pot. The three-player games include a squeeze and use reduced ranges. These are study approximations.

The local checkpoint is `expanded/expanded.sqlite`. After solving, `expanded/release/study-*.zip` contains one importable file per scenario with accepted pages. The optional private publisher also reads committed SQLite results as this queue progresses. Place an empty `STOP` file in the `expanded` folder to stop only the extension. To regenerate the small sample separately, use a fresh work directory and add `--sample android/study/expanded.zip`.

## Full solver

Tap **Open GTOpen solver** to run the original Rust CPU solver and browser interface on the phone. The APK includes Preflop Lab, Setup/Solve Postflop, Browse Postflop, Postflop Reports, My Hands and Practice, with the four heads-up networks, three-player network, equity data and player models. No desktop connection is required.

The first launch copies the interface and model files to private app storage. Allow about 350 MB of free space. The solver runs while its screen is open. Save before leaving. Android can stop a process in the background. Start with a small river tree and monitor memory before trying larger solves. The phone uses up to four CPU threads. Desktop NVIDIA CUDA, desktop scripts, separate research archives and the opt-in curl contribution relay are unavailable. The APK contains no personal saves or third-party Range Lab charts.

**Study board** opens the current practice board in postflop setup with the pot and stack at the start of that street. Review both player ranges and bet sizes before building a tree. Your actual hole cards are one combo in a range. The estimates on the coach screen are independent of the solver.

## On the Honor Magic V3

1. Open GTOpen Coach with the phone unfolded. The table and coach sit alongside each other when the app has at least 600 dp of width. A narrower window stacks them vertically.
2. To move the practice table into a separate Android task, tap **Split table**. If it opens full-screen, use the MagicOS multi-window menu to place **GTOpen Table** beside **GTOpen Coach**. Tap **Back to one pane** to rejoin them.
3. Choose a stack from 8 to 100 big blinds. You act on the button after the other players fold. The big blind calls raises and checks or leads on later streets. Tap **Call** or **Check** to see the board develop. A plus sign means chips added now.
4. Compare **Wide**, **Standard** and **Tight** opponent ranges in the EV estimate. Wide reflects the random practice deal. Standard and Tight give more weight to strong starting hands. Changing the range affects only the estimate.
5. Switch between **Chip EV** and **Bubble ICM**. The bubble example pays 50%, 30% and 20% with four players left. The two seats outside the pot began with your depth. The BB covers the extra ante. The display reports the change in expected prize share in percentage points. The displayed break-even price assumes no ties. The action values include split pots.

## Replay a tournament

Download a completed English no-limit Hold’em tournament hand history from [PokerCraft](https://ggpoker.com/poker-games/pokercraft/). Close GGPoker before study. Tap **Import history**, select the text file or a ZIP containing text files, then pick a hand. The included [synthetic hand](checks/tournament.txt) has one decision on every street.

The reader expects a Poker Hand or GGPoker Hand header, seats in chips, blind posts, Hero cards, actions and a summary. It handles antes, comma-separated chip amounts, bets, raises to an amount and all-in calls. Each decision shows the pot and call price before Hero acts. Later cards stay hidden. Your recorded action uses the file’s original chips. The estimates use big blinds. Replays use chip EV because the export does not establish the entire field and its payouts.

Unsupported formats, incomplete hands and invalid cards are skipped. Choose a single-board history with up to nine players. The limit is 12 MB of expanded text and 256 ZIP entries. Hands are held in memory and are cleared when the app process ends.

[GGPoker’s Security & Ecology Policy, section 2](https://legal.ggpoker.com/network/security-ecology-policy/) prohibits live assistance during play. This app reads its own practice and replay windows only. The network permission supports optional pack downloads and access to the bundled solver on loopback. The local server requires a per-launch session cookie. There is no accessibility service, overlay or third-party screen capture.

## How to interpret a recommendation

- The card reader copies the rendered card row from the app window with PixelCopy. A clipped or stale frame is redrawn offscreen. It separates rank and suit regions and matches normalized glyphs against the same Android font. Uncertain, duplicate or mismatched reads block the calculation. This recognizer is specific to the practice table.
- Heads-up preflop chip equity uses the GTOpen matrix in `cache/preflop_eq169.bin` with card removal and the solver’s diagonal correction. Heads-up river equity counts every legal opponent pair under the selected range. Other spots use 16,000 deterministic samples without replacement. The scoring order follows [GTOpen’s evaluator](../crates/solver/src/evaluator.rs).
- In the separate equity estimator, the highlighted action has the highest estimated return among the displayed choices, with close ties favouring the passive action. The model assumes a showdown after one decision. A practice raise is always called. Replay estimates use a simple fold/call model based on hand strength and price. Opponents do not re-raise. Multiway calls, side pots and further action are simplified. The estimates omit future betting, bounties, stake-dependent reads and detailed action history.
- Bubble mode uses the [Malmuth–Harville recurrence](../crates/solver/src/icm.rs) for the example above. It samples preflop runouts so ties are accounted for separately. Use **Open GTOpen solver** to configure a custom tree and inspect specific hands.

## Build and check

Generated study assets live in a separate private data repository. See [private library setup](packs/online/README.md) for the required folders, build options and publishing checks. Without the repository settings the private connection remains disabled.

Use the GTOpen repository, JDK 21, Android SDK 36, Build Tools 35.0.0, NDK r28c and Rust 1.98 or newer with the ARM64 Android target. Set ANDROID_NDK_HOME if the NDK is outside the SDK. From `android` run the following.

```powershell
rustup target add aarch64-linux-android
.\gradlew.bat coachChecks assembleDebug lintDebug
```

The debug APK is `build/outputs/apk/debug/GTOpenCoach-debug.apk`. It targets Android 16 and supports Android 10 or later. The checks cover all five-card hand counts, sampled seven-card rankings, chip conservation, prices, equity, tournament payouts, text and ZIP imports and synthetic glyphs. They run on the JVM. Hardware verification should also cover folding, dragging the divider, both task orders and the device’s rendered suits.

On a clean x86-64 test emulator, add the Rust `x86_64-linux-android` target and use `-PemulatorBuild` for both `assembleDebug` and `assembleDebugAndroidTest`. Install the two matching APKs and run `adb shell am instrument -w org.gtopen.coach.test/org.gtopen.coach.SolverSmoke` to check OCR, the six tabs, models, a short river solve and node actions. Omit the emulator flag for the V3.
