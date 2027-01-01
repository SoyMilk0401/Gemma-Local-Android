package kr.local.gemma;
import android.app.*;
import android.content.Intent;
import android.os.IBinder;
import android.net.*;
import java.net.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;
public class Server extends Service {
 static volatile boolean active,ready;
 static volatile String status="시작 대기",address="",timing="";
 static native void load(String path,String cache,int ctx,boolean mtp);
 static native void unload();
 static native byte[] infer(byte[][] input,int max,float temp,int topK,float topP,boolean seeded,int seed,double[] measurements,Client sink);
 static long ram(){
  try(BufferedReader r=new BufferedReader(new FileReader("/proc/meminfo"))){
   String l;while((l=r.readLine())!=null)if(l.startsWith("MemAvailable:"))return Long.parseLong(l.split("\\s+")[1])/1024;
  }catch(Exception ignored){}return -1;
 }
 final Object gate=new Object();
 final List<ServerSocket> servers=new CopyOnWriteArrayList<>();
 final ExecutorService workers=new ThreadPoolExecutor(0,6,10,TimeUnit.SECONDS,new SynchronousQueue<>());
 volatile boolean stopping; Sampling defaults;int ctx;boolean mtp;
 static final class Sampling {
  final float temperature,topP;
  final int topK,max;
  final Integer seed;
  Sampling(float temperature,int topK,float topP,Integer seed,int max){
   if(!Float.isFinite(temperature)||temperature<0||topK<1||!Float.isFinite(topP)||topP<0||topP>1||max<1||max>2048)
    throw new IllegalArgumentException("Temperature ≥ 0, Top-K ≥ 1, Top-P 0~1, 출력 1~2,048");
   this.temperature=temperature;this.topK=topK;this.topP=topP;this.seed=seed;this.max=max;
  }
  static Sampling parse(String text){
   String[] a=text.split(",",-1);
   try{return new Sampling(Float.parseFloat(a[0]),Integer.parseInt(a[1]),Float.parseFloat(a[2]),
     a[3].isEmpty()?null:Integer.valueOf(a[3]),Integer.parseInt(a[4]));}
   catch(NumberFormatException e){throw new IllegalArgumentException("옵션에 유효한 숫자를 입력하세요.");}
  }
  Sampling override(JSONObject req)throws JSONException{
   return new Sampling(req.has("temperature")?(float)req.getDouble("temperature"):temperature,
    req.has("top_k")?req.getInt("top_k"):topK,req.has("top_p")?(float)req.getDouble("top_p"):topP,
    req.has("seed")?Integer.valueOf(req.getInt("seed")):seed,
    Math.min(2048,Math.max(1,req.has("max_tokens")?req.getInt("max_tokens"):max)));
  }
 }
 public IBinder onBind(Intent i){return null;}
 public int onStartCommand(Intent i,int flags,int id){
  if(active){stopSelf();return START_NOT_STICKY;}
  ServingLog.reset();
  active=true;status="GPU 모델 로딩 중";timing="";address="";
  NotificationManager nm=getSystemService(NotificationManager.class);
  nm.createNotificationChannel(new NotificationChannel("run","모델 서버",2));
  PendingIntent pi=PendingIntent.getActivity(this,0,new Intent(this,Main.class),PendingIntent.FLAG_IMMUTABLE);
  startForeground(1,new Notification.Builder(this,"run").setContentTitle("Gemma Local").setContentText("GPU 서버 실행 중 • 탭하여 관리").setContentIntent(pi).setSmallIcon(android.R.drawable.stat_notify_sync).setOngoing(true).build());
  ctx=i.getIntExtra("ctx",24000);mtp=Models.selected(this).supportsMtp()&&i.getBooleanExtra("mtp",true);
  defaults=Sampling.parse(i.getStringExtra("sampling")==null?"0,40,1,,512":i.getStringExtra("sampling"));
  ServingLog.record(this,"START "+Models.selected(this).title()+" ctx="+ctx+" mtp="+mtp);
  new Thread(()->{
   int low=0;
   while(!stopping){
    long m=ram();low=m>=0&&m<1400?low+1:0;
    if(m>=0&&(m<1200||low>=5)){
     ServingLog.record(this,"LOW_MEMORY available="+m+" MiB");
     status="메모리 부족으로 중지";stopSelf();
     try{Thread.sleep(2500);}catch(Exception ignored){}
     if(active&&ram()<1400)android.os.Process.killProcess(android.os.Process.myPid());
     break;
    }
    try{Thread.sleep(100);}catch(Exception ignored){}
   }
  }).start();
  new Thread(()->{
   try{
    synchronized(gate){
     if(stopping)return;
     bind("127.0.0.1",32);
     if(i.getBooleanExtra("lan",true))wifi();
     System.loadLibrary("litert-lm");System.loadLibrary("bridge");
     load(Models.selected(this).file(this).getAbsolutePath(),getCacheDir().getAbsolutePath(),ctx,mtp);
     infer(new byte[][]{null,null,null,"{\"role\":\"user\",\"content\":\"안녕\"}".getBytes(UTF_8)},1,0,40,1,false,0,null,null);
     if(stopping)return;
     status="실행 중   ·   "+ctx+"   ·   MTP "+(mtp?"ON":"OFF");ready=true;
     ServingLog.record(this,"READY");
    }
   }catch(Throwable e){error(e);stopSelf();}
  }).start();
  return START_NOT_STICKY;
 }
 void error(Throwable e){ServingLog.record(this,"START_FAILED "+e.getClass().getSimpleName());status="시작 실패  "+e;android.util.Log.e("GemmaLocal",status,e);}
 public void onDestroy(){
  stopping=true;ready=false;
  ServingLog.record(this,"STOP");
  for(ServerSocket s:servers)try{s.close();}catch(Exception ignored){}
  workers.shutdownNow();
  new Thread(()->{synchronized(gate){
   try{unload();}catch(Throwable ignored){}
   if(!status.startsWith("시작 실패")&&!status.startsWith("메모리"))status="중지됨";
   active=false;
  }}).start();super.onDestroy();
 }
 void wifi(){
  address="Wi-Fi 없음 · 연결 후 서버를 다시 시작하세요";
  ConnectivityManager cm=getSystemService(ConnectivityManager.class);
  for(Network n:cm.getAllNetworks()){
   NetworkCapabilities caps=cm.getNetworkCapabilities(n);LinkProperties lp=cm.getLinkProperties(n);
   if(caps==null||lp==null||!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))continue;
   for(LinkAddress a:lp.getLinkAddresses())if(a.getAddress() instanceof Inet4Address&&a.getAddress().isSiteLocalAddress()){
    String ip=a.getAddress().getHostAddress();
    try{bind(ip,Math.max(24,a.getPrefixLength()));address="http://"+ip+":8080/v1";}catch(Exception e){address="LAN 연결 실패 "+e;}return;
   }
  }
 }
 void bind(String ip,int prefix)throws IOException{
  ServerSocket ss=new ServerSocket();ss.setReuseAddress(true);
  ss.bind(new InetSocketAddress(ip,8080),6);servers.add(ss);
  new Thread(()->{
   while(!ss.isClosed())try{
    Socket s=ss.accept();byte[] a=s.getInetAddress().getAddress(),b=ss.getInetAddress().getAddress();
    boolean ok=a.length==4;for(int j=0;j<prefix&&ok;j++)if(((a[j/8]^b[j/8])&(128>>(j%8)))!=0)ok=false;
    if(!ok){s.close();continue;}
    try{workers.execute(new Client(s,ip));}catch(RejectedExecutionException ex){s.close();}
   }catch(IOException ex){break;}
  }).start();
 }
 static JSONObject obj(Object... a)throws JSONException{
  JSONObject j=new JSONObject();for(int i=0;i<a.length;i+=2)j.put((String)a[i],a[i+1]);return j;
 }
 class Client implements Runnable{
  Socket s;String ip;OutputStream out;boolean sent,streaming;
  String id="chatcmpl-"+UUID.randomUUID();long now=System.currentTimeMillis()/1000;
  Client(Socket s,String ip){this.s=s;this.ip=ip;}
  void write(String str)throws IOException{out.write(str.getBytes(UTF_8));out.flush();}
  void reply(int code,String type,String body)throws IOException{
   sent=true;write("HTTP/1.1 "+code+(code==200?" OK":" Error")+"\r\nContent-Type: "+type+"; charset=utf-8\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"+body);
  }
  void json(int code,Object o)throws IOException{reply(code,"application/json",o.toString());}
  void request()throws Exception{
   s.setSoTimeout(15000);out=s.getOutputStream();InputStream in=new BufferedInputStream(s.getInputStream());
   StringBuilder header=new StringBuilder();int tail=0;
   while(tail!=0x0d0a0d0a){
    int c=in.read();if(c<0||header.length()>16384)throw new IOException("HTTP header");
    header.append((char)c);tail=tail<<8|c;
   }
   String[] lines=header.toString().split("\r\n");Map<String,String> hdr=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
   for(int k=1;k<lines.length;k++){int p=lines[k].indexOf(':');if(p>0)hdr.put(lines[k].substring(0,p),lines[k].substring(p+1).trim());}
   String host=hdr.get("Host");
   if(!(ip+":8080").equals(host)&&!(ip.equals("127.0.0.1")&&"localhost:8080".equals(host))||hdr.containsKey("Origin")&&!("http://"+host).equals(hdr.get("Origin"))){json(403,"{}");return;}
   String path=lines[0].split(" ")[1];
   if(path.equals("/health")){json(ready?200:503,obj("status",ready?"ok":"loading","engine","LiteRT-LM GPU","model",Models.selected(Server.this).title(),"context",ctx,"mtp",mtp));return;}
   if(!ready){json(503,"{}");return;}
   if(path.equals("/v1/models")){json(200,obj("object","list","data",new JSONArray().put(obj("id","local","object","model","owned_by","local"))));return;}
   if(path.equals("/")){
    try(BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open("chat.html"),UTF_8))){
     StringBuilder page=new StringBuilder();String line;while((line=r.readLine())!=null)page.append(line).append('\n');reply(200,"text/html",page.toString().replace("Gemma 4 E4B",Models.selected(Server.this).title()));
    }return;
   }
   if(!lines[0].startsWith("POST /v1/chat/completions ")){json(404,"{}");return;}
   int size=Integer.parseInt(hdr.get("Content-Length"));if(size<1||size>1048576){json(413,"{}");return;}
   byte[] buf=new byte[size];new DataInputStream(in).readFully(buf);
   JSONObject req=new JSONObject(new String(buf,UTF_8));JSONArray m=req.getJSONArray("messages"),tools=req.optJSONArray("tools");
   byte[][] a=new byte[4][];
   if(m.getJSONObject(0).getString("role").equals("system"))a[0]=m.remove(0).toString().getBytes(UTF_8);
   if(tools!=null&&tools.length()>0)a[1]=tools.toString().getBytes(UTF_8);
   if(m.length()==0)throw new JSONException("messages");
   a[3]=m.remove(m.length()-1).toString().getBytes(UTF_8);
   if(m.length()>0)a[2]=m.toString().getBytes(UTF_8);
   boolean stream=req.optBoolean("stream");Sampling options=defaults.override(req);
   synchronized(gate){
    if(!ready){json(503,"{}");return;}
    if(stream){streaming=true;reply(200,"text/event-stream","");}
    long begin=System.nanoTime();
    boolean ok=false;
    ServingLog.begin();
    try {
    boolean live=stream&&a[1]==null;
    double[] measurements={-1,-1,-1,-1,-1};
    byte[] ret=infer(a,options.max,options.temperature,options.topK,options.topP,options.seed!=null,options.seed==null?0:options.seed,measurements,live?this:null);
    String metrics=ServingLog.metrics(measurements,ctx,mtp,ret,live);
    timing=String.format(Locale.US,"최근 응답 %.2f초",(System.nanoTime()-begin)/1e9);
    String reason="stop";
    if(ret!=null&&!live){
     JSONObject msg=normalize(ret);if(msg.has("tool_calls"))reason="tool_calls";
     if(stream)event(response(msg,JSONObject.NULL));else json(200,response(msg,reason));
    }
    if(stream){event(response(new JSONObject(),reason));write("data: [DONE]\n\n");}
    ok=true;
    ServingLog.requestMetrics=metrics;
    ServingLog.record(Server.this,metrics.replace('\n',' '));
    } finally {
     long ms=(System.nanoTime()-begin)/1000000;
     ServingLog.finish(ok,ms);
     ServingLog.record(Server.this,(ok?"REQUEST_OK":"REQUEST_FAILED")+" "+ms+" ms stream="+stream+" tools="+(tools!=null&&tools.length()>0));
    }
   }
  }
  JSONObject normalize(byte[] raw)throws Exception{
   JSONObject m=new JSONObject(new String(raw,UTF_8));JSONArray parts=m.optJSONArray("content");
   if(parts!=null){StringBuilder t=new StringBuilder();for(int i=0;i<parts.length();i++)t.append(parts.getJSONObject(i).optString("text",""));m.put("content",t.toString());}
   JSONArray tools=m.optJSONArray("tool_calls");
   if(tools!=null&&tools.length()>0)for(int i=0;i<tools.length();i++){
    JSONObject call=tools.getJSONObject(i),f=call.getJSONObject("function");
    if(!call.has("id"))call.put("id","call_"+UUID.randomUUID());call.put("type","function");
    if(streaming)call.put("index",i);
    if(!(f.get("arguments") instanceof String))f.put("arguments",f.get("arguments").toString());
   }else m.remove("tool_calls");
   if(!m.has("role")&&!streaming)m.put("role","assistant");return m;
  }
  JSONObject response(JSONObject msg,Object end)throws Exception{
   return obj("id",id,"created",now,"model","local","object",streaming?"chat.completion.chunk":"chat.completion","choices",new JSONArray().put(obj("index",0,streaming?"delta":"message",msg,"finish_reason",end)));
  }
  void event(JSONObject o)throws IOException{write("data: "+o+"\n\n");}
  public void part(byte[] raw){try{event(response(normalize(raw),JSONObject.NULL));}catch(Exception ignored){}}
  public void run(){
   try{request();}catch(Exception e){try{
    JSONObject error=obj("error",obj("message",e.toString()));
    if(!sent)json(400,error);else if(streaming){event(error);write("data: [DONE]\n\n");}
   }catch(Exception ignored){}}finally{try{s.close();}catch(Exception ignored){}}
  }
 }
}
