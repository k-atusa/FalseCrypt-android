package com.example.k7falsecrypt;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;

import java.io.File;

/**
 * Application singleton.
 * Holds the Scheduler instance shared between Activities and Services.
 * Cleans up temp files on startup.
 */
public class FCApp extends Application {
    public static final String CHANNEL_DOWNLOAD = "fc_download";
    private Core.Scheduler scheduler;

    @Override
    public void onCreate() {
        super.onCreate();
        cleanupTempFiles();
        createNotificationChannel();
    }

    public Core.Scheduler getScheduler() {
        return scheduler;
    }

    public void setScheduler(Core.Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    private void cleanupTempFiles() {
        File accTemp = new File(getFilesDir(), "account.temp");
        if (accTemp.exists()) accTemp.delete();
        File chunkTemp = new File(getFilesDir(), "chunk.temp");
        if (chunkTemp.exists()) chunkTemp.delete();
    }

    private void createNotificationChannel() {
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_DOWNLOAD,
                "File Download",
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setDescription("FalseCrypt file download progress");
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(channel);
    }
}
