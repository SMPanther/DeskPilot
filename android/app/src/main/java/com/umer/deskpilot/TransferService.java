package com.umer.deskpilot;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.concurrent.*;

public final class TransferService extends Service {
  static final String CHANNEL = "blinkdrop";
  final ExecutorService worker = Executors.newSingleThreadExecutor();
  final Handler handler = new Handler(Looper.getMainLooper());
  volatile BlinkDrop.Job current;
  NotificationManager manager;
  int lastStart;
  boolean running;

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public void onCreate() {
    super.onCreate();
    manager = getSystemService(NotificationManager.class);
    manager.createNotificationChannel(
        new NotificationChannel(
            CHANNEL, "BlinkDrop transfers", NotificationManager.IMPORTANCE_LOW));
  }

  Notification notification() {
    var item = current;
    Intent open =
        new Intent(this, MainActivity.class)
            .setAction("deskpilot.transfers")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
    Notification.Builder b =
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("BlinkDrop")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
    if (item != null)
      b.setContentText(item.name + "   ·   " + item.status())
          .setProgress(
              100, (int) (100.0 * item.completed / Math.max(1, item.total)), item.total <= 0);
    else b.setContentText("Preparing your files");
    return b.build();
  }

  final Runnable refresh =
      new Runnable() {
        public void run() {
          if (running) {
            manager.notify(52, notification());
            handler.postDelayed(this, 1000);
          }
        }
      };

  @Override
  public int onStartCommand(Intent intent, int flags, int id) {
    lastStart = id;
    startForeground(52, notification());
    if (!running) {
      running = true;
      handler.post(refresh);
      next();
    }
    return START_NOT_STICKY;
  }

  void next() {
    if (!running) return;
    for (BlinkDrop.Job item : BlinkDrop.jobs)
      if (item.stage == BlinkDrop.Stage.QUEUED) {
        current = item;
        item.stage = BlinkDrop.Stage.PREPARING;
        worker.execute(
            () -> {
              item.run(this);
              current = null;
              handler.post(this::next);
            });
        return;
      }
    running = false;
    handler.removeCallbacks(refresh);
    stopForeground(STOP_FOREGROUND_REMOVE);
    stopSelfResult(lastStart);
  }

  @Override
  public void onTimeout(int id, int type) {
    for (var job : BlinkDrop.jobs) if (!job.finished()) job.stop(false);
    running = false;
    stopSelf();
  }

  @Override
  public void onDestroy() {
    running = false;
    handler.removeCallbacksAndMessages(null);
    var item = current;
    if (item != null) item.stop(false);
    worker.shutdownNow();
    super.onDestroy();
  }
}
