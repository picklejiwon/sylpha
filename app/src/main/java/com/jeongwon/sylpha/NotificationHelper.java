package com.jeongwon.sylpha;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** 상시 표시(ongoing) 포그라운드 알림 — 상태, 오늘 저장량, 일시정지/재개·중지 버튼. */
public final class NotificationHelper {

    public static final String CHANNEL_ID = "sylpha_recorder";
    public static final int NOTIFICATION_ID = 4101;

    // v0.2.1: 재부팅 후 "녹음 다시 켜기" 알림 — 포그라운드 서비스 알림과 다른 채널·ID를 쓴다.
    public static final String BOOT_RESUME_CHANNEL_ID = "sylpha_boot_resume";
    public static final int BOOT_RESUME_NOTIFICATION_ID = 4102;

    private NotificationHelper() {}

    public static void ensureChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "실파 녹음 상태", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Sylpha(실파) 녹음 상태 알림");
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    public static String statusTitle(int state) {
        switch (state) {
            case RecorderStatus.STATE_LISTENING:
                return "말소리 대기 중";
            case RecorderStatus.STATE_RECORDING:
                return "녹음 중 · 말소리 저장";
            case RecorderStatus.STATE_PAUSED_USER:
                return "일시정지됨";
            case RecorderStatus.STATE_PAUSED_CALL:
                return "통화 중 일시정지";
            default:
                return "중지됨";
        }
    }

    public static String summaryText(Context ctx) {
        int state = RecorderStatus.state;
        if (state == RecorderStatus.STATE_PAUSED_CALL) {
            return "마이크가 다른 앱/통화에 잡혀 잠시 멈춤 · 돌아오면 자동 재개 · 오늘 말소리 "
                    + Formats.formatDuration(RecorderStatus.todaySpeechMs);
        }
        String codec = RecorderStatus.codecLabel;
        if (codec == null || codec.isEmpty()) {
            codec = Prefs.codecLabel("opus", Prefs.getBitrateBps(ctx));
        }
        return "오늘 말소리 " + Formats.formatDuration(RecorderStatus.todaySpeechMs)
                + " · " + Formats.formatBytes(RecorderStatus.todayBytes) + " · " + codec;
    }

    public static Notification build(Context ctx) {
        ensureChannel(ctx);
        int state = RecorderStatus.state;
        String title = statusTitle(state);
        String text = summaryText(ctx);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(ctx, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean paused = (state == RecorderStatus.STATE_PAUSED_USER || state == RecorderStatus.STATE_PAUSED_CALL);
        String toggleLabel = paused ? "재개" : "일시정지";
        int toggleIcon = paused ? android.R.drawable.ic_media_play : android.R.drawable.ic_media_pause;
        Intent toggle = new Intent(ctx, RecorderService.class);
        toggle.setAction(paused ? RecorderService.ACTION_RESUME : RecorderService.ACTION_PAUSE);
        PendingIntent togglePi = PendingIntent.getService(ctx, 2, toggle,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(ctx, RecorderService.class);
        stop.setAction(RecorderService.ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(ctx, 3, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(contentPi)
                .addAction(new Notification.Action.Builder(toggleIcon, toggleLabel, togglePi).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "중지", stopPi).build());
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }

    // ------------------------------------------------------------------ 재부팅 후 녹음 재개 알림 (v0.2.1)

    public static void ensureBootResumeChannel(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(BOOT_RESUME_CHANNEL_ID) != null) return;
        NotificationChannel ch = new NotificationChannel(BOOT_RESUME_CHANNEL_ID,
                "실파 재부팅 알림", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("휴대폰이 재부팅되어 녹음이 멈췄을 때 다시 켜도록 알리는 알림");
        nm.createNotificationChannel(ch);
    }

    /** 재부팅 후 한 번 탭하면 MainActivity 가 즉시 녹음을 시작하도록 만든 알림. */
    public static Notification buildBootResume(Context ctx) {
        ensureBootResumeChannel(ctx);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra(MainActivity.EXTRA_AUTO_START_RECORDING, true);
        PendingIntent contentPi = PendingIntent.getActivity(ctx, 11, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent action = new Intent(ctx, MainActivity.class);
        action.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        action.putExtra(MainActivity.EXTRA_AUTO_START_RECORDING, true);
        PendingIntent actionPi = PendingIntent.getActivity(ctx, 12, action,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(ctx, BOOT_RESUME_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_mic)
                .setContentTitle(BootResumePolicy.NOTIFICATION_TITLE)
                .setContentText(BootResumePolicy.NOTIFICATION_TEXT)
                .setStyle(new Notification.BigTextStyle().bigText(BootResumePolicy.NOTIFICATION_TEXT))
                .setAutoCancel(true)
                .setShowWhen(true)
                .setCategory(Notification.CATEGORY_RECOMMENDATION)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(contentPi)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_play, BootResumePolicy.ACTION_BUTTON_LABEL, actionPi).build())
                .build();
    }

    public static void showBootResume(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            nm.notify(BOOT_RESUME_NOTIFICATION_ID, buildBootResume(ctx));
        } catch (Exception ignored) {}
    }

    /** 녹음이 (다시) 시작되면 재부팅 재개 알림을 거둔다. */
    public static void cancelBootResume(Context ctx) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            nm.cancel(BOOT_RESUME_NOTIFICATION_ID);
        } catch (Exception ignored) {}
    }
}
