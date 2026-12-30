use crate::brain::dot;
use shakmaty::{Chess, Color, Position};
use std::{fs, path::Path};

const INPUTS: usize = 768;
const WIDTH: usize = 256;
const HIDDEN: usize = 32;

const MOOD: usize = 2958 * HIDDEN + HIDDEN + HIDDEN * HIDDEN;

pub struct Nnue { w: Vec<f32>, mood: Vec<f32>, context: [f32; HIDDEN] }

impl Nnue {
    pub fn load(path: &Path) -> Option<Nnue> {
        Nnue::parse(&fs::read(path).ok()?)
    }

    pub fn parse(bytes: &[u8]) -> Option<Nnue> {
        let mut w: Vec<f32> = bytes.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect();
        let base = INPUTS * WIDTH + WIDTH + 2 * WIDTH * HIDDEN + HIDDEN + HIDDEN + 1;
        let mood = if w.len() == base + MOOD { w.split_off(base) } else { Vec::new() };
        (w.len() == base).then_some(Nnue { w, mood, context: [0.0; HIDDEN] })
    }

    pub fn fused(&self) -> bool { !self.mood.is_empty() }

    pub fn sense(&mut self, features: &[f32]) {
        if self.mood.len() != MOOD || features.len() != 2958 { return; }
        let scaled: Vec<f32> = features.iter().map(|f| f / 10.0).collect();
        let (weights, rest) = self.mood.split_at(2958 * HIDDEN);
        let (bias, inject) = rest.split_at(HIDDEN);
        let feeling: Vec<f32> = weights.chunks(2958).zip(bias).map(|(r, &b)| (dot(r, &scaled, b) as f32).tanh()).collect();
        for (c, r) in self.context.iter_mut().zip(inject.chunks(HIDDEN)) { *c = dot(r, &feeling, 0.0) as f32; }
    }

    pub fn evaluate(&self, p: &Chess) -> i32 {
        let (table, rest) = self.w.split_at(INPUTS * WIDTH);
        let (bias, rest) = rest.split_at(WIDTH);
        let (middle, rest) = rest.split_at(2 * WIDTH * HIDDEN);
        let (middle_bias, rest) = rest.split_at(HIDDEN);
        let (last, last_bias) = rest.split_at(HIDDEN);
        let mut both = [0f32; 2 * WIDTH];
        for (half, view) in both.chunks_mut(WIDTH).zip([p.turn(), !p.turn()]) {
            half.copy_from_slice(bias);
            let flip = if view == Color::White { 0 } else { 56 };
            for square in p.board().occupied() {
                let Some(piece) = p.board().piece_at(square) else { continue };
                let feature = usize::from(piece.color != view) * 384 + (piece.role as usize - 1) * 64 + (square as usize ^ flip);
                for (a, b) in half.iter_mut().zip(&table[feature * WIDTH..][..WIDTH]) { *a += b; }
            }
            for v in half.iter_mut() { *v = v.clamp(0.0, 1.0); }
        }
        let mut out = last_bias[0];
        for h in 0..HIDDEN {
            let sum = dot(&middle[h * 2 * WIDTH..][..2 * WIDTH], &both, middle_bias[h] + self.context[h]) as f32;
            out += last[h] * sum.clamp(0.0, 1.0);
        }
        (out * 400.0).clamp(-20_000.0, 20_000.0) as i32
    }
}
