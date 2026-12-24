use serde_json::Value;
use std::{collections::HashMap, fs, io::Read, path::Path};
type R<T> = Result<T, Box<dyn std::error::Error>>;

pub struct Brain { pub threads: usize, h: Value, f: HashMap<String, Vec<f32>>, i: HashMap<String, Vec<usize>> }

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
        Ok(Brain { threads: std::thread::available_parallelism().map_or(1, |n| n.get()).min(4), h, f, i })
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

    pub fn forward(&self, x: &[f32]) -> (Vec<f32>, f32) {
        let (ptr, col, w, alpha) = (self.i("csr_indptr"), self.i("csr_indices"), self.f("w"), self.f("alpha"));
        let n = ptr.len() - 1;
        let mut base = self.f("bias").to_vec();
        if self.h["sensory_input"].as_bool() != Some(false) && !self.f("w_in").is_empty() {
            for (k, row) in self.f("w_in").chunks(x.len()).enumerate() {
                let t = self.i("input_idx")[k];
                base[t] = (base[t] as f64 + dot(row, x, self.f("b_in")[k])) as f32;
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
        for t in 1..=steps {
            let size = n.div_ceil(self.threads.max(1));
            let step = |start: usize, out: &mut [f32]| for (k, o) in out.iter_mut().enumerate() {
                let i = start + k;
                let mut s = if gated { 0.0 } else { base[i] };
                let (from, to) = (ptr[i], ptr[i + 1]);
                for (&weight, &source) in w[from..to].iter().zip(&col[from..to]) { s += weight * h[source]; }
                let mut s = s as f64;
                if gated {
                    if mp[i] < mp[i + 1] { s *= 1.0 + (mp[i]..mp[i + 1]).fold(0.0, |m, e| m + mw[e] as f64 * h[mc[e]] as f64).tanh(); }
                    s += base[i] as f64;
                }
                let a = alpha[if alpha.len() == n { i } else { 0 }];
                *o = (1.0 - a) * h[i] + a * self.act(name, s) as f32;
            };
            if self.threads > 1 {
                std::thread::scope(|scope| for (c, out) in h2.chunks_mut(size).enumerate() { let step = &step; scope.spawn(move || step(c * size, out)); });
            } else {
                step(0, &mut h2);
            }
            std::mem::swap(&mut h, &mut h2);
            if read.contains(&t) { feat.extend(self.i("output_idx").iter().map(|&j| h[j])); }
        }
        let cen: Vec<f32> = self.i("central_idx").iter().map(|&j| h[j]).collect();
        if self.h["central_dim"].as_u64().unwrap_or(0) > 0 {
            for (c, row) in self.f("central_w").chunks(cen.len()).enumerate() { feat.push(dot(row, &cen, self.f("central_b")[c]) as f32); }
        }
        let k = feat.len();
        let policy = self.f("policy_w").chunks(k).zip(self.f("policy_b")).map(|(r, &b)| dot(r, &feat, b) as f32).collect();
        let (vw, vb, w2) = (self.f("value_w"), self.f("value_b"), self.f("value_w2"));
        let v = if w2.is_empty() { dot(vw, &feat, vb[0]) } else {
            let va = self.h["value_activation"].as_str().unwrap_or(name);
            let hid: Vec<f32> = vw.chunks(k).zip(vb).map(|(r, &b)| self.act(va, dot(r, &feat, b)) as f32).collect();
            dot(w2, &hid, self.f("value_b2")[0])
        };
        (policy, v.tanh() as f32)
    }
}

fn dot(w: &[f32], v: &[f32], init: f32) -> f64 {
    let n = w.len().min(v.len());
    let (a, b) = (w[..n].chunks_exact(8), v[..n].chunks_exact(8));
    let tail: f32 = a.remainder().iter().zip(b.remainder()).map(|(x, y)| x * y).sum();
    let mut lanes = [0f32; 8];
    for (x, y) in a.zip(b) {
        for k in 0..8 { lanes[k] += x[k] * y[k]; }
    }
    (init + tail + lanes.iter().sum::<f32>()) as f64
}
