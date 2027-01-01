package kr.local.gemma;

import android.content.Context;
import android.util.Log;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class ServingLog {
    private static final int LIMIT = 128 * 1024;
    static volatile long started;
    private static int active, success, failed;
    private static long elapsed;

    static synchronized void reset() {
        started = android.os.SystemClock.elapsedRealtime();
        active = success = failed = 0;
        elapsed = 0;
    }
    static synchronized void begin() { active++; }
    static synchronized void finish(boolean ok, long ms) {
        active--;
        if (ok) { success++; elapsed += ms; } else failed++;
    }
    static synchronized String summary() {
        long seconds = Server.active ? (android.os.SystemClock.elapsedRealtime() - started) / 1000 : 0;
        return String.format(Locale.US,
            "가용 RAM %d MiB    실행 %d분 %02d초\n생성 중 %d    성공 %d    실패 %d\n평균 생성 시간 %s",
            Server.ram(), seconds / 60, seconds % 60, active, success, failed,
            success == 0 ? "—" : String.format(Locale.US, "%.2f초", elapsed / (1000.0 * success)));
    }
    static synchronized void record(Context context, String event) {
        File file = new File(context.getFilesDir(), "serving.log");
        File previous = new File(context.getFilesDir(), "serving.previous.log");
        if (file.length() >= LIMIT && !file.renameTo(previous)) {
            Log.w("GemmaLocal", "Serving log rotation failed");
            return;
        }
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            String time = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date());
            out.write((time + "  " + event + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w("GemmaLocal", "Serving log write failed", e);
        }
    }
    static synchronized String recent(Context context) {
        ArrayDeque<String> lines = new ArrayDeque<>();
        for (String name : new String[]{"serving.previous.log", "serving.log"}) {
            File file = new File(context.getFilesDir(), name);
            if (!file.isFile()) continue;
            try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (lines.size() == 60) lines.removeFirst();
                    lines.addLast(line);
                }
            } catch (IOException e) { return "로그를 읽을 수 없습니다."; }
        }
        return lines.isEmpty() ? "아직 기록이 없습니다." : String.join("\n", lines);
    }
}
