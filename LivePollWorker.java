package org.familyorganizer.client;
import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.CookieManager;
import androidx.annotation.NonNull;
import androidx.work.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import android.util.Base64;

/** Polls only the authenticated account, using WebView's existing session cookie. */
public class LivePollWorker extends Worker {
    private static final String WORK="organizer-live-poll";
    public LivePollWorker(@NonNull Context c,@NonNull WorkerParameters p){super(c,p);}
    static void schedule(Context c){
        Constraints constraints=new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        PeriodicWorkRequest r=new PeriodicWorkRequest.Builder(LivePollWorker.class,15,TimeUnit.MINUTES).setConstraints(constraints).build();
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK,ExistingPeriodicWorkPolicy.KEEP,r);
    }
    static void stop(Context c){WorkManager.getInstance(c).cancelUniqueWork(WORK);}
    private static String digest(String s)throws Exception{return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP);}
    private boolean same(SharedPreferences p,String server,String expected)throws Exception{
        String cookie=CookieManager.getInstance().getCookie(server+"/live/poll");
        return !isStopped()&&p.getBoolean("enabled",false)&&server.equals(p.getString("server",""))&&expected.equals(p.getString("cookieDigest",""))&&cookie!=null&&expected.equals(digest(cookie));
    }
    @NonNull @Override public Result doWork(){
        Context c=getApplicationContext();SharedPreferences p=OrganizerPush.prefs(c);String server=p.getString("server",""),expected=p.getString("cookieDigest","");
        if(!p.getBoolean("enabled",false)||server.isEmpty()||expected.isEmpty())return Result.success();
        HttpURLConnection conn=null;
        try{
            if(!server.equals(MainActivity.normalizeOrigin(server))||!same(p,server,expected))return Result.success();
            String cookie=CookieManager.getInstance().getCookie(server+"/live/poll");if(cookie==null||!expected.equals(digest(cookie)))return Result.success();
            conn=(HttpURLConnection)new URL(server+"/live/poll").openConnection();conn.setInstanceFollowRedirects(false);conn.setConnectTimeout(12000);conn.setReadTimeout(15000);conn.setRequestMethod("POST");conn.setDoOutput(true);conn.setRequestProperty("Origin",server);conn.setRequestProperty("Cookie",cookie);conn.setRequestProperty("Content-Type","application/json");try(OutputStream out=conn.getOutputStream()){out.write("{}".getBytes(StandardCharsets.UTF_8));}
            int code=conn.getResponseCode();if(code==401){if(same(p,server,expected))OrganizerPush.clearBinding(c);return Result.success();}if(code!=200)return Result.retry();
            ByteArrayOutputStream buf=new ByteArrayOutputStream();try(InputStream in=conn.getInputStream()){byte[] b=new byte[2048];int n;while((n=in.read(b))!=-1){if(buf.size()+n>32768)return Result.failure();buf.write(b,0,n);}}
            JSONObject data=new JSONObject(buf.toString("UTF-8"));if(!same(p,server,expected))return Result.success();
            boolean baseline=p.getBoolean("baseline",false);SharedPreferences.Editor ed=p.edit();
            for(String key:new String[]{"family","private"}){JSONObject x=data.getJSONObject(key);long latest=x.optLong("latest",0),old=p.getLong("seen_"+key,0);int count=x.optInt("count",0);if(baseline&&latest>old&&count>0&&same(p,server,expected))OrganizerPush.show(c,key,count);if(count==0){android.app.NotificationManager nm=c.getSystemService(android.app.NotificationManager.class);if(nm!=null)nm.cancel("org-push-"+key,1);}ed.putLong("seen_"+key,Math.max(latest,old));}
            JSONArray events=data.getJSONArray("events");for(int i=0;i<events.length();i++){JSONObject x=events.getJSONObject(i);String k=x.getString("category");if(!java.util.Arrays.asList("reminder","birthday","backup","backup_error").contains(k))continue;long latest=x.optLong("latest",0),old=p.getLong("seen_"+k,0);if(baseline&&latest>old&&same(p,server,expected))OrganizerPush.show(c,k,1);ed.putLong("seen_"+k,Math.max(latest,old));}
            if(same(p,server,expected))ed.putBoolean("baseline",true).putLong("lastPoll",System.currentTimeMillis()).apply();return Result.success();
        }catch(Exception e){return Result.retry();}finally{if(conn!=null)conn.disconnect();}
    }
}
