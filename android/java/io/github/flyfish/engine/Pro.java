package io.github.flyfish.engine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.media.ToneGenerator;
import android.net.Uri;
import android.speech.tts.TextToSpeech;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class Pro {
    static final int[] ARROWS = {0xcc1e88e5, 0xcc43a047, 0xcce53935, 0xccfb8c00};
    static final String[] EVENTS = {"move", "capture", "check", "mate", "castle", "enpassant"};
    final MainActivity m;
    final Set<Integer> highlights = new HashSet<>();
    final HashMap<Integer, String> comments = new HashMap<>(), better = new HashMap<>();
    final List<String> variations = new ArrayList<>();
    String queued = "", top = "", mates = "", previous = "";
    List<String> drill;
    Bitmap boardImage, background;
    private TextToSpeech voice;
    private boolean playing;

    Pro(MainActivity m) {
        this.m = m;
        boardImage = image("board.img");
        background = image("back.img");
        voice = new TextToSpeech(m, status -> {
            if (status == TextToSpeech.SUCCESS) voice.setLanguage(Locale.US);
        });
    }

    boolean on(String key) {
        return m.saved.getBoolean("p_" + key, key.equals("enlarge"));
    }

    void set(String key, boolean value) {
        m.saved.edit().putBoolean("p_" + key, value).apply();
    }

    int number(String key) {
        return m.saved.getInt("p_" + key, 0);
    }

    void set(String key, int value) {
        m.saved.edit().putInt("p_" + key, value).apply();
    }

    void clear() {
        highlights.clear();
        comments.clear();
        better.clear();
        variations.clear();
        queued = top = mates = "";
        drill = null;
    }

    String go(long time) {
        int strength = number("strength");
        if (strength == 1) return "go nodes 1";
        if (strength == 2) return "go nodes 4";
        int nodes = number("nodes");
        return nodes == 0 ? "go movetime " + time : "go nodes " + (nodes == 1 ? 10 : 100) + " movetime " + time;
    }

    int guard(int level) {
        int strength = number("strength");
        return strength == 1 ? 0 : strength == 2 ? 2 : level;
    }

    private File file(String name) {
        return new File(m.getFilesDir(), name);
    }

    private Bitmap image(String name) {
        return file(name).exists() ? BitmapFactory.decodeFile(file(name).getPath()) : null;
    }

    void pick(int code, String type) {
        m.startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE), code);
    }

    private static void copy(InputStream in, File target) throws IOException {
        try (FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        }
    }

    void result(int code, int result, Intent data) {
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try (InputStream in = m.getContentResolver().openInputStream(uri)) {
            if (code == 1 || code == 2) {
                copy(in, file(code == 1 ? "back.img" : "board.img"));
                if (code == 1) background = image("back.img");
                else boardImage = image("board.img");
            } else if (code == 3) {
                ZipInputStream zip = new ZipInputStream(in);
                int found = 0;
                for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                    String name = new File(e.getName()).getName();
                    if (name.matches("[wb][KQRBNP]\\.png")) {
                        copy(zip, file("set_" + name.charAt(0) + Character.toLowerCase(name.charAt(1))));
                        found++;
                    }
                }
                Pieces.reset();
                m.toast(found + " of 12 pieces imported");
            } else if (code == 4) {
                ByteArrayOutputStream text = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0 && text.size() < 200000; ) text.write(buffer, 0, n);
                m.importText(text.toString("UTF-8"));
            } else if (code >= 10 && code < 10 + EVENTS.length) {
                copy(in, file("sound_" + EVENTS[code - 10]));
                m.toast("Sound saved");
            }
        } catch (IOException e) {
            m.toast("Could not read that file");
        }
        m.apply();
    }

    void sound(int event, String san) {
        if (on("speak") && voice != null && !san.isEmpty()) {
            String words = san.replace("O-O-O", "castles long").replace("O-O", "castles short").replace("x", " takes ")
                    .replace("+", " check").replace("#", " checkmate").replace("N", "knight ").replace("B", "bishop ")
                    .replace("R", "rook ").replace("Q", "queen ").replace("K", "king ");
            voice.speak(words, TextToSpeech.QUEUE_FLUSH, null, "move");
        }
        if (!m.sound) return;
        File custom = file("sound_" + EVENTS[event]);
        if (custom.exists()) {
            try (FileInputStream in = new FileInputStream(custom)) {
                MediaPlayer player = new MediaPlayer();
                player.setDataSource(in.getFD());
                player.prepare();
                player.setOnCompletionListener(MediaPlayer::release);
                player.start();
                return;
            } catch (IOException ignored) {
            }
        }
        int[] tones = {ToneGenerator.TONE_PROP_BEEP, ToneGenerator.TONE_PROP_BEEP2, ToneGenerator.TONE_PROP_ACK,
                ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, ToneGenerator.TONE_PROP_PROMPT, ToneGenerator.TONE_PROP_NACK};
        m.tone.startTone(tones[event], event == 3 ? 300 : 60);
    }

    void branch(int at) {
        if (at >= m.moves.size()) return;
        String line = at + "|" + android.text.TextUtils.join(" ", m.moves);
        if (!variations.contains(line)) variations.add(line);
    }

    private void showVariations() {
        if (variations.isEmpty()) {
            m.toast("No variations yet. Go back and play another move.");
            return;
        }
        String[] names = new String[variations.size()];
        for (int i = 0; i < names.length; i++) {
            String[] f = variations.get(i).split("\\|");
            String[] moves = f[1].split(" ");
            int from = Integer.parseInt(f[0]);
            names[i] = "Move " + (from / 2 + 1) + ": " + android.text.TextUtils.join(" ", Arrays.asList(moves).subList(from, Math.min(moves.length, from + 5)));
        }
        new AlertDialog.Builder(m).setTitle("Variations").setItems(names, (d, i) -> {
            String[] f = variations.get(i).split("\\|");
            branch(Integer.parseInt(f[0]));
            m.moves.clear();
            m.moves.addAll(Arrays.asList(f[1].split(" ")));
            m.at = Integer.parseInt(f[0]) + 1;
            m.changed();
        }).show();
    }

    private void comment() {
        EditText input = new EditText(m);
        input.setText(comments.get(m.at));
        new AlertDialog.Builder(m).setTitle("Comment").setView(input).setPositiveButton("Save", (d, w) -> {
            comments.put(m.at, input.getText().toString().replace("{", "(").replace("}", ")"));
            m.changed();
        }).setNegativeButton("Cancel", null).show();
    }

    private void autoplay() {
        playing = !playing;
        if (!playing) return;
        if (m.at >= m.moves.size()) m.jump(0);
        m.board.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!playing || m.at >= m.moves.size()) {
                    playing = false;
                    return;
                }
                m.jump(m.at + 1);
                m.board.postDelayed(this, new int[] {1000, 2000, 500}[number("autoplay")]);
            }
        }, 300);
    }

    private static double win(int cp) {
        return 100 / (1 + Math.exp(-0.00368 * Math.max(-2000, Math.min(2000, cp))));
    }

    private void report() {
        double[] total = new double[2];
        int[] count = new int[2];
        int[][] marks = new int[2][3];
        for (int i = 1; i <= m.moves.size(); i++) {
            Integer a = m.evals.get(i - 1), b = m.evals.get(i);
            if (a == null || b == null) continue;
            int side = (i - 1) % 2;
            double drop = Math.max(0, (win(a) - win(b)) * (side == 0 ? 1 : -1));
            total[side] += Math.max(0, Math.min(100, 103.17 * Math.exp(-0.04354 * drop) - 3.17));
            count[side]++;
            String label = m.labels.get(i);
            if ("??".equals(label)) marks[side][0]++;
            if ("?".equals(label)) marks[side][1]++;
            if ("!".equals(label)) marks[side][2]++;
        }
        if (count[0] == 0) {
            m.toast("Analyse the game first");
            return;
        }
        StringBuilder text = new StringBuilder("The fly's own estimate, not Stockfish.\n");
        for (int s = 0; s < 2; s++) {
            text.append(s == 0 ? "\nWhite" : "\nBlack").append(String.format(Locale.US, ": accuracy %.1f%%\nBlunders %d, mistakes %d, good moves %d\n",
                    total[s] / Math.max(1, count[s]), marks[s][0], marks[s][1], marks[s][2]));
        }
        Extras.message(m, "Game report", text.toString());
    }

    String explain(int ply) {
        String label = m.labels.get(ply), note = comments.get(ply), best = better.get(ply);
        StringBuilder text = new StringBuilder();
        if ("??".equals(label) || "?".equals(label)) {
            text.append("??".equals(label) ? "Blunder: a big part of the advantage was lost." : "Mistake: the position got worse.");
            if (best != null && !best.isEmpty()) text.append(" The fly preferred ").append(best).append('.');
        } else if ("!".equals(label)) {
            text.append("Good move: it matched the fly and improved the position.");
        }
        if (note != null && !note.isEmpty()) text.append(text.length() > 0 ? "\n" : "").append("\u201c").append(note).append("\u201d");
        return text.toString();
    }

    private void repertoire() {
        String all = m.saved.getString("repertoire", "");
        List<String> lines = new ArrayList<>(all.isEmpty() ? new ArrayList<>() : Arrays.asList(all.split("\n")));
        List<String> names = new ArrayList<>();
        names.add("Add the current line");
        for (String line : lines) names.add("Practise: " + Extras.opening(Arrays.asList(line.split(" "))) + " (" + line.split(" ").length + " plies)");
        new AlertDialog.Builder(m).setTitle("Repertoire").setItems(names.toArray(new String[0]), (d, i) -> {
            if (i == 0) {
                if (m.moves.isEmpty()) return;
                lines.add(android.text.TextUtils.join(" ", m.moves.subList(0, m.at)));
                m.saved.edit().putString("repertoire", android.text.TextUtils.join("\n", lines)).apply();
                m.toast("Added");
            } else {
                List<String> line = Arrays.asList(lines.get(i - 1).split(" "));
                m.mode = 1;
                m.restart();
                drill = line;
                m.toast("Play the line from memory");
            }
        }).show();
    }

    boolean drills(String move) {
        if (drill == null || m.at >= drill.size()) return true;
        if (!drill.get(m.at).equals(move)) {
            m.toast("Not in your repertoire");
            return false;
        }
        if (m.at + 1 == drill.size()) m.toast("Line complete!");
        return true;
    }

    void autoBackup() {
        try (FileOutputStream out = new FileOutputStream(new File(m.getExternalFilesDir(null), "backup.json"))) {
            out.write(new org.json.JSONObject(m.saved.getAll()).toString().getBytes("UTF-8"));
        } catch (IOException ignored) {
        }
    }

    private void restoreAuto() {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(new File(m.getExternalFilesDir(null), "backup.json")), "UTF-8"))) {
            Extras.restore(m, in.readLine());
        } catch (IOException e) {
            m.toast("No automatic backup yet");
        }
    }

    void tools() {
        String[] names = {"Game report and accuracy", "Variations", "Comment this move", "Delete moves from here", "Autoplay on or off",
                "Open PGN file", "Opening repertoire", "Restore automatic backup"};
        new AlertDialog.Builder(m).setTitle("Review and files").setItems(names, (d, i) -> {
            if (i == 0) report();
            if (i == 1) showVariations();
            if (i == 2) comment();
            if (i == 3) {
                while (m.moves.size() > m.at) m.moves.remove(m.moves.size() - 1);
                m.changed();
            }
            if (i == 4) autoplay();
            if (i == 5) pick(4, "*/*");
            if (i == 6) repertoire();
            if (i == 7) restoreAuto();
        }).show();
    }

    private void choose(LinearLayout card, String title, String key, String... options) {
        TextView chip = Ui.chip(m, title + ": " + options[number(key) % options.length], false);
        chip.setOnClickListener(v -> {
            int next = (number(key) + 1) % options.length;
            set(key, next);
            chip.setText(title + ": " + options[next]);
        });
        card.addView(chip, Ui.spaced(m, -1, 0));
    }

    private void button(LinearLayout card, String title, Runnable action) {
        TextView chip = Ui.chip(m, title, false);
        chip.setOnClickListener(v -> action.run());
        card.addView(chip, Ui.spaced(m, -1, 0));
    }

    private void flag(LinearLayout card, String title, String key) {
        Screens.toggle(m, card, title, on(key), value -> set(key, value));
    }

    void settings(LinearLayout body) {
        LinearLayout board = Screens.card(m, body, "Board extras");
        flag(board, "Premove while the fly thinks", "premove");
        flag(board, "Enlarge piece on drag", "enlarge");
        choose(board, "Arrow colour", "arrow", "Blue", "Green", "Red", "Orange");
        button(board, "Background picture", () -> pick(1, "image/*"));
        button(board, "Board picture", () -> pick(2, "image/*"));
        button(board, "Import piece set (zip of wK.png to bP.png)", () -> pick(3, "*/*"));
        button(board, "Remove my pictures", () -> {
            file("back.img").delete();
            file("board.img").delete();
            background = boardImage = null;
            m.apply();
        });
        LinearLayout sounds = Screens.card(m, body, "Sound extras");
        flag(sounds, "Speak the moves", "speak");
        button(sounds, "Custom sound", () -> new AlertDialog.Builder(m).setItems(EVENTS, (d, i) -> pick(10 + i, "audio/*")).show());
        button(sounds, "Reset sounds", () -> {
            for (String event : EVENTS) file("sound_" + event).delete();
        });
        LinearLayout engine = Screens.card(m, body, "Search");
        choose(engine, "Engine lines", "lines", "1", "3");
        flag(engine, "Engine arrows", "arrows");
        flag(engine, "Mate threat arrows", "mates");
        choose(engine, "Node limit (depth)", "nodes", "Off", "10", "100");
        choose(engine, "Strength (not Elo rated)", "strength", "Full", "Beginner", "Casual");
        choose(engine, "Autoplay speed", "autoplay", "1 s", "2 s", "0.5 s");
    }
}
