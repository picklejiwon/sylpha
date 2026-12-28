package com.jeongwon.sylpha;

/**
 * 재부팅 후 "녹음 다시 켜기" 알림을 띄울지 결정하는 순수 자바 규칙(단위 테스트 대상).
 *
 * Android 14+의 BOOT_COMPLETED 백그라운드 제한 때문에 부팅 직후 마이크 포그라운드 서비스를
 * 자동으로 시작할 수 없다. 대신 사용자가 녹음을 켜 두었다가 직접 중지하지 않은 상태에서
 * 기기가 재부팅되면, 한 번 탭해 바로 녹음을 재개할 수 있는 알림을 띄운다.
 * (배터리 상태와는 무관 — 배터리 모니터링 기능은 두지 않는다.)
 */
public final class BootResumePolicy {

    public static final String ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED";
    public static final String ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON";
    public static final String ACTION_QUICKBOOT_POWERON_HTC = "com.htc.intent.action.QUICKBOOT_POWERON";

    public static final String NOTIFICATION_TITLE = "Sylpha — 녹음 다시 켜기";
    public static final String NOTIFICATION_TEXT = "휴대폰이 재부팅되어 녹음이 멈췄습니다. 탭하면 바로 다시 시작합니다.";
    public static final String ACTION_BUTTON_LABEL = "녹음 시작";

    private BootResumePolicy() {}

    /** 부팅 완료 계열 브로드캐스트인지 (삼성 등 빠른 부팅 액션 포함). */
    public static boolean isBootAction(String action) {
        if (action == null) return false;
        return ACTION_BOOT_COMPLETED.equals(action)
                || ACTION_QUICKBOOT_POWERON.equals(action)
                || ACTION_QUICKBOOT_POWERON_HTC.equals(action);
    }

    /**
     * 알림을 띄울 조건 — 설정 스위치가 켜져 있고(기본 ON) + 재부팅 직전 녹음이 켜져 있었어야 한다.
     * 사용자가 직접 녹음을 중지했다면 wasRecordingActive 가 false 라 알림을 띄우지 않는다.
     */
    public static boolean shouldNotify(boolean bootResumeNotificationEnabled, boolean wasRecordingActive) {
        return bootResumeNotificationEnabled && wasRecordingActive;
    }
}
