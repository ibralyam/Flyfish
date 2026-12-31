use serde_json::Value;
use std::{collections::HashMap, fs, io::Read, path::Path};
type R<T> = Result<T, Box<dyn std::error::Error>>;

pub struct Brain { pub threads: usize, frames: std::sync::Mutex<Vec<Vec<f32>>>, sell: Sell, h: Value, f: HashMap<String, Vec<f32>>, i: HashMap<String, Vec<usize>> }

fn half(u: u16) -> f32 {
    let s = if u & 0x8000 != 0 { -1.0 } else { 1.0 };
    let (e, m) = (((u >> 10) & 31) as i32, (u & 1023) as f32);
    match e { 0 => s * m * 2f32.powi(-24), 31 => if m != 0.0 { f32::NAN } else { s * f32::INFINITY },
        _ => s * (1.0 + m / 1024.0) * 2f32.powi(e - 15) }
}

impl Brain {
    pub fn load(dir: &Path) -> R<Brain> {
        let json = fs::read(dir.join("brain.json"))?;
        match fs::read(dir.join("brain.flyb")) {
            Ok(blob) => Brain::parse(&json, blob),
            Err(_) => Brain::unpack(&json, &fs::read(dir.join("brain.flyb.gz"))?),
        }
    }

    pub fn unpack(json: &[u8], gz: &[u8]) -> R<Brain> {
        let mut blob = Vec::new();
        flate2::read::GzDecoder::new(gz).read_to_end(&mut blob)?;
        Brain::parse(json, blob)
    }

    fn parse(json: &[u8], blob: Vec<u8>) -> R<Brain> {
        let h: Value = serde_json::from_slice(json)?;
        let blob = match h["shuffle"].as_u64() {
            Some(4) => { let quarter = blob.len() / 4; (0..quarter * 4).map(|i| blob[i % 4 * quarter + i / 4]).collect() }
            _ => blob,
        };
        let (mut f, mut i) = (HashMap::new(), HashMap::new());
        for a in h["arrays"].as_array().ok_or("no arrays")? {
            let name = a["name"].as_str().ok_or("name")?.to_string();
            let off = a["offset"].as_u64().ok_or("offset")? as usize;
            let len = a["length_bytes"].as_u64().ok_or("length")? as usize;
            let b = blob.get(off..off + len).ok_or("blob truncated")?;
            let w = b.chunks_exact(4).map(|c| [c[0], c[1], c[2], c[3]]);
            match a["dtype"].as_str() {
                Some("i32") => { i.insert(name, w.map(|c| i32::from_le_bytes(c) as usize).collect()); }
                Some("u8") => { i.insert(name, b.iter().map(|&x| x as usize).collect()); }
                Some("f32") => { f.insert(name, w.map(f32::from_le_bytes).collect()); }
                Some("f16") => { f.insert(name, b.chunks_exact(2).map(|c| half(u16::from_le_bytes([c[0], c[1]]))).collect()); }
                Some("i8") => {
                    let sc: Vec<f64> = match &a["scale"] { Value::Array(s) => s.iter().filter_map(Value::as_f64).collect(), s => vec![s.as_f64().unwrap_or(1.0)] };
                    let row = (b.len() / sc.len()).max(1);
                    f.insert(name, b.iter().enumerate().map(|(k, &q)| (q as i8 as f64 * sc[(k / row).min(sc.len() - 1)]) as f32).collect());
                }
                _ => return Err("unknown dtype".into()),
            }
        }
        let ptr: &Vec<usize> = i.get("csr_indptr").ok_or("indptr")?;
        let col: &Vec<usize> = i.get("csr_indices").ok_or("indices")?;
        let w: &Vec<f32> = f.get("w").ok_or("w")?;
        let sell = Sell::new(ptr, col, w)?;
        i.remove("csr_indices");
        f.remove("w");
        Ok(Brain { frames: Default::default(), sell, threads: std::thread::available_parallelism().map_or(1, |n| n.get()).min(4), h, f, i })
    }
    fn f(&self, n: &str) -> &[f32] { self.f.get(n).map_or(&[], |v| v) }
    fn i(&self, n: &str) -> &[usize] { self.i.get(n).map_or(&[], |v| v) }

    fn act(&self, name: &str, v: f64) -> f64 {
        let erf = |x: f64| { let t = 1.0 / (1.0 + 0.3275911 * x.abs());
            let y = 1.0 - ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * (-x * x).exp();
            if x < 0.0 { -y } else { y } };
        match name {
            "tanh" => v.tanh(),
            "gelu" if self.h["gelu_approximate"].as_str() == Some("tanh") => 0.5 * v * (1.0 + (0.7978845608028654 * (v + 0.044715 * v * v * v)).tanh()),
            "gelu" => 0.5 * v * (1.0 + erf(v * 0.7071067811865476)),
            "satrelu" => { let s = self.h["activation_sat"].as_f64().unwrap_or(10.0); if v > 0.0 { s * (v / s).tanh() } else { 0.0 } }
            _ => v.max(0.0),
        }
    }

    pub fn glow(&self, yaw: f32, pitch: f32, step: usize) -> Vec<u8> {
        const W: usize = 420;
        const H: usize = 300;
        let xyz = self.f("positions");
        let n = xyz.len() / 3;
        if n == 0 { return Vec::new(); }
        let mut range = [(f32::MAX, f32::MIN); 3];
        for p in xyz.chunks_exact(3) { for a in 0..3 { range[a] = (range[a].0.min(p[a]), range[a].1.max(p[a])); } }
        let span = |a: usize| range[a].1 - range[a].0;
        let mut axes = [2, 1, 0];
        axes.sort_by(|&a, &b| span(b).total_cmp(&span(a)));
        let unit = span(axes[0]).max(1e-6);
        let frames = self.frames.lock().ok();
        let h = frames.as_ref().and_then(|f| f.get(step.min(f.len().saturating_sub(1)))).filter(|h| h.len() == n);
        let ((s, c), (sp, cp)) = (yaw.sin_cos(), pitch.sin_cos());
        let (mut count, mut sum) = (vec![0f32; W * H], vec![0f32; W * H]);
        for (i, p) in xyz.chunks_exact(3).enumerate() {
            let at = |k: usize| (p[axes[k]] - (range[axes[k]].0 + range[axes[k]].1) / 2.0) / unit;
            let (x, z) = (at(0) * c + at(2) * s, at(2) * c - at(0) * s);
            let y = at(1) * cp - z * sp;
            let px = ((x * H as f32 * 0.95 + W as f32 / 2.0) as isize).clamp(0, W as isize - 1) as usize;
            let py = ((y * H as f32 * 0.95 + H as f32 / 2.0) as isize).clamp(0, H as isize - 1) as usize;
            count[py * W + px] += 1.0;
            if let Some(h) = h { sum[py * W + px] += h[i]; }
        }
        let mut rgb = Vec::with_capacity(W * H * 3);
        for (&k, &total) in count.iter().zip(&sum) {
            let dim = (k / 6.0).min(1.0);
            let heat = ((10.0 * total / k.max(1.0)).ln_1p() / 2.5).clamp(0.0, 1.0);
            for (base, shift) in [(0.12, 0.0), (0.2, 1.0), (0.4, 2.0)] {
                rgb.push(((dim * base as f32).max((heat * 3.0 - shift).clamp(0.0, 1.0)) * 255.0) as u8);
            }
        }
        rgb
    }

    pub fn choose(&self, x: &[f32], wanted: &[usize]) -> (Vec<f32>, f32) {
        let (policy, value, _) = self.run(x, Some(wanted));
        (policy, value)
    }

    pub fn think(&self, x: &[f32]) -> (Vec<f32>, f32, Vec<f32>) {
        self.run(x, None)
    }

    fn run(&self, x: &[f32], wanted: Option<&[usize]>) -> (Vec<f32>, f32, Vec<f32>) {
        let (ptr, alpha, sell) = (self.i("csr_indptr"), self.f("alpha"), &self.sell);
        let n = ptr.len() - 1;
        let mut base = self.f("bias").to_vec();
        if self.h["sensory_input"].as_bool() != Some(false) && !self.f("w_in").is_empty() {
            for (k, row) in self.f("w_in").chunks(x.len()).enumerate() {
                let t = self.i("input_idx")[k];
                base[t] = (base[t] as f64 + dot(row, x, self.f("b_in")[k])) as f32;
            }
        }
        let w_el = self.f("w_el");
        if !w_el.is_empty() {
            let e = crate::elements::elements(x);
            for (k, row) in w_el.chunks(crate::elements::SIZE).enumerate() {
                let t = self.i("input_idx")[k];
                base[t] = (base[t] as f64 + dot(row, &e, 0.0)) as f32;
            }
        }
        let ret = self.i("retina_idx");
        if self.h["vision"].as_bool() == Some(true) && !ret.is_empty() {
            let p = x.len() / 64;
            for (k, row) in self.f("w_ret").chunks(p).enumerate() {
                let sq = self.i("retina_square")[k];
                let s = row.iter().enumerate().fold(self.f("b_ret")[k] as f64, |s, (j, &a)| s + a as f64 * x[sq + 64 * j] as f64);
                base[ret[k]] = (base[ret[k]] as f64 + s) as f32;
            }
        }
        let steps = self.h["steps"].as_u64().unwrap_or(8) as usize;
        let read: Vec<usize> = self.h["readout_steps"].as_array().filter(|a| !a.is_empty())
            .map_or(vec![steps], |a| a.iter().filter_map(|v| v.as_u64().map(|v| v as usize)).collect());
        let (mp, mc, mw) = (self.i("mod_indptr"), self.i("mod_indices"), self.f("w_mod"));
        let gated = self.h["neuromod"].as_bool() == Some(true) && !mc.is_empty();
        let name = self.h["activation"].as_str().unwrap_or("relu");
        let (mut h, mut h2, mut feat) = (vec![0f32; n], vec![0f32; n], Vec::new());
        let saturate = name == "satrelu";
        let sat = self.h["activation_sat"].as_f64().unwrap_or(10.0) as f32;
        let mut fresh = vec![0f32; n];
        for t in 1..=steps {
            let step = |first: usize, out: &mut [f32]| for (k, slot) in out.chunks_mut(LANES).enumerate() {
                let c = first + k;
                let mut sums = [0f32; LANES];
                let range = sell.start[c]..sell.start[c + 1];
                for (wt, src) in sell.w[range.clone()].chunks_exact(LANES).zip(sell.col[range].chunks_exact(LANES)) {
                    for l in 0..LANES { sums[l] += wt[l] * unsafe { *h.get_unchecked(src[l] as usize) }; }
                }
                for (l, o) in slot.iter_mut().enumerate() {
                    let i = sell.order[c * LANES + l] as usize;
                    let mut s = (if gated { sums[l] } else { sums[l] + base[i] }) as f64;
                    if gated {
                        if mp[i] < mp[i + 1] { s *= 1.0 + (mp[i]..mp[i + 1]).fold(0.0, |m, e| m + mw[e] as f64 * h[mc[e]] as f64).tanh(); }
                        s += base[i] as f64;
                    }
                    let a = alpha[if alpha.len() == n { i } else { 0 }];
                    let fired = if !saturate { self.act(name, s) as f32 } else if s > 0.0 { sat * tanh(s as f32 / sat) } else { 0.0 };
                    *o = (1.0 - a) * h[i] + a * fired;
                }
            };
            if self.threads > 1 {
                std::thread::scope(|scope| {
                    let chunks = sell.start.len() - 1;
                    let (mut rest, mut first) = (&mut fresh[..], 0);
                    for part in 1..=self.threads {
                        let end = if part == self.threads { chunks } else { sell.start.partition_point(|&e| e < sell.col.len() * part / self.threads).clamp(first, chunks) };
                        let (out, tail) = std::mem::take(&mut rest).split_at_mut((end * LANES).min(n) - (first * LANES).min(n));
                        let (step, from) = (&step, first);
                        scope.spawn(move || step(from, out));
                        (rest, first) = (tail, end);
                    }
                });
            } else {
                step(0, &mut fresh);
            }
            for (&i, &v) in sell.order.iter().zip(&fresh) { h2[i as usize] = v; }
            if let Ok(mut frames) = self.frames.lock() {
                frames.resize(steps, Vec::new());
                frames[t - 1].clone_from(&h2);
            }
            std::mem::swap(&mut h, &mut h2);
            if read.contains(&t) { feat.extend(self.i("output_idx").iter().map(|&j| h[j])); }
        }
        let cen: Vec<f32> = self.i("central_idx").iter().map(|&j| h[j]).collect();
        if self.h["central_dim"].as_u64().unwrap_or(0) > 0 {
            for (c, row) in self.f("central_w").chunks(cen.len()).enumerate() { feat.push(dot(row, &cen, self.f("central_b")[c]) as f32); }
        }
        let k = feat.len();
        let (pw, pb) = (self.f("policy_w"), self.f("policy_b"));
        let ids: Vec<usize> = wanted.map_or_else(|| (0..pb.len()).collect(), <[usize]>::to_vec);
        let mut policy = vec![0f32; pb.len()];
        for &i in &ids { policy[i] = dot(&pw[i * k..][..k], &feat, pb[i]) as f32; }
        if !self.f("cortex_w1").is_empty() {
            let board = self.f("cortex_wx");
            let seen = if self.f("cortex_wa").is_empty() { Vec::new() } else { attacked(x) };
            let hidden: Vec<f32> = self.f("cortex_w1").chunks(k).zip(self.f("cortex_b1")).enumerate().map(|(c, (r, &b))| {
                let v = dot(r, &feat, b) as f32;
                let v = if board.is_empty() { v } else { dot(&board[c * x.len()..][..x.len()], x, v) as f32 };
                let v = if seen.is_empty() { v } else { dot(&self.f("cortex_wa")[c * seen.len()..][..seen.len()], &seen, v) as f32 };
                v.max(0.0)
            }).collect();
            let size = hidden.len();
            for &i in &ids { policy[i] = dot(&self.f("cortex_w2")[i * size..][..size], &hidden, policy[i]) as f32; }
            let (wq, wk) = (self.f("fromto_q"), self.f("fromto_k"));
            if !wq.is_empty() {
                let d = wq.len() / size / 64;
                let project = |m: &[f32], square: usize| -> Vec<f32> { m[square * d * size..][..d * size].chunks(size).map(|r| dot(r, &hidden, 0.0) as f32).collect() };
                let (mut q, mut key) = (vec![None; 64], vec![None; 64]);
                for &i in ids.iter().filter(|&&i| i < 4096) {
                    let from = q[i / 64].get_or_insert_with(|| project(wq, i / 64));
                    let to = key[i % 64].get_or_insert_with(|| project(wk, i % 64));
                    policy[i] = dot(from, to, policy[i]) as f32;
                }
            }
        }
        let (vw, vb, w2) = (self.f("value_w"), self.f("value_b"), self.f("value_w2"));
        let v = if w2.is_empty() { dot(vw, &feat, vb[0]) } else {
            let va = self.h["value_activation"].as_str().unwrap_or(name);
            let hid: Vec<f32> = vw.chunks(k).zip(vb).map(|(r, &b)| self.act(va, dot(r, &feat, b)) as f32).collect();
            dot(w2, &hid, self.f("value_b2")[0])
        };
        (policy, v.tanh() as f32, feat)
    }
}

pub(crate) fn dot(w: &[f32], v: &[f32], init: f32) -> f64 {
    let n = w.len().min(v.len());
    let (a, b) = (w[..n].chunks_exact(8), v[..n].chunks_exact(8));
    let tail: f32 = a.remainder().iter().zip(b.remainder()).map(|(x, y)| x * y).sum();
    let mut lanes = [0f32; 8];
    for (x, y) in a.zip(b) {
        for k in 0..8 { lanes[k] += x[k] * y[k]; }
    }
    (init + tail + lanes.iter().sum::<f32>()) as f64
}

const LANES: usize = 8;

struct Sell { order: Vec<u32>, start: Vec<usize>, col: Vec<u32>, w: Vec<f32> }

impl Sell {
    fn new(ptr: &[usize], col: &[usize], w: &[f32]) -> R<Sell> {
        let n = ptr.len().checked_sub(1).ok_or("empty graph")?;
        if ptr.windows(2).any(|p| p[0] > p[1]) || ptr[n] > col.len().min(w.len()) || col.iter().any(|&c| c >= n) { return Err("bad graph".into()); }
        let mut order: Vec<u32> = (0..n as u32).collect();
        for window in order.chunks_mut(256) { window.sort_by_key(|&i| std::cmp::Reverse(ptr[i as usize + 1] - ptr[i as usize])); }
        let (mut start, mut sc, mut sw) = (vec![0], Vec::new(), Vec::new());
        for chunk in order.chunks(LANES) {
            let longest = chunk.iter().map(|&i| ptr[i as usize + 1] - ptr[i as usize]).max().unwrap_or(0);
            for j in 0..longest {
                for l in 0..LANES {
                    let edge = chunk.get(l).map(|&i| (ptr[i as usize] + j, ptr[i as usize + 1])).filter(|(e, end)| e < end).map(|(e, _)| e);
                    sc.push(edge.map_or(0, |e| col[e] as u32));
                    sw.push(edge.map_or(0.0, |e| w[e]));
                }
            }
            start.push(sc.len());
        }
        Ok(Sell { order, start, col: sc, w: sw })
    }
}

fn attacked(x: &[f32]) -> Vec<f32> {
    use shakmaty::{attacks, Bitboard, Color, Piece, Role, Square};
    let occupied: Bitboard = Square::ALL.into_iter().filter(|&s| (0..12).any(|p| x[p * 64 + s as usize] > 0.5)).collect();
    let mut out = vec![0f32; 768];
    for plane in 0..12 {
        let color = if plane < 6 { Color::White } else { Color::Black };
        let role = Role::ALL[plane % 6];
        for square in Square::ALL {
            if x[plane * 64 + square as usize] > 0.5 {
                for target in attacks::attacks(square, Piece { color, role }, occupied) { out[plane * 64 + target as usize] = 1.0; }
            }
        }
    }
    out
}

fn tanh(x: f32) -> f32 {
    if x >= 4.9 { return 1.0; }
    let y = x * x;
    (x * (135135.0 + y * (17325.0 + y * (378.0 + y))) / (135135.0 + y * (62370.0 + y * (3150.0 + y * 28.0)))).min(1.0)
}
