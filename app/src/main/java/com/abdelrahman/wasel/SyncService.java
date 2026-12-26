package com.abdelrahman.wasel;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Foreground service keeping Wasel alive for near-background sync.
 *  Real push while fully closed needs FCM (noted in README/UI). */
public class SyncService extends Service {
    public static final String CHANNEL = "wasel_sync";

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm != null
                && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL, "مزامنة واصل", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("يبقي واصل متصلاً لاستقبال الرسائل");
            nm.createNotificationChannel(ch);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        Notification n = b.setContentTitle("واصل")
                .setContentText("متصل — استقبال الرسائل يعمل")
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(42, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(42, n);
            }
        } catch (Throwable ignored) {
            try { startForeground(42, n); } catch (Throwable ignored2) { }
        }
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
