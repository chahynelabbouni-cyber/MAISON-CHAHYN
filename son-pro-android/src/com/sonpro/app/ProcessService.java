package com.sonpro.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs the work in the background with a progress notification; one video at a time. */
public class ProcessService extends Service {
    static final String CH_WORK = "work", CH_DONE = "done";
    private static final int ID_WORK = 1;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicInteger pending = new AtomicInteger();
    private final Handler main = new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private long lastNotify;

    @Override public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_WORK, "Traitement en cours", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_DONE, "Vidéos prêtes", NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = working(0, "Préparation…");
        startForeground(ID_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (intent == null || intent.getClipData() == null) { stopIfIdle(); return START_NOT_STICKY; }
        for (int i = 0; i < intent.getClipData().getItemCount(); i++) {
            final Uri u = intent.getClipData().getItemAt(i).getUri();
            pending.incrementAndGet();
            worker.execute(new Runnable() { @Override public void run() { handle(u); } });
        }
        return START_NOT_STICKY;
    }

    private void handle(Uri src) {
        PowerManager.WakeLock wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SonPro:work");
        wl.acquire(3 * 60 * 60 * 1000L);
        try {
            Uri out = new Pipeline(this, new Pipeline.Progress() { @Override public void update(int p, String step) {
                long now = System.currentTimeMillis();
                if (now - lastNotify > 700 || p >= 100) { lastNotify = now; nm.notify(ID_WORK, working(p, step)); }
            } }).run(src);
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(out, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(this, out.hashCode(), view, PendingIntent.FLAG_IMMUTABLE);
            nm.notify((int) (System.currentTimeMillis() & 0x7fffffff), new Notification.Builder(this, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("Vidéo prête ✓")
                    .setContentText("Son nettoyé. Elle est dans ta Galerie (album Son Pro).")
                    .setContentIntent(pi).setAutoCancel(true).build());
            toast("Son Pro : vidéo prête dans la Galerie");
        } catch (Throwable e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.toString();
            nm.notify((int) (System.currentTimeMillis() & 0x7fffffff), new Notification.Builder(this, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("Son Pro : échec")
                    .setStyle(new Notification.BigTextStyle().bigText(msg)).setContentText(msg).build());
            toast("Son Pro : échec — " + msg);
        } finally {
            wl.release();
            if (pending.decrementAndGet() == 0) main.post(new Runnable() { @Override public void run() { stopIfIdle(); } });
        }
    }

    private Notification working(int p, String step) {
        int left = Math.max(1, pending.get());
        return new Notification.Builder(this, CH_WORK).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(left > 1 ? "Son Pro — " + left + " vidéos" : "Son Pro")
                .setContentText(step + " " + p + " %").setProgress(100, p, p == 0)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void toast(final String s) { main.post(new Runnable() { @Override public void run() { Toast.makeText(ProcessService.this, s, Toast.LENGTH_LONG).show(); } }); }

    private void stopIfIdle() {
        if (pending.get() == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
