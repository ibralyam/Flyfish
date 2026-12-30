package io.github.flyfish.engine;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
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
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<String> moves = new ArrayList<>();
    private final int[] times = {1000, 3000, 10000};
    private Process process;
    private BufferedReader out;
    private PrintWriter in;
    private Board board;
    private Glow glow;
    private TextView status;
    private String fen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w";
    private List<String> legal = new ArrayList<>();
    private boolean white = true, busy = true, nnue = true;
    private int time = 0, back = 0;
    private boolean showMarks = false, watch = false;
    private String[] marks = new String[0];
    private float yaw = 0, touch = 0;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff121212);
        root.setFitsSystemWindows(true);
        status = new TextView(this);
        status.setTextColor(0xffeeeeee);
        status.setTextSize(18);
        status.setPadding(24, 16, 24, 16);
        status.setText("Waking the fly...");
        board = new Board(this);
        glow = new Glow(this);
        LinearLayout bar = new LinearLayout(this);
        button(bar, "New", v -> restart());
        button(bar, "Flip", v -> { if (!busy) { white = !white; restart(); } });
        button(bar, "Undo", v -> undo());
        button(bar, "1s", v -> { time = (time + 1) % times.length; ((Button) v).setText(times[time] / 1000 + "s"); });
        button(bar, "NNUE on", v -> {
            if (busy) return;
            nnue = !nnue;
            ((Button) v).setText(nnue ? "NNUE on" : "NNUE off");
            worker.execute(() -> in.println("setoption name NNUE value " + nnue));
        });
        LinearLayout tools = new LinearLayout(this);
        button(tools, "Marks off", v -> {
            if (busy) return;
            showMarks = !showMarks;
            ((Button) v).setText(showMarks ? "Marks on" : "Marks off");
            send(() -> {});
        });
        button(tools, "<", v -> { if (!busy && back < moves.size()) send(() -> back++); });
        button(tools, ">", v -> { if (!busy && back > 0) send(() -> back--); });
        button(tools, "Watch", v -> {
            watch = !watch;
            ((Button) v).setText(watch ? "Stop" : "Watch");
            if (!busy) send(() -> {});
        });
        glow.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) touch = event.getX();
            if (event.getAction() == MotionEvent.ACTION_UP && !busy) {
                yaw += (event.getX() - touch) * 0.01f;
                worker.execute(this::shine);
            }
            return true;
        });
        root.addView(status);
        root.addView(board, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bar);
        root.addView(tools);
        root.addView(glow, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        worker.execute(this::start);
    }

    private void button(LinearLayout bar, String text, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(action);
        bar.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void start() {
        try {
            process = new ProcessBuilder(getApplicationInfo().nativeLibraryDir + "/libflyfish.so")
                    .directory(getFilesDir()).redirectErrorStream(true).start();
            out = new BufferedReader(new InputStreamReader(process.getInputStream()));
            in = new PrintWriter(process.getOutputStream(), true);
            in.println("uci");
            await("uciok");
            refresh();
        } catch (IOException e) {
            fail(e);
        }
    }

    private String await(String prefix) throws IOException {
        String line;
        while ((line = out.readLine()) != null) {
            if (line.startsWith(prefix)) return line;
        }
        throw new IOException("Engine stopped");
    }

    private void fail(Exception e) {
        runOnUiThread(() -> status.setText("Error: " + e.getMessage()));
    }

    private void shine() {
        try {
            in.println("glow " + yaw);
            String[] values = await("glow ").split(" ");
            runOnUiThread(() -> glow.show(values));
        } catch (IOException e) {
            fail(e);
        }
    }

    private void refresh() throws IOException {
        String list = android.text.TextUtils.join(" ", moves.subList(0, moves.size() - back));
        in.println("position startpos" + (list.isEmpty() ? "" : " moves " + list));
        in.println("state");
        String[] parts = await("state ").substring(6).split("\\|", -1);
        boolean whiteTurn = parts[0].split(" ")[1].equals("w");
        boolean over = !parts[2].equals("play") && !parts[2].equals("check");
        boolean mine = whiteTurn == white && !watch;
        boolean past = back > 0;
        in.println("marks");
        String[] found = await("marks ").substring(6).split(" ");
        runOnUiThread(() -> {
            fen = parts[0];
            legal = Arrays.asList(parts[1].split(" "));
            busy = !mine && !over && !past;
            marks = showMarks ? found : new String[0];
            board.selected = -1;
            board.invalidate();
            status.setText(past ? "Review: " + back + " back" : over ? parts[2] : mine ? "Your move" + (parts[2].equals("check") ? " (check)" : "") : "The fly is thinking...");
        });
        if (!mine && !over && !past) {
            in.println("go movetime " + times[time]);
            String best = await("bestmove").split(" ")[1];
            shine();
            moves.add(best);
            refresh();
        }
    }

    private void send(Runnable change) {
        busy = true;
        worker.execute(() -> {
            change.run();
            try {
                refresh();
            } catch (IOException e) {
                fail(e);
            }
        });
    }

    private void restart() {
        if (!busy) send(() -> { moves.clear(); back = 0; });
    }

    private void undo() {
        if (busy || back > 0) return;
        send(() -> {
            for (int i = 0; i < 2 && moves.size() > (white ? 0 : 1); i++) moves.remove(moves.size() - 1);
        });
    }

    @Override
    protected void onDestroy() {
        if (process != null) process.destroy();
        worker.shutdownNow();
        super.onDestroy();
    }

    private class Board extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int selected = -1;

        Board(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int side = Math.min(MeasureSpec.getSize(w), getResources().getDisplayMetrics().heightPixels * 6 / 10);
            setMeasuredDimension(MeasureSpec.getSize(w), side);
        }

        private int square(int column, int row) {
            return white ? (7 - row) * 8 + column : row * 8 + 7 - column;
        }

        private String name(int square) {
            return "" + (char) ('a' + square % 8) + (char) ('1' + square / 8);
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

        @Override
        protected void onDraw(Canvas canvas) {
            float size = getHeight() / 8f, left = (getWidth() - getHeight()) / 2f;
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size * 0.78f);
            for (int row = 0; row < 8; row++) {
                for (int column = 0; column < 8; column++) {
                    int s = square(column, row);
                    float x = left + column * size, y = row * size;
                    boolean target = selected >= 0 && (legal.contains(name(selected) + name(s)) || legal.contains(name(selected) + name(s) + "q"));
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(s == selected ? 0xffa8862f : (row + column) % 2 == 0 ? 0xff8d7b6c : 0xff4a3b33);
                    canvas.drawRect(x, y, x + size, y + size, paint);
                    if (target) {
                        paint.setColor(0xaae6a23c);
                        canvas.drawCircle(x + size / 2, y + size / 2, size * 0.16f, paint);
                    }
                    char p = piece(s);
                    if (p == ' ') continue;
                    String glyph = "\u265a\u265b\u265c\u265d\u265e\u265f".charAt("kqrbnp".indexOf(Character.toLowerCase(p))) + "\ufe0e";
                    paint.setColor(Character.isUpperCase(p) ? 0xfff5efe6 : 0xff0b0b0b);
                    canvas.drawText(glyph, x + size / 2, y + size * 0.78f, paint);
                }
            }
            int[] used = new int[64];
            int[] colours = {0xffd32f2f, 0xffef6c00, 0xff7b1fa2, 0xfff9a825, 0xff1565c0, 0xff546e7a, 0xff2e7d32, 0xff00838f, 0xff6d4c41, 0, 0xffff1744};
            String[] letters = {"A", "U", "P", "+", "I", "B", "F", "D", "T", "", "M"};
            for (String mark : marks) {
                if (mark.isEmpty()) continue;
                int kind = Integer.parseInt(mark.split(",")[0]), s = Integer.parseInt(mark.split(",")[1]);
                for (int cell = 0; cell < 64; cell++) {
                    if (square(cell % 8, cell / 8) != s) continue;
                    float x = left + cell % 8 * size + size * (0.14f + 0.22f * (used[s] % 4)), y = cell / 8 * size + size * (0.86f - 0.22f * (used[s] / 4));
                    used[s]++;
                    paint.setColor(colours[kind]);
                    canvas.drawCircle(x, y, size * 0.12f, paint);
                    paint.setColor(0xffffffff);
                    paint.setTextSize(size * 0.18f);
                    canvas.drawText(letters[kind], x, y + size * 0.065f, paint);
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() != MotionEvent.ACTION_DOWN || busy || back > 0) return true;
            float size = getHeight() / 8f;
            int column = (int) Math.floor((event.getX() - (getWidth() - getHeight()) / 2f) / size), row = (int) (event.getY() / size);
            if (column < 0 || column > 7 || row < 0 || row > 7) return true;
            int s = square(column, row);
            if (selected >= 0) {
                String move = name(selected) + name(s);
                if (legal.contains(move + "q")) move += "q";
                if (legal.contains(move)) {
                    String chosen = move;
                    send(() -> moves.add(chosen));
                    return true;
                }
            }
            selected = s;
            invalidate();
            return true;
        }
    }

    private static class Glow extends View {
        private final Paint paint = new Paint();
        private String[] values = new String[0];

        Glow(Context context) {
            super(context);
        }

        void show(String[] next) {
            values = next;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cell = Math.min(getWidth() / 64f, getHeight() / 40f), left = (getWidth() - cell * 64) / 2;
            for (int i = 1; i < values.length; i++) {
                int v = Integer.parseInt(values[i]);
                if (v == 0) continue;
                paint.setColor(0xff000000 | Math.min(255, v * 3) << 16 | Math.max(0, Math.min(255, v * 3 - 255)) << 8 | Math.max(40, v * 3 - 510));
                float x = left + (i - 1) % 64 * cell, y = (i - 1) / 64 * cell;
                canvas.drawRect(x, y, x + cell, y + cell, paint);
            }
        }
    }
}
