package kr.local.gemma;
import static java.nio.charset.StandardCharsets.UTF_8;

import android.app.*;
import android.content.Intent;
import android.net.*;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
public class Server extends Service {
  static volatile boolean active, ready;
  static volatile String status = "시작 대기", address = "", timing = "";
  static native void load(String path, String cache, int ctx, boolean mtp, boolean cpu);
  static native void unload();
  static native byte[] infer(byte[][] input, int max, float temp, int topK, float topP,
      boolean seeded, int seed, double[] measurements, Client sink);
  static long ram() {
    try (BufferedReader r = new BufferedReader(new FileReader("/proc/meminfo"))) {
      String l;
      while ((l = r.readLine()) != null)
        if (l.startsWith("MemAvailable:"))
          return Long.parseLong(l.split("\\s+")[1]) / 1024;
    } catch (Exception ignored) {
    }
    return -1;
  }
  final Object gate = new Object();
  final List<ServerSocket> servers = new CopyOnWriteArrayList<>();
  final ExecutorService workers =
      new ThreadPoolExecutor(0, 6, 10, TimeUnit.SECONDS, new SynchronousQueue<>());
  volatile boolean stopping;
  Sampling defaults;
  int ctx;
  boolean mtp;
  public IBinder onBind(Intent i) {
    return null;
  }
  public int onStartCommand(Intent i, int flags, int id) {
    if (active) {
      stopSelf();
      return START_NOT_STICKY;
    }
    ServingLog.reset();
    active = true;
    status = Models.selected(this).backend() + " 모델 로딩 중";
    timing = "";
    address = "";
    NotificationManager nm = getSystemService(NotificationManager.class);
    nm.createNotificationChannel(new NotificationChannel("run", "모델 서버", 2));
    PendingIntent pi = PendingIntent.getActivity(
        this, 0, new Intent(this, Main.class), PendingIntent.FLAG_IMMUTABLE);
    startForeground(1,
        new Notification.Builder(this, "run")
            .setContentTitle("Gemma Local")
            .setContentText(Models.selected(this).backend() + " 서버 실행 중 • 탭하여 관리")
            .setContentIntent(pi)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build());
    ctx = i.getIntExtra("ctx", 24000);
    mtp = Models.selected(this).supportsMtp() && i.getBooleanExtra("mtp", true);
    defaults = Sampling.parse(
        i.getStringExtra("sampling") == null ? Sampling.DEFAULTS : i.getStringExtra("sampling"));
    ServingLog.record(
        this, "START " + Models.selected(this).title() + " ctx=" + ctx + " mtp=" + mtp);
    new Thread(() -> {
      int low = 0;
      while (!stopping) {
        long m = ram();
        low = m >= 0 && m < 1400 ? low + 1 : 0;
        if (m >= 0 && (m < 1200 || low >= 5)) {
          ServingLog.record(this, "LOW_MEMORY available=" + m + " MiB");
          status = "메모리 부족으로 중지";
          stopSelf();
          try {
            Thread.sleep(2500);
          } catch (Exception ignored) {
          }
          if (active && ram() < 1400)
            android.os.Process.killProcess(android.os.Process.myPid());
          break;
        }
        try {
          Thread.sleep(100);
        } catch (Exception ignored) {
        }
      }
    }).start();
    new Thread(() -> {
      try {
        synchronized (gate) {
          if (stopping)
            return;
          bind("127.0.0.1", 32);
          if (i.getBooleanExtra("lan", true))
            wifi();
          System.loadLibrary("litert-lm");
          System.loadLibrary("bridge");
          load(Models.selected(this).file(this).getAbsolutePath(), getCacheDir().getAbsolutePath(),
              ctx, mtp, Models.selected(this).cpu());
          infer(new byte[][] {null, null, null,
                    "{\"role\":\"user\",\"content\":\"안녕\"}".getBytes(UTF_8)},
              1, 0, 40, 1, false, 0, null, null);
          if (stopping)
            return;
          status = "실행 중   ·   " + ctx + "   ·   MTP " + (mtp ? "ON" : "OFF");
          ready = true;
          ServingLog.record(this, "READY");
        }
      } catch (Throwable e) {
        error(e);
        stopSelf();
      }
    }).start();
    return START_NOT_STICKY;
  }
  void error(Throwable e) {
    ServingLog.record(this, "START_FAILED " + e.getClass().getSimpleName());
    status = "시작 실패  " + e;
    android.util.Log.e("GemmaLocal", status, e);
  }
  public void onDestroy() {
    stopping = true;
    ready = false;
    ServingLog.record(this, "STOP");
    for (ServerSocket s : servers) try {
        s.close();
      } catch (Exception ignored) {
      }
    workers.shutdownNow();
  new Thread(()->{synchronized(gate){
   try{unload();
  }
  catch (Throwable ignored) {
  }
  if (!status.startsWith("시작 실패") && !status.startsWith("메모리"))
    status = "중지됨";
  active = false;
}
}).start();
super.onDestroy();
}
void wifi() {
  address = "Wi-Fi 없음 · 연결 후 서버를 다시 시작하세요";
  ConnectivityManager cm = getSystemService(ConnectivityManager.class);
  for (Network n : cm.getAllNetworks()) {
    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
    LinkProperties lp = cm.getLinkProperties(n);
    if (caps == null || lp == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
      continue;
    for (LinkAddress a : lp.getLinkAddresses())
      if (a.getAddress() instanceof Inet4Address && a.getAddress().isSiteLocalAddress()) {
        String ip = a.getAddress().getHostAddress();
        try {
          bind(ip, Math.max(24, a.getPrefixLength()));
          address = "http://" + ip + ":8080/v1";
        } catch (Exception e) {
          address = "LAN 연결 실패 " + e;
        }
        return;
      }
  }
}
void bind(String ip, int prefix) throws IOException {
  ServerSocket ss = new ServerSocket();
  ss.setReuseAddress(true);
  ss.bind(new InetSocketAddress(ip, 8080), 6);
  servers.add(ss);
  new Thread(() -> {
    while (!ss.isClosed()) try {
        Socket s = ss.accept();
        byte[] a = s.getInetAddress().getAddress(), b = ss.getInetAddress().getAddress();
        boolean ok = a.length == 4;
        for (int j = 0; j < prefix && ok; j++)
          if (((a[j / 8] ^ b[j / 8]) & (128 >> (j % 8))) != 0)
            ok = false;
        if (!ok) {
          s.close();
          continue;
        }
        try {
          workers.execute(new Client(this, s, ip));
        } catch (RejectedExecutionException ex) {
          s.close();
        }
      } catch (IOException ex) {
        break;
      }
  }).start();
}
}
