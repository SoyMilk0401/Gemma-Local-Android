package kr.local.gemma;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.IBinder;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;

public class Transfer extends Service {
    static volatile Models current;
    static volatile String status = "";
    static volatile int percent;
    static volatile boolean cancelled;
    static volatile Thread worker;

    static boolean wifi(Context c) {
        ConnectivityManager cm=c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities cap=cm.getNetworkCapabilities(cm.getActiveNetwork());
        return cap!=null && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }
    static void start(Context c, Models m) {
        if (current!=null || Main.copying || Server.active || m.installed(c)) return;
        current=m;
        cancelled=false;
        percent=0;
        status="연결 중";
        try {
            c.startForegroundService(new Intent(c,Transfer.class).putExtra("model",m.name()));
        } catch (RuntimeException ex) {
            current=null;
            status="다운로드를 시작할 수 없습니다. 앱을 다시 열어 주세요.";
        }
    }
    static void pause() {
        cancelled=true;
        Thread t=worker;
        if (t!=null) t.interrupt();
    }
    public IBinder onBind(Intent i) { return null; }
    public int onStartCommand(Intent i, int flags, int id) {
        if (worker!=null) return START_NOT_STICKY;
        Models m=Models.valueOf(i.getStringExtra("model"));
        current=m;
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("download","모델 다운로드",2));
        PendingIntent pi=PendingIntent.getActivity(this,1,new Intent(this,Main.class),PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b=new Notification.Builder(this,"download")
            .setContentTitle(m.title()).setContentIntent(pi)
            .setSmallIcon(android.R.drawable.stat_sys_download).setOnlyAlertOnce(true).setOngoing(true);
        startForeground(2,b.setContentText("Hugging Face 연결 중").build());
        worker=new Thread(()->{
            try {
                fetch(m,nm,b);
                status=m.title()+" 다운로드 완료 · SHA-256 확인됨";
            } catch (Exception e) {
                status=cancelled?"일시정지됨 · 이어받기 가능":
                    (e instanceof Problem ? e.getMessage() : "전송 중단 · Wi-Fi 및 저장 공간 확인 후 다시 시도하세요.");
            } finally {
                worker=null;
                stopSelfResult(id);
                current=null;
            }
        },"model-transfer");
        worker.start();
        return START_NOT_STICKY;
    }
    static class Problem extends IOException { Problem(String s){super(s);} }
    static void check() throws IOException {
        if (cancelled) throw new InterruptedIOException();
    }
    static void verify(File f, Models m, boolean download) throws Exception {
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        byte[] block=new byte[1024*1024];
        try(InputStream in=new FileInputStream(f)){
            int n;
            while((n=in.read(block))!=-1){
                if(download)check();
                md.update(block,0,n);
            }
        }
        String actual=String.format(Locale.US,"%064x",new java.math.BigInteger(1,md.digest()));
        if(f.length()!=m.bytes || !m.hash.equals(actual)){
            f.delete();
            throw new Problem("모델이 일치하지 않습니다. 공식 파일을 다시 받아 주세요.");
        }
    }
    void fetch(Models m,NotificationManager nm,Notification.Builder b) throws Exception {
        File f=m.partial(this);
        if(f.length()>m.bytes && !f.delete())throw new Problem("임시 파일 정리 실패");
        long offset=f.length();
        if(getFilesDir().getUsableSpace()<m.bytes-offset+128L*1024*1024)
            throw new Problem("저장 공간이 부족합니다. "+m.size()+" 및 여유 공간을 확보하세요.");
        if(offset<m.bytes) {
            ConnectivityManager cm=getSystemService(ConnectivityManager.class);
            Network network=cm.getActiveNetwork();
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                throw new Problem("Wi-Fi 연결 후 다시 시도하세요.");
            URL url=new URL(m.url());
            for(int redirects=0;redirects<=8;redirects++){
                check();
                if(!url.getProtocol().equals("https"))throw new Problem("HTTPS 연결만 가능합니다.");
                HttpURLConnection c=(HttpURLConnection)network.openConnection(url);
                try{
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("Accept-Encoding","identity");
                    if(offset>0)c.setRequestProperty("Range","bytes="+offset+"-");
                    int code=c.getResponseCode();
                    if(code==301||code==302||code==303||code==307||code==308){
                        url=new URL(url,c.getHeaderField("Location"));
                        continue;
                    }
                    if(code==206){
                        String range=c.getHeaderField("Content-Range");
                        if(range==null||!range.startsWith("bytes "+offset+"-")||!range.endsWith("/"+m.bytes))
                            throw new Problem("이어받기 범위가 일치하지 않습니다.");
                    }else if(code==200){
                        if(offset!=0)throw new Problem("이어받기 미지원 · 임시 파일을 삭제하고 다시 시도하세요.");
                    }else throw new Problem("Hugging Face 다운로드 실패 (HTTP "+code+")");
                    long length=c.getContentLengthLong();
                    if(length>=0&&length!=m.bytes-offset)throw new Problem("원격 파일 크기가 다릅니다.");
                    try(InputStream in=c.getInputStream();OutputStream out=new BufferedOutputStream(new FileOutputStream(f,offset>0),524288)){
                        byte[] buf=new byte[131072];int n,previous=-1;
                        while((n=in.read(buf))!=-1){
                            check();
                            offset+=n;
                            if(offset>m.bytes)throw new Problem("파일 크기 초과");
                            out.write(buf,0,n);
                            percent=(int)(offset*100/m.bytes);
                            if(previous!=percent){
                                previous=percent;
                                status=m.name()+" 다운로드 중  "+percent+"%";
                                nm.notify(2,b.setProgress(100,percent,false).setContentText(status).build());
                            }
                        }
                    }
                    break;
                }finally{c.disconnect();}
            }
        }
        if(f.length()!=m.bytes)throw new Problem("전송 중단 · 이어받기를 눌러 주세요.");
        status="SHA-256 검증 중";
        nm.notify(2,b.setProgress(0,0,true).setContentText(status).build());
        verify(f,m,true);
        check();
        if(!f.renameTo(m.target(this)))throw new Problem("모델 저장 실패");
        if(!Models.selected(this).installed(this))m.select(this);
    }
}
