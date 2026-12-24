use shakmaty::{Chess, Move, Position, Role};

fn worth(role: Role) -> i32 {
    match role { Role::Pawn => 1, Role::Knight | Role::Bishop => 3, Role::Rook => 5, Role::Queen => 9, Role::King => 0 }
}

fn gain(m: &Move) -> i32 {
    m.capture().map_or(0, worth) + m.promotion().map_or(0, |r| worth(r) - 1)
}

fn captures(p: &Chess, mut alpha: i32, beta: i32, depth: u8) -> i32 {
    if !p.is_check() {
        if alpha < 0 { alpha = 0; }
        if alpha >= beta || depth == 0 { return alpha; }
    }
    let mut moves = p.legal_moves();
    if moves.is_empty() { return if p.is_check() { -100 } else { 0 }; }
    if depth == 0 { return 0; }
    if !p.is_check() { moves.retain(|m| m.is_capture() || m.is_promotion()); }
    moves.sort_by_key(|m| -(gain(m) * 10 - worth(m.role())));
    for m in &moves {
        let mut q = p.clone();
        q.play_unchecked(m);
        let g = gain(m);
        let v = g - captures(&q, g - beta, g - alpha, depth - 1);
        if v > alpha { alpha = v; }
        if alpha >= beta { break; }
    }
    alpha
}

pub fn swing(p: &Chess) -> i32 {
    captures(p, -100, 100, 6).clamp(-20, 20)
}

pub fn penalty(p: &Chess, m: &Move) -> f32 {
    let mut q = p.clone();
    q.play_unchecked(m);
    if q.is_checkmate() { return 50.0; }
    let mates = q.legal_moves().iter().any(|r| { let mut after = q.clone(); after.play_unchecked(r); after.is_checkmate() });
    if mates { return -30.0; }
    let loss = swing(&q) - gain(m);
    -1.5 * loss.max(-3) as f32
}
