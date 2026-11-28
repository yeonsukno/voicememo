package com.claude.voicememo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import java.io.File;

/** Foreground service so recording continues while the screen is off or the app is in background. */
public class RecorderService extends Service {
    interface Listener {
        void onRecordingChanged();
    }

    static final String ACTION_STOP = "com.claude.voicememo.STOP";
    private static final String CHANNEL = "recording";

    static Listener listener;
    static boolean running;
    static long memoId = -1;
    static long startElapsed;
    static String error;
    static boolean discardNext;

    private MediaRecorder rec;
    private String path;
    private long myMemo = -1;
    private long myStart;

    static void start(android.content.Context c, long memoId) {
        Intent i = new Intent(c, RecorderService.class);
        i.putExtra("memo", memoId);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    static void stop(android.content.Context c) {
        c.stopService(new Intent(c, RecorderService.class));
    }

    private static void notifyListener() {
        if (listener != null) listener.onRecordingChanged();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (rec != null) return START_NOT_STICKY;
        myMemo = intent != null ? intent.getLongExtra("memo", -1) : -1;

        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(1, n);
        } catch (Exception e) {
            error = "녹음을 시작할 수 없습니다: " + e.getMessage();
            stopSelf();
            notifyListener();
            return START_NOT_STICKY;
        }
        if (myMemo < 0) {
            stopSelf();
            return START_NOT_STICKY;
        }

        File dir = new File(getFilesDir(), "recordings");
        dir.mkdirs();
        path = new File(dir, "rec_" + System.currentTimeMillis() + ".m4a").getAbsolutePath();
        try {
            rec = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioEncodingBitRate(96000);
            rec.setAudioSamplingRate(44100);
            rec.setAudioChannels(1);
            rec.setOutputFile(path);
            rec.prepare();
            rec.start();
            myStart = SystemClock.elapsedRealtime();
            running = true;
            memoId = myMemo;
            startElapsed = myStart;
            error = null;
            discardNext = false;
        } catch (Exception e) {
            error = "녹음을 시작할 수 없습니다. 마이크 권한을 확인해 주세요.";
            if (rec != null) {
                try { rec.release(); } catch (Exception ignored) {}
                rec = null;
            }
            new File(path).delete();
            path = null;
            stopSelf();
        }
        notifyListener();
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "녹음", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("녹음 중 표시");
            nm.createNotificationChannel(ch);
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, EditActivity.class);
        open.putExtra("memo", myMemo);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pOpen = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, RecorderService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent pStop = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(UI.R_DRAWABLE_IC_NOTIFY)
                .setContentTitle("녹음 중")
                .setContentText("탭하면 메모로 이동합니다")
                .setOngoing(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setUsesChronometer(true)
                .setColor(UI.RED)
                .setContentIntent(pOpen)
                .addAction(0, "정지", pStop);
        return b.build();
    }

    @Override
    public void onDestroy() {
        if (rec != null) {
            long dur = SystemClock.elapsedRealtime() - myStart;
            boolean ok = true;
            try {
                rec.stop();
            } catch (RuntimeException e) {
                ok = false; // stopped too quickly, no valid data
            }
            try { rec.release(); } catch (Exception ignored) {}
            rec = null;
            if (ok && !discardNext && path != null) {
                DB.get(this).addRec(myMemo, path, dur);
            } else if (path != null) {
                new File(path).delete();
                if (!ok && !discardNext) error = "녹음이 너무 짧습니다.";
            }
        }
        discardNext = false;
        running = false;
        memoId = -1;
        if (Build.VERSION.SDK_INT >= 24) stopForeground(Service.STOP_FOREGROUND_REMOVE);
        notifyListener();
        super.onDestroy();
    }
}
