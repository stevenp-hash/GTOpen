//! Three-way chip-EV texture study. Usage: android_three OUTPUT DEPTH ITERATIONS BOARD [BOARD ...]
//! BTN opens 2.2 BB, both blinds call, 1 BB ante paid separately. The given board is
//! the start of a single betting round. Earlier streets are assumed checked through
//! with fixed ranges, later streets check down over all legal runouts. No rake or raises.
//! The frequencies describe whole ranges, conditional on the action sequence shown.

use solver::{
    multiway::{
        eval::compatible_mass, tree::KIND_ACTION, MwSolver, MwSpot, MwSpotConfig, MwTreeConfig, NP,
    },
    parse_cards,
    tree::{Action, BetSize},
    Storage,
};
use std::{env, fmt::Write, fs, path::Path, sync::Arc, time::Instant};

const SEATS: [&str; NP] = ["SB", "BB", "BTN"];
const POT: f64 = 7.6;
// Small example ranges in postflop order. Each class includes all legal suits.
const RANGES: [&str; NP] = [
    "55,88,TT,AQs,KQs,QJs,JTs,87s,A5s",
    "44,77,99,A9s,K9s,QTs,J9s,98s,76s,65s,54s",
    "66,JJ,AA,AKo,AJs,KTs,QJs,T9s,97s,76s,A4s",
];
type Reach = [Vec<f32>; NP];

fn visit(s: &MwSolver, id: u32, history: &str, reach: &Reach, gap: f64, out: &mut String) {
    let spot = &s.spot;
    let tree = &spot.tree;
    let node = &tree.nodes[id as usize];
    if node.kind != KIND_ACTION || node.street != tree.root_street {
        return;
    }
    let p = node.player as usize;
    let (labels, verbs) = match tree.node_actions(node) {
        [Action::Check, Action::Bet(_)] => ("Check|Bet 50%", ["checks", "bets"]),
        [Action::Fold, Action::Call(_)] => ("Fold|Call", ["folds", "calls"]),
        _ => panic!("unexpected action menu"),
    };
    let sigma = s.average_strategy(id);
    let nh = reach[p].len();
    let mut mass = vec![0.0; nh];
    // A folded player's cards still block hands. Compatible mass accounts for
    // collisions among all three ranges, including between the other two players.
    compatible_mass(
        spot,
        p,
        std::array::from_fn(|k| reach[k].as_slice()),
        &mut mass,
    );
    let mut total = 0.0;
    let mut second = 0.0;
    for i in 0..nh {
        let weight = reach[p][i] as f64 * (mass[i] as f64).max(0.0);
        total += weight;
        second += weight * sigma[nh + i] as f64;
    }
    if total < 1e-6 * spot.root_triple_mass() {
        return;
    }
    let prob = (1000.0 * second / total).round() as u32;
    assert!(prob <= 1000);
    let pot: f64 = node.put.iter().map(|&v| v as f64).sum();
    writeln!(
        out,
        "{}\t{}\t{}\t{pot:.2}\t{labels}\t{}|{prob}\t{}\t{gap:.6}",
        spot.config.board,
        SEATS[p],
        if history.is_empty() { "Start" } else { history },
        1000 - prob,
        s.iteration
    )
    .unwrap();
    let mut next = reach.clone();
    for (a, verb) in verbs.iter().enumerate() {
        for i in 0..nh {
            next[p][i] = reach[p][i] * sigma[a * nh + i];
        }
        let sep = if history.is_empty() { "" } else { ", " };
        let path = format!("{history}{sep}{} {verb}", SEATS[p]);
        visit(s, tree.child(node, a), &path, &next, gap, out);
    }
}

fn main() -> std::io::Result<()> {
    let args: Vec<_> = env::args().skip(1).collect();
    assert!(
        args.len() >= 4,
        "output_directory depth iterations board [board ...]"
    );
    let dir = Path::new(&args[0]);
    fs::create_dir_all(dir)?;
    let depth: u16 = args[1].parse().unwrap();
    let iterations: u32 = args[2].parse().unwrap();
    assert!(depth >= 8 && iterations > 0);
    for board in &args[3..] {
        let start = Instant::now();
        let cards = parse_cards(board).unwrap();
        assert!(
            (3..=5).contains(&cards.len())
                && board.len() == cards.len() * 2
                && board.chars().all(|c| c.is_ascii_alphanumeric())
        );
        let mut tree = MwTreeConfig::uniform(POT, depth as f64 - 2.2, &[], &[]);
        tree.max_raises = 0;
        tree.allin_threshold = 1.0;
        for seat in &mut tree.sizing {
            seat[cards.len() - 3].bet = vec![BetSize::PotPct(50.0)];
        }
        let spot = MwSpot::new(MwSpotConfig {
            board: board.clone(),
            ranges: RANGES.map(String::from),
            seats: Some(SEATS.map(String::from)),
            tree,
        })
        .unwrap();
        eprintln!(
            "{depth} BB {board} {} nodes, {:?} combos",
            spot.tree.nodes.len(),
            spot.hands.each_ref().map(Vec::len)
        );
        let mut s = MwSolver::new(Arc::new(spot), Storage::F32);
        for i in 0..iterations {
            s.iterate();
            if i == 0 {
                eprintln!("First iteration at {:.2}s", start.elapsed().as_secs_f64());
            }
        }
        s.ensure_symmetric();
        let gap = s.progress(start.elapsed().as_secs_f64()).exploit_pct_pot;
        assert!(gap.is_finite());
        let mut out = String::new();
        visit(&s, 0, "", &s.spot.weights, gap, &mut out);
        assert!(!out.is_empty());
        fs::write(dir.join(format!("{depth}-{board}.tsv")), &out)?;
        eprintln!(
            "Solved {board} in {:.2}s, {iterations} iterations, NashConv/3 {gap:.4}% pot, {} rows",
            start.elapsed().as_secs_f64(),
            out.lines().count()
        );
    }
    Ok(())
}
