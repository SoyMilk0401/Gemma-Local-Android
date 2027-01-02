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

  static volatile String requestMetrics = "완료된 요청 없음";
  private static long cpuTime = -1, sampleTime;
  static synchronized String resources(Context context) {
    long now = android.os.SystemClock.elapsedRealtime();
    long currentCpu = android.os.Process.getElapsedCpuTime();
    String cpu = cpuTime < 0 || now <= sampleTime
        ? "—"
        : String.format(Locale.US, "%.1f%%", (currentCpu - cpuTime) * 100.0 / (now - sampleTime));
    cpuTime = currentCpu;
    sampleTime = now;
    android.app.ActivityManager.MemoryInfo ram = new android.app.ActivityManager.MemoryInfo();
    context.getSystemService(android.app.ActivityManager.class).getMemoryInfo(ram);
    String gpu = "읽기 불가";
    try (BufferedReader reader =
             new BufferedReader(new FileReader("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"))) {
      String value = reader.readLine();
      if (value != null && value.matches("\\s*\\d+\\s*%\\s*"))
        gpu = value.trim();
    } catch (IOException | SecurityException ignored) {
    }
    return String.format(Locale.US,
        "앱 CPU %s (코어 1개 기준) · GPU 전체 %s\nRAM 가용 / 전체 %,d / %,d MiB", cpu, gpu,
        ram.availMem / 1048576, ram.totalMem / 1048576);
  }
  private static String number(double value, String format) {
    return value < 0 || !Double.isFinite(value) ? "—" : String.format(Locale.US, format, value);
  }
  static String metrics(double[] v, int context, boolean mtp, byte[] raw, boolean live) {
    String acceptance = mtp ? "—" : "OFF";
    if (mtp && raw != null)
      try {
        org.json.JSONObject stats =
            new org.json.JSONObject(new String(raw, java.nio.charset.StandardCharsets.UTF_8));
        if (!live)
          stats = stats.getJSONObject("executor_stats");
        org.json.JSONObject counters = stats.optJSONObject("metrics");
        if (counters == null)
          counters = stats;
        int drafted = counters.optInt("mtp_num_draft_tokens"),
            accepted = counters.optInt("mtp_num_accepted_tokens");
        if (drafted > 0)
          acceptance = String.format(
              Locale.US, "%.1f%% (%d/%d)", accepted * 100.0 / drafted, accepted, drafted);
      } catch (org.json.JSONException ignored) {
      }
    double used = v[0] >= 0 && v[1] >= 0 ? v[0] + v[1] : -1;
    return "프리필 " + number(v[0], "%.0f") + " tok · " + number(v[2], "%.2f") + " tok/s\n"
        + "디코드 " + number(v[1], "%.0f") + " tok · " + number(v[3], "%.2f") + " tok/s\n"
        + "컨텍스트 " + number(used, "%.0f") + " / " + context + " tok · "
        + number(used < 0 ? -1 : used * 100 / context, "%.1f%%") + "\n"
        + "첫 토큰 " + number(v[4] < 0 ? -1 : v[4] * 1000, "%.0f") + " ms · MTP " + acceptance;
  }
  static synchronized void reset() {
    started = android.os.SystemClock.elapsedRealtime();
    active = success = failed = 0;
    elapsed = 0;
    requestMetrics = "완료된 요청 없음";
  }
  static synchronized void begin() {
    active++;
  }
  static synchronized void finish(boolean ok, long ms) {
    active--;
    if (ok) {
      success++;
      elapsed += ms;
    } else
      failed++;
  }
  static synchronized String summary() {
    long seconds = Server.active ? (android.os.SystemClock.elapsedRealtime() - started) / 1000 : 0;
    return String.format(Locale.US,
        "실행 시간 %d분 %02d초\n생성 중 %d    성공 %d    실패 %d\n평균 생성 시간 %s", seconds / 60,
        seconds % 60, active, success, failed,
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
    for (String name : new String[] {"serving.previous.log", "serving.log"}) {
      File file = new File(context.getFilesDir(), name);
      if (!file.isFile())
        continue;
      try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
        String line;
        while ((line = reader.readLine()) != null) {
          if (lines.size() == 60)
            lines.removeFirst();
          lines.addLast(line);
        }
      } catch (IOException e) {
        return "로그를 읽을 수 없습니다.";
      }
    }
    ArrayList<String> newest = new ArrayList<>(lines);
    Collections.reverse(newest);
    return lines.isEmpty() ? "아직 기록이 없습니다." : String.join("\n\n", newest);
  }
}
