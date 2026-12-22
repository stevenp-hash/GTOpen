//! Export GTOpen's one-round betting tree and verify independently solved policies.
//! An empty continuation means all remaining cards are dealt with no further bets.
use serde::Deserialize;
use serde_json::{json, Value};
use solver::{
    cards::combo_from_index,
    multiway::{tree::MwTreeBuilder, MwSolver, MwSpot, MwSpotConfig, MwTreeConfig},
    parse_sizes,
    store::Store,
    tree::{TreeBuilder, KIND_ACTION},
    Range, Solver, Spot, SpotConfig, Storage, StreetSizing, TreeConfig,
};
use std::{env, fs, path::Path, sync::Arc};

#[derive(Deserialize)]
struct Plan {
    pot: f64,
    behind: f64,
    ranges: Vec<String>,
    bets: String,
    raises: String,
}

impl Plan {
    fn sizing(&self, round: usize) -> [StreetSizing; 3] {
        let mut sizes = std::array::from_fn(|_| StreetSizing::default());
        sizes[round].bet = parse_sizes(&self.bets).unwrap();
        sizes[round].raise = parse_sizes(&self.raises).unwrap();
        sizes
    }
    fn hu(&self, round: usize) -> TreeConfig {
        TreeConfig {
            starting_pot: self.pot,
            effective_stack: self.behind,
            max_raises: 1,
            allin_threshold: 1.0,
            oop: self.sizing(round),
            ip: self.sizing(round),
            ..Default::default()
        }
    }
    fn mw(&self, round: usize) -> MwTreeConfig {
        let mut config = MwTreeConfig::uniform(self.pot, self.behind, &[], &[]);
        config.max_raises = 1;
        config.allin_threshold = 1.0;
        config.sizing = std::array::from_fn(|_| self.sizing(round));
        config
    }
    fn export(&self) -> Value {
        // Street-independent action menu. A terminal street gives us exactly
        // the decision skeleton, without copying 49 x 48 chance branches.
        let game = if self.ranges.len() == 2 {
            json!(TreeBuilder::build(&self.hu(2), &[0, 1, 2, 3, 4], [1, 1]).unwrap())
        } else {
            assert_eq!(self.ranges.len(), 3);
            json!(MwTreeBuilder::build(&self.mw(2), 31, 2, [1, 1, 1], None).unwrap())
        };
        let combos: Vec<_> = self
            .ranges
            .iter()
            .map(|s| {
                Range::parse(s)
                    .unwrap()
                    .weights
                    .iter()
                    .enumerate()
                    .filter(|(_, w)| **w > 0.0)
                    .map(|(k, w)| {
                        let (a, b) = combo_from_index(k);
                        json!([a, b, w])
                    })
                    .collect::<Vec<_>>()
            })
            .collect();
        json!({"tree":game,"hands":combos})
    }
    fn verify(&self, board: &str, policy: &[u8]) -> f64 {
        let round = board.len() / 2 - 3;
        let mut bytes = policy.chunks_exact(4);
        assert!(bytes.remainder().is_empty());
        // Both builders number decision nodes in pre-order. Check-down nodes
        // on later streets have only one action and need no imported policy.
        macro_rules! apply {
            ($s:expr) => {{
                let s = &mut $s;
                s.use_isomorphism = false;
                for node in &s.spot.tree.nodes {
                    if node.kind != KIND_ACTION || node.street as usize != round {
                        continue;
                    }
                    let p = node.player as usize;
                    let n = s.spot.hands[p].len();
                    let na = node.num_children as usize;
                    let i = node.data_offset as usize;
                    let Store::F32(buf) = &mut s.strat[p] else {
                        unreachable!()
                    };
                    let data = &mut buf.as_mut_slice()[i..i + n * na];
                    for x in data.iter_mut() {
                        *x = f32::from_le_bytes(bytes.next().unwrap().try_into().unwrap());
                        assert!((0.0..=1.00001).contains(x));
                    }
                    for h in 0..n {
                        let sum: f32 = (0..na).map(|a| data[a * n + h]).sum();
                        assert!((sum - 1.).abs() < 0.0001);
                    }
                }
                assert!(bytes.next().is_none());
            }};
        }
        if self.ranges.len() == 2 {
            let mut s = Solver::new(Arc::new(
                Spot::new(SpotConfig {
                    board: board.into(),
                    range_oop: self.ranges[0].clone(),
                    range_ip: self.ranges[1].clone(),
                    tree: self.hu(round),
                })
                .unwrap(),
            ));
            apply!(s);
            s.exploitability() * 100.0 / self.pot
        } else {
            let mut s = MwSolver::new(
                Arc::new(
                    MwSpot::new(MwSpotConfig {
                        board: board.into(),
                        ranges: self.ranges.clone().try_into().unwrap(),
                        seats: None,
                        tree: self.mw(round),
                    })
                    .unwrap(),
                ),
                Storage::F32,
            );
            apply!(s);
            s.progress(0.).exploit_pct_pot
        }
    }
}

fn main() -> std::io::Result<()> {
    let args: Vec<_> = env::args().skip(1).collect();
    let path = Path::new(&args[0]);
    let plans: Vec<Plan> = serde_json::from_slice(&fs::read(path.join("plans.json"))?)?;
    match args[1].as_str() {
        "layout" => fs::write(
            path.join("trees.json"),
            serde_json::to_vec(&plans.iter().map(Plan::export).collect::<Vec<_>>())?,
        ),
        "verify" => {
            let p = &plans[args[2].parse::<usize>().unwrap()];
            let gap = p.verify(&args[3], &fs::read(path.join("policy.bin"))?);
            fs::write(path.join("gap.txt"), gap.to_string())
        }
        _ => panic!("Expected layout or verify"),
    }
}
