package io.github.flyfish.engine;

import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Random;
import java.util.function.IntConsumer;

final class Screens {
    private static LinearLayout page(MainActivity m, Dialog dialog, String title) {
        LinearLayout root = Ui.column(m);
        root.setBackgroundColor(Ui.BACK);
        root.setFitsSystemWindows(true);
        TextView head = Ui.text(m, 20, Ui.TEXT);
        head.setText("\u2039   " + title);
        head.setPadding(Ui.dp(m, 18), Ui.dp(m, 16), Ui.dp(m, 18), Ui.dp(m, 12));
        head.setOnClickListener(v -> dialog.dismiss());
        root.addView(head);
        ScrollView scroll = new ScrollView(m);
        LinearLayout body = Ui.column(m);
        body.setPadding(Ui.dp(m, 12), 0, Ui.dp(m, 12), Ui.dp(m, 20));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        dialog.setContentView(root);
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Ui.BACK));
        window.setLayout(-1, -1);
        return body;
    }

    private static Dialog create(MainActivity m) {
        Dialog dialog = new Dialog(m, android.R.style.Theme_Material_NoActionBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dialog;
    }

    static LinearLayout card(MainActivity m, LinearLayout body, String title) {
        TextView head = Ui.text(m, 13, Ui.ACCENT);
        head.setText(title);
        head.setPadding(Ui.dp(m, 6), Ui.dp(m, 14), 0, Ui.dp(m, 6));
        body.addView(head);
        LinearLayout card = Ui.column(m);
        card.setBackground(Ui.round(m, Ui.CARD));
        card.setPadding(Ui.dp(m, 14), Ui.dp(m, 6), Ui.dp(m, 14), Ui.dp(m, 10));
        body.addView(card);
        return card;
    }

    static void toggle(MainActivity m, LinearLayout card, String title, boolean value, Ui.Flag change) {
        Switch view = new Switch(m);
        view.setText(title);
        view.setTextColor(Ui.TEXT);
        view.setTextSize(15);
        view.setChecked(value);
        view.setPadding(0, Ui.dp(m, 11), 0, Ui.dp(m, 11));
        view.setOnCheckedChangeListener((v, on) -> change.set(on));
        card.addView(view);
    }

    private static void label(MainActivity m, LinearLayout card, String text) {
        TextView view = Ui.text(m, 13, Ui.MUTED);
        view.setText(text);
        view.setPadding(0, Ui.dp(m, 10), 0, Ui.dp(m, 6));
        card.addView(view);
    }

    private interface Painter {
        void paint(Canvas canvas, Paint paint, int index, float side);
    }

    private static void gallery(MainActivity m, LinearLayout card, String[] names, int selected, IntConsumer pick, Painter painter) {
        HorizontalScrollView scroll = new HorizontalScrollView(m);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout line = Ui.row(m);
        int[] chosen = {selected};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            View tile = new View(m) {
                private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

                @Override
                protected void onDraw(Canvas canvas) {
                    float side = getWidth() - Ui.dp(m, 8), edge = Ui.dp(m, 4);
                    canvas.save();
                    canvas.translate(edge, edge);
                    painter.paint(canvas, paint, index, side);
                    canvas.restore();
                    if (chosen[0] == index) {
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setStrokeWidth(Ui.dp(m, 3));
                        paint.setColor(Ui.ACCENT);
                        canvas.drawRoundRect(edge / 2, edge / 2, side + edge * 1.5f, side + edge * 1.5f, edge, edge, paint);
                    }
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(chosen[0] == index ? Ui.ACCENT : Ui.MUTED);
                    paint.setTextSize(Ui.dp(m, 12));
                    paint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(names[index], getWidth() / 2f, side + Ui.dp(m, 24), paint);
                }
            };
            tile.setOnClickListener(v -> {
                chosen[0] = index;
                pick.accept(index);
                for (int j = 0; j < line.getChildCount(); j++) line.getChildAt(j).invalidate();
            });
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(Ui.dp(m, 84), Ui.dp(m, 106));
            size.setMargins(0, 0, Ui.dp(m, 8), 0);
            line.addView(tile, size);
        }
        scroll.addView(line);
        card.addView(scroll);
    }

    private static void squares(Canvas canvas, Paint paint, int theme, float side) {
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 4; i++) {
            paint.setColor(MainActivity.THEMES[theme][(i % 2 + i / 2) % 2]);
            canvas.drawRect(i % 2 * side / 2, i / 2 * side / 2, (i % 2 + 1) * side / 2, (i / 2 + 1) * side / 2, paint);
        }
    }

    static void settings(MainActivity m) {
        Dialog dialog = create(m);
        LinearLayout body = page(m, dialog, "Settings");
        LinearLayout board = card(m, body, "Board and pieces");
        label(m, board, "Board colour");
        gallery(m, board, new String[] {"Wood", "Blue", "Green", "Grey", "Rose", "Sand"}, m.theme, i -> m.theme = i,
                (c, p, i, s) -> squares(c, p, i, s));
        label(m, board, "Pieces");
        gallery(m, board, new String[] {"Classic", "Merida", "Flat"}, m.pieces, i -> {
            m.pieces = i;
            Pieces.style = i;
        }, (c, p, i, s) -> {
            squares(c, p, m.theme, s);
            int keep = Pieces.style;
            Pieces.style = i;
            String show = "KnqN";
            for (int k = 0; k < 4; k++) Pieces.draw(c, p, show.charAt(k), k % 2 * s / 2, k / 2 * s / 2, s / 2);
            Pieces.style = keep;
        });
        label(m, board, "Animation");
        LinearLayout speeds = Ui.row(m);
        String[] names = {"Off", "Fast", "Normal", "Slow"};
        for (int i = 0; i < names.length; i++) {
            int index = i;
            TextView chip = Ui.chip(m, names[i], i == m.speed);
            chip.setOnClickListener(v -> {
                m.speed = index;
                for (int j = 0; j < speeds.getChildCount(); j++) {
                    TextView other = (TextView) speeds.getChildAt(j);
                    other.setTextColor(j == index ? Ui.BACK : Ui.TEXT);
                    other.setBackground(Ui.round(m, j == index ? Ui.ACCENT : Ui.CHIP));
                }
            });
            speeds.addView(chip, Ui.spaced(m, 0, 1));
        }
        board.addView(speeds);
        toggle(m, board, "Coordinates", m.coordinates, on -> m.coordinates = on);
        toggle(m, board, "Legal move dots", m.dots, on -> m.dots = on);
        toggle(m, board, "Last move highlight", m.lastMove, on -> m.lastMove = on);
        LinearLayout play = card(m, body, "Gameplay");
        toggle(m, play, "Auto flip for two players", m.autoFlip, on -> m.autoFlip = on);
        toggle(m, play, "Draw arrows by dragging", m.drawArrows, on -> {
            m.drawArrows = on;
            m.arrows.clear();
        });
        toggle(m, play, "Keep screen on", m.awake, on -> m.awake = on);
        LinearLayout sound = card(m, body, "Sound and vibration");
        toggle(m, sound, "Sounds", m.sound, on -> m.sound = on);
        toggle(m, sound, "Vibration", m.vibrate, on -> m.vibrate = on);
        LinearLayout engine = card(m, body, "Engine and analysis");
        toggle(m, engine, m.hasNetwork ? "NNUE" : "NNUE (not built in)", m.nnue, on -> m.nnue = on);
        toggle(m, engine, "Evaluation bar", m.evalBar, on -> m.evalBar = on);
        toggle(m, engine, "Engine line", m.showLine, on -> m.showLine = on);
        toggle(m, engine, "Board marks", m.showMarks, on -> m.showMarks = on);
        LinearLayout brain = card(m, body, "Fly brain");
        toggle(m, brain, "Show brain", m.brain, on -> m.brain = on);
        toggle(m, brain, "Auto rotate", m.spinning, on -> m.spinning = on);
        m.pro.settings(body);
        dialog.setOnDismissListener(d -> {
            m.apply();
            m.changed();
        });
    }

    static void trainer(MainActivity m) {
        Dialog dialog = create(m);
        LinearLayout body = page(m, dialog, "Coordinates");
        Random random = new Random();
        int[] state = {random.nextInt(64), 0, 0};
        TextView prompt = Ui.text(m, 56, Ui.ACCENT), score = Ui.text(m, 16, Ui.MUTED);
        prompt.setGravity(Gravity.CENTER);
        score.setGravity(Gravity.CENTER);
        Runnable refresh = () -> {
            prompt.setText("" + (char) ('a' + state[0] % 8) + (state[0] / 8 + 1));
            score.setText("Correct " + state[1] + " of " + state[2]);
        };
        View board = new View(m) {
            private final Paint paint = new Paint();

            @Override
            protected void onMeasure(int w, int h) {
                int side = MeasureSpec.getSize(w);
                setMeasuredDimension(side, side);
            }

            @Override
            protected void onDraw(Canvas c) {
                float size = getWidth() / 8f;
                for (int i = 0; i < 64; i++) {
                    paint.setColor(MainActivity.THEMES[m.theme][(i / 8 + i % 8) % 2]);
                    c.drawRect(i % 8 * size, i / 8 * size, (i % 8 + 1) * size, (i / 8 + 1) * size, paint);
                }
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                float size = getWidth() / 8f;
                if (e.getAction() != MotionEvent.ACTION_DOWN) return true;
                if ((7 - (int) (e.getY() / size)) * 8 + (int) (e.getX() / size) == state[0]) state[1]++;
                state[2]++;
                state[0] = random.nextInt(64);
                refresh.run();
                return true;
            }
        };
        refresh.run();
        body.addView(prompt);
        body.addView(board, new LinearLayout.LayoutParams(-1, -2));
        score.setPadding(0, Ui.dp(m, 16), 0, 0);
        body.addView(score);
    }
}
