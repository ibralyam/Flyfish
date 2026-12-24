import { writeFileSync, mkdirSync, readFileSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
const R = process.cwd() + '/' + (process.argv[2] ?? '../fly-chess') + '/web';
const { synthModel } = await import(R + '/test/support/synthmodel.mjs');
const { parseArrays } = await import(R + '/engine/loader.js');
const { FlyBrain } = await import(R + '/engine/flybrain.js');
const enc = await import(R + '/engine/encoding.js');
const { Chess } = await import(R + '/vendor/chess.js');
const fens = JSON.parse(readFileSync(R + '/../tests/vectors/encoding.json')).map(v => v.fen);
const cfgs = [{}, { nRet: 12, nnzMod: 80, centralDim: 5, readoutSteps: [1, 3] }, { activation: 'gelu' }, { activation: 'tanh', nRet: 8, sensoryInput: false }];
let runs = 0, bad = 0, worst = 0, planeBad = 0;
for (const [i, c] of cfgs.entries()) {
  const dir = 'synth' + i; mkdirSync(dir, { recursive: true });
  const { header, blob } = synthModel({ ...c, seed: i + 1 });
  writeFileSync(dir + '/brain.json', JSON.stringify(header)); writeFileSync(dir + '/brain.flyb', blob);
  const js = new FlyBrain({ header, arrays: parseArrays(header, new Uint8Array(blob).buffer) });
  for (const fen of fens) {
    const x = enc.encodeBoard(new Chess(fen));
    const out = JSON.parse(execFileSync('target/release/flyfish', [dir, 'eval', fen], { maxBuffer: 1e8 }));
    if (out.planes.some((v, k) => Math.abs(v - x[k]) > 1e-6)) planeBad++;
    const a = js.forward(x);
    const d = Math.max(Math.abs(a.value - out.value), ...out.policy.map((v, k) => Math.abs(v - a.policy[k])));
    worst = Math.max(worst, d); runs++; if (!(d < 1e-4)) bad++;
  }
}
console.log({ positions: fens.length, runs, forwardMismatch: bad, planeMismatch: planeBad, worst });
if (bad || planeBad) process.exit(1);
