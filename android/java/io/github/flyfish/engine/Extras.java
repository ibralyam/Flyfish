package io.github.flyfish.engine;

import android.app.AlertDialog;
import android.widget.ScrollView;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.view.Window;
import android.view.Gravity;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Rect;
import android.graphics.BitmapFactory;
import android.graphics.Bitmap;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;

final class Extras {
    private static final String REPO = "https://api.github.com/repos/ibralyam/Flyfish/releases";
    private static final String[][] OPENINGS = {
            {"e2e4 e7e5 g1f3 b8c6 f1b5", "Ruy Lopez"}, {"e2e4 e7e5 g1f3 b8c6 f1c4", "Italian Game"}, {"e2e4 e7e5 g1f3 b8c6 d2d4", "Scotch Game"},
            {"e2e4 e7e5 g1f3 g8f6", "Petrov Defence"}, {"e2e4 e7e5 f2f4", "King's Gambit"}, {"e2e4 e7e5 b1c3", "Vienna Game"}, {"e2e4 e7e5", "King's Pawn Game"},
            {"e2e4 c7c5", "Sicilian Defence"}, {"e2e4 e7e6", "French Defence"}, {"e2e4 c7c6", "Caro-Kann Defence"}, {"e2e4 d7d5", "Scandinavian Defence"},
            {"e2e4 d7d6", "Pirc Defence"}, {"e2e4 g8f6", "Alekhine Defence"}, {"d2d4 d7d5 c2c4 e7e6", "Queen's Gambit Declined"},
            {"d2d4 d7d5 c2c4 c7c6", "Slav Defence"}, {"d2d4 d7d5 c2c4", "Queen's Gambit"}, {"d2d4 g8f6 c2c4 g7g6", "King's Indian Defence"},
            {"d2d4 g8f6 c2c4 e7e6 b1c3 f8b4", "Nimzo-Indian Defence"}, {"d2d4 f7f5", "Dutch Defence"}, {"d2d4 d7d5", "Queen's Pawn Game"},
            {"c2c4", "English Opening"}, {"g1f3", "Reti Opening"}, {"b2b3", "Larsen's Opening"}, {"f2f4", "Bird's Opening"}};

    static String opening(List<String> moves) {
        String line = android.text.TextUtils.join(" ", moves) + " ";
        String best = "";
        int length = 0;
        for (String[] o : OPENINGS) {
            if (line.startsWith(o[0] + " ") && o[0].length() > length) {
                best = o[1];
                length = o[0].length();
            }
        }
        return best;
    }

    static int drawable(Context c, String name) {
        return c.getResources().getIdentifier(name, "drawable", c.getPackageName());
    }

    static void drawer(MainActivity m) {
        Dialog dialog = new Dialog(m);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout body = Ui.column(m);
        body.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {0xff1c0d06, 0xff4a2210, 0xff1c0d06}));
        body.setPadding(Ui.dp(m, 10), Ui.dp(m, 28), Ui.dp(m, 10), Ui.dp(m, 16));
        FrameLayout head = new FrameLayout(m);
        LinearLayout brand = Ui.column(m);
        brand.setGravity(Gravity.CENTER_HORIZONTAL);
        ImageView logo = new ImageView(m);
        logo.setImageResource(drawable(m, "icon"));
        brand.addView(logo, new LinearLayout.LayoutParams(Ui.dp(m, 64), Ui.dp(m, 64)));
        TextView name = Ui.text(m, 20, Ui.TEXT), sub = Ui.text(m, 13, Ui.ACCENT);
        name.setText("FlyFish");
        sub.setText("Fruit fly engine " + version(m));
        brand.addView(name);
        brand.addView(sub);
        head.addView(brand, new FrameLayout.LayoutParams(-1, -2));
        ImageView up = icon(m, "up", 0xff6ea8fe);
        up.setOnClickListener(v -> update(m));
        head.addView(up, new FrameLayout.LayoutParams(Ui.dp(m, 32), Ui.dp(m, 32), Gravity.RIGHT));
        body.addView(head);
        row(m, body, dialog, "search", "Analysis Board", "Explore positions freely", m.mode == 3, () -> {
            m.mode = 3;
            m.finished = false;
            m.changed();
        });
        row(m, body, dialog, "play", "Play Chess", "Play offline against the fly", m.mode != 3, m::newGame);
        row(m, body, dialog, "chart", "Analyse Game", "Graph, labels and puzzles", false,
                () -> pick(m, "Analyse", new String[] {"Analyse this game", "Evaluation graph", "Retry my blunders"}, new Runnable[] {m::analyseGame, () -> graph(m), () -> puzzle(m)}));
        row(m, body, dialog, "edit", "Board Editor", "Set up a position", false, () -> editor(m));
        row(m, body, dialog, "box", "Games Archive", "Saved games", false,
                () -> pick(m, "Games", new String[] {"Open archive", "Save this game", "Continue from here"}, new Runnable[] {() -> archive(m), () -> save(m, true), () -> {
                    while (m.moves.size() > m.at) m.moves.remove(m.moves.size() - 1);
                    m.finished = false;
                    m.changed();
                }}));
        row(m, body, dialog, "target", "Openings", "Study main lines", false, () -> openings(m));
        row(m, body, dialog, "grid", "Coordinates", "Train square names", false, () -> trainer(m));
        row(m, body, dialog, "swap", "Import and Export", "PGN, backup, restore", false,
                () -> pick(m, "Data", new String[] {"Import PGN", "Copy PGN", "Backup", "Restore"}, new Runnable[] {m::importPgn, () -> m.copy(m.pgn()), () -> backup(m), () -> restore(m)}));
        View line = new View(m);
        line.setBackgroundColor(0x33ffffff);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, Ui.dp(m, 1));
        gap.setMargins(Ui.dp(m, 10), Ui.dp(m, 10), Ui.dp(m, 10), Ui.dp(m, 10));
        body.addView(line, gap);
        row(m, body, dialog, "gear", "Settings", null, false, m::menu);
        row(m, body, dialog, "info", "About", null, false,
                () -> message(m, "About", "FlyFish " + version(m) + "\n\nA chess engine driven by the fruit fly connectome.\nPort of cesp99/fly-chess (MIT).\nData: FlyWire, CC BY-NC 4.0, non-commercial.\nPieces: cburnett by Colin M.L. Burnett and merida by Armando Hernandez Marroquin, GPLv2+, via lichess."));
        row(m, body, dialog, "mail", "Feedback", null, false,
                () -> m.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ibralyam/Flyfish/issues"))));
        ScrollView scroll = new ScrollView(m);
        scroll.setFillViewport(true);
        scroll.addView(body);
        dialog.setContentView(scroll);
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setGravity(Gravity.LEFT);
        window.setLayout(m.getResources().getDisplayMetrics().widthPixels * 76 / 100, -1);
    }

    private static ImageView icon(Context c, String name, int colour) {
        ImageView view = new ImageView(c);
        view.setImageResource(drawable(c, "ic_" + name));
        view.setColorFilter(colour);
        return view;
    }

    private static void row(Context c, LinearLayout body, Dialog dialog, String glyph, String title, String text, boolean selected, Runnable action) {
        LinearLayout line = Ui.row(c);
        line.setPadding(Ui.dp(c, 14), Ui.dp(c, 9), Ui.dp(c, 10), Ui.dp(c, 9));
        if (selected) line.setBackground(Ui.round(c, 0x446ea8fe));
        line.addView(icon(c, glyph, selected ? 0xff6ea8fe : Ui.TEXT), new LinearLayout.LayoutParams(Ui.dp(c, 24), Ui.dp(c, 24)));
        LinearLayout words = Ui.column(c);
        words.setPadding(Ui.dp(c, 22), 0, 0, 0);
        TextView top = Ui.text(c, 16, selected ? 0xff6ea8fe : Ui.TEXT);
        top.setText(title);
        words.addView(top);
        if (text != null) {
            TextView bottom = Ui.text(c, 12, 0xffb7aaa2);
            bottom.setText(text);
            words.addView(bottom);
        }
        line.addView(words);
        line.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        body.addView(line);
    }

    private static void pick(Context c, String title, String[] names, Runnable[] actions) {
        new AlertDialog.Builder(c).setTitle(title).setItems(names, (d, i) -> actions[i].run()).show();
    }

    private static void openings(MainActivity m) {
        String[] names = new String[OPENINGS.length];
        for (int i = 0; i < names.length; i++) names[i] = OPENINGS[i][1];
        new AlertDialog.Builder(m).setTitle("Openings").setItems(names, (d, i) -> {
            m.open("", Arrays.asList(OPENINGS[i][0].split(" ")));
        }).show();
    }

    static void message(Context c, String title, String text) {
        new AlertDialog.Builder(c).setTitle(title).setMessage(text).setPositiveButton("OK", null).show();
    }

    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    static void update(MainActivity m) {
        m.toast("Checking...");
        new Thread(() -> {
            try {
                HttpURLConnection link = (HttpURLConnection) new URL(REPO).openConnection();
                link.setConnectTimeout(10000);
                link.setReadTimeout(10000);
                StringBuilder body = new StringBuilder();
                try (BufferedReader in = new BufferedReader(new InputStreamReader(link.getInputStream()))) {
                    for (String line; (line = in.readLine()) != null; ) body.append(line);
                }
                JSONArray releases = new JSONArray(body.toString());
                String newest = "", page = "";
                for (int i = 0; i < releases.length(); i++) {
                    JSONObject r = releases.getJSONObject(i);
                    String tag = r.getString("tag_name");
                    if (tag.matches("v\\d+\\.\\d+\\.\\d+") && (newest.isEmpty() || number(tag) > number(newest))) {
                        newest = tag;
                        page = r.getString("html_url");
                    }
                }
                String found = newest, url = page;
                m.runOnUiThread(() -> {
                    if (found.isEmpty() || number(found) <= number(version(m))) message(m, "Updates", "You are up to date.");
                    else new AlertDialog.Builder(m).setTitle(found + " is available").setPositiveButton("Download",
                            (d, w) -> m.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)))).setNegativeButton("Later", null).show();
                });
            } catch (Exception e) {
                m.runOnUiThread(() -> message(m, "Updates", "Could not check: " + e.getMessage()));
            }
        }).start();
    }

    private static long number(String tag) {
        long n = 0;
        String[] parts = tag.replace("v", "").split("\\.");
        for (int i = 0; i < 3; i++) n = n * 10000 + (i < parts.length && parts[i].matches("\\d+") ? Long.parseLong(parts[i]) : 0);
        return n;
    }

    static void save(MainActivity m, boolean tell) {
        if (m.moves.isEmpty()) return;
        String entry = new SimpleDateFormat("dd MMM HH:mm", Locale.US).format(new Date()) + "|" + Extras.opening(m.moves) + "|" + m.startFen + "|" + android.text.TextUtils.join(" ", m.moves);
        String old = m.saved.getString("games", "");
        m.saved.edit().putString("games", entry + (old.isEmpty() ? "" : "\n" + old)).apply();
        if (tell) m.toast("Saved");
    }

    static void archive(MainActivity m) {
        String all = m.saved.getString("games", "");
        if (all.isEmpty()) {
            m.toast("No saved games");
            return;
        }
        List<String> games = new ArrayList<>(Arrays.asList(all.split("\n")));
        String[] names = new String[games.size()];
        for (int i = 0; i < names.length; i++) {
            String[] f = games.get(i).split("\\|", -1);
            names[i] = f[0] + "  " + f[1] + "  (" + (f[3].split(" ").length + 1) / 2 + " moves)";
        }
        new AlertDialog.Builder(m).setTitle("Games").setItems(names, (d, i) -> new AlertDialog.Builder(m).setTitle(names[i])
                .setPositiveButton("Open", (a, w) -> {
                    String[] f = games.get(i).split("\\|", -1);
                    m.open(f[2], Arrays.asList(f[3].split(" ")));
                })
                .setNegativeButton("Delete", (a, w) -> {
                    games.remove(i);
                    m.saved.edit().putString("games", android.text.TextUtils.join("\n", games)).apply();
                }).show()).show();
    }

    static void backup(MainActivity m) {
        m.onPause();
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : m.saved.getAll().entrySet()) {
            try {
                out.put(e.getKey(), e.getValue());
            } catch (Exception ignored) {
                return;
            }
        }
        m.copy(out.toString());
    }

    static void restore(MainActivity m) {
        ClipData clip = ((ClipboardManager) m.getSystemService(Context.CLIPBOARD_SERVICE)).getPrimaryClip();
        try {
            JSONObject in = new JSONObject(String.valueOf(clip.getItemAt(0).getText()));
            SharedPreferences.Editor edit = m.saved.edit();
            for (java.util.Iterator<String> keys = in.keys(); keys.hasNext(); ) {
                String key = keys.next();
                Object v = in.get(key);
                if (v instanceof Boolean) edit.putBoolean(key, (Boolean) v);
                else if (v instanceof Integer) edit.putInt(key, (Integer) v);
                else edit.putString(key, String.valueOf(v));
            }
            edit.apply();
            m.moves.clear();
            m.load();
            m.apply();
            m.changed();
            m.toast("Restored");
        } catch (Exception e) {
            m.toast("No backup in the clipboard");
        }
    }

    static void puzzle(MainActivity m) {
        String all = m.saved.getString("puzzles", "");
        if (all.isEmpty()) {
            m.toast("Analyse a game first");
            return;
        }
        String[] list = all.split("\n");
        String[] f = list[new Random().nextInt(list.length)].split("\\|");
        m.mode = 3;
        m.answer = f[1];
        m.open(f[0], new ArrayList<>());
        m.toast("Find the better move");
    }

    static void graph(MainActivity m) {
        if (m.evals.size() < 2) {
            m.toast("Analyse the game first");
            return;
        }
        View view = new View(m) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight(), step = w / Math.max(1, m.moves.size());
                paint.setColor(Ui.MUTED);
                c.drawLine(0, h / 2, w, h / 2, paint);
                paint.setColor(Ui.ACCENT);
                paint.setStrokeWidth(5);
                float lastX = -1, lastY = 0;
                for (int i = 0; i <= m.moves.size(); i++) {
                    Integer v = m.evals.get(i);
                    if (v == null) continue;
                    float x = i * step, y = h / 2 - (float) Math.tanh(v / 400.0) * h * 0.45f;
                    if (lastX >= 0) c.drawLine(lastX, lastY, x, y, paint);
                    lastX = x;
                    lastY = y;
                }
            }
        };
        view.setMinimumHeight(Ui.dp(m, 220));
        new AlertDialog.Builder(m).setTitle("Evaluation (the fly's estimate)").setView(view).setPositiveButton("OK", null).show();
    }

    static void editor(MainActivity m) {
        char[] cells = new char[64];
        Arrays.fill(cells, ' ');
        String[] rows = m.fen.split(" ")[0].split("/");
        for (int r = 0; r < 8; r++) {
            int file = 0;
            for (char c : rows[r].toCharArray()) {
                if (Character.isDigit(c)) file += c - '0';
                else cells[(7 - r) * 8 + file++] = c;
            }
        }
        char[] brush = {' '};
        boolean[] whiteMoves = {true};
        View board = new View(m) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas c) {
                float size = getWidth() / 8f;
                for (int i = 0; i < 64; i++) {
                    float x = i % 8 * size, y = (7 - i / 8) * size;
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor((i / 8 + i % 8) % 2 == 0 ? 0xff4a3b33 : 0xff8d7b6c);
                    c.drawRect(x, y, x + size, y + size, paint);
                    if (cells[i] != ' ') Pieces.draw(c, paint, cells[i], x, y, size);
                }
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                float size = getWidth() / 8f;
                int x = (int) (e.getX() / size), y = 7 - (int) (e.getY() / size);
                if (e.getAction() == MotionEvent.ACTION_DOWN && x >= 0 && x < 8 && y >= 0 && y < 8) {
                    cells[y * 8 + x] = brush[0];
                    invalidate();
                }
                return true;
            }
        };
        LinearLayoutHolder body = new LinearLayoutHolder(m);
        body.view.addView(board, new android.widget.LinearLayout.LayoutParams(-1, m.getResources().getDisplayMetrics().widthPixels * 85 / 100));
        for (String set : new String[] {"KQRBNP ", "kqrbnp"}) {
            android.widget.LinearLayout line = Ui.row(m);
            for (char p : set.toCharArray()) {
                TextView chip = Ui.chip(m, p == ' ' ? "\u232b" : String.valueOf(p), false);
                chip.setOnClickListener(v -> brush[0] = p);
                line.addView(chip, new android.widget.LinearLayout.LayoutParams(0, -2, 1));
            }
            body.view.addView(line);
        }
        TextView side = Ui.chip(m, "White to move", false);
        side.setOnClickListener(v -> {
            whiteMoves[0] = !whiteMoves[0];
            side.setText(whiteMoves[0] ? "White to move" : "Black to move");
        });
        body.view.addView(side);
        TextView clear = Ui.chip(m, "Clear board", false);
        clear.setOnClickListener(v -> {
            Arrays.fill(cells, ' ');
            board.invalidate();
        });
        body.view.addView(clear);
        new AlertDialog.Builder(m).setView(body.view).setPositiveButton("Use position", (d, w) -> {
            StringBuilder fen = new StringBuilder();
            for (int r = 7; r >= 0; r--) {
                int gap = 0;
                for (int f = 0; f < 8; f++) {
                    char c = cells[r * 8 + f];
                    if (c == ' ') gap++;
                    else {
                        if (gap > 0) fen.append(gap);
                        gap = 0;
                        fen.append(c);
                    }
                }
                if (gap > 0) fen.append(gap);
                if (r > 0) fen.append('/');
            }
            m.tryFen(fen.append(whiteMoves[0] ? " w - - 0 1" : " b - - 0 1").toString());
        }).setNegativeButton("Cancel", null).show();
    }

    private static final class LinearLayoutHolder {
        final android.widget.LinearLayout view;

        LinearLayoutHolder(Context c) {
            view = Ui.column(c);
            view.setBackgroundColor(Ui.CARD);
        }
    }

    static void trainer(MainActivity m) {
        Random random = new Random();
        int[] state = {random.nextInt(64), 0, 0};
        View view = new View(m) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas c) {
                float size = getWidth() / 8f;
                for (int i = 0; i < 64; i++) {
                    paint.setColor((i / 8 + i % 8) % 2 == 0 ? 0xff8d7b6c : 0xff4a3b33);
                    c.drawRect(i % 8 * size, i / 8 * size, (i % 8 + 1) * size, (i / 8 + 1) * size, paint);
                }
                paint.setColor(0xffffffff);
                paint.setTextSize(size);
                paint.setTextAlign(Paint.Align.CENTER);
                c.drawText("" + (char) ('a' + state[0] % 8) + (state[0] / 8 + 1) + "   " + state[1] + "/" + state[2], getWidth() / 2f, size * 9.2f, paint);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                float size = getWidth() / 8f;
                if (e.getAction() != MotionEvent.ACTION_DOWN || e.getY() >= size * 8) return true;
                int picked = (7 - (int) (e.getY() / size)) * 8 + (int) (e.getX() / size);
                if (picked == state[0]) state[1]++;
                state[2]++;
                state[0] = random.nextInt(64);
                invalidate();
                return true;
            }
        };
        view.setMinimumHeight(m.getResources().getDisplayMetrics().widthPixels);
        new AlertDialog.Builder(m).setTitle("Tap the square").setView(view).setPositiveButton("Done", null).show();
    }
}

final class Pieces {
    private static final Path PATH = new Path();
    private static final Bitmap[] CACHE = new Bitmap[24];
    static Context context;
    static int style;

    static void draw(Canvas c, Paint paint, char piece, float x, float y, float size) {
        if (style < 2) {
            int kind = "kqrbnp".indexOf(Character.toLowerCase(piece));
            int slot = style * 12 + (Character.isUpperCase(piece) ? 0 : 6) + kind;
            if (CACHE[slot] == null) {
                String name = (style == 0 ? "pc_" : "pm_") + (Character.isUpperCase(piece) ? "w" : "b") + "kqrbnp".charAt(kind);
                CACHE[slot] = BitmapFactory.decodeResource(context.getResources(), Extras.drawable(context, name));
            }
            paint.setFilterBitmap(true);
            paint.setColor(0xffffffff);
            paint.setStyle(Paint.Style.FILL);
            c.drawBitmap(CACHE[slot], null, new Rect((int) x, (int) y, (int) (x + size), (int) (y + size)), paint);
            return;
        }
        PATH.rewind();
        switch (Character.toLowerCase(piece)) {
            case 'p':
                PATH.addCircle(50, 34, 13, Path.Direction.CW);
                shape(50, 44, 66, 76, 34, 76);
                break;
            case 'r':
                shape(28, 22, 37, 22, 37, 32, 45, 32, 45, 22, 55, 22, 55, 32, 63, 32, 63, 22, 72, 22, 72, 42, 64, 46, 66, 76, 34, 76, 36, 46, 28, 42);
                break;
            case 'n':
                shape(34, 76, 40, 56, 52, 46, 40, 50, 26, 56, 22, 46, 42, 24, 48, 14, 54, 22, 70, 32, 74, 50, 68, 76);
                break;
            case 'b':
                PATH.addCircle(50, 18, 6, Path.Direction.CW);
                PATH.addOval(36, 24, 64, 62, Path.Direction.CW);
                shape(44, 58, 56, 58, 66, 76, 34, 76);
                break;
            case 'q':
                shape(20, 30, 34, 50, 38, 20, 50, 48, 62, 20, 66, 50, 80, 30, 68, 76, 32, 76);
                break;
            default:
                shape(46, 10, 54, 10, 54, 18, 62, 18, 62, 26, 54, 26, 54, 34, 46, 34, 46, 26, 38, 26, 38, 18, 46, 18);
                shape(24, 42, 40, 34, 50, 44, 60, 34, 76, 42, 68, 76, 32, 76);
        }
        PATH.addRoundRect(26, 76, 74, 88, 4, 4, Path.Direction.CW);
        boolean white = Character.isUpperCase(piece);
        c.save();
        c.translate(x, y);
        c.scale(size / 100, size / 100);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(white ? 0xff222222 : 0xffbbbbbb);
        c.drawPath(PATH, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(white ? 0xfff5efe6 : 0xff161616);
        c.drawPath(PATH, paint);
        c.restore();
    }

    private static void shape(int... points) {
        PATH.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) PATH.lineTo(points[i], points[i + 1]);
        PATH.close();
    }
}
