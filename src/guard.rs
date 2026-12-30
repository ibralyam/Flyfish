use crate::nnue::Nnue;
use std::{sync::atomic::{AtomicU64, Ordering}, time::Instant};
use shakmaty::{Chess, Color, Move, Position, Role};

const MATE: i32 = 30_000;

fn worth(role: Role) -> i32 {
    match role { Role::Pawn => 100, Role::Knight => 320, Role::Bishop => 330, Role::Rook => 500, Role::Queen => 900, Role::King => 0 }
}

pub fn evaluate(p: &Chess, net: Option<&Nnue>) -> i32 {
    let learned = net.map(|n| n.evaluate(p));
    let board = p.board();
    let phase: i32 = board.occupied().into_iter().filter_map(|s| board.piece_at(s)).map(|pc| match pc.role {
        Role::Knight | Role::Bishop => 1, Role::Rook => 2, Role::Queen => 4, _ => 0 }).sum::<i32>().min(24);
    let mut score = 0;
    for square in board.occupied() {
        let Some(piece) = board.piece_at(square) else { continue };
        let (file, rank) = (square as i32 % 8, square as i32 / 8);
        let rank = if piece.color == Color::White { rank } else { 7 - rank };
        let centre = 6 - (2 * file - 7).abs() / 2 - (2 * rank - 7).abs() / 2;
        let place = match piece.role {
            Role::Pawn => rank * rank * (26 - phase) / 8 + if (3..=4).contains(&file) { rank * 4 } else { 0 },
            Role::Knight => centre * 10 - 25,
            Role::Bishop => centre * 5 - 10,
            Role::Rook => if rank == 6 { 20 } else { 0 },
            Role::Queen => centre * 2,
            Role::King => (phase * (-20 * rank - if (2..=5).contains(&file) { 25 } else { 0 }) + (24 - phase) * centre * 10) / 24,
        };
        let value = worth(piece.role) + place;
        score += if piece.color == p.turn() { value } else { -value };
    }
    learned.map_or(score, |l| (l.clamp(-3000, 3000) + score) / 2)
}

fn order(m: &Move) -> i32 {
    m.capture().map_or(0, |c| 10 * worth(c) - worth(m.role()) / 10) + m.promotion().map_or(0, worth)
}

pub fn search(p: &Chess, depth: i32, mut alpha: i32, beta: i32, ply: i32, net: Option<&Nnue>) -> i32 {
    let check = p.is_check();
    let quiet = depth <= 0 && (!check || ply >= 12);
    if quiet {
        let stand = evaluate(p, net);
        if stand >= beta || ply >= 12 { return stand; }
        alpha = alpha.max(stand);
    }
    let mut moves = p.legal_moves();
    if moves.is_empty() { return if check { ply - MATE } else { 0 }; }
    if p.halfmoves() >= 100 || p.is_insufficient_material() { return 0; }
    if quiet { moves.retain(|m| m.is_capture() || m.is_promotion()); }
    moves.sort_by_key(|m| -order(m));
    for m in &moves {
        let mut q = p.clone();
        q.play_unchecked(m);
        let score = -search(&q, depth - 1, -beta, -alpha, ply + 1, net);
        if score >= beta { return score; }
        alpha = alpha.max(score);
    }
    alpha
}

pub static ALLOWANCE_MS: AtomicU64 = AtomicU64::new(1000);

pub fn verify(p: &Chess, moves: &[Move], seen: &[String], depth: i32, net: Option<&Nnue>) -> Vec<f32> {
    let start = Instant::now();
    let allowance = u128::from(ALLOWANCE_MS.load(Ordering::Relaxed));
    let mut scores = vec![0; moves.len()];
    for level in 1..=depth {
        if level > 2 && start.elapsed().as_millis() * 6 > allowance { break; }
        let mut best = -MATE;
        scores = moves.iter().map(|m| {
            let mut q = p.clone();
            q.play_unchecked(m);
            let repeated = seen.contains(&crate::key(&q));
            let score = if repeated { 0 } else { -search(&q, level - 1, -MATE, -(best - 300).max(-MATE), 1, net) };
            best = best.max(score);
            score
        }).collect();
    }
    let best = scores.iter().copied().max().unwrap_or(0);
    scores.iter().map(|&s| ((s - best) as f32 / 40.0).max(-12.0)).collect()
}
