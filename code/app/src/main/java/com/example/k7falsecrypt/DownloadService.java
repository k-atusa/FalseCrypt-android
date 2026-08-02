package com.example.k7falsecrypt;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import java.io.OutputStream;

/**
 * Foreground service for file download + decryption.
 * 1. Downloads all encrypted chunks to chunk.temp
 * 2. Decrypts chunk.temp to Downloads folder
 * 3. Deletes chunk.temp
 */
public class DownloadService extends Service {
    private static final int NOTIF_ID = 9001;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        long uid = intent.getLongExtra("uid", -1);
        String name = intent.getStringExtra("name");
        long encSize = intent.getLongExtra("encSize", 0);
        long size = intent.getLongExtra("size", 0);
        boolean isCompress = intent.getBooleanExtra("isCompress", false);

        if (uid < 0 || name == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        // start foreground with initial notification
        Notification notif = buildNotification("Downloading: " + name, 0, true);
        startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);

        // build LsItem from intent extras
        Core.Scheduler.LsItem item = new Core.Scheduler.LsItem();
        item.uid = uid;
        item.name = name;
        item.encSize = encSize;
        item.size = size;
        item.isCompress = isCompress;
        item.isDir = false;
        item.isEmpty = false;

        new Thread(() -> doDownload(item)).start();
        return START_NOT_STICKY;
    }

    private void doDownload(Core.Scheduler.LsItem item) {
        FCApp app = (FCApp) getApplication();
        Core.Scheduler sched = app.getScheduler();
        if (sched == null) {
            updateNotification("Download failed: no session", -1, false);
            stopSelf();
            return;
        }
        IO1.VFile chunkTempVFile = IO1.GetLocal(this, "chunk.temp");

        try {
            // phase 1: download chunks to chunk.temp
            sched.DownloadChunks(this, item, chunkTempVFile, percent -> updateNotification("Downloading: " + item.name, (int) (percent * 50), true)); // 0-50%

            // phase 2: decrypt to Downloads folder via IO1
            updateNotification("Decrypting: " + item.name, 50, true);

            IO1.VFile outVFile = IO1.CreateDownloadsFile(this, item.name);

            if (outVFile == null) {
                throw new Exception("Failed to create output file in Downloads");
            }
            try (OutputStream os = outVFile.OpenWriter(this, false)) {
                sched.DecryptToOutput(this, item, chunkTempVFile, os);
            }

            // cleanup chunk.temp
            chunkTempVFile.Delete(this);
            updateNotification("Complete: " + item.name, 100, false);
        } catch (Exception e) {
            chunkTempVFile.Delete(this);
            updateNotification("Failed: " + item.name + " - " + e.getMessage(), -1, false);
        }

        stopSelf();
    }

    private Notification buildNotification(String text, int progress, boolean ongoing) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, FCApp.CHANNEL_DOWNLOAD)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("FalseCrypt")
                .setContentText(text)
                .setOngoing(ongoing);

        if (progress >= 0) {
            builder.setProgress(100, progress, false);
        } else {
            builder.setProgress(0, 0, false);
        }
        return builder.build();
    }

    private void updateNotification(String text, int progress, boolean ongoing) {
        Notification notif = buildNotification(text, progress, ongoing);
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        nm.notify(NOTIF_ID, notif);
    }
}
