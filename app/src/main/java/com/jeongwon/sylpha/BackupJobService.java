package com.jeongwon.sylpha;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * JobScheduler가 조건 충족 시 깨우는 백업 작업.
 * 별도 스레드에서 BackupManager.run()만 호출하며 RecorderService와 어떤 상태도 공유하지 않는다.
 */
public class BackupJobService extends JobService {

    @Override
    public boolean onStartJob(final JobParameters params) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    BackupManager.run(getApplicationContext());
                } catch (Throwable ignored) {}
                if (params != null && params.getJobId() == BackupScheduler.JOB_DAILY) {
                    BackupScheduler.scheduleDailyNext(getApplicationContext());
                }
                jobFinished(params, false);
            }
        }, "sylpha-backup-job");
        t.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true; // 조건이 깨져 중단되면 시스템이 다시 예약하도록 재시도 요청
    }
}
