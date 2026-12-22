# GTOpen Coach for Android

## Study by board texture

Tap **Explore board textures**. Start at **20 BB** for the widest coverage. Choose the street, earlier bets and seat. Tap the mint texture name to browse by board height, pairing, suits and connectedness. The turn and river also describe what the new card changed. Compare the full range with groups such as top pair, overpairs and flush draws. The two percentages on each row show the action mix.

In **Chip EV** practice at 12, 20 or 30 BB, raise to **2.2 BB** preflop. A matching postflop decision shows a saved mix automatically. **All hands** opens the corresponding table. **Estimate EV** switches to the separate equity model below. Outside the library, including limped pots, raises versus leads, preflop and bubble mode, the coach labels the estimate. A replay can open a texture for comparison with a training line. The replay's action and stack history do not establish a match.

The desktop library includes 42 representative flops at 20 BB and 16 each at 12 and 30 BB. Each [GTOpen solve](../crates/solver/examples/android_textures.rs) starts with a button open, folded small blind, big blind call and 1 BB ante. The pot is 5.9 BB with the starting effective depth less 2.2 BB behind. The hand ranges in the generator are fixed examples at all depths. Bets are half pot capped at the remaining stack. Players can check, bet, call or fold. There are no raises, and the big blind checks after calling a postflop bet. The model uses chip EV without rake, ICM or bounties.

Each solve runs 56 iterations over all legal runouts. The export retains every turn and three deterministic river samples per turn. [The packer](tools/PackTextures.java) averages each action by the reach of both players, correcting for blocked cards. It drops negligible weights and groups by the same [classifier](src/main/java/org/gtopen/coach/core/Texture.java) as the app. Samples reflect the selected boards. They are not weighted by the real-world prevalence of each flop. A displayed example illustrates the group. Its exact play may differ with kickers, blockers, ranges or different sizing choices. The reported exploitability describes only each original restricted game. It cannot measure the error introduced by grouping.

### Rebuild the saved tables on a PC

The APK already includes the text tables. To regenerate them, run `./android/tools/rebuild-textures.ps1` from the repository root with Rust and JDK 21 on PATH. For the portable WebAssembly build, install the `wasm32-wasip1` Rust target and Node 24 and pass `-Wasi`. The [root list](src/main/assets/textures/roots.tsv) specifies stack, flop, iterations and measured exploitability in thousandths of one percent of pot. The script checks the resulting tables before copying them into the Android assets. Allow several GB for build files and raw solves. Standard solver builds keep mimalloc enabled.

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

[GGPoker’s Security & Ecology Policy, section 2](https://legal.ggpoker.com/network/security-ecology-policy/) prohibits live assistance during play. This app reads its own practice and replay windows only. The network permission lets the WebView access the bundled solver on loopback. The server requires a per-launch session cookie. There is no accessibility service, overlay or third-party screen capture.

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
