//! Solve training flops on desktop and stream reach-weighted decisions to PackTextures.
use solver::tree::{Action, KIND_ACTION, KIND_CHANCE, SENTINEL};
use solver::{parse_sizes, Solver, Spot, SpotConfig, StreetSizing, TreeConfig};
use std::{
    env,
    fs::{self, File},
    io::{self, BufWriter, Write},
    path::Path,
    sync::Arc,
    time::Instant,
};
#[path = "android/accelerator.rs"]
mod accelerator;

// Fixed practice ranges, not claims about field frequencies.
const BTN: &str =
    "22+,A2s+,K2s+,Q5s+,J7s+,T7s+,97s+,87s,86s,76s,75s,65s,54s,A2o+,K8o+,Q9o+,J9o+,T9o";
const BB:&str="22-99,TT:0.5,A2s-AJs,K2s+,Q3s+,J5s+,T6s+,96s+,85s+,74s+,64s+,53s+,43s,A2o-AJo,K6o+,Q8o+,J8o+,T8o+,98o,87o,76o,65o";
type Reach = [Vec<f32>; 2];

fn dump(
    s: &Solver,
    id: u32,
    board: &mut Vec<u8>,
    history: u8,
    reach: &Reach,
    out: &mut impl Write,
) -> io::Result<()> {
    let tree = &s.spot.tree;
    let node = &tree.nodes[id as usize];
    if node.kind != KIND_ACTION && node.kind != KIND_CHANCE {
        return Ok(());
    }
    let children = &tree.children[node.children_start as usize..];
    if node.kind == KIND_CHANCE {
        // All turns, then a deterministic sample of rivers. The solve itself uses every runout.
        let mut sampled = 0;
        for k in 0..52 {
            let c = (k * 17 + board[0] as usize * 7 + board[board.len() - 1] as usize * 13) % 52;
            let child = children[c];
            if child == SENTINEL || board.contains(&(c as u8)) {
                continue;
            }
            board.push(c as u8);
            dump(s, child, board, history, reach, out)?;
            board.pop();
            sampled += 1;
            if board.len() == 4 && sampled == 3 {
                break;
            }
        }
    } else if node.kind == KIND_ACTION {
        let p = node.player as usize;
        let hands = &s.spot.hands[p];
        let sigma = s.average_strategy(id, node);
        let acts = &tree.actions[node.actions_start as usize..][..node.num_children as usize];
        let mask = board.iter().fold(0u64, |m, c| m | (1u64 << c));
        // Histories use two bits per previous street. 0 checked through, 1 IP bet/call, 2 OOP bet/call.
        let mut next = reach.clone();
        if acts.len() == 2 {
            let facing = match acts {
                [Action::Fold, Action::Call(_)] => true,
                [Action::Check, Action::Bet(_)] => false,
                _ => panic!("unexpected decision"),
            };
            let mut total = 0f64;
            let mut blocked = [0f64; 52];
            for (j, h) in s.spot.hands[1 - p].iter().enumerate() {
                if h.mask & mask != 0 {
                    continue;
                }
                let w = reach[1 - p][j] as f64;
                total += w;
                blocked[h.c1 as usize] += w;
                blocked[h.c2 as usize] += w;
            }
            // Header and valid combos, terminated by 255. Weigh each by both players'
            // reach, correcting for blockers and the identical combo counted twice.
            out.write_all(&[board.len() as u8, history, p as u8, facing as u8])?;
            out.write_all(board)?;
            for (i, h) in hands.iter().enumerate() {
                if h.mask & mask != 0 {
                    continue;
                }
                let same = s.spot.same_combo[p][i];
                let correction = if same == SENTINEL {
                    0.0
                } else {
                    reach[1 - p][same as usize] as f64
                };
                let weight = reach[p][i] as f64
                    * (total - blocked[h.c1 as usize] - blocked[h.c2 as usize] + correction);
                if weight < 1e-4 {
                    continue;
                }
                out.write_all(&[h.c1, h.c2])?;
                out.write_all(&(weight as f32).to_le_bytes())?;
                out.write_all(&sigma[hands.len() + i].to_le_bytes())?;
            }
            out.write_all(&[255])?;
        }
        for (a, act) in acts.iter().enumerate() {
            if matches!(act, Action::Fold) {
                continue;
            }
            for i in 0..hands.len() {
                next[p][i] = reach[p][i] * sigma[a * hands.len() + i];
            }
            let line = if matches!(act, Action::Call(_)) {
                history | ((1 + p as u8) << (2 * node.street))
            } else {
                history
            };
            dump(s, children[a], board, line, &next, out)?;
        }
    }
    Ok(())
}

fn main() -> io::Result<()> {
    let args: Vec<_> = env::args().skip(1).collect();
    assert!(
        args.len() >= 4,
        "output_directory depth iterations flop [flop ...]"
    );
    let dir = Path::new(&args[0]);
    fs::create_dir_all(dir)?;
    let depth: u8 = args[1].parse().unwrap();
    let iterations: u32 = args[2].parse().unwrap();
    let (pot, paid, oop, ip, flops) =
        if matches!(args[3].as_str(), "--pack" | "--ranges" | "--verify-gpu") {
            assert!(args.len() >= 9);
            (
                args[4].parse::<f64>().unwrap(),
                args[5].parse::<f64>().unwrap(),
                args[6].as_str(),
                args[7].as_str(),
                &args[8..],
            )
        } else {
            (5.9, 2.2, BB, BTN, &args[3..])
        };
    assert!(iterations > 0 && pot > 0.0 && paid > 0.0 && paid < depth as f64);
    let size = || StreetSizing {
        bet: parse_sizes("50").unwrap(),
        raise: vec![],
        donk: vec![],
    };
    for board in flops {
        assert_eq!(solver::parse_cards(board).unwrap().len(), 3);
        assert!(board.len() == 6 && board.chars().all(|c| c.is_ascii_alphanumeric()));
        let start = Instant::now();
        let spot = Spot::new(SpotConfig {
            board: board.clone(),
            range_oop: oop.into(),
            range_ip: ip.into(),
            tree: TreeConfig {
                starting_pot: pot,
                effective_stack: depth as f64 - paid,
                oop: [size(), size(), size()],
                ip: [size(), size(), size()],
                max_raises: 0,
                allin_threshold: 1.0,
                ..Default::default()
            },
        })
        .unwrap();
        assert_eq!(spot.board.len(), 3);
        if args[3] == "--ranges" {
            accelerator::ranges(&spot, &dir.join(format!("{board}.ranges")))?;
            continue;
        }
        let file = dir.join(format!("{depth}-{board}.raw"));
        let mut s = Solver::new(Arc::new(spot));
        eprintln!(
            "Starting {depth} BB {board}, {} nodes, {} v {} combos",
            s.spot.tree.nodes.len(),
            s.spot.hands[0].len(),
            s.spot.hands[1].len()
        );
        if args[3] == "--verify-gpu" {
            accelerator::import(&mut s, dir, board)?;
        } else {
            for _ in 0..iterations {
                s.iterate();
            }
            s.ensure_symmetric();
        }
        let gap = (s.exploitability() / pot * 100.0) as f32;
        eprintln!(
            "Solved {board} in {:.2}s, {iterations} iterations, exploitability {gap:.3}% pot",
            start.elapsed().as_secs_f64()
        );
        let mut out = BufWriter::new(File::create(&file)?);
        out.write_all(b"GTX1")?;
        out.write_all(&[depth])?;
        out.write_all(&iterations.to_le_bytes())?;
        out.write_all(&gap.to_le_bytes())?;
        dump(
            &s,
            0,
            &mut s.spot.board.clone(),
            0,
            &s.spot.weights,
            &mut out,
        )?;
        out.write_all(&[0])?;
        out.flush()?;
    }
    Ok(())
}
