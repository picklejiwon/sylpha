package com.jeongwon.sylpha;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * 부팅 완료 브로드캐스트 수신 (v0.2.1).
 *
 * 부팅 직후에는 Android 14+ 정책상 마이크 포그라운드 서비스를 바로 시작할 수 없으므로
 * 서비스는 시작하지 않고, "녹음 다시 켜기" 알림만 띄운다. 사용자가 알림을 한 번 탭하면
 * MainActivity → RecorderService 로 녹음이 재개된다.
 *
 * 조건: 재부팅 후 녹음 재개 알림 스위치 ON(기본 ON) + 재부팅 전 녹음이 켜져 있었음(직접 중지 안 함).
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!BootResumePolicy.isBootAction(intent.getAction())) return;

        Context app = context.getApplicationContext();
        if (!BootResumePolicy.shouldNotify(
                Prefs.isBootResumeNotificationEnabled(app),
                Prefs.wasRecordingActive(app))) {
            return;
        }
        // Android 13+ 알림 권한이 없으면 알림을 표시할 수 없으므로 조용히 건너뛴다.
        if (Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationHelper.showBootResume(app);
        // v0.2.2: 재부팅으로 서비스가 멈춘 상태를 홈 위젯에도 반영("대기")
        SylphaWidgetProvider.refreshWidget(app);
    }
}
