package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** v0.2.1 재부팅 후 "녹음 다시 켜기" 알림 규칙 — 순수 자바 단위 테스트. */
public class BootResumePolicyTest {

    @Test
    public void notifyOnlyWhenSwitchOnAndRecordingWasActive() {
        assertTrue(BootResumePolicy.shouldNotify(true, true));
        assertFalse(BootResumePolicy.shouldNotify(true, false));
        assertFalse(BootResumePolicy.shouldNotify(false, true));
        assertFalse(BootResumePolicy.shouldNotify(false, false));
    }

    @Test
    public void recognizesBootCompletedAndQuickBootActions() {
        assertTrue(BootResumePolicy.isBootAction("android.intent.action.BOOT_COMPLETED"));
        assertTrue(BootResumePolicy.isBootAction("android.intent.action.QUICKBOOT_POWERON"));
        assertTrue(BootResumePolicy.isBootAction("com.htc.intent.action.QUICKBOOT_POWERON"));
    }

    @Test
    public void ignoresUnrelatedActions() {
        assertFalse(BootResumePolicy.isBootAction(null));
        assertFalse(BootResumePolicy.isBootAction(""));
        assertFalse(BootResumePolicy.isBootAction("android.intent.action.MY_PACKAGE_REPLACED"));
        assertFalse(BootResumePolicy.isBootAction("android.intent.action.AIRPLANE_MODE"));
        assertFalse(BootResumePolicy.isBootAction("com.jeongwon.sylpha.action.START"));
    }

    @Test
    public void notificationTextsMatchBrief() {
        assertEquals("Sylpha — 녹음 다시 켜기", BootResumePolicy.NOTIFICATION_TITLE);
        assertEquals("휴대폰이 재부팅되어 녹음이 멈췄습니다. 탭하면 바로 다시 시작합니다.", BootResumePolicy.NOTIFICATION_TEXT);
        assertEquals("녹음 시작", BootResumePolicy.ACTION_BUTTON_LABEL);
    }

    @Test
    public void bootResumeToggleIsExportedButRecordingActiveStateIsNot() {
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_BOOT_RESUME_NOTIFICATION));
        assertTrue(SettingsJson.exportableKeys().contains(Prefs.KEY_BOOT_RESUME_NOTIFICATION));
        assertFalse(SettingsJson.EXPORT_KEYS.contains(Prefs.KEY_WAS_RECORDING_ACTIVE));
    }
}
