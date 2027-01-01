package kr.local.gemma;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.security.*;
public class Main extends Activity {
 static volatile boolean copying;
 static volatile String note="";
 LinearLayout box;
 TextView state,detail,addr;
 Switch lan,mtp,screen;
 Spinner ctx;
 Button start,pick,chat;
 Handler h=new Handler(Looper.getMainLooper());
 static File model(Context c){File f=new File(c.getFilesDir(),"gem.litertlm");if(f.isFile())return f;return new File(c.getExternalFilesDir(null),"gem.litertlm");}
 int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
 <T extends View>T add(T v,int height){
  LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,height<0?-2:dp(height));p.topMargin=dp(8);box.addView(v,p);return v;
 }
 TextView label(String s,int n,int color){
  TextView t=add(new TextView(this),-1);t.setText(s);t.setTextSize(n);t.setTextColor(color);t.setTextIsSelectable(true);return t;
 }
 Button button(String s,View.OnClickListener l){
  Button b=add(new Button(this),52);b.setText(s);b.setAllCaps(false);b.setTextSize(16);b.setTextColor(0xff102321);b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff94e7cc));b.setOnClickListener(l);return b;
 }
 Switch toggle(String s,boolean on){
  Switch v=add(new Switch(this),44);v.setText(s);v.setChecked(on);v.setTextSize(16);return v;
 }
 public void onCreate(Bundle saved){
  super.onCreate(saved);
  ScrollView sv=new ScrollView(this);sv.setBackgroundColor(0xff101b20);box=new LinearLayout(this);box.setOrientation(1);sv.addView(box);
  sv.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets b=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(dp(22)+b.left,b.top+dp(16),dp(22)+b.right,b.bottom+dp(24));return i;});setContentView(sv);
  label("GEMMA   /   LOCAL     •     GPU",13,0xff91e8ce);
  label("Gemma 4 E4B",32,Color.WHITE).setTypeface(Typeface.DEFAULT_BOLD);
  state=label("",18,0xff91e8ce);detail=label("",14,0xffbed0d8);addr=label("",16,Color.WHITE);
  start=button("서버 시작",v->{
   if(Server.active){stopService(new Intent(this,Server.class));return;}
   note="";Server.status="시작 요청 중";
   getPreferences(0).edit().putInt("ctx",ctx.getSelectedItemPosition()).putBoolean("mtp",mtp.isChecked()).putBoolean("lan",lan.isChecked()).apply();
   startForegroundService(new Intent(this,Server.class).putExtra("ctx",lengths[ctx.getSelectedItemPosition()]).putExtra("lan",lan.isChecked()).putExtra("mtp",mtp.isChecked()));
  });
  chat=button("웹 채팅 열기",v->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("http://127.0.0.1:8080/"))));
  label("컨텍스트 길이  ·  입력 + 출력",14,0xffbed0d8);
  ctx=add(new Spinner(this),48);ctx.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"16,384","20,480","24,000","25,000  (실험용)"}));ctx.setSelection(getPreferences(0).getInt("ctx",2));
  mtp=toggle("MTP 가속",getPreferences(0).getBoolean("mtp",true));lan=toggle("같은 Wi-Fi에서 접속 허용",getPreferences(0).getBoolean("lan",true));
  label("인증 없는 HTTP 서버입니다. 신뢰하는 Wi-Fi에서만 공유하세요.",13,0xffe9c999);
  screen=toggle("이 화면을 켜진 상태로 유지",false);screen.setOnCheckedChangeListener((v,b)->box.setKeepScreenOn(b));
  pick=button("모델 파일 가져오기",v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),1));
  label("Gemma 4 E4B  ·  gem.litertlm  ·  3.25 GiB\nAPI 모델 ID   local    /    최대 출력 2,048토큰\n메모리 부족 시 서버가 자동으로 중지됩니다.",14,0xffbed0d8);
  if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},2);
 }
 static int[] lengths={16384,20480,24000,25000};
 Runnable refresh=new Runnable(){public void run(){
  boolean busy=Server.active||copying,exists=model(Main.this).length()==3486040064L;
  state.setText(!note.isEmpty()?note:exists?Server.status:"모델 파일을 가져오세요");
  detail.setText("가용 RAM   "+Server.ram()+" MiB     "+Server.timing);
  addr.setText(Server.ready?"http://127.0.0.1:8080/v1\n"+Server.address:"");
  start.setText(Server.active?"서버 중지":"서버 시작");start.setEnabled(!copying&&exists);chat.setEnabled(Server.ready);
  pick.setEnabled(!busy);ctx.setEnabled(!busy);lan.setEnabled(!busy);mtp.setEnabled(!busy);
  h.postDelayed(this,1000);
 }};
 protected void onResume(){super.onResume();h.post(refresh);}
 protected void onPause(){h.removeCallbacks(refresh);super.onPause();}
 protected void onActivityResult(int req,int res,Intent data){
  super.onActivityResult(req,res,data);if(res!=RESULT_OK||req!=1||copying||Server.active)return;
  copying=true;Uri uri=data.getData();
  new Thread(()->{
   File tmp=new File(getFilesDir(),"import.tmp");
   try{
    MessageDigest md=MessageDigest.getInstance("SHA-256");
    try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(tmp)){
     byte[] buf=new byte[1048576];long total=0;int n;
     while((n=in.read(buf))!=-1){total+=n;if(total>3486040064L)throw new IOException("모델 크기가 다릅니다");md.update(buf,0,n);out.write(buf,0,n);note="모델 복사 중  "+(total*100/3486040064L)+"%";}
    }
    if(!String.format("%064x",new java.math.BigInteger(1,md.digest())).equals("5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d"))throw new IOException("기존 gem.litertlm과 일치하지 않습니다");
    if(!tmp.renameTo(new File(getFilesDir(),"gem.litertlm")))throw new IOException("저장 실패");
    note="모델 준비 완료";
   }catch(Exception ex){note=ex.toString();}finally{tmp.delete();copying=false;}
  }).start();
 }
}
