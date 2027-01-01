package io.github.flyfish.engine;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.function.IntConsumer;

final class Ui {
    static final int BACK = 0xff14161a, CARD = 0xff1f2329, CHIP = 0xff2b3038, ACCENT = 0xffe6a23c, TEXT = 0xffeef0f3, MUTED = 0xff8d949e;

    interface Flag {
        void set(boolean on);
    }

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout row(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    static LinearLayout column(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    static TextView text(Context context, int size, int colour) {
        TextView view = new TextView(context);
        view.setTextSize(size);
        view.setTextColor(colour);
        return view;
    }

    static GradientDrawable round(Context context, int colour) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(dp(context, 12));
        return shape;
    }

    static TextView chip(Context context, String label, boolean selected) {
        TextView view = text(context, 14, selected ? BACK : TEXT);
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setBackground(round(context, selected ? ACCENT : CHIP));
        view.setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8));
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-2, -2);
        space.setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3));
        view.setLayoutParams(space);
        return view;
    }

    static LinearLayout.LayoutParams spaced(Context context, int width, int weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, -2, weight);
        params.setMargins(dp(context, 3), dp(context, 4), dp(context, 3), dp(context, 4));
        return params;
    }

    static View icon(Context context, String glyph, String label, Runnable action) {
        LinearLayout view = column(context);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6));
        TextView top = text(context, 22, TEXT), bottom = text(context, 11, MUTED);
        top.setText(glyph);
        bottom.setText(label);
        top.setGravity(Gravity.CENTER);
        bottom.setGravity(Gravity.CENTER);
        view.addView(top);
        view.addView(bottom);
        view.setClickable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    static final class Sheet {
        private final Context context;
        private final Dialog dialog;
        private final LinearLayout body;

        Sheet(Context context, String title) {
            this.context = context;
            dialog = new Dialog(context);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            body = column(context);
            body.setBackground(round(context, CARD));
            body.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 16));
            TextView head = text(context, 20, TEXT);
            head.setText(title);
            body.addView(head);
            ScrollView scroll = new ScrollView(context);
            scroll.addView(body);
            dialog.setContentView(scroll);
        }

        void choose(String label, String[] options, int selected, IntConsumer pick) {
            TextView name = text(context, 13, MUTED);
            name.setText(label);
            name.setPadding(0, dp(context, 10), 0, dp(context, 2));
            body.addView(name);
            LinearLayout line = row(context);
            for (int i = 0; i < options.length; i++) {
                int index = i;
                TextView chip = chip(context, options[i], i == selected);
                chip.setOnClickListener(v -> {
                    pick.accept(index);
                    for (int j = 0; j < line.getChildCount(); j++) {
                        TextView other = (TextView) line.getChildAt(j);
                        other.setTextColor(j == index ? BACK : TEXT);
                        other.setBackground(round(context, j == index ? ACCENT : CHIP));
                    }
                });
                line.addView(chip, spaced(context, 0, 1));
            }
            body.addView(line);
        }

        void toggle(String label, boolean value, Flag change) {
            Switch view = new Switch(context);
            view.setText(label);
            view.setTextColor(TEXT);
            view.setChecked(value);
            view.setPadding(0, dp(context, 8), 0, dp(context, 8));
            view.setOnCheckedChangeListener((v, on) -> change.set(on));
            body.addView(view);
        }

        void button(String label, Runnable action) {
            TextView view = chip(context, label, false);
            view.setOnClickListener(v -> {
                dialog.dismiss();
                action.run();
            });
            body.addView(view, spaced(context, -1, 0));
        }

        void action(String label, Runnable run) {
            button(label, run);
            View last = body.getChildAt(body.getChildCount() - 1);
            last.setBackground(round(context, ACCENT));
            ((TextView) last).setTextColor(BACK);
        }

        void closing(Runnable run) {
            dialog.setOnDismissListener(d -> run.run());
        }

        void side() {
            dialog.show();
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(new ColorDrawable(CARD));
            window.setGravity(Gravity.LEFT);
            window.setLayout(context.getResources().getDisplayMetrics().widthPixels * 78 / 100, -1);
        }

        void show() {
            dialog.show();
            Window window = dialog.getWindow();
            window.setBackgroundDrawable(new ColorDrawable(0));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(-1, -2);
        }
    }
}
