use shakmaty::{attacks, fen::Fen, Bitboard, CastlingMode, Chess, Color, Piece, Position, PositionError, Role, Square};

const KINDS: usize = 11;
pub const SIZE: usize = KINDS * 2 * 64;

fn worth(role: Role) -> i32 {
    match role { Role::Pawn => 1, Role::Knight | Role::Bishop => 3, Role::Rook => 5, Role::Queen => 9, Role::King => 100 }
}

pub fn elements(x: &[f32]) -> Vec<f32> {
    let mut pieces: Vec<(Square, Piece)> = Vec::new();
    for square in Square::ALL {
        for plane in 0..12 {
            if x[plane * 64 + square as usize] > 0.5 {
                let color = if plane < 6 { Color::White } else { Color::Black };
                pieces.push((square, Piece { color, role: Role::ALL[plane % 6] }));
            }
        }
    }
    let occupied: Bitboard = pieces.iter().map(|p| p.0).collect();
    let owned = |c: Color| -> Bitboard { pieces.iter().filter(|p| p.1.color == c).map(|p| p.0).collect() };
    let at = |s: Square| pieces.iter().find(|p| p.0 == s).map(|p| p.1);
    let attackers = |c: Color, t: Square| -> Bitboard {
        pieces.iter().filter(|(s, p)| p.color == c && attacks::attacks(*s, *p, occupied).contains(t)).map(|p| p.0).collect()
    };
    let king = |c: Color| pieces.iter().find(|p| p.1.color == c && p.1.role == Role::King).map(|p| p.0);
    let file = |s: Square| s as i32 % 8;
    let rank = |s: Square| s as i32 / 8;
    let mut out = vec![0f32; SIZE];
    let mut mark = |kind: usize, c: Color, s: Square, v: f32| out[(if c == Color::White { 0 } else { KINDS } + kind) * 64 + s as usize] = v;
    for &(square, piece) in &pieces {
        let (color, role) = (piece.color, piece.role);
        let enemy = attackers(!color, square);
        let moves = attacks::attacks(square, piece, occupied) & !owned(color);
        mark(9, color, square, moves.count() as f32 / 10.0);
        if role != Role::King {
            if enemy.any() { mark(0, color, square, 1.0); }
            if attackers(color, square).is_empty() { mark(1, color, square, 1.0); }
            if let Some(k) = king(color) {
                let pinned = pieces.iter().any(|&(s, p)| {
                    if p.color == color { return false; }
                    let line = match p.role { Role::Bishop => attacks::bishop_attacks(s, Bitboard::EMPTY), Role::Rook => attacks::rook_attacks(s, Bitboard::EMPTY), Role::Queen => attacks::queen_attacks(s, Bitboard::EMPTY), _ => Bitboard::EMPTY };
                    line.contains(k) && (attacks::between(s, k) & occupied) == Bitboard::from(square)
                });
                if pinned { mark(2, color, square, 1.0); }
            }
        }
        if role == Role::Pawn {
            let step = if color == Color::White { 1 } else { -1 };
            let pawns = |c: Color| pieces.iter().filter(move |p| p.1.color == c && p.1.role == Role::Pawn).map(|p| p.0);
            let beside: Vec<Square> = pawns(color).filter(|&s| (file(s) - file(square)).abs() == 1).collect();
            if beside.is_empty() {
                mark(4, color, square, 1.0);
            } else if beside.iter().all(|&s| (rank(s) - rank(square)) * step > 0) {
                let ahead = square as i32 + 8 * step;
                if (0..64).contains(&ahead) && attackers(!color, Square::ALL[ahead as usize]).into_iter().any(|s| at(s).is_some_and(|p| p.role == Role::Pawn)) { mark(5, color, square, 1.0); }
            }
            if !pawns(!color).any(|s| (file(s) - file(square)).abs() <= 1 && (rank(s) - rank(square)) * step > 0) { mark(6, color, square, 1.0); }
        } else if role != Role::King && enemy.any() {
            let safe = moves.into_iter().any(|t| {
                let hunters = attackers(!color, t);
                let guarded = attackers(color, t) & !Bitboard::from(square);
                hunters.is_empty() || (guarded.any() && hunters.into_iter().filter_map(at).map(|p| worth(p.role)).min().is_some_and(|v| v >= worth(role)))
            });
            if !safe { mark(8, color, square, 1.0); }
        }
        if matches!(role, Role::Bishop | Role::Rook | Role::Queen) {
            for &(target, victim) in &pieces {
                if victim.color == color || worth(victim.role) <= worth(role) { continue; }
                let straight = file(square) == file(target) || rank(square) == rank(target);
                let slant = (file(square) - file(target)).abs() == (rank(square) - rank(target)).abs();
                if !(role != Role::Bishop && straight || role != Role::Rook && slant) { continue; }
                let between = attacks::between(square, target) & occupied;
                if between.count() == 1 && (between & owned(color)).any() {
                    if let Some(s) = between.first() { mark(7, color, s, 1.0); }
                }
            }
        }
    }
    for color in [Color::White, Color::Black] {
        let (Some(target_king), Some(_)) = (king(!color), king(color)) else { continue };
        for &(square, piece) in &pieces {
            if piece.color != color || matches!(piece.role, Role::Pawn | Role::King) { continue; }
            for t in attacks::attacks(square, piece, occupied) & !owned(color) {
                let after = (occupied & !Bitboard::from(square)) | Bitboard::from(t);
                if attacks::attacks(t, piece, after).contains(target_king) { mark(3, !color, target_king, 1.0); }
            }
        }
        let mut fen = String::new();
        for r in (0..8).rev() {
            let mut empty = 0;
            for f in 0..8 {
                match at(Square::ALL[r * 8 + f]) {
                    Some(p) => { if empty > 0 { fen.push_str(&empty.to_string()); empty = 0; } fen.push(p.char()); }
                    None => empty += 1,
                }
            }
            if empty > 0 { fen.push_str(&empty.to_string()); }
            if r > 0 { fen.push('/'); }
        }
        fen.push_str(if color == Color::White { " w - - 0 1" } else { " b - - 0 1" });
        let Some(board) = fen.parse::<Fen>().ok().and_then(|f| f.into_position::<Chess>(CastlingMode::Standard)
            .or_else(PositionError::ignore_too_much_material).or_else(PositionError::ignore_impossible_check).ok()) else { continue };
        for m in board.legal_moves() {
            let mut next = board.clone();
            next.play_unchecked(&m);
            if next.is_checkmate() { mark(10, color, m.to(), 1.0); }
        }
    }
    out
}
