package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Locale;

/** 백업 정책 모델 — 기본값(모두 OFF)·직렬화·정규화 단위 테스트 (순수 자바). */
public class BackupPolicyTest {

    @Test
    public void defaults_areAllOffAndSafe() {
        BackupPolicy p = new BackupPolicy();
        assertFalse(p.webDavEnabled);
        assertFalse(p.httpEnabled);
        assertFalse(p.gdriveEnabled);
        assertFalse("기본값에서는 어떤 대상도 활성화되어 있으면 안 된다", p.anyEnabled());
        assertTrue(p.enabledTargets().isEmpty());
        assertTrue("Wi-Fi 전용 기본 ON", p.wifiOnly);
        assertTrue("충전 중 전용 기본 ON", p.chargingOnly);
        assertEquals(BackupPolicy.MODE_MANUAL, p.scheduleMode);
        assertEquals("03:00", p.dailyTime);
        assertTrue("오디오 포함 기본", p.includeAudio);
        assertEquals("자동 삭제 기본 OFF", 0, p.autoDeleteDays);
        assertEquals("Sylpha", p.webDavBasePath);
    }

    @Test
    public void jsonRoundTrip_preservesValues() throws Exception {
        BackupPolicy p = new BackupPolicy();
        p.webDavEnabled = true;
        p.webDavUrl = "https://dav.example.com/remote.php/dav/files/me/";
        p.webDavBasePath = "Sylpha/backup";
        p.webDavUser = "jiwon";
        p.httpEnabled = true;
        p.httpUrl = "https://example.com/hook";
        p.gdriveEnabled = true;
        p.gdriveClientId = "1234.apps.googleusercontent.com";
        p.gdriveFolderId = "folder-abc";
        p.wifiOnly = false;
        p.chargingOnly = false;
        p.scheduleMode = BackupPolicy.MODE_DAILY;
        p.dailyTime = "23:45";
        p.includeAudio = false;
        p.autoDeleteDays = 30;

        BackupPolicy q = BackupPolicy.fromJson(new JSONObject(p.toJson().toString()));
        assertTrue(q.webDavEnabled);
        assertEquals(p.webDavUrl, q.webDavUrl);
        assertEquals("Sylpha/backup", q.webDavBasePath);
        assertEquals("jiwon", q.webDavUser);
        assertTrue(q.httpEnabled);
        assertEquals("https://example.com/hook", q.httpUrl);
        assertTrue(q.gdriveEnabled);
        assertEquals("1234.apps.googleusercontent.com", q.gdriveClientId);
        assertEquals("folder-abc", q.gdriveFolderId);
        assertFalse(q.wifiOnly);
        assertFalse(q.chargingOnly);
        assertEquals(BackupPolicy.MODE_DAILY, q.scheduleMode);
        assertEquals("23:45", q.dailyTime);
        assertFalse(q.includeAudio);
        assertEquals(30, q.autoDeleteDays);
        assertTrue(q.anyEnabled());
        assertEquals(Arrays.asList("webdav", "http", "gdrive"), q.enabledTargets());
    }

    @Test
    public void json_neverContainsSecretFields() {
        BackupPolicy p = new BackupPolicy();
        p.webDavUrl = "https://dav.example.com/";
        p.webDavUser = "user";
        p.httpUrl = "https://hook.example.com/";
        String json = p.toJson().toString().toLowerCase(Locale.US);
        assertFalse(json.contains("password"));
        assertFalse(json.contains("token"));
        assertFalse(json.contains("secret"));
        Iterator<String> it = p.toJson().keys();
        while (it.hasNext()) {
            String key = it.next().toLowerCase(Locale.US);
            assertFalse(key.contains("password"));
            assertFalse(key.contains("token"));
            assertFalse(key.contains("secret"));
        }
    }

    @Test
    public void fromJson_normalizesInvalidValues() {
        JSONObject o = new JSONObject();
        // 예전 형식·손상된 값 방어
        try {
            o.put("scheduleMode", "every-minute");
            o.put("dailyTime", "25:99");
            o.put("autoDeleteDays", 3);
            o.put("webDavEnabled", true);
        } catch (Exception ignored) {}
        BackupPolicy p = BackupPolicy.fromJson(o);
        assertEquals(BackupPolicy.MODE_MANUAL, p.scheduleMode);
        assertEquals("03:00", p.dailyTime);
        assertEquals(0, p.autoDeleteDays);
        assertTrue(p.webDavEnabled);
        // null 입력 → 기본값
        BackupPolicy d = BackupPolicy.fromJson(null);
        assertFalse(d.anyEnabled());
        assertEquals(BackupPolicy.MODE_MANUAL, d.scheduleMode);
    }

    @Test
    public void dailyTimeValidation() {
        assertTrue(BackupPolicy.isValidDailyTime("00:00"));
        assertTrue(BackupPolicy.isValidDailyTime("03:00"));
        assertTrue(BackupPolicy.isValidDailyTime("23:59"));
        assertFalse(BackupPolicy.isValidDailyTime("24:00"));
        assertFalse(BackupPolicy.isValidDailyTime("3:00"));
        assertFalse(BackupPolicy.isValidDailyTime("12:60"));
        assertFalse(BackupPolicy.isValidDailyTime("ab:cd"));
        assertFalse(BackupPolicy.isValidDailyTime(null));
        assertEquals(180, BackupPolicy.dailyTimeMinutes("03:00"));
        assertEquals(23 * 60 + 59, BackupPolicy.dailyTimeMinutes("23:59"));
        assertEquals(-1, BackupPolicy.dailyTimeMinutes("bad"));
        assertEquals("03:00", BackupPolicy.formatDailyTime(180));
        assertEquals("23:59", BackupPolicy.formatDailyTime(23 * 60 + 59));
    }

    @Test
    public void scheduleModeValidationAndAutoDeleteAllowlist() {
        assertTrue(BackupPolicy.isValidScheduleMode(BackupPolicy.MODE_MANUAL));
        assertTrue(BackupPolicy.isValidScheduleMode(BackupPolicy.MODE_DAILY));
        assertTrue(BackupPolicy.isValidScheduleMode(BackupPolicy.MODE_PERIODIC_6H));
        assertFalse(BackupPolicy.isValidScheduleMode("hourly"));
        assertEquals(0, BackupPolicy.normalizeAutoDeleteDays(1));
        assertEquals(7, BackupPolicy.normalizeAutoDeleteDays(7));
        assertEquals(0, BackupPolicy.normalizeAutoDeleteDays(-5));
    }
}
