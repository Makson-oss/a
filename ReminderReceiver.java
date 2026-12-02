package org.familyorganizer.client;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.Calendar;

public class ReminderReceiver extends BroadcastReceiver {
    private static final String CHANNEL="daily_reminder";
    private static final String ACTION="org.familyorganizer.client.DAILY_REMINDER";
    private static PendingIntent alarm(Context c){return PendingIntent.getBroadcast(c,321,new Intent(c,ReminderReceiver.class).setAction(ACTION),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);}
    public static void schedule(Context c){
        AlarmManager a=(AlarmManager)c.getSystemService(Context.ALARM_SERVICE);if(a==null)return;
        PendingIntent pi=alarm(c);a.cancel(pi);SharedPreferences p=c.getSharedPreferences("reminder",Context.MODE_PRIVATE);
        if(!p.getBoolean("enabled",false))return;
        Calendar next=Calendar.getInstance();next.set(Calendar.HOUR_OF_DAY,p.getInt("hour",8));next.set(Calendar.MINUTE,p.getInt("minute",0));next.set(Calendar.SECOND,0);next.set(Calendar.MILLISECOND,0);
        if(next.getTimeInMillis()<=System.currentTimeMillis())next.add(Calendar.DATE,1);
        a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,next.getTimeInMillis(),pi);
    }
    public static void notifyNow(Context c){
        NotificationManager n=(NotificationManager)c.getSystemService(Context.NOTIFICATION_SERVICE);if(n==null||!n.areNotificationsEnabled())return;
        n.createNotificationChannel(new NotificationChannel(CHANNEL,"Ежедневное напоминание",NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open=PendingIntent.getActivity(c,322,new Intent(c,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.ic_organizer).setContentTitle("Organizer").setContentText("Проверьте задачи, покупки и ближайшие события.").setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build();
        try{n.notify(321,notification);}catch(SecurityException ignored){}
    }
    @Override public void onReceive(Context c,Intent i){
        if(ACTION.equals(i.getAction())&&c.getSharedPreferences("reminder",Context.MODE_PRIVATE).getBoolean("enabled",false))notifyNow(c);
        schedule(c);
    }
}
