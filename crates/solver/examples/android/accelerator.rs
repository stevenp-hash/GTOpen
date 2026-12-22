//! Transfer only the ranges and final policy. Rebuild the tree and compute both
//! unrestricted best responses here, independently of the OpenCL traversal.
use solver::store::Store;
use solver::tree::{Action, Tree, KIND_ACTION, KIND_CHANCE, SENTINEL};
use solver::{Solver, Spot};
use std::{fs, io, path::Path};

pub fn ranges(spot: &Spot, dest: &Path) -> io::Result<()> {
    let mut bytes = vec![];
    for p in 0..2 {
        bytes.extend_from_slice(&(spot.hands[p].len() as u32).to_le_bytes());
        for (h, w) in spot.hands[p].iter().zip(&spot.weights[p]) {
            bytes.extend_from_slice(&[h.c1, h.c2]);
            bytes.extend_from_slice(&w.to_le_bytes());
        }
    }
    fs::write(dest, bytes)
}

const SLOTS: usize = 1 + 3 * 49 + 9 * 49 * 48;

struct Import<'a> {
    tree: &'a Tree,
    player: usize,
    width: usize,
    policy: &'a [u8],
    arena: &'a mut [f32],
}

impl Import<'_> {
    fn walk(&mut self, id: u32, line: usize, board: usize, slot: usize) {
        let node = &self.tree.nodes[id as usize];
        let start = node.children_start as usize;
        if node.kind == KIND_CHANCE {
            let n = if node.street == 1 { 49 } else { 48 };
            let offset = if n == 49 { 1 } else { 148 };
            let mut dealt = 0;
            let mut ordinal = 0;
            for i in 0..52 {
                let child = self.tree.children[start + i];
                if child != SENTINEL {
                    // Tree reserves an unused river slot for the already dealt turn.
                    ordinal += 1;
                    if n == 48 && ordinal == board + 1 {
                        continue;
                    }
                    let b = board * n + dealt;
                    self.walk(
                        child,
                        line,
                        b,
                        offset + line * (if n == 49 { 49 } else { 2352 }) + b,
                    );
                    dealt += 1;
                }
            }
            assert_eq!(dealt, n);
        } else if node.kind == KIND_ACTION {
            let p = node.player as usize;
            let acts =
                &self.tree.actions[node.actions_start as usize..][..node.num_children as usize];
            if p == self.player && acts.len() == 2 {
                let facing = match acts {
                    [Action::Fold, Action::Call(_)] => 1,
                    [Action::Check, Action::Bet(_)] => 0,
                    _ => panic!("unexpected accelerated action menu"),
                };
                let at = node.data_offset as usize;
                for h in 0..self.width {
                    let j = (slot * self.width + h) * 4 + facing * 2;
                    let v =
                        u16::from_le_bytes([self.policy[j], self.policy[j + 1]]) as f32 / 65535.0;
                    self.arena[at + h] = 1.0 - v;
                    self.arena[at + self.width + h] = v;
                }
            } else {
                assert!(acts.len() == 2 || matches!(acts, [Action::Check]));
            }
            for (i, action) in acts.iter().enumerate() {
                let next = match action {
                    Action::Fold => continue,
                    Action::Call(_) => line * 3 + 1 + p,
                    Action::Check if p == 1 => line * 3,
                    _ => line,
                };
                self.walk(self.tree.children[start + i], next, board, slot);
            }
        }
    }
}

pub fn import(s: &mut Solver, dir: &Path, board: &str) -> io::Result<()> {
    s.use_isomorphism = false;
    for p in 0..2 {
        let width = s.spot.hands[p].len();
        let policy = fs::read(dir.join(format!("{board}.{p}.policy")))?;
        if policy.len() != SLOTS * width * 4 {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "policy size"));
        }
        let Store::F32(store) = &mut s.strat[p] else {
            unreachable!()
        };
        Import {
            tree: &s.spot.tree,
            player: p,
            width,
            policy: &policy,
            arena: store.as_mut_slice(),
        }
        .walk(0, 0, 0, 0);
    }
    Ok(())
}
