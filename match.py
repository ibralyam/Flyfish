import sys
import chess
import chess.engine

OPENINGS = ["e2e4 e7e5", "d2d4 d7d5", "e2e4 c7c5", "c2c4 e7e5", "g1f3 g8f6", "e2e4 e7e6"]


def engine(path, model, guard):
    e = chess.engine.SimpleEngine.popen_uci([path, model], timeout=120)
    if guard is not None:
        e.configure({"Guard": guard})
    return e


model = sys.argv[1]
new = engine("target/release/flyfish", model, True)
base = engine("target/release/flyfish", model, False)
score, games = 0.0, 0
for opening in [OPENINGS[int(a)] for a in sys.argv[2:]] or OPENINGS:
    for new_white in (True, False):
        board = chess.Board()
        for move in opening.split():
            board.push_uci(move)
        while not board.is_game_over(claim_draw=True) and board.ply() < 160:
            side = new if board.turn == new_white else base
            board.push(side.play(board, chess.engine.Limit(nodes=4), game=games).move)
        result = board.result(claim_draw=True)
        points = 0.5 if result in ("*", "1/2-1/2") else float((result == "1-0") == new_white)
        score += points
        games += 1
        print(games, result, "white" if new_white else "black", score, flush=True)
new.quit()
base.quit()
