package kr.local.gemma;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;

public class Main extends Activity {
  static volatile boolean copying;
  static volatile String note = "";
  final ServerDialogs dialogs = new ServerDialogs(this);
  LinearLayout box;
  TextView state, detail, addr, title, progressText;
  ProgressBar progress;
  LinearLayout home, manager;
  ScrollView scroll;
  Button manage, sampling;
  Button[] actions = new Button[Models.values().length], erase = new Button[Models.values().length];
  TextView[] info = new TextView[Models.values().length];
  Switch lan, mtp, screen;
  Spinner ctx;
  EditText customContext;
  Button start, pick, chat;
  View blackScreen;
  boolean resumed;
  final Runnable protectScreen = this::showBlackScreen;
  Handler h = new Handler(Looper.getMainLooper());
  int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }
  <T extends View> T add(T v, int height) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height < 0 ? -2 : dp(height));
    p.topMargin = dp(8);
    box.addView(v, p);
    return v;
  }
  TextView label(String s, int n, int color) {
    TextView t = add(new TextView(this), -1);
    t.setText(s);
    t.setTextSize(n);
    t.setTextColor(color);
    t.setTextIsSelectable(true);
    return t;
  }
  android.graphics.drawable.GradientDrawable surface(int color, int radius) {
    android.graphics.drawable.GradientDrawable bg =
        new android.graphics.drawable.GradientDrawable();
    bg.setColor(color);
    bg.setCornerRadius(dp(radius));
    return bg;
  }
  void panel(LinearLayout parent) {
    box = parent;
    LinearLayout group = add(new LinearLayout(this), -1);
    group.setOrientation(LinearLayout.VERTICAL);
    group.setPadding(dp(16), dp(8), dp(16), dp(16));
    group.setBackground(surface(0xff192532, 18));
    box = group;
  }
  void style(Button button, int background, int foreground) {
    android.graphics.drawable.StateListDrawable states =
        new android.graphics.drawable.StateListDrawable();
    states.addState(new int[] {-android.R.attr.state_enabled}, surface(0xff263240, 12));
    states.addState(new int[] {}, surface(background, 12));
    button.setBackgroundTintList(null);
    button.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x44ffffff), states, null));
    button.setTextColor(new android.content.res.ColorStateList(
        new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {0xffa8b5c4, foreground}));
  }
  Button button(String text, View.OnClickListener listener) {
    Button b = add(new Button(this), -1);
    b.setMinHeight(dp(48));
    b.setPadding(dp(10), dp(10), dp(10), dp(10));
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(16);
    style(b, 0xff2a4053, 0xffe1efff);
    b.setOnClickListener(listener);
    return b;
  }
  Switch toggle(String text, boolean enabled) {
    Switch v = add(new Switch(this), -1);
    v.setMinHeight(dp(48));
    v.setSwitchPadding(dp(12));
    v.setText(text);
    v.setChecked(enabled);
    v.setTextSize(16);
    return v;
  }
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    ScrollView sv = scroll = new ScrollView(this);
    sv.setBackgroundColor(0xff0c141e);
    box = new LinearLayout(this);
    box.setOrientation(1);
    sv.addView(box);
    sv.setOnApplyWindowInsetsListener((v, i) -> {
      android.graphics.Insets b =
          i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
      v.setPadding(dp(16) + b.left, b.top + dp(16), dp(16) + b.right, b.bottom + dp(24));
      return i;
    });
    setContentView(sv);
    label("Gemma Local    ·    LiteRT-LM", 13, 0xff91e8ce);
    title = label("", 26, Color.WHITE);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    manage = button("모델 관리   ·   Hugging Face", v -> showManager(true));
    LinearLayout root = box;
    buildHome();
    box = root;
    buildManager();
    box = root;

    showManager(Transfer.current != null || copying || !Models.selected(this).installed(this)
        || (saved != null && saved.getBoolean("manager")));
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
  }
  void toggleServer() {
    if (Server.active) {
      stopService(new Intent(this, Server.class));
      return;
    }
    int preset = ctx.getSelectedItemPosition();
    int context;
    if (preset == lengths.length) {
      try {
        context = Integer.parseInt(customContext.getText().toString().trim());
        if (context < 512 || context > 32000)
          throw new NumberFormatException();
      } catch (NumberFormatException e) {
        customContext.setError("512~32,000 사이의 정수를 입력하세요.");
        customContext.requestFocus();
        return;
      }
    } else
      context = lengths[preset];
    Models selected = Models.selected(this);
    if (context > selected.contextLimit()) {
      Toast
          .makeText(this, "이 모델의 컨텍스트 상한은 " + selected.contextLimit() + "토큰입니다.",
              Toast.LENGTH_LONG)
          .show();
      return;
    }
    if (Models.selected(this) == Models.B12 && (context != 512 || mtp.isChecked())) {
      Toast
          .makeText(this, "12B 실험 모드에서는 512토큰과 MTP 끄기를 사용하세요.", Toast.LENGTH_LONG)
          .show();
      return;
    }
    note = "";
    Server.status = "시작 요청 중";
    android.content.SharedPreferences.Editor settings = getPreferences(0)
                                                            .edit()
                                                            .putInt("ctx", preset)
                                                            .putBoolean("mtp", mtp.isChecked())
                                                            .putBoolean("lan", lan.isChecked());
    if (preset == lengths.length)
      settings.putInt("custom_context", context);
    settings.apply();
    startForegroundService(new Intent(this, Server.class)
            .putExtra("sampling", getPreferences(0).getString("sampling", Sampling.DEFAULTS))
            .putExtra("ctx", context)
            .putExtra("lan", lan.isChecked())
            .putExtra("mtp", selected.supportsMtp() && mtp.isChecked()));
  }
  void buildHome() {
    home = add(new LinearLayout(this), -1);
    home.setOrientation(1);
    box = home;
    panel(home);
    state = label("", 18, 0xff91e8ce);
    detail = label("", 14, 0xffbed0d8);
    addr = label("", 16, Color.WHITE);
    start = button("서버 시작", v -> toggleServer());
    style(start, 0xff79e5ca, 0xff092821);
    chat = button("웹 채팅 열기",
        v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:8080/"))));
    button("서빙 모니터 및 로그", v -> dialogs.showMonitor());
    panel(home);
    label("컨텍스트 길이  ·  입력 + 출력", 16, 0xff91e8ce);
    ctx = add(new Spinner(this), 48);
    ctx.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item,
        new String[] {"16,384", "20,480", "24,000", "25,000  (실험용)", "직접 입력"}));
    customContext = add(new EditText(this), 52);
    customContext.setSingleLine();
    customContext.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
    customContext.setHint("512~32,000 토큰");
    customContext.setContentDescription("컨텍스트 길이 직접 입력");
    customContext.setText(Integer.toString(getPreferences(0).getInt("custom_context", 24000)));
    ctx.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
      public void onItemSelected(AdapterView<?> parent, View item, int position, long id) {
        customContext.setVisibility(position == lengths.length ? View.VISIBLE : View.GONE);
      }
      public void onNothingSelected(AdapterView<?> parent) {
        customContext.setVisibility(View.GONE);
      }
    });
    int preferredContext = getPreferences(0).getInt("ctx", 2);
    ctx.setSelection(preferredContext);
    customContext.setVisibility(preferredContext == lengths.length ? View.VISIBLE : View.GONE);
    sampling = button("생성 옵션", v -> dialogs.samplingDialog());
    mtp = toggle("MTP 가속", getPreferences(0).getBoolean("mtp", true));
    panel(home);
    lan = toggle("같은 Wi-Fi에서 접속 허용", getPreferences(0).getBoolean("lan", true));
    label("인증 없는 HTTP 서버입니다. 신뢰하는 Wi-Fi에서만 공유하세요.", 13, 0xffe9c999);
    configureModel(Models.selected(this), false);
    screen = toggle("이 화면을 켜진 상태로 유지", false);
    screen.setOnCheckedChangeListener((v, enabled) -> {
      if (enabled)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      else {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideBlackScreen();
      }
      scheduleProtection();
    });
    label("15초 동안 조작이 없으면 검은 화면으로 전환됩니다. 탭하면 해제됩니다.", 14, 0xffbed0d8);
    box = home;
    label("API 모델 ID   local    /    최대 출력 2,048토큰\n메모리 부족 시 서버가 자동으로 "
          + "중지됩니다.",
        14, 0xffbed0d8);
  }
  void buildManager() {
    manager = add(new LinearLayout(this), -1);
    manager.setOrientation(1);
    box = manager;
    label("Hugging Face   /   litert-community", 16, 0xff91e8ce);
    label("Wi-Fi 전용  ·  다운로드 후 SHA-256 확인\n모델명을 누르면 원본 페이지가 열립니다.", 14,
        0xffbed0d8);
    progressText = label("", 15, 0xffe9c999);
    progress = add(new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal), 10);
    for (Models m : Models.values()) {
      int j = m.ordinal();
      panel(manager);
      TextView link = label(m.title() + "   ↗", 19, Color.WHITE);
      if (m == Models.B12 || (m.qwen() && !m.cpu() && m != Models.Q2_MTP))
        link.setText(m.title() + " · 실험용 ↗");
      link.setTextIsSelectable(false);
      link.setOnClickListener(
          v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(m.card()))));
      info[j] = label("", 14, 0xffbed0d8);
      actions[j] = button("", v -> action(m));
      erase[j] = button("임시 파일 삭제", v -> {
        if (Transfer.current == null && !copying)
          Transfer.status = m.partial(this).delete() ? "임시 파일 삭제됨" : "삭제 실패";
      });
    }
    box = manager;
    pick = button("기기에서 모델 가져오기",
        v
        -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                      .addCategory(Intent.CATEGORY_OPENABLE)
                                      .setType("*/*"),
            1));
    button("서버 화면으로 돌아가기", v -> showManager(false));
  }
  static int[] lengths = {16384, 20480, 24000, 25000};
  void showManager(boolean show) {
    manager.setVisibility(show ? View.VISIBLE : View.GONE);
    home.setVisibility(show ? View.GONE : View.VISIBLE);
    manage.setText(show ? "←  서버 화면" : "모델 관리   ·   Hugging Face");
    manage.setOnClickListener(v -> showManager(!show));
    scroll.scrollTo(0, 0);
  }
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putBoolean("manager", manager.getVisibility() == View.VISIBLE);
  }
  public void onBackPressed() {
    if (blackScreen != null) {
      hideBlackScreen();
      scheduleProtection();
      return;
    }
    if (manager.getVisibility() == View.VISIBLE)
      showManager(false);
    else
      super.onBackPressed();
  }
  void action(Models m) {
    if (Transfer.current == m) {
      Transfer.pause();
      return;
    }
    if (Server.active || copying || Transfer.current != null)
      return;
    if (m.installed(this)) {
      m.select(this);
      configureModel(m, true);
      note = "";
      Transfer.status = "";
      Server.status = "시작 대기";
      Server.timing = "";
      showManager(false);
      update();
      return;
    }
    if (!Transfer.wifi(this)) {
      Transfer.status = "Wi-Fi 연결 후 다시 시도하세요.";
      return;
    }
    Transfer.start(this, m);
    update();
  }
  void configureModel(Models model, boolean switched) {
    if (model.qwen() || model == Models.B12) {
      ctx.setSelection(lengths.length);
      int value = getPreferences(0).getInt("custom_context", model.initialContext());
      if (switched || value > model.contextLimit())
        value = model.initialContext();
      customContext.setText(String.valueOf(value));
      if (switched)
        mtp.setChecked(model == Models.Q2_MTP);
    }
    if (!model.supportsMtp() || model == Models.B12)
      mtp.setChecked(false);
  }
  void update() {
    Models selected = Models.selected(this);
    boolean busy = Server.active || copying || Transfer.current != null,
            exists = selected.installed(this);
    title.setText(selected.title());
    state.setText(Transfer.current != null ? Transfer.status
            : !note.isEmpty()              ? note
            : exists                       ? Server.status
                                           : "모델 관리에서 모델을 받으세요");
    detail.setText("가용 RAM   " + Server.ram() + " MiB     " + Server.timing);
    addr.setVisibility(Server.ready ? View.VISIBLE : View.GONE);
    chat.setVisibility(Server.ready ? View.VISIBLE : View.GONE);
    addr.setText(Server.ready ? "http://127.0.0.1:8080/v1\n" + Server.address : "");
    start.setText(Server.active ? "서버 중지" : "서버 시작");
    start.setEnabled(!copying && Transfer.current == null && exists);
    chat.setEnabled(Server.ready);
    pick.setEnabled(!busy);
    ctx.setEnabled(!busy);
    customContext.setEnabled(!busy);
    sampling.setEnabled(!busy);
    lan.setEnabled(!busy);
    mtp.setEnabled(!busy && selected.supportsMtp() && selected != Models.B12);
    mtp.setText(selected.supportsMtp() ? "MTP 가속" : "MTP 가속 · 이 파일에서 미지원");
    progressText.setText(Server.active ? "모델을 변경하려면 서버를 먼저 중지하세요."
            : copying                  ? note
                                       : Transfer.status);
    progress.setVisibility(Transfer.current != null ? View.VISIBLE : View.GONE);
    progress.setProgress(Transfer.percent);
    for (Models m : Models.values()) {
      int j = m.ordinal();
      boolean installed = m.installed(this), running = Transfer.current == m;
      long partial = m.partial(this).length();
      info[j].setText(m.size() + "  ·  "
          + (installed          ? (selected == m ? "사용 중" : "설치됨")
                  : partial > 0 ? "저장됨 " + partial * 100 / m.bytes + "%"
                                : "미설치"));
      actions[j].setText(running ? (Transfer.cancelled ? "중단 중…" : "일시정지")
              : installed        ? (selected == m ? "선택됨" : "이 모델 사용")
              : partial > 0      ? "이어받기"
                                 : "다운로드  ·  " + m.size());
      actions[j].setEnabled(running ? !Transfer.cancelled : !busy && !(installed && selected == m));
      erase[j].setVisibility(partial > 0 && !busy ? View.VISIBLE : View.GONE);
    }
  }
  Runnable refresh = new Runnable() {
    public void run() {
      update();
      h.postDelayed(this, 600);
    }
  };
  void scheduleProtection() {
    h.removeCallbacks(protectScreen);
    if (resumed && hasWindowFocus() && screen != null && screen.isChecked() && blackScreen == null)
      h.postDelayed(protectScreen, 15000);
  }
  void showBlackScreen() {
    if (!resumed || !hasWindowFocus() || !screen.isChecked() || blackScreen != null)
      return;
    FrameLayout decor = (FrameLayout) getWindow().getDecorView();
    blackScreen = new View(this);
    blackScreen.setBackgroundColor(Color.BLACK);
    blackScreen.setContentDescription("화면 보호 중. 탭하여 해제");
    blackScreen.setOnClickListener(v -> {
      hideBlackScreen();
      scheduleProtection();
    });
    scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    decor.addView(blackScreen, new FrameLayout.LayoutParams(-1, -1));
    getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
  }
  void hideBlackScreen() {
    if (blackScreen == null)
      return;
    ((ViewGroup) blackScreen.getParent()).removeView(blackScreen);
    blackScreen = null;
    scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
    getWindow().getInsetsController().show(WindowInsets.Type.systemBars());
  }
  @Override
  public void onUserInteraction() {
    super.onUserInteraction();
    scheduleProtection();
  }
  @Override
  public void onWindowFocusChanged(boolean focus) {
    super.onWindowFocusChanged(focus);
    scheduleProtection();
  }
  protected void onResume() {
    super.onResume();
    resumed = true;
    h.post(refresh);
    scheduleProtection();
  }
  protected void onPause() {
    resumed = false;
    h.removeCallbacks(refresh);
    h.removeCallbacks(protectScreen);
    hideBlackScreen();
    super.onPause();
  }
  protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (res != RESULT_OK || req != 1 || copying || Server.active)
      return;
    if (Transfer.current != null)
      return;
    copying = true;
    Uri uri = data.getData();
    Transfer.status = "";
    new Thread(() -> {
      try {
        Models m = ModelImport.install(getApplicationContext(), uri, message -> note = message);
        Models imported = m;
        runOnUiThread(() -> {
          imported.select(this);
          configureModel(imported, true);
        });
        note = m.title() + " 준비 완료";
      } catch (Exception ex) {
        note = ex.getMessage();
      } finally {
        Transfer.status = note;
        copying = false;
      }
    }).start();
  }
}
