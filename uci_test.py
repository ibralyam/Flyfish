import subprocess
import sys
import time


def run(model, script):
    proc = subprocess.Popen(["target/release/flyfish", model], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
    for command, pause in script:
        proc.stdin.write(command + "\n")
        proc.stdin.flush()
        time.sleep(pause)
    out, _ = proc.communicate(timeout=60)
    return out


model = sys.argv[1]
out = run(model, [("uci", 0), ("position startpos moves e2e4", 0), ("go nodes 20", 1), ("position startpos moves e2e4 e7e5 g1f3", 0), ("go infinite", 1)])
assert "uciok" in out and out.count("bestmove") == 2, out
out = run(model, [("position startpos", 0), ("go infinite", 1), ("stop", 1), ("go ponder wtime 1000 btime 1000", 1), ("ponderhit", 2), ("quit", 0)])
assert out.count("bestmove") == 2, out
out = run(model, [("position fen 6k1/5ppp/8/8/8/8/8/R5K1 w - - 0 1", 0), ("go nodes 50", 2), ("quit", 0)])
assert "bestmove a1a8" in out, out
out = run("/nonexistent", [("uci", 0), ("isready", 0), ("go nodes 1", 1), ("quit", 0)])
assert "cannot load model" in out and "readyok" in out, out
print("uci ok")
