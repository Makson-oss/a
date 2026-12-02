package org.familyorganizer.client;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;
import android.content.pm.PackageManager;


import java.util.Map;
import java.util.Calendar;

/** No message text, member names, or finance data are sent through Firebase. */
public class OrganizerPush  {
    static volatile boolean visibleOnline=false;
    static final String[] KEYS={"family","private","reminder","birthday","backup","backup_error"};
    static final String[] LABELS={"Семейный чат","Личные сообщения","Напоминания","Дни рождения","Резервная копия готова","Ошибка резервной копии"};
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("organizer_push",Context.MODE_PRIVATE);}
    static String label(String key){for(int i=0;i<KEYS.length;i++)if(KEYS[i].equals(key))return LABELS[i];return "Проверка уведомлений";}
    static String channel(String key){return "org_push_v1_"+key;}
    static void channels(Context c){
        NotificationManager n=c.getSystemService(NotificationManager.class);if(n==null)return;
        AudioAttributes attrs=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build();
        for(String key:KEYS){NotificationChannel ch=new NotificationChannel(channel(key),label(key),NotificationManager.IMPORTANCE_HIGH);ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),attrs);ch.enableVibration(true);ch.setShowBadge(true);n.createNotificationChannel(ch);}
        NotificationChannel test=new NotificationChannel(channel("test"),"Пробные уведомления",NotificationManager.IMPORTANCE_DEFAULT);test.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),attrs);n.createNotificationChannel(test);
        NotificationChannel quiet=new NotificationChannel(channel("quiet"),"Тихие уведомления",NotificationManager.IMPORTANCE_LOW);quiet.setSound(null,null);quiet.enableVibration(false);n.createNotificationChannel(quiet);
    }
    static void clearBinding(Context c){prefs(c).edit().remove("binding").remove("boundToken").remove("cookieDigest").remove("server").remove("baseline").remove("seen_family").remove("seen_private").remove("seen_reminder").remove("seen_birthday").remove("seen_backup").remove("seen_backup_error").apply();LivePollWorker.stop(c);NotificationManager n=c.getSystemService(NotificationManager.class);if(n!=null){for(String k:KEYS)n.cancel("org-push-"+k,1);n.cancel("org-push-test",1);}}
    private static boolean quiet(SharedPreferences p){if(!p.getBoolean("quiet",false))return false;Calendar t=Calendar.getInstance();int now=t.get(Calendar.HOUR_OF_DAY)*60+t.get(Calendar.MINUTE),a=p.getInt("start",1320),b=p.getInt("end",480);return a!=b&&(a<b?now>=a&&now<b:now>=a||now<b);}
    static void show(Context c,String category,int count){
        SharedPreferences p=prefs(c);if(!p.getBoolean("enabled",false)||!p.getBoolean("category_"+category,true))return;
        if(Build.VERSION.SDK_INT>=33&&c.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
        if(visibleOnline&&("family".equals(category)||"private".equals(category)))return;
        channels(c);NotificationManager n=c.getSystemService(NotificationManager.class);if(n==null||!n.areNotificationsEnabled())return;
        String text="test".equals(category)?"Пробное уведомление Organizer":("family".equals(category)||"private".equals(category))?"Непрочитанных: "+count:"Откройте Organizer, чтобы посмотреть.";
        Intent i=new Intent(c,MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("organizer_push_category",category);
        PendingIntent pi=PendingIntent.getActivity(c,category.hashCode(),i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(c,quiet(p)?channel("quiet"):channel(category)).setSmallIcon(R.drawable.ic_push).setContentTitle(label(category)).setContentText(text).setNumber(count).setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(pi).setAutoCancel(true).build();
        try{n.notify("org-push-"+category,1,notification);}catch(SecurityException ignored){}
    }
}
