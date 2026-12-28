package com.jeongwon.sylpha;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

import java.util.Calendar;

/**
 * 백업 예약(JobScheduler) — RecorderService와 무관하게 시스템이 조건(Wi-Fi·충전)을 만족할 때만 깨운다.
 * 대상이 모두 OFF(기본)이거나 예약 모드가 '수동만'이면 아무 작업도 등록하지 않는다.
 * setPersisted를 쓰지 않으므로(추가 권한 없음) 재부팅 뒤에는 앱을 한 번 열 때 reschedule()이 다시 잡는다.
 */
public final class BackupScheduler {

    public static final int JOB_PERIODIC_6H = 4201;
    public static final int JOB_DAILY = 4202;

    private static final long PERIOD_6H_MS = 6L * 60L * 60L * 1000L;
    private static final long FLEX_6H_MS = 30L * 60L * 1000L;

    private BackupScheduler() {}

    /** 현재 정책에 맞춰 예약을 다시 잡는다(기존 예약 취소 후). 앱을 열 때마다 불러도 안전하다. */
    public static void reschedule(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            js.cancel(JOB_PERIODIC_6H);
            js.cancel(JOB_DAILY);
            BackupPolicy p = Prefs.loadBackupPolicy(ctx);
            if (!p.anyEnabled()) return;
            String mode = p.normalizedScheduleMode();
            if (BackupPolicy.MODE_PERIODIC_6H.equals(mode)) {
                JobInfo info = baseBuilder(ctx, JOB_PERIODIC_6H, p)
                        .setPeriodic(PERIOD_6H_MS, FLEX_6H_MS)
                        .build();
                js.schedule(info);
            } else if (BackupPolicy.MODE_DAILY.equals(mode)) {
                scheduleDailyNext(ctx);
            }
        } catch (Exception ignored) {}
    }

    /** 다음 '매일 시각'(로컬 HH:mm)에 한 번 실행되도록 예약. 실행 후 BackupJobService가 다시 이 함수를 부른다. */
    public static void scheduleDailyNext(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            js.cancel(JOB_DAILY);
            BackupPolicy p = Prefs.loadBackupPolicy(ctx);
            if (!p.anyEnabled() || !BackupPolicy.MODE_DAILY.equals(p.normalizedScheduleMode())) return;
            long delay = delayUntilNextDaily(p.normalizedDailyTime(), System.currentTimeMillis());
            JobInfo info = baseBuilder(ctx, JOB_DAILY, p)
                    .setMinimumLatency(Math.max(1000L, delay))
                    .build();
            js.schedule(info);
        } catch (Exception ignored) {}
    }

    private static JobInfo.Builder baseBuilder(Context ctx, int jobId, BackupPolicy p) {
        JobInfo.Builder b = new JobInfo.Builder(jobId, new ComponentName(ctx, BackupJobService.class));
        b.setRequiredNetworkType(p.wifiOnly ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY);
        b.setRequiresCharging(p.chargingOnly);
        b.setPersisted(false);
        return b;
    }

    /** 지금부터 다음 'HH:mm'까지 남은 밀리초. */
    static long delayUntilNextDaily(String hhmm, long nowMs) {
        int minutes = BackupPolicy.dailyTimeMinutes(hhmm);
        if (minutes < 0) minutes = 3 * 60;
        Calendar now = Calendar.getInstance();
        now.setTimeInMillis(nowMs);
        Calendar next = Calendar.getInstance();
        next.setTimeInMillis(nowMs);
        next.set(Calendar.HOUR_OF_DAY, minutes / 60);
        next.set(Calendar.MINUTE, minutes % 60);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (!next.after(now)) next.add(Calendar.DAY_OF_YEAR, 1);
        return next.getTimeInMillis() - nowMs;
    }
}
