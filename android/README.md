# GTOpen Coach for Android

## Study by board texture

Tap **Positions & board textures**. Use **Open** for the initial raiser and **Call** or **3-bet** for the responding player. Choose a starting stack, street, earlier bets and the seat making the current decision. Tap the mint texture name to browse by board height, pairing, suits and connectedness. On the turn and river, the second line describes what the new card changed. Compare the full range with groups such as top pair, overpairs and flush draws. The percentages on each row show the action mix.

**Practise this spot** deals a legal illustration of a saved hand group on the selected texture. The specific cards can fall outside the example ranges. **New hand** repeats the drill with another illustration. **Exit spot** resumes the standard button drill. In this training simulation the opponent calls bets and checks or bets randomly when both actions are available. It checks after calling an in-position bet. The saved frequencies come from the solver. Subsequent board cards are random and may leave the saved library.

### Download additional matchups

Choose **Download pack** to save both seats and all three streets for one model. The catalogue and packs come from the [Android branch on GitHub](https://github.com/stevenp-hash/GTOpen/tree/codex/android-tournament-coach/android/packs/v1). The app sends no hands, screenshots or hole cards. GitHub receives HTTPS requests for the catalogue and the selected file. Once downloaded, each pack works offline. **Manage pack** offers update and removal. Updating verifies the byte count, SHA-256 and table structure before replacing the old copy. Removing a shared pack affects all its matching scenarios.

The 432 choices cover every opener and later responder at a nine-handed table, with two players reaching the flop. Choose a single-raised or three-bet pot and 8, 12, 20, 30, 50 or 100 BB. These are six discrete stack settings. There are no intervening callers, squeezes, limps or multiway postflop solves. A short-stack non-all-in three-bet example is conditional on reaching the flop. It does not recommend that preflop line.

| Model detail | Assumption |
| --- | --- |
| Open | 2.2 BB with a 1 BB ante and 0.5/1 blinds |
| Three-bet | At 8 BB, to 4.4 BB in either position. Otherwise to 6.6 BB in position or 7.5 BB out of position. The opener calls. |
| Ranges | Seven templates per pot type. UTG through LJ and HJ through BTN each face a non-blind, SB or BB. SB versus BB is separate. See [the inputs](tools/build-packs.py). |
| Depth sharing | A single-raised pot starts at most 6.9 BB. Half-pot bets on all three streets cost 3.5 starting pots per player. Even 30 BB covers all three, so the identical 30 BB betting tree also serves 50 and 100 BB for the same fixed ranges. Three-bet pots use separate solves at all six depths. |
| Board samples | Each of 70 downloadable packs covers eight representative flops. The app groups boards by texture, hand type, street and betting history. Missing examples are labelled. |

The original BTN versus BB library remains bundled and takes priority at 12, 20 and 30 BB in single-raised pots. This keeps the wider set of examples for those spots.

In **Chip EV** practice at 12, 20 or 30 BB, raise to **2.2 BB** preflop. A matching postflop decision shows a saved mix automatically. **All hands** opens the corresponding table. **Estimate EV** switches to the separate equity model below. Outside the library, including limped pots, raises versus leads, preflop and bubble mode, the coach labels the estimate. A replay can open a texture for comparison with a training line. The replay's action and stack history do not establish a match.

The bundled set includes 42 representative flops at 20 BB and 16 each at 12 and 30 BB. Each [GTOpen solve](../crates/solver/examples/android_textures.rs) in that set starts with a button open, folded small blind, big blind call and 1 BB ante. The pot is 5.9 BB with the starting effective depth less 2.2 BB behind. Both libraries use fixed example ranges. Bets are half pot capped at the remaining stack. There are no postflop raises, and the out-of-position player checks after calling a postflop bet. The model uses chip EV without rake, ICM or bounties.

Bundled solves use 56 iterations. Downloadable solves start at 36 iterations, retrying at 72 or 144 if measured exploitability exceeds 1% of the initial pot. The solver covers all legal runouts. The export retains every turn and three deterministic river samples per turn where decisions remain. [The packer](tools/PackTextures.java) averages each action by the reach of both players, correcting for blocked cards. It drops negligible weights and groups by the same [classifier](src/main/java/org/gtopen/coach/core/Texture.java) as the app. Samples reflect the selected boards without weighting by real-world flop prevalence. Exact play may differ with kickers, blockers, ranges or sizing choices. The reported exploitability describes only each original restricted game. It cannot measure the error introduced by grouping.

### Rebuild the saved tables on a PC

The APK already includes the text tables. To regenerate them, run `./android/tools/rebuild-textures.ps1` from the repository root with Rust and JDK 21 on PATH. For the portable WebAssembly build, install the `wasm32-wasip1` Rust target and Node 24 and pass `-Wasi`. The [root list](src/main/assets/textures/roots.tsv) specifies stack, flop, iterations and measured exploitability in thousandths of one percent of pot. The script checks the resulting tables before copying them into the Android assets. Allow several GB for build files and raw solves. Standard solver builds keep mimalloc enabled.

### Rebuild the downloadable catalogue

From the repository root use Python 3.10+, JDK 21 and the Rust toolchain above. These commands use the portable Node 24 runner. The default two workers limit memory use. Increase `--jobs` according to available RAM and CPU.

```powershell
rustup target add wasm32-wasip1
cargo build --locked --release --target wasm32-wasip1 --example android_textures -p solver --no-default-features
python android/tools/build-packs.py --wasm target/wasm32-wasip1/release/examples/android_textures.wasm --jobs 2
Set-Location android
.\gradlew.bat coachChecks
java -cp build/checks org.gtopen.coach.core.ScenarioChecks packs/v1
java -cp build/checks org.gtopen.coach.core.PackStoreChecks packs/v1
```

Alternatively build the native example without the target flag and pass its executable path with `--native`. The generator stores intermediate results in `target/texture-packs`. Reuse that directory to resume, or choose a fresh `--work` path when changing inputs. It writes one ZIP per content hash and a tab-separated catalogue of model ID, byte count and SHA-256. The catalogue is replaced only after all workers complete. Publish the new ZIPs alongside the updated catalogue. A fork using another host should change the HTTPS base URL in [PackStore](src/main/java/org/gtopen/coach/core/PackStore.java).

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
- The highlighted action has the highest estimated return among the displayed choices, with close ties favouring the passive action. The model assumes a showdown after one decision. A practice raise is always called. Replay estimates use a simple fold/call model based on hand strength and price. Opponents do not re-raise. Multiway calls, side pots and further action are simplified. The estimates omit future betting, bounties, stake-dependent reads and detailed action history.
- Bubble mode uses the [Malmuth–Harville recurrence](../crates/solver/src/icm.rs) for the example above. It samples preflop runouts so ties are accounted for separately. Use **Open GTOpen solver** to configure a custom tree and inspect specific hands.

## Build and check

Use the GTOpen repository, JDK 21, Android SDK 36, Build Tools 35.0.0, NDK r28c and Rust 1.98 or newer with the ARM64 Android target. Set ANDROID_NDK_HOME if the NDK is outside the SDK. From `android` run the following.

```powershell
rustup target add aarch64-linux-android
.\gradlew.bat coachChecks assembleDebug lintDebug
```

The debug APK is `build/outputs/apk/debug/GTOpenCoach-debug.apk`. It targets Android 16 and supports Android 10 or later. The checks cover all five-card hand counts, sampled seven-card rankings, chip conservation, prices, equity, tournament payouts, text and ZIP imports and synthetic glyphs. They run on the JVM. Hardware verification should also cover folding, dragging the divider, both task orders and the device’s rendered suits.

On a clean x86-64 test emulator, add the Rust `x86_64-linux-android` target and use `-PemulatorBuild` for both `assembleDebug` and `assembleDebugAndroidTest`. Install the two matching APKs and run `adb shell am instrument -w org.gtopen.coach.test/org.gtopen.coach.SolverSmoke` to check OCR, the six tabs, models, a short river solve and node actions. Omit the emulator flag for the V3.
