package net.qpsk.t1000el1s;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 受信ログ／Debugログのアプリ内保持。
 *
 * アプリ専用ストレージ（filesDir/logs/）へ1件1レコードで追記し、
 * アプリ再起動後も閲覧できる。件数上限を超えた分は古いものから整理する。
 * レコード区切りは空行。複数行レコード（デコード済み災危通報）も扱える。
 */
final class LogStore {
    static final String RECEPTION = "reception.log";
    static final String DEBUG = "debug.log";
    static final int MAX_RECEPTION_RECORDS = 300;
    static final int MAX_DEBUG_RECORDS = 2000;

    private LogStore() {}

    private static File file(Context ctx, String name) {
        File dir = new File(ctx.getFilesDir(), "logs");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, name);
    }

    static synchronized void append(Context ctx, String name, String record) {
        try {
            File f = file(ctx, name);
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write((record + "\n\n").getBytes(StandardCharsets.UTF_8));
            }
            trim(ctx, name);
        } catch (Exception ignored) {
        }
    }

    /** 上限を超えたら古いレコードから落とす。 */
    private static void trim(Context ctx, String name) {
        int max = RECEPTION.equals(name) ? MAX_RECEPTION_RECORDS : MAX_DEBUG_RECORDS;
        String all = read(ctx, name);
        String[] records = all.split("\n\n");
        int count = 0;
        for (String r : records) if (!r.trim().isEmpty()) count++;
        if (count <= max) return;
        Deque<String> keep = new ArrayDeque<>();
        for (int i = records.length - 1; i >= 0 && keep.size() < max; i--) {
            if (!records[i].trim().isEmpty()) keep.addFirst(records[i]);
        }
        try (FileOutputStream out = new FileOutputStream(file(ctx, name), false)) {
            for (String r : keep) out.write((r + "\n\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    static synchronized String read(Context ctx, String name) {
        File f = file(ctx, name);
        if (!f.exists()) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    /** 受信ログ表示用に新しい順へ並べ替えて返す。 */
    static synchronized String readNewestFirst(Context ctx, String name) {
        String all = read(ctx, name);
        if (all.isEmpty()) return "";
        String[] records = all.split("\n\n");
        StringBuilder sb = new StringBuilder();
        for (int i = records.length - 1; i >= 0; i--) {
            if (!records[i].trim().isEmpty()) sb.append(records[i]).append("\n\n");
        }
        return sb.toString();
    }

    static synchronized void clear(Context ctx, String name) {
        try {
            File f = file(ctx, name);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {
        }
    }
}
