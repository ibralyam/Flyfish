mod brain;
mod elements;
mod guard;
mod nnue;
use nnue::Nnue;
use brain::Brain;
use shakmaty::{fen::Fen, CastlingMode, CastlingSide, Chess, Color, EnPassantMode, Move, Position, Square};
use std::{io::BufRead, path::PathBuf, sync::mpsc::{channel, Receiver, TryRecvError}, time::{Duration, Instant}};

fn key(p: &Chess) -> String {
    Fen::from_position(p.clone(), EnPassantMode::Legal).to_string().split(' ').take(4).collect::<Vec<_>>().join(" ")
}
fn planes(p: &Chess, reps: usize) -> Vec<f32> {
    let mut x = vec![0f32; 1280];
    let me = p.turn();
    let flip = if me == Color::White { 0 } else { 56 };
    for s in Square::ALL {
        if let Some(pc) = p.board().piece_at(s) {
            let plane = pc.role as usize - 1 + if pc.color == me { 0 } else { 6 };
            x[plane * 64 + (s as usize ^ flip)] = 1.0;
        }
    }
    let fill = |x: &mut Vec<f32>, n: usize, v: f32| x[n * 64..(n + 1) * 64].fill(v);
    for (n, (c, side)) in [(me, CastlingSide::KingSide), (me, CastlingSide::QueenSide), (!me, CastlingSide::KingSide), (!me, CastlingSide::QueenSide)].into_iter().enumerate() {
        if p.castles().has(c, side) { fill(&mut x, 12 + n, 1.0); }
    }
    if let Some(e) = p.ep_square(EnPassantMode::Legal) { x[16 * 64 + (e as usize ^ flip)] = 1.0; }
    fill(&mut x, 17, 1.0);
    fill(&mut x, 18, p.halfmoves().min(100) as f32 / 100.0);
    if reps >= 2 { fill(&mut x, 19, 1.0); }
    x
}
fn uci(m: &Move) -> String { m.to_uci(CastlingMode::Standard).to_string() }
fn index(u: &str, turn: Color) -> usize {
    let b = u.as_bytes();
    let flip = if turn == Color::White { 0 } else { 56 };
    let sq = |i: usize| (((b[i + 1] - b'1') * 8 + (b[i] - b'a')) as usize) ^ flip;
    let (f, t) = (sq(0), sq(2));
    match b.get(4) {
        None | Some(b'q') => f * 64 + t,
        Some(&c) => 4096 + ((f % 8) * 3 + (t % 8 + 1 - f % 8)) * 3 + match c { b'n' => 0, b'b' => 1, _ => 2 },
    }
}

struct Node { mv: Option<Move>, prior: f32, n: u32, sum: f32, kids: Vec<Node> }
fn node(mv: Option<Move>, prior: f32) -> Node { Node { mv, prior, n: 0, sum: 0.0, kids: vec![] } }

fn sim(b: &Brain, nd: &mut Node, p: &Chess, hist: &mut Vec<String>, root: bool, guard: i32, net: Option<&Nnue>) -> f32 {
    if nd.kids.is_empty() {
        let reps = hist.iter().filter(|k| *k == hist.last().unwrap()).count();
        if p.is_checkmate() { return -1.0; }
        if p.is_stalemate() || (!root && (reps >= 3 || p.halfmoves() >= 100 || p.is_insufficient_material())) { return 0.0; }
        let moves = p.legal_moves();
        let ids: Vec<usize> = moves.iter().map(|m| index(&uci(m), p.turn())).collect();
        let (policy, mut value) = b.choose(&planes(p, reps), &ids);
        let mut logits: Vec<f32> = ids.iter().map(|&i| policy[i]).collect();
        if guard > 0 {
            value = (value + (guard::search(p, 0, -30_000, 30_000, 0, net) as f32 / 400.0).tanh()).clamp(-1.0, 1.0);
            if root {
                for (l, bonus) in logits.iter_mut().zip(guard::verify(p, &moves, hist, guard, net)) { *l += bonus; }
            }
        }
        let top = logits.iter().cloned().fold(f32::MIN, f32::max);
        let sum: f32 = logits.iter().map(|l| (l - top).exp()).sum();
        nd.kids = moves.iter().zip(&logits).map(|(m, l)| node(Some(m.clone()), (l - top).exp() / sum)).collect();
        return value;
    }
    let sq = (nd.n.max(1) as f32).sqrt();
    let score = |c: &Node| if c.n > 0 { c.sum / c.n as f32 } else { 0.0 } + 1.5 * c.prior * sq / (1.0 + c.n as f32);
    let mut best = 0;
    for i in 1..nd.kids.len() { if score(&nd.kids[i]) > score(&nd.kids[best]) { best = i; } }
    let c = &mut nd.kids[best];
    let mut q = p.clone();
    q.play_unchecked(c.mv.as_ref().unwrap());
    hist.push(key(&q));
    let v = -sim(b, c, &q, hist, false, guard, net);
    hist.pop();
    c.n += 1;
    c.sum += v;
    v
}

fn favourite(nd: &Node) -> Option<&Node> {
    nd.kids.iter().max_by(|a, b| a.n.cmp(&b.n).then(a.prior.total_cmp(&b.prior)))
}

fn report(root: &Node, start: Instant) {
    let mut ranked: Vec<&Node> = root.kids.iter().filter(|k| k.n > 0).collect();
    ranked.sort_by_key(|k| std::cmp::Reverse(k.n));
    if !ranked.is_empty() {
        println!("info string top {}", ranked.iter().take(3).map(|k| format!("{}:{}", uci(k.mv.as_ref().unwrap()), (k.sum / k.n as f32 * 600.0) as i32)).collect::<Vec<_>>().join(" "));
    }
    let Some(best) = favourite(root) else { return };
    let q = if best.n > 0 { best.sum / best.n as f32 } else { 0.0 };
    let mut line = vec![];
    let mut at = Some(best);
    while let Some(c) = at {
        line.push(uci(c.mv.as_ref().unwrap()));
        at = favourite(c).filter(|k| k.n > 0);
    }
    let ms = start.elapsed().as_millis();
    println!("info depth {} nodes {} time {ms} nps {} score cp {} pv {}", line.len(), root.n, root.n as u128 * 1000 / ms.max(1), (q * 600.0) as i32, line.join(" "));
}

fn reweigh(nd: &mut Node, p: &Chess, seen: &[String], depth: i32, net: Option<&Nnue>) {
    let moves: Vec<Move> = nd.kids.iter().filter_map(|c| c.mv.clone()).collect();
    let bonus = guard::verify(p, &moves, seen, depth, net);
    let raw: Vec<f32> = nd.kids.iter().zip(bonus).map(|(c, b)| c.prior.max(1e-9).ln() + b).collect();
    let top = raw.iter().cloned().fold(f32::MIN, f32::max);
    let sum: f32 = raw.iter().map(|l| (l - top).exp()).sum();
    for (c, l) in nd.kids.iter_mut().zip(raw) { c.prior = (l - top).exp() / sum; }
}

struct Engine { brain: Result<Brain, String>, pos: Chess, hist: Vec<String>, root: Node, guard: i32, net: Option<Nnue>, nnue: bool }

impl Engine {
    fn set(&mut self, pos: Chess, hist: Vec<String>) {
        let old = self.hist.len();
        let root = if hist == self.hist { std::mem::replace(&mut self.root, node(None, 1.0)) } else {
            let mut kept = node(None, 1.0);
            if hist.len() > old && hist.len() - old <= 2 && hist[..old] == self.hist[..] {
                let mut p = self.pos.clone();
                let mut cur = &mut self.root;
                let mut found = true;
                for next in &hist[old..] {
                    let at = cur.kids.iter().position(|c| {
                        let mut q = p.clone();
                        q.play_unchecked(c.mv.as_ref().unwrap());
                        key(&q) == *next
                    });
                    let Some(i) = at else { found = false; break };
                    p.play_unchecked(cur.kids[i].mv.as_ref().unwrap());
                    cur = &mut cur.kids[i];
                }
                if found { kept = std::mem::replace(cur, node(None, 1.0)); }
                if found && self.guard > 0 { reweigh(&mut kept, &pos, &hist, self.guard, self.net.as_ref().filter(|_| self.nnue)); }
            }
            kept
        };
        (self.pos, self.hist, self.root) = (pos, hist, root);
    }

    fn go(&mut self, w: &[&str], rx: &Receiver<String>) -> bool {
        let brain = match &self.brain {
            Ok(b) => b,
            Err(e) => { println!("info string {e}\nbestmove 0000"); return true; }
        };
        let num = |k: &str| w.iter().position(|x| *x == k).and_then(|i| w.get(i + 1)?.parse::<u64>().ok());
        let white = self.pos.turn() == Color::White;
        let budget = num("movetime").map(|t| t.saturating_sub(50)).or_else(|| num(if white { "wtime" } else { "btime" })
            .map(|t| (t / 40 + num(if white { "winc" } else { "binc" }).unwrap_or(0) / 2).min(t / 2)));
        let mut waiting = w.contains(&"ponder") || w.contains(&"infinite");
        let max = num("nodes").unwrap_or(if budget.is_some() || waiting { 200_000 } else { 40 });
        guard::ALLOWANCE_MS.store(budget.map_or(2000, |t| t * 2 / 3), std::sync::atomic::Ordering::Relaxed);
        let mut start = Instant::now();
        let mut last = Instant::now();
        let mut alive = true;
        if let Some(net) = self.net.as_mut().filter(|n| self.nnue && n.fused()) {
            net.sense(&brain.think(&planes(&self.pos, 1)).2);
        }
        if self.root.kids.is_empty() {
            sim(brain, &mut self.root, &self.pos, &mut self.hist, true, self.guard, self.net.as_ref().filter(|_| self.nnue));
            self.root.n = 1;
        }
        loop {
            match rx.try_recv() {
                Ok(line) => match line.trim() {
                    "stop" => break,
                    "quit" => { alive = false; break; }
                    "ponderhit" => { waiting = false; start = Instant::now(); }
                    "isready" => println!("readyok"),
                    other if other.starts_with("glow") => glow(brain, &other.split_whitespace().collect::<Vec<_>>()),
                    _ => {}
                },
                Err(TryRecvError::Disconnected) => break,
                Err(TryRecvError::Empty) => {}
            }
            let full = self.root.kids.is_empty() || self.root.n as u64 >= max;
            if !waiting && (full || budget.is_some_and(|t| start.elapsed() >= Duration::from_millis(t))) { break; }
            if full { std::thread::sleep(Duration::from_millis(5)); continue; }
            sim(brain, &mut self.root, &self.pos, &mut self.hist, true, self.guard, self.net.as_ref().filter(|_| self.nnue));
            self.root.n += 1;
            if last.elapsed() >= Duration::from_secs(1) { report(&self.root, start); last = Instant::now(); }
        }
        report(&self.root, start);
        match favourite(&self.root) {
            Some(best) => {
                let reply = favourite(best).filter(|k| k.n > 0).map_or(String::new(), |k| format!(" ponder {}", uci(k.mv.as_ref().unwrap())));
                println!("bestmove {}{reply}", uci(best.mv.as_ref().unwrap()));
            }
            None => println!("bestmove 0000"),
        }
        alive
    }
}

fn position(words: &[&str]) -> Option<(Chess, Vec<String>)> {
    let at = words.iter().position(|w| *w == "moves").unwrap_or(words.len());
    let mut p: Chess = match words.get(1)? {
        &"startpos" => Chess::default(),
        &"fen" => words[2..at].join(" ").parse::<Fen>().ok()?.into_position(CastlingMode::Standard).ok()?,
        _ => return None,
    };
    let mut hist = vec![key(&p)];
    for w in words.iter().skip(at + 1) {
        let m = w.parse::<shakmaty::uci::UciMove>().ok()?.to_move(&p).ok()?;
        p.play_unchecked(&m);
        hist.push(key(&p));
    }
    Some((p, hist))
}

#[cfg(feature = "embed")]
fn builtin() -> Option<Result<Brain, String>> {
    Some(Brain::unpack(include_bytes!("../model/brain.json"), include_bytes!("../model/brain.flyb.gz")).map_err(|e| e.to_string()))
}

#[cfg(not(feature = "embed"))]
fn builtin() -> Option<Result<Brain, String>> {
    None
}

fn load(chosen: Option<PathBuf>) -> Result<Brain, String> {
    let near = std::env::current_exe().map(|e| e.with_file_name("model")).unwrap_or_default();
    let dir = match chosen {
        Some(dir) => dir,
        None => match [near.clone(), "model".into(), "../model".into()].into_iter().find(|d| d.join("brain.json").is_file()) {
            Some(dir) => dir,
            None => match builtin() {
                Some(brain) => return brain,
                None => near,
            },
        },
    };
    Brain::load(&dir).map_err(|e| format!("cannot load model from {}: {e}", dir.display()))
}

#[cfg(feature = "embed")]
fn builtin_nnue() -> Option<Nnue> {
    Nnue::parse(include_bytes!("../model/nnue.bin"))
}

#[cfg(not(feature = "embed"))]
fn builtin_nnue() -> Option<Nnue> {
    None
}

fn state(p: &Chess, hist: &[String]) -> String {
    let repeated = hist.iter().filter(|k| Some(*k) == hist.last()).count() >= 3;
    let status = if p.is_checkmate() { "checkmate" } else if p.is_stalemate() { "stalemate" }
        else if repeated || p.halfmoves() >= 100 || p.is_insufficient_material() { "draw" } else if p.is_check() { "check" } else { "play" };
    let legal: Vec<String> = p.legal_moves().iter().map(uci).collect();
    format!("state {}|{}|{status}", key(p), legal.join(" "))
}

fn marks(p: &Chess) -> String {
    let flip = if p.turn() == Color::White { 0 } else { 56 };
    let found = elements::elements(&planes(p, 1));
    let list: Vec<String> = found.iter().enumerate().filter(|(i, v)| **v > 0.0 && (i / 64) % 11 != 9)
        .map(|(i, _)| format!("{},{}", (i / 64) % 11, (i % 64) ^ flip)).collect();
    format!("marks {}", list.join(" "))
}

fn san(words: &[&str]) -> String {
    let at = words.iter().position(|w| *w == "moves").unwrap_or(words.len());
    let Some((mut p, _)) = position(&["position"].iter().chain(&words[1..at]).copied().collect::<Vec<_>>()) else { return String::new() };
    let mut out = vec![];
    for w in words.iter().skip(at + 1) {
        let Some(m) = w.parse::<shakmaty::uci::UciMove>().ok().and_then(|u| u.to_move(&p).ok()) else { break };
        out.push(shakmaty::san::SanPlus::from_move_and_play_unchecked(&mut p, &m).to_string());
    }
    out.join(" ")
}

fn from_san(words: &[&str]) -> String {
    let mut p = Chess::default();
    let mut out = vec![];
    for w in words {
        let Some(m) = w.parse::<shakmaty::san::SanPlus>().ok().and_then(|s| s.san.to_move(&p).ok()) else { break };
        out.push(uci(&m));
        p.play_unchecked(&m);
    }
    out.join(" ")
}

fn glow(b: &Brain, w: &[&str]) {
    let number = |i: usize| w.get(i).and_then(|v| v.parse::<f32>().ok()).unwrap_or(0.0);
    let saved = std::fs::write("glow.raw", b.glow(number(1), number(2), number(3) as usize));
    println!("glow {}", if saved.is_ok() { "ok" } else { "fail" });
}

fn who(p: &Chess, name: &str) -> String {
    let Ok(square) = name.parse::<Square>() else { return String::new() };
    let list = |c: Color| p.board().attacks_to(square, c, p.board().occupied()).into_iter()
        .map(|s| format!("{}{s}", p.board().role_at(s).map_or(String::new(), |r| r.upper_char().to_string()))).collect::<Vec<_>>().join(" ");
    let owner = p.board().color_at(square).unwrap_or(p.turn());
    format!("attacked by [{}] defended by [{}]", list(!owner), list(owner))
}

fn threats(p: &Chess) -> String {
    let Ok(other) = p.clone().swap_turn() else { return String::new() };
    other.legal_moves().iter().filter(|m| {
        let mut next = other.clone();
        next.play_unchecked(m);
        next.is_checkmate()
    }).map(uci).collect::<Vec<_>>().join(" ")
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let brain = load(args.get(1).map(PathBuf::from));
    let nnue_path = args.get(1).map_or_else(|| std::env::current_exe().unwrap_or_default().with_file_name("nnue.bin"), |d| PathBuf::from(d).join("nnue.bin"));
    if args.get(2).map(String::as_str) == Some("eval") {
        let words: Vec<&str> = ["position", "fen"].into_iter().chain(args[3].split(' ')).collect();
        let (p, _) = position(&words).expect("bad fen");
        let x = planes(&p, 1);
        let (policy, value, features) = brain.expect("model").think(&x);
        let nnue = Nnue::load(&nnue_path).map(|mut n| { n.sense(&features); n.evaluate(&p) });
        println!("{}", serde_json::json!({"planes": x, "policy": policy, "value": value, "nnue": nnue}));
        return;
    }
    let (tx, rx) = channel();
    std::thread::spawn(move || {
        for line in std::io::stdin().lock().lines().map_while(Result::ok) {
            if tx.send(line).is_err() { break; }
        }
    });
    let (pos, hist) = position(&["position", "startpos"]).unwrap();
    let mut engine = Engine { brain, pos, hist, root: node(None, 1.0), guard: 4, net: Nnue::load(&nnue_path).or_else(builtin_nnue), nnue: true };
    while let Ok(line) = rx.recv() {
        let w: Vec<&str> = line.split_whitespace().collect();
        match w.first().copied() {
            Some("uci") => {
                println!("id name FlyFish 0.3\nid author port of cesp99/fly-chess");
                println!("info string nnue {}", if engine.net.is_some() { "loaded" } else { "missing" });
                println!("option name Threads type spin default 4 min 1 max 16\noption name Guard type spin default 4 min 0 max 6\noption name Ponder type check default false\noption name NNUE type check default true\noption name Use NNUE type check default true\noption name EvalFile type string default <empty>\nuciok");
            }
            Some("isready") => {
                if let Err(e) = &engine.brain { println!("info string {e}"); }
                println!("readyok");
            }
            Some("setoption") => {
                let value = w.last().copied().unwrap_or("");
                if line.contains("name Use NNUE ") { engine.nnue = value == "true"; engine.root = node(None, 1.0); continue; }
                match w.get(2).copied() {
                    Some("NNUE") => { engine.nnue = value == "true"; engine.root = node(None, 1.0); }
                    Some("EvalFile") => {
                        let path = line.split_once(" value ").map_or("", |v| v.1.trim());
                        match Nnue::load(path.as_ref()) { Some(n) => engine.net = Some(n), None => println!("info string cannot load {path}") }
                        engine.root = node(None, 1.0);
                    }
                    Some("Threads") => if let (Ok(b), Ok(n)) = (&mut engine.brain, value.parse::<usize>()) { b.threads = n.clamp(1, 16); },
                    Some("Guard") => { engine.guard = value.parse().unwrap_or(4).clamp(0, 6); engine.root = node(None, 1.0); }
                    _ => {}
                }
            }
            Some("ucinewgame") => { engine.hist.clear(); let (p, h) = position(&["position", "startpos"]).unwrap(); engine.set(p, h); }
            Some("position") => match position(&w) { Some((p, h)) => engine.set(p, h), None => println!("info string bad position") },
            Some("check") => println!("check {}", if position(&["position", "fen"].iter().chain(&w[1..]).copied().collect::<Vec<_>>()).is_some() { "ok" } else { "bad" }),
            Some("fromsan") => println!("fromsan {}", from_san(&w[1..])),
            Some("san") => println!("san {}", san(&w)),
            Some("state") => println!("{}", state(&engine.pos, &engine.hist)),
            Some("marks") => println!("{}", marks(&engine.pos)),
            Some("sense") => if let Ok(b) = &engine.brain {
                println!("sense {:.2}", b.think(&planes(&engine.pos, 1)).1);
            },
            Some("glow") => if let Ok(b) = &engine.brain {
                let number = |i: usize| w.get(i).and_then(|v| v.parse::<f32>().ok()).unwrap_or(0.0);
                let saved = std::fs::write("glow.raw", b.glow(number(1), number(2), number(3) as usize));
                println!("glow {}", if saved.is_ok() { "ok" } else { "fail" });
            },
            Some("go") => if !engine.go(&w, &rx) { break; },
            Some("quit") => break,
            _ => {}
        }
    }
}
