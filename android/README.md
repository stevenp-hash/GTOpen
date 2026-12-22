# GTOpen Coach for Android

Play a practice hand with the table and advice side by side, or revisit your decisions from a completed GGPoker tournament. Everything runs locally. This is an independent study app.

## On the Honor Magic V3

1. Open GTOpen Coach with the phone unfolded. The table and coach sit alongside each other when the app has at least 600 dp of width. A narrower window stacks them vertically.
2. To move the practice table into a separate Android task, tap **Split table**. If it opens full-screen, use the MagicOS multi-window menu to place **GTOpen Table** beside **GTOpen Coach**. Tap **Back to one pane** to rejoin them.
3. Choose a stack from 8 to 100 big blinds. You act on the button after the other players fold. The big blind calls raises and checks or leads on later streets. Tap **Call** or **Check** to see the board develop. A plus sign means chips added now.
4. Compare **Wide**, **Standard** and **Tight** opponent ranges. Wide reflects the random practice deal. Standard and Tight give more weight to strong starting hands. Changing the range changes the analysis without changing the deal.
5. Switch between **Chip EV** and **Bubble ICM**. The bubble example pays 50%, 30% and 20% with four players left. The two seats outside the pot began with your depth. The BB covers the extra ante. The display reports the change in expected prize share in percentage points. The displayed break-even price assumes no ties. The action values include split pots.

## Replay a tournament

Download a completed English no-limit Hold’em tournament hand history from [PokerCraft](https://ggpoker.com/poker-games/pokercraft/). Close GGPoker before study. Tap **Import history**, select the text file or a ZIP containing text files, then pick a hand. The included [synthetic hand](checks/tournament.txt) has one decision on every street.

The reader expects a Poker Hand or GGPoker Hand header, seats in chips, blind posts, Hero cards, actions and a summary. It handles antes, comma-separated chip amounts, bets, raises to an amount and all-in calls. Each decision shows the pot and call price before Hero acts. Later cards stay hidden. Your recorded action uses the file’s original chips. The estimates use big blinds. Replays use chip EV because the export does not establish the entire field and its payouts.

Unsupported formats, incomplete hands and invalid cards are skipped. Choose a single-board history with up to nine players. The limit is 12 MB of expanded text and 256 ZIP entries. Hands are held in memory and are cleared when the app process ends.

[GGPoker’s Security & Ecology Policy, section 2](https://legal.ggpoker.com/network/security-ecology-policy/) prohibits live assistance during play. This app reads its own practice and replay windows only. It has no network, accessibility, overlay or third-party screen-capture permissions.

## How to interpret a recommendation

- The card reader copies the rendered card row from the app window with PixelCopy. A clipped or stale frame is redrawn offscreen. It separates rank and suit regions and matches normalized glyphs against the same Android font. Uncertain, duplicate or mismatched reads block the calculation. This recognizer is specific to the practice table.
- Heads-up preflop chip equity uses the GTOpen matrix in `cache/preflop_eq169.bin` with card removal and the solver’s diagonal correction. Heads-up river equity counts every legal opponent pair under the selected range. Other spots use 16,000 deterministic samples without replacement. The scoring order follows [GTOpen’s evaluator](../crates/solver/src/evaluator.rs).
- The highlighted action has the highest estimated return among the displayed choices, with close ties favouring the passive action. The model assumes a showdown after one decision. A practice raise is always called. Replay estimates use a simple fold/call model based on hand strength and price. Opponents do not re-raise. Multiway calls, side pots and further action are simplified. The estimates omit future betting, bounties, stake-dependent reads and detailed action history.
- Bubble mode uses the [Malmuth–Harville recurrence](../crates/solver/src/icm.rs) for the example above. It samples preflop runouts so ties are accounted for separately. The desktop solver remains the tool for solving full trees and studying mixed frequencies.

## Build and check

Use JDK 21, Android SDK 36 and Build Tools 35.0.0. Keep the repository’s equity file one directory above this project under `cache`. From `android` run the following.

```powershell
.\gradlew.bat coachChecks assembleDebug lintDebug
```

The debug APK is `build/outputs/apk/debug/GTOpenCoach-debug.apk`. It targets Android 16 and supports Android 10 or later. The checks cover all five-card hand counts, sampled seven-card rankings, chip conservation, prices, equity, tournament payouts, text and ZIP imports and synthetic glyphs. They run on the JVM. Hardware verification should also cover folding, dragging the divider, both task orders and the device’s rendered suits.
