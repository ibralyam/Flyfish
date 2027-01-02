package io.github.flyfish.engine;

import android.app.Activity;
import java.io.FileInputStream;
import java.io.File;
import java.io.DataInputStream;
import android.widget.HorizontalScrollView;
import android.media.ToneGenerator;
import android.media.AudioManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String START = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -";
    private static final String[] MODES = {"vs Fly", "Two players", "Fly vs Fly", "Analysis"};
    static final int[][] THEMES = {{0xffc9a67c, 0xff6e4b32}, {0xff7f9bb5, 0xff3d5670}, {0xff7fa06a, 0xff3f5b35}, {0xff9a9ea6, 0xff555a63}, {0xffb98590, 0xff6b3f4a}, {0xffd9c29a, 0xff9a7b4f}};
    private static final int[] TIMES = {1000, 3000, 10000, 30000};
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    final List<String> moves = new ArrayList<>();
    Process process;
    BufferedReader out;
    volatile PrintWriter in;
    volatile int generation = 0;
    SharedPreferences saved;
    Board board;
    Glow glow;
    TextView status, detail;
    LinearLayout chips;
    HorizontalScrollView strip;
    float pitch = 0, touchY = 0, value = 0;
    int step = 0;
    ToneGenerator tone;
    String startFen = "", fen = START, state = "play", sans = "", hint = "", evaluation = "", line = "";
    List<String> legal = new ArrayList<>();
    String[] marks = new String[0];
    int at, mode, time, level = 4, theme, centipawns;
    boolean white = true, flipped, nnue = true, hasNetwork = true, showMarks, coordinates = true, dots = true,
            lastMove = true, evalBar = true, showLine = true, autoFlip, vibrate = true, awake, brain = true, finished;
    float yaw = 0, touch = 0;
    boolean drawing = false, held = false, lit = false, thinking = false, spinning = true;
    String drawn = "";
    final java.util.HashMap<Integer, Integer> evals = new java.util.HashMap<>();
    final java.util.HashMap<Integer, String> labels = new java.util.HashMap<>();
    final List<int[]> arrows = new ArrayList<>();
    String answer = "";
    boolean drawArrows = false, sound = true, autoSpin = true;
    int pieces = 0;
    int speed = 2, control = 0;
    long whiteLeft, blackLeft, stamp;
    static final int[][] CONTROLS = {{0, 0}, {60, 0}, {180, 2}, {600, 0}};
    final Runnable clock = new Runnable() {
        @Override
        public void run() {
            long now = android.os.SystemClock.elapsedRealtime();
            if (control > 0 && !finished && !moves.isEmpty() && at == moves.size() && mode < 2 && (state.equals("play") || state.equals("check"))) {
                if (fen.split(" ")[1].equals("w")) whiteLeft -= now - stamp;
                else blackLeft -= now - stamp;
                if (whiteLeft <= 0 || blackLeft <= 0) {
                    finished = true;
                    toast((whiteLeft <= 0 ? "White" : "Black") + " lost on time");
                    changed();
                }
            }
            stamp = now;
            clockText.setText(control == 0 ? "" : "White " + mmss(whiteLeft) + "     Black " + mmss(blackLeft));
            clockText.postDelayed(this, 200);
        }
    };
    TextView clockText;
    Pro pro;
    LinearLayout frame;
    volatile boolean waiting;
    long asked;

    static String mmss(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    void open(String start, List<String> list) {
        moves.clear();
        moves.addAll(list);
        moves.remove("");
        startFen = start;
        at = moves.size();
        finished = false;
        if (!list.isEmpty()) mode = 3;
        forget();
        changed();
    }

    void forget() {
        evals.clear();
        labels.clear();
        arrows.clear();
        pro.clear();
        whiteLeft = blackLeft = CONTROLS[control][0] * 1000L;
    }

    void tryFen(String text) {
        worker.execute(() -> {
            try {
                in.println("check " + text);
                boolean fine = await("check ").endsWith("ok");
                runOnUiThread(() -> {
                    if (fine) open(text, new ArrayList<>());
                    else toast("Illegal position");
                });
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    void importPgn() {
        ClipData clip = ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
        importText(clip == null ? "" : String.valueOf(clip.getItemAt(0).getText()));
    }

    void importText(String text) {
        String body = text.replaceAll("(?m)^\\[.*\\]$", " ").replaceAll("\\{[^}]*\\}|\\([^)]*\\)|\\d+\\.+|1-0|0-1|1/2-1/2|\\*|[!?]", " ").trim();
        worker.execute(() -> {
            try {
                in.println("fromsan " + body.replaceAll("\\s+", " "));
                String found = await("fromsan").substring(7).trim();
                runOnUiThread(() -> {
                    if (found.isEmpty()) toast("No PGN in the clipboard");
                    else open("", Arrays.asList(found.split(" ")));
                });
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    void analyseGame() {
        if (moves.isEmpty() || thinking) return;
        int mine = generation;
        thinking = true;
        List<String> all = new ArrayList<>(moves);
        String origin = startFen.isEmpty() ? "startpos" : "fen " + startFen;
        worker.execute(() -> {
            try {
                Integer before = null;
                String beforeBest = "", beforeFen = "";
                StringBuilder puzzles = new StringBuilder();
                for (int i = 0; i <= all.size() && mine == generation; i++) {
                    in.println("position " + origin + (i == 0 ? "" : " moves " + android.text.TextUtils.join(" ", all.subList(0, i))));
                    in.println("state");
                    String[] parts = await("state ").substring(6).split("\\|", -1);
                    boolean whiteTurn = parts[0].split(" ")[1].equals("w");
                    int score = parts[2].equals("checkmate") ? (whiteTurn ? -10000 : 10000) : 0;
                    String best = "";
                    if (parts[2].equals("play") || parts[2].equals("check")) {
                        in.println("go movetime 400");
                        String line;
                        while ((line = next()) != null && !line.startsWith("bestmove")) {
                            String[] w = line.split(" ");
                            for (int k = 0; k + 1 < w.length; k++) if (w[k].equals("cp")) score = Integer.parseInt(w[k + 1]) * (whiteTurn ? 1 : -1);
                        }
                        if (line != null) best = line.split(" ")[1];
                    }
                    String label = "";
                    if (before != null) {
                        int drop = (before - score) * (whiteTurn ? -1 : 1);
                        label = drop >= 200 ? "??" : drop >= 90 ? "?" : all.get(i - 1).equals(beforeBest) && drop < -40 ? "!" : "";
                        if (label.equals("??") && !beforeBest.isEmpty() && !beforeBest.equals(all.get(i - 1))) puzzles.append(beforeFen).append(" 0 1|").append(beforeBest).append('\n');
                    }
                    String preferred = beforeBest;
                    int judged = i;
                    runOnUiThread(() -> pro.better.put(judged, preferred));
                    before = score;
                    beforeBest = best;
                    beforeFen = parts[0];
                    int ply = i, value = score;
                    String tag = label;
                    runOnUiThread(() -> {
                        if (mine != generation) return;
                        evals.put(ply, value);
                        labels.put(ply, tag);
                        status.setText("Analysing " + ply + "/" + all.size());
                    });
                }
                String found = puzzles.toString();
                runOnUiThread(() -> {
                    thinking = false;
                    if (!found.isEmpty()) saved.edit().putString("puzzles", found + saved.getString("puzzles", "")).apply();
                    changed();
                });
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    void over() {
        new AlertDialog.Builder(this).setTitle(state.equals("checkmate") ? "Checkmate" : "Draw")
                .setPositiveButton("New game", (d, w) -> newGame()).setNeutralButton("Analyse", (d, w) -> analyseGame())
                .setNegativeButton("Close", null).show();
    }

    void beep(String move) {
        String san = sans.substring(sans.lastIndexOf(' ') + 1);
        int from = board.index(move), to = board.index(move.substring(2));
        boolean passing = san.length() > 1 && san.charAt(1) == 'x' && Character.isLowerCase(san.charAt(0))
                && pro.previous.length() > 0 && empty(pro.previous, to) && from % 8 != to % 8;
        int event = state.equals("checkmate") ? 3 : state.equals("check") ? 2 : san.startsWith("O-O") ? 4 : passing ? 5 : san.contains("x") ? 1 : 0;
        pro.sound(event, san);
    }

    static boolean empty(String position, int square) {
        String row = position.split(" ")[0].split("/")[7 - square / 8];
        int file = 0;
        for (char c : row.toCharArray()) {
            int width = Character.isDigit(c) ? c - '0' : 1;
            if (square % 8 < file + width) return Character.isDigit(c);
            file += width;
        }
        return true;
    }

    final Runnable spin = new Runnable() {
        @Override
        public void run() {
            if (drawing && android.os.SystemClock.elapsedRealtime() - asked > 1500) drawing = false;
            if (!drawing && brain && in != null) {
                if (lit && step < 15) step++;
                if (spinning && !held) yaw += 0.03f;
                String view = yaw + " " + pitch + " " + step;
                if (!view.equals(drawn)) {
                    drawn = view;
                    asked = android.os.SystemClock.elapsedRealtime();
                    if (thinking) {
                        drawing = true;
                        in.println("glow " + yaw + " " + pitch + " " + step);
                    } else redraw();
                }
            }
            glow.postDelayed(this, 80);
        }
    };

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        Pieces.context = getApplicationContext();
        pro = new Pro(this);
        saved = getPreferences(MODE_PRIVATE);
        load();
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BACK);
        frame = root;
        root.setFitsSystemWindows(true);
        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 4));
        status = Ui.text(this, 17, Ui.TEXT);
        top.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(Ui.icon(this, "\uff0b", "New", this::newGame));
        root.addView(top);
        clockText = Ui.text(this, 16, Ui.TEXT);
        clockText.setPadding(Ui.dp(this, 16), 0, 0, Ui.dp(this, 4));
        root.addView(clockText);
        board = new Board(this);
        root.addView(board, new LinearLayout.LayoutParams(-1, -2));
        detail = Ui.text(this, 13, Ui.ACCENT);
        detail.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), 0);
        root.addView(detail);
        strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        chips = Ui.row(this);
        chips.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        strip.addView(chips);
        root.addView(strip);
        glow = new Glow(this);
        glow.setOnTouchListener((v, event) -> {
            int action = event.getAction();
            held = action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL;
            float unit = getResources().getDisplayMetrics().density;
            if (action == MotionEvent.ACTION_MOVE) {
                yaw += (event.getX() - touch) / unit * 0.01f;
                pitch += (event.getY() - touchY) / unit * 0.01f;
            }
            touch = event.getX();
            touchY = event.getY();
            return true;
        });
        glow.setBackgroundColor(0xff000000);
        root.addView(glow, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bar = Ui.row(this);
        bar.setBackgroundColor(Ui.CARD);
        String[][] items = {{"\u2630", "Menu"}, {"\u21c5", "Flip"}, {"\u2039", "Back"}, {"\u203a", "Next"}, {"\u21b6", "Undo"}, {"\u2726", "Hint"}};
        Runnable[] actions = {() -> Extras.drawer(this), () -> { flipped = !flipped; board.invalidate(); }, () -> jump(at - 1), () -> jump(at + 1), this::undo, this::askHint};
        for (int i = 0; i < items.length; i++) bar.addView(Ui.icon(this, items[i][0], items[i][1], actions[i]), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bar);
        tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 40);
        setContentView(root);
        apply();
        forget();
        stamp = android.os.SystemClock.elapsedRealtime();
        clock.run();
        worker.execute(this::start);
    }

    void load() {
        String list = saved.getString("moves", "");
        if (!list.isEmpty()) moves.addAll(Arrays.asList(list.split(" ")));
        startFen = saved.getString("fen", "");
        at = moves.size();
        mode = saved.getInt("mode", 0);
        time = saved.getInt("time", 0);
        level = saved.getInt("level", 4);
        theme = saved.getInt("theme", 0);
        white = saved.getBoolean("white", true);
        nnue = saved.getBoolean("nnue", true);
        showMarks = saved.getBoolean("marks", false);
        coordinates = saved.getBoolean("coordinates", true);
        dots = saved.getBoolean("dots", true);
        lastMove = saved.getBoolean("last", true);
        evalBar = saved.getBoolean("evalbar", true);
        showLine = saved.getBoolean("line", true);
        autoFlip = saved.getBoolean("autoflip", false);
        vibrate = saved.getBoolean("vibrate", true);
        awake = saved.getBoolean("awake", false);
        brain = saved.getBoolean("brain", true);
        sound = saved.getBoolean("sound", true);
        pieces = saved.getInt("pieces", 0);
        Pieces.style = pieces;
        spinning = saved.getBoolean("spin", true);
        drawArrows = saved.getBoolean("arrows", false);
        speed = saved.getInt("speed", 2);
        control = saved.getInt("control", 0);
    }

    @Override
    protected void onPause() {
        saved.edit().putString("moves", android.text.TextUtils.join(" ", moves)).putString("fen", startFen).putInt("mode", mode)
                .putInt("time", time).putInt("level", level).putInt("theme", theme).putBoolean("white", white)
                .putBoolean("nnue", nnue).putBoolean("marks", showMarks).putBoolean("coordinates", coordinates)
                .putBoolean("dots", dots).putBoolean("last", lastMove).putBoolean("evalbar", evalBar)
                .putBoolean("line", showLine).putBoolean("autoflip", autoFlip).putBoolean("vibrate", vibrate)
                .putBoolean("awake", awake).putBoolean("brain", brain).putBoolean("sound", sound).putInt("pieces", pieces).putBoolean("spin", spinning).putBoolean("arrows", drawArrows).putInt("speed", speed).putInt("control", control).apply();
        pro.autoBackup();
        super.onPause();
    }

    void apply() {
        if (awake) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        glow.setVisibility(brain ? View.VISIBLE : View.INVISIBLE);
        board.invalidate();
        if (pro.background != null) frame.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), pro.background));
        else frame.setBackgroundColor(Ui.BACK);
    }

    void start() {
        try {
            process = new ProcessBuilder(getApplicationInfo().nativeLibraryDir + "/libflyfish.so")
                    .directory(getFilesDir()).redirectErrorStream(true).start();
            out = new BufferedReader(new InputStreamReader(process.getInputStream()));
            in = new PrintWriter(process.getOutputStream(), true);
            in.println("uci");
            hasNetwork = !await("info string nnue ").endsWith("missing");
            await("uciok");
            runOnUiThread(() -> {
                spin.run();
                changed();
            });
        } catch (IOException e) {
            fail(e);
        }
    }

    String await(String prefix) throws IOException {
        String text;
        while ((text = next()) != null) {
            if (text.startsWith(prefix)) return text;
        }
        throw new IOException("Engine stopped");
    }

    void fail(Exception e) {
        runOnUiThread(() -> status.setText("Error: " + e.getMessage()));
    }

    void changed() {
        int mine = ++generation;
        hint = "";
        lit = lit && at > 0;
        if (in == null) return;
        in.println("stop");
        List<String> shown = new ArrayList<>(moves.subList(0, at));
        String origin = startFen.isEmpty() ? "startpos" : "fen " + startFen;
        worker.execute(() -> {
            try {
                if (mine == generation) refresh(mine, origin, shown);
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    void refresh(int mine, String origin, List<String> shown) throws IOException {
        String history = shown.isEmpty() ? "" : " moves " + android.text.TextUtils.join(" ", shown);
        in.println("setoption name Guard value " + pro.guard(level));
        in.println("setoption name NNUE value " + nnue);
        in.println("san " + origin + " moves " + android.text.TextUtils.join(" ", shown));
        String names = await("san ").substring(4);
        in.println("position " + origin + history);
        in.println("state");
        String[] parts = await("state ").substring(6).split("\\|", -1);
        in.println("threats");
        String threats = await("threats").substring(7).trim();
        in.println("marks");
        String[] found = await("marks ").substring(6).split(" ");
        boolean whiteTurn = parts[0].split(" ")[1].equals("w");
        boolean over = !parts[2].equals("play") && !parts[2].equals("check");
        boolean latest = shown.size() == moves.size();
        boolean flyTurn = !over && latest && !finished && (mode == 2 || mode == 0 && whiteTurn != white);
        boolean search = flyTurn || mode == 3 && !over && answer.isEmpty();
        runOnUiThread(() -> {
            fen = parts[0];
            legal = Arrays.asList(parts[1].split(" "));
            state = parts[2];
            sans = names;
            marks = found;
            pro.previous = pro.previous.isEmpty() ? parts[0] : fen;
            pro.mates = threats;
            pro.top = "";
            thinking = search;
            show(whiteTurn, over, flyTurn);
            boolean mineNow = !over && latest && (mode == 1 || mode == 0 && whiteTurn == white);
            if (mineNow && !pro.queued.isEmpty()) {
                String move = pro.queued;
                pro.queued = "";
                if (legal.contains(move)) play(move);
                else if (legal.contains(move + "q")) play(move + "q");
            }
            if (latest && !shown.isEmpty() && !flyTurn) beep(shown.get(shown.size() - 1));
        });
        if (brain && !shown.isEmpty()) sense();
        if (!search) return;
        long left = whiteTurn ? whiteLeft : blackLeft;
        in.println(pro.go(control > 0 && flyTurn ? Math.min(TIMES[time], Math.max(200, left / 25)) : TIMES[time]));
        String text, info = "";
        while ((text = next()) != null && !text.startsWith("bestmove")) {
            if (text.startsWith("info depth")) info = text;
            if (text.startsWith("info string top ")) pro.top = text.substring(16);
        }
        if (text == null) throw new IOException("Engine stopped");
        String best = text.split(" ")[1];
        String last = info;
        runOnUiThread(() -> {
            thinking = false;
            if (mine != generation) return;
            read(last, whiteTurn);
            if (flyTurn) {
                moves.add(best);
                at = moves.size();
                if (vibrate) board.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                board.slide(best);
                changed();
            } else {
                hint = best;
                show(whiteTurn, over, false);
            }
        });
    }

    void read(String info, boolean whiteTurn) {
        String[] words = info.split(" ");
        for (int i = 0; i + 1 < words.length; i++) {
            if (words[i].equals("cp")) {
                centipawns = Integer.parseInt(words[i + 1]) * (whiteTurn ? 1 : -1);
                evaluation = String.format("%+.2f", centipawns / 100f);
            }
        }
        int pv = info.indexOf(" pv ");
        line = pv < 0 ? "" : info.substring(pv + 4);
    }

    void show(boolean whiteTurn, boolean over, boolean flyTurn) {
        String turn = whiteTurn ? "White" : "Black";
        String text = finished ? "Game over" : over ? state : at < moves.size() ? "Review " + at + "/" + moves.size()
                : flyTurn ? "The fly is thinking..." : turn + " to move" + (state.equals("check") ? " (check)" : "");
        String opening = startFen.isEmpty() ? Extras.opening(moves.subList(0, at)) : "";
        status.setText(text + "  \u00b7  " + (opening.isEmpty() ? MODES[mode] : opening));
        if (over && mode < 3 && at == moves.size() && !finished && !moves.isEmpty()) {
            finished = true;
            Extras.save(this, false);
            over();
        }
        int material = 0;
        for (char c : fen.split(" ")[0].toCharArray()) {
            int i = "pnbrq".indexOf(Character.toLowerCase(c));
            if (i >= 0) material += new int[] {1, 3, 3, 5, 9}[i] * (Character.isUpperCase(c) ? 1 : -1);
        }
        detail.setText((evalBar && !evaluation.isEmpty() ? "Eval " + evaluation + "   " : "") + "Material " + (material > 0 ? "+" : "") + material
                + (showLine && !line.isEmpty() ? "\n" + line : ""));
        chips.removeAllViews();
        String[] names = sans.split(" ");
        for (int i = 0; i < names.length && !sans.isEmpty(); i++) {
            int ply = i + 1;
            TextView chip = Ui.chip(this, (i % 2 == 0 ? (i / 2 + 1) + ". " : "") + names[i] + (labels.containsKey(ply) ? labels.get(ply) : ""), ply == at);
            chip.setOnClickListener(v -> jump(ply));
            chips.addView(chip);
        }
        String why = pro.explain(at);
        if (!why.isEmpty()) detail.append("\n" + why);
        if (pro.number("lines") == 1 && !pro.top.isEmpty()) detail.append("\nTop: " + pro.top.replace(":", " "));
        strip.post(() -> strip.fullScroll(View.FOCUS_RIGHT));
        board.selected = -1;
        board.invalidate();
    }

    void jump(int ply) {
        at = Math.max(0, Math.min(moves.size(), ply));
        changed();
    }

    void restart() {
        moves.clear();
        startFen = "";
        at = 0;
        finished = false;
        answer = "";
        forget();
        evaluation = "";
        line = "";
        changed();
    }

    void undo() {
        int count = mode == 0 ? 2 : 1;
        for (int i = 0; i < count && !moves.isEmpty(); i++) moves.remove(moves.size() - 1);
        finished = false;
        jump(moves.size());
    }

    void play(String move) {
        if (!answer.isEmpty()) {
            toast(move.startsWith(answer) || answer.startsWith(move) ? "Solved!" : "Not that one");
            if (!answer.startsWith(move)) return;
            answer = "";
        }
        if (control > 0) {
            if (fen.split(" ")[1].equals("w")) whiteLeft += CONTROLS[control][1] * 1000L;
            else blackLeft += CONTROLS[control][1] * 1000L;
        }
        if (!pro.drills(move)) return;
        pro.branch(at);
        while (moves.size() > at) moves.remove(moves.size() - 1);
        arrows.clear();
        evals.keySet().removeIf(k -> k > at);
        labels.keySet().removeIf(k -> k > at);
        moves.add(move);
        at = moves.size();
        finished = false;
        if (vibrate) board.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        board.slide(move);
        changed();
    }

    void askHint() {
        if (thinking || in == null) return;
        int mine = generation;
        boolean whiteTurn = fen.split(" ")[1].equals("w");
        thinking = true;
        worker.execute(() -> {
            try {
                in.println("go movetime " + TIMES[time]);
                String text, info = "";
                while ((text = next()) != null && !text.startsWith("bestmove")) {
                    if (text.startsWith("info depth")) info = text;
                }
                if (text == null) return;
                String best = text.split(" ")[1], last = info;
                runOnUiThread(() -> {
                    thinking = false;
                    if (mine != generation) return;
                    read(last, whiteTurn);
                    hint = best;
                    show(whiteTurn, false, false);
                });
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    void redraw() {
        drawing = true;
        float a = yaw, b = pitch;
        int c = step;
        worker.execute(() -> {
            try {
                in.println("glow " + a + " " + b + " " + c);
                await("glow ");
            } catch (IOException e) {
                fail(e);
            }
            runOnUiThread(() -> drawing = false);
        });
    }

    String next() throws IOException {
        String text = out.readLine();
        if (text != null && text.startsWith("glow ")) {
            if (text.endsWith("ok")) picture();
            drawing = false;
        }
        return text;
    }

    void picture() throws IOException {
        byte[] raw = new byte[420 * 300 * 3];
        try (DataInputStream file = new DataInputStream(new FileInputStream(new File(getFilesDir(), "glow.raw")))) {
            file.readFully(raw);
        }
        int[] pixels = new int[420 * 300];
        for (int i = 0; i < pixels.length; i++) {
            pixels[i] = 0xff000000 | (raw[i * 3] & 255) << 16 | (raw[i * 3 + 1] & 255) << 8 | (raw[i * 3 + 2] & 255);
        }
        runOnUiThread(() -> glow.show(pixels));
    }

    void sense() throws IOException {
        in.println("sense");
        float v = Float.parseFloat(await("sense ").substring(6));
        runOnUiThread(() -> {
            value = v;
            step = 0;
            lit = true;
            drawn = "";
        });
    }

    String pgn() {
        StringBuilder text = new StringBuilder("[Event \"FlyFish\"]\n");
        if (!startFen.isEmpty()) text.append("[SetUp \"1\"]\n[FEN \"").append(startFen).append("\"]\n");
        String[] names = sans.split(" ");
        for (int i = 0; i < names.length && !sans.isEmpty(); i++) {
            if (i % 2 == 0) text.append(i / 2 + 1).append(". ");
            text.append(names[i]).append(' ');
            String note = pro.comments.get(i + 1);
            if (note != null && !note.isEmpty()) text.append('{').append(note).append("} ");
        }
        return text.toString();
    }

    void copy(String text) {
        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("FlyFish", text));
        toast("Copied");
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    void paste() {
        ClipData clip = ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
        String text = clip == null ? "" : String.valueOf(clip.getItemAt(0).getText()).trim();
        String[] fields = text.split(" ");
        if (fields.length < 4 || fields[0].split("/").length != 8) {
            toast("No FEN in the clipboard");
            return;
        }
        moves.clear();
        at = 0;
        startFen = text;
        finished = false;
        changed();
    }

    String flag(boolean value) {
        return value ? "on" : "off";
    }

    void newGame() {
        Ui.Sheet sheet = new Ui.Sheet(this, "New game");
        sheet.choose("Opponent", new String[] {"Fly", "Friend", "Watch", "Analyse"}, mode, i -> mode = i);
        sheet.choose("Your colour", new String[] {"White", "Black"}, white ? 0 : 1, i -> white = i == 0);
        sheet.choose("Time per move", new String[] {"1 s", "3 s", "10 s", "30 s"}, time, i -> time = i);
        sheet.choose("Fly guard", new String[] {"Pure", "2", "4", "6"}, level / 2, i -> level = i * 2);
        sheet.choose("Clock", new String[] {"None", "1+0", "3+2", "10+0"}, control, i -> control = i);
        sheet.action("Start", () -> { flipped = false; restart(); });
        sheet.show();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        pro.result(code, result, data);
    }

    @Override
    protected void onDestroy() {
        if (process != null) process.destroy();
        worker.shutdownNow();
        super.onDestroy();
    }

    class Board extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int selected = -1;
        private int moving = -1, from = -1, dragging = -1;
        private float progress = 1, dragX, dragY;
        private long pressed;

        void slide(String move) {
            from = index(move);
            moving = index(move.substring(2));
            android.animation.ValueAnimator run = android.animation.ValueAnimator.ofFloat(0, 1).setDuration(new int[] {1, 90, 160, 320}[speed]);
            run.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
            run.start();
        }

        Board(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int side = Math.min(MeasureSpec.getSize(w) - Ui.dp(getContext(), 10), getResources().getDisplayMetrics().heightPixels / 2);
            setMeasuredDimension(MeasureSpec.getSize(w), side);
        }

        private boolean upright() {
            boolean base = mode != 0 || white;
            if (mode == 1 && autoFlip) base = fen.split(" ")[1].equals("w");
            return base != flipped;
        }

        private int square(int column, int row) {
            return upright() ? (7 - row) * 8 + column : row * 8 + 7 - column;
        }

        private String name(int square) {
            return "" + (char) ('a' + square % 8) + (char) ('1' + square / 8);
        }

        int index(String text) {
            return (text.charAt(1) - '1') * 8 + text.charAt(0) - 'a';
        }

        private char piece(int square) {
            String row = fen.split(" ")[0].split("/")[7 - square / 8];
            int file = 0;
            for (char c : row.toCharArray()) {
                int step = Character.isDigit(c) ? c - '0' : 1;
                if (square % 8 < file + step) return Character.isDigit(c) ? ' ' : c;
                file += step;
            }
            return ' ';
        }

        private float[] centre(int square, float size, float left) {
            for (int cell = 0; cell < 64; cell++) {
                if (square(cell % 8, cell / 8) == square) return new float[] {left + (cell % 8 + 0.5f) * size, (cell / 8 + 0.5f) * size};
            }
            return new float[] {0, 0};
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float size = getHeight() / 8f, left = (getWidth() - getHeight()) / 2f;
            String previous = at > 0 && at <= moves.size() ? moves.get(at - 1) : "";
            boolean whiteTurn = fen.split(" ")[1].equals("w");
            for (int row = 0; row < 8; row++) {
                for (int column = 0; column < 8; column++) {
                    int s = square(column, row);
                    float x = left + column * size, y = row * size;
                    char p = piece(s);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setTextAlign(Paint.Align.CENTER);
                    int colour = THEMES[theme][(row + column) % 2];
                    if (lastMove && !previous.isEmpty() && (s == index(previous) || s == index(previous.substring(2)))) colour = 0xff7a6a2a;
                    if (state.equals("check") || state.equals("checkmate")) {
                        if (p == (whiteTurn ? 'K' : 'k')) colour = 0xffb71c1c;
                    }
                    paint.setColor(s == selected ? 0xffa8862f : colour);
                    canvas.drawRect(x, y, x + size, y + size, paint);
                    if (pro.boardImage != null) {
                        int w = pro.boardImage.getWidth() / 8, h = pro.boardImage.getHeight() / 8;
                        paint.setColor(0xffffffff);
                        canvas.drawBitmap(pro.boardImage, new Rect(column * w, row * h, (column + 1) * w, (row + 1) * h),
                                new android.graphics.RectF(x, y, x + size, y + size), paint);
                        if (s == selected || colour == 0xff7a6a2a || colour == 0xffb71c1c) {
                            paint.setColor(0x88000000 | colour & 0xffffff);
                            canvas.drawRect(x, y, x + size, y + size, paint);
                        }
                    }
                    if (pro.highlights.contains(s) || pro.queued.length() > 3 && (s == index(pro.queued) || s == index(pro.queued.substring(2)))) {
                        paint.setColor(0x77ff7043);
                        canvas.drawRect(x, y, x + size, y + size, paint);
                    }
                    if (coordinates && (row == 7 || column == 0)) {
                        paint.setColor(0xccffffff);
                        paint.setTextSize(size * 0.2f);
                        if (row == 7) canvas.drawText(name(s).substring(0, 1), x + size * 0.88f, y + size * 0.95f, paint);
                        if (column == 0) canvas.drawText(name(s).substring(1), x + size * 0.1f, y + size * 0.22f, paint);
                    }
                    if (p != ' ' && s != dragging && !(s == moving && progress < 1)) {
                        glyph(canvas, p, x + size / 2, y + size / 2, size);
                    }
                    if (dots && selected >= 0 && (legal.contains(name(selected) + name(s)) || legal.contains(name(selected) + name(s) + "q"))) {
                        paint.setColor(0xaae6a23c);
                        canvas.drawCircle(x + size / 2, y + size / 2, size * 0.16f, paint);
                    }
                }
            }
            if (moving >= 0 && progress < 1 && piece(moving) != ' ') {
                float[] a = centre(from, size, left), b = centre(moving, size, left);
                glyph(canvas, piece(moving), a[0] + (b[0] - a[0]) * progress, a[1] + (b[1] - a[1]) * progress, size);
            }
            if (dragging >= 0 && piece(dragging) != ' ') glyph(canvas, piece(dragging), dragX, dragY - (pro.on("enlarge") ? size * 0.6f : 0), pro.on("enlarge") ? size * 1.6f : size);
            if (evalBar && left > 8) {
                float share = 0.5f + (float) Math.tanh(centipawns / 400.0) / 2, width = Math.min(left - 2, size * 0.2f);
                paint.setColor(0xff222222);
                canvas.drawRect(0, 0, width, getHeight(), paint);
                paint.setColor(0xffeeeeee);
                if (upright()) canvas.drawRect(0, getHeight() * (1 - share), width, getHeight(), paint);
                else canvas.drawRect(0, 0, width, getHeight() * share, paint);
            }
            if (showMarks) marks(canvas, size, left);
            if (pro.on("mates")) for (String move : pro.mates.split(" ")) line(canvas, move, 0xddd50000, size, left);
            if (pro.on("arrows") && !pro.top.isEmpty()) {
                String[] found = pro.top.split(" ");
                for (int i = 0; i < Math.min(found.length, pro.number("lines") == 1 ? 3 : 1); i++) {
                    line(canvas, found[i].split(":")[0], i == 0 ? 0xcc43a047 : 0x7743a047, size, left);
                }
            }
            for (int[] arrow : arrows) {
                float[] a = centre(arrow[0], size, left), b = centre(arrow[1], size, left);
                paint.setColor(Pro.ARROWS[pro.number("arrow")]);
                paint.setStrokeWidth(size * 0.13f);
                canvas.drawLine(a[0], a[1], b[0], b[1], paint);
                canvas.drawCircle(b[0], b[1], size * 0.19f, paint);
            }
            if (hint.length() >= 4) {
                float[] a = centre(index(hint), size, left), b = centre(index(hint.substring(2)), size, left);
                paint.setColor(0xcc43a047);
                paint.setStrokeWidth(size * 0.14f);
                canvas.drawLine(a[0], a[1], b[0], b[1], paint);
                canvas.drawCircle(b[0], b[1], size * 0.2f, paint);
            }
        }

        private void who(int square) {
            String target = name(square);
            worker.execute(() -> {
                try {
                    in.println("who " + target);
                    String found = await("who ").substring(4);
                    runOnUiThread(() -> toast(target + "  " + found));
                } catch (IOException e) {
                    fail(e);
                }
            });
        }

        private void line(Canvas canvas, String move, int colour, float size, float left) {
            if (move.length() < 4) return;
            float[] a = centre(index(move), size, left), b = centre(index(move.substring(2)), size, left);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(colour);
            paint.setStrokeWidth(size * 0.11f);
            canvas.drawLine(a[0], a[1], b[0], b[1], paint);
            canvas.drawCircle(b[0], b[1], size * 0.17f, paint);
        }

        private void glyph(Canvas canvas, char p, float x, float y, float size) {
            Pieces.draw(canvas, paint, p, x - size / 2, y - size / 2, size);
        }

        private void marks(Canvas canvas, float size, float left) {
            int[] used = new int[64];
            int[] colours = {0xffd32f2f, 0xffef6c00, 0xff7b1fa2, 0xfff9a825, 0xff1565c0, 0xff546e7a, 0xff2e7d32, 0xff00838f, 0xff6d4c41, 0, 0xffff1744};
            String[] letters = {"A", "U", "P", "+", "I", "B", "F", "D", "T", "", "M"};
            for (String mark : marks) {
                if (mark.isEmpty()) continue;
                int kind = Integer.parseInt(mark.split(",")[0]), s = Integer.parseInt(mark.split(",")[1]);
                float[] c = centre(s, size, left);
                float x = c[0] + size * (-0.36f + 0.22f * (used[s] % 4)), y = c[1] + size * (0.36f - 0.22f * (used[s] / 4));
                used[s]++;
                paint.setColor(colours[kind]);
                canvas.drawCircle(x, y, size * 0.12f, paint);
                paint.setColor(0xffffffff);
                paint.setTextSize(size * 0.18f);
                canvas.drawText(letters[kind], x, y + size * 0.065f, paint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            boolean whiteTurn = fen.split(" ")[1].equals("w");
            boolean mine = mode == 1 || mode == 3 || mode == 0 && whiteTurn == white;
            int action = event.getAction();
            float cell = getHeight() / 8f;
            int cx = (int) Math.floor((event.getX() - (getWidth() - getHeight()) / 2f) / cell), cy = (int) (event.getY() / cell);
            if (cx >= 0 && cx < 8 && cy >= 0 && cy < 8) {
                if (action == MotionEvent.ACTION_DOWN) pressed = event.getEventTime();
                if (action == MotionEvent.ACTION_UP && !drawArrows && dragging < 0 && event.getEventTime() - pressed > 500) {
                    who(square(cx, cy));
                    return true;
                }
                if (!mine && mode == 0 && thinking && pro.on("premove") && action == MotionEvent.ACTION_DOWN) {
                    int target = square(cx, cy);
                    char p = piece(target);
                    if (p != ' ' && Character.isUpperCase(p) == white) {
                        selected = target;
                        pro.queued = "";
                    } else if (selected >= 0) {
                        pro.queued = name(selected) + name(target);
                        selected = -1;
                    }
                    invalidate();
                    return true;
                }
            }
            if (drawArrows) {
                int x = (int) Math.floor((event.getX() - (getWidth() - getHeight()) / 2f) / cell), y = (int) (event.getY() / cell);
                if (x < 0 || x > 7 || y < 0 || y > 7) return true;
                if (action == MotionEvent.ACTION_DOWN) selected = square(x, y);
                if (action == MotionEvent.ACTION_UP && selected >= 0) {
                    if (selected != square(x, y)) arrows.add(new int[] {selected, square(x, y)});
                    else if (!pro.highlights.remove(selected)) pro.highlights.add(selected);
                    selected = -1;
                    invalidate();
                }
                return true;
            }
            if (!mine || action == MotionEvent.ACTION_CANCEL) {
                dragging = -1;
                invalidate();
                return true;
            }
            dragX = event.getX();
            dragY = event.getY();
            if (action == MotionEvent.ACTION_MOVE) {
                dragging = selected >= 0 && piece(selected) != ' ' ? selected : -1;
                invalidate();
                return true;
            }
            float size = getHeight() / 8f;
            int column = (int) Math.floor((event.getX() - (getWidth() - getHeight()) / 2f) / size), row = (int) (event.getY() / size);
            if (column < 0 || column > 7 || row < 0 || row > 7) return true;
            int s = square(column, row);
            boolean dropped = action == MotionEvent.ACTION_UP;
            if (dropped) {
                dragging = -1;
                if (s == selected) {
                    invalidate();
                    return true;
                }
            }
            if (selected >= 0) {
                String move = name(selected) + name(s);
                if (legal.contains(move + "q")) {
                    String[] pieces = {"Queen", "Rook", "Bishop", "Knight"};
                    new AlertDialog.Builder(getContext()).setItems(pieces, (d, i) -> play(move + "qrbn".charAt(i))).show();
                    return true;
                }
                if (legal.contains(move)) {
                    play(move);
                    return true;
                }
            }
            if (!dropped) selected = s;
            invalidate();
            return true;
        }
    }

    static class Glow extends View {
        private final Bitmap picture = Bitmap.createBitmap(420, 300, Bitmap.Config.ARGB_8888);
        private final Rect area = new Rect();
        private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);

        Glow(Context context) {
            super(context);
        }

        void show(int[] pixels) {
            picture.setPixels(pixels, 0, 420, 0, 0, 420, 300);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int width = Math.min(getWidth(), getHeight() * 7 / 5), left = (getWidth() - width) / 2, height = width * 5 / 7;
            area.set(left, (getHeight() - height) / 2, left + width, (getHeight() + height) / 2);
            canvas.drawBitmap(picture, null, area, smooth);
        }
    }
}
