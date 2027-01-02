package kr.local.gemma;
import android.app.AlertDialog;
import android.content.ClipData;
import android.graphics.Typeface;
import android.widget.*;
import android.widget.Toast;

final class ServerDialogs {
  private final Main activity;
  ServerDialogs(Main activity) {
    this.activity = activity;
  }
  void samplingDialog() {
    String[] values =
        activity.getPreferences(0).getString("sampling", Sampling.DEFAULTS).split(",", -1);
    String[] labels = {"Temperature (0 = Greedy)", "Top-K", "Top-P (0~1)", "Seed (선택)",
        "기본 최대 출력 (1~2,048)"};
    LinearLayout form = new LinearLayout(activity);
    form.setOrientation(1);
    form.setPadding(activity.dp(20), 0, activity.dp(20), 0);
    EditText[] fields = new EditText[values.length];
    for (int i = 0; i < fields.length; i++) {
      TextView label = new TextView(activity);
      label.setText(labels[i]);
      form.addView(label);
      EditText field = new EditText(activity);
      field.setSingleLine();
      field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
          | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
          | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
      field.setText(values[i]);
      form.addView(field);
      fields[i] = field;
    }
    ScrollView scroller = new ScrollView(activity);
    scroller.addView(form);
    AlertDialog dialog = new AlertDialog.Builder(activity)
                             .setTitle("생성 옵션")
                             .setView(scroller)
                             .setNegativeButton("취소", null)
                             .setPositiveButton("저장", null)
                             .create();
    dialog.show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String[] entered = new String[fields.length];
      for (int i = 0; i < fields.length; i++) entered[i] = fields[i].getText().toString().trim();
      try {
        Sampling.parse(String.join(",", entered));
        activity.getPreferences(0).edit().putString("sampling", String.join(",", entered)).apply();
        dialog.dismiss();
      } catch (IllegalArgumentException ex) {
        Toast.makeText(activity, ex.getMessage(), Toast.LENGTH_LONG).show();
      }
    });
  }
  void showMonitor() {
    LinearLayout content = new LinearLayout(activity);
    content.setOrientation(1);
    content.setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12));
    content.setBackgroundColor(0xff101b27);
    TextView metrics = new TextView(activity);
    metrics.setTextSize(15);
    metrics.setTextColor(0xffeaf3ff);
    metrics.setLineSpacing(activity.dp(4), 1);
    TextView performance = new TextView(activity);
    performance.setTextSize(15);
    performance.setTextColor(0xff90efd4);
    performance.setLineSpacing(activity.dp(5), 1);
    performance.setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12));
    performance.setBackground(activity.surface(0xff193439, 12));
    content.addView(metrics);
    content.addView(performance);
    TextView heading = new TextView(activity);
    heading.setText("최근 로그");
    heading.setTextSize(16);
    heading.setPadding(0, activity.dp(16), 0, activity.dp(8));
    content.addView(heading);
    ScrollView history = new ScrollView(activity);
    TextView log = new TextView(activity);
    log.setTypeface(Typeface.MONOSPACE);
    log.setTextIsSelectable(true);
    log.setTextSize(13);
    log.setLineSpacing(activity.dp(3), 1);
    log.setTextColor(0xffc6d5e6);
    history.addView(log);
    content.addView(history);
    ScrollView pane = new ScrollView(activity);
    pane.addView(content);
    AlertDialog dialog =
        new AlertDialog.Builder(activity)
            .setTitle("서빙 모니터")
            .setView(pane)
            .setNeutralButton("로그 복사",
                (d, w)
                    -> activity.getSystemService(android.content.ClipboardManager.class)
                        .setPrimaryClip(
                            ClipData.newPlainText("Gemma Local", ServingLog.recent(activity))))
            .setPositiveButton("닫기", null)
            .create();
    Runnable tick = new Runnable() {
      public void run() {
        if (!dialog.isShowing())
          return;
        metrics.setText(Server.status + "\n" + ServingLog.summary() + "\n"
            + ServingLog.resources(activity) + "\n");
        performance.setText(ServingLog.requestMetrics);
        String recent = ServingLog.recent(activity);
        if (!recent.contentEquals(log.getText())) {
          log.setText(recent);
        }
        activity.h.postDelayed(this, 1000);
      }
    };
    dialog.setOnDismissListener(d -> activity.h.removeCallbacks(tick));
    dialog.show();
    tick.run();
  }
}
