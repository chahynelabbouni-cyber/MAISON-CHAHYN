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
import android.util.Log;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Background worker with a live notification; videos are processed one after another. */
public class ProcessService extends Service {
    static final String CH_WORK = "work", CH_DONE = "done";
    static final String ACTION_ADD = "add", ACTION_CANCEL = "cancel", EXTRA_JOB = "job", EXTRA_NAMES = "names";
    private static final int ID_WORK = 1;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private NotificationManager nm;
    private volatile Job current;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (Job.active() > 0) { nm.notify(ID_WORK, working()); main.postDelayed(this, 1000); }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_WORK, "Traitement en cours", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_DONE, "Vidéos prêtes", NotificationManager.IMPORTANCE_DEFAULT));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(ID_WORK, working(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            int id = intent.getIntExtra(EXTRA_JOB, -1);
            for (Job j : Job.snapshot()) if ((id < 0 || j.id == id) && !j.finished()) {
                j.cancel = true;
                if (j.state == Job.State.QUEUED) { j.state = Job.State.CANCELLED; j.step = "Annulé"; }
            }
            stopIfIdle();
            return START_NOT_STICKY;
        }
        if (intent != null && intent.getClipData() != null) {
            String[] names = intent.getStringArrayExtra(EXTRA_NAMES);
            for (int i = 0; i < intent.getClipData().getItemCount(); i++) {
                Uri u = intent.getClipData().getItemAt(i).getUri();
                final Job j = new Job(u, names != null && i < names.length ? names[i] : "Vidéo " + (i + 1));
                worker.execute(new Runnable() { @Override public void run() { handle(j); } });
            }
        }
        main.removeCallbacks(ticker); main.post(ticker);
        stopIfIdle();
        return START_NOT_STICKY;
    }

    private float strength() {
        int s = getSharedPreferences("sonpro", MODE_PRIVATE).getInt("strength", 1);
        return s == 0 ? 12f : s == 2 ? 100f : 24f;
    }

    private void handle(Job j) {
        if (j.cancel) { j.state = Job.State.CANCELLED; j.step = "Annulé"; finishOne(); return; }
        current = j; j.state = Job.State.RUNNING; j.update(0, "Démarrage…");
        PowerManager.WakeLock wl = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SonPro:work");
        wl.acquire(3 * 60 * 60 * 1000L);
        long t0 = System.currentTimeMillis();
        try {
            float s = strength();
            j.log("strength: " + (s >= 100 ? "max" : (int) s + " dB"));
            Uri out = new Pipeline(this, j, s).run(j.src);
            j.out = out; j.state = Job.State.DONE; j.update(100, "Terminé");
            j.log("done in " + (System.currentTimeMillis() - t0) / 1000 + " s -> " + out);
            Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(out, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            nm.notify(1000 + j.id, new Notification.Builder(this, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("Vidéo prête ✓  " + j.name)
                    .setContentText("Son amélioré. Dans ta Galerie, album Son Pro.")
                    .setContentIntent(PendingIntent.getActivity(this, j.id, view, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build());
        } catch (Pipeline.Cancelled c) {
            j.state = Job.State.CANCELLED; j.step = "Annulé"; j.log("cancelled");
        } catch (Throwable e) {
            StringWriter sw = new StringWriter(); e.printStackTrace(new PrintWriter(sw));
            j.log("ERROR " + sw); Log.e("SonPro", "job failed", e);
            j.error = e.getMessage() != null ? e.getMessage() : e.toString();
            j.state = Job.State.FAILED; j.step = "Échec";
            nm.notify(1000 + j.id, new Notification.Builder(this, CH_DONE)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("Échec : " + j.name)
                    .setContentText("Ouvre Son Pro pour voir le détail.").setContentIntent(openApp(j.id)).setAutoCancel(true).build());
        } finally {
            wl.release(); current = null; finishOne();
        }
    }

    private void finishOne() { main.post(new Runnable() { @Override public void run() { stopIfIdle(); } }); }

    private PendingIntent openApp(int code) {
        return PendingIntent.getActivity(this, 5000 + code, new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification working() {
        Job j = current; int left = Job.active();
        int p = j != null ? j.percent : 0;
        String title = j != null ? j.name : "Son Pro";
        String text = j != null ? j.step + "  " + p + " %" : "En attente…";
        if (left > 1) text += "   ·   " + (left - 1) + " en attente";
        PendingIntent cancel = PendingIntent.getService(this, 1, new Intent(this, ProcessService.class).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CH_WORK).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title).setContentText(text).setProgress(100, p, j == null || p == 0)
                .setContentIntent(openApp(0))
                .addAction(new Notification.Action.Builder(null, left > 1 ? "Tout annuler" : "Annuler", cancel).build())
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    private void stopIfIdle() {
        if (Job.active() == 0) { main.removeCallbacks(ticker); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
    }

    @Override public IBinder onBind(Intent i) { return null; }
}
