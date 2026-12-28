package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** 설정 JSON 내보내기/가져오기 — 비밀값 제외 단위 테스트 (순수 자바). */
public class SettingsJsonTest {

    private static Map<String, Object> samplePrefsWithSecrets() {
        Map<String, Object> m = new HashMap<>();
        // 일반 설정
        m.put(Prefs.KEY_SENSITIVITY, "high");
        m.put(Prefs.KEY_OFFSET_DB, 2);
        m.put(Prefs.KEY_BITRATE, 24000);
        m.put(Prefs.KEY_HANGOVER_MS, 3000);
        m.put(Prefs.KEY_PREROLL_MS, 1200);
        m.put(Prefs.KEY_AUTO_DELETE_GB, 0);
        m.put(Prefs.KEY_MAX_SEGMENT_MIN, 30);
        m.put(Prefs.KEY_BOOT_RESUME_NOTIFICATION, false);
        m.put(Prefs.KEY_BACKUP_WEBDAV_ENABLED, true);
        m.put(Prefs.KEY_BACKUP_WEBDAV_URL, "https://dav.example.com/");
        m.put(Prefs.KEY_BACKUP_WEBDAV_BASE_PATH, "Sylpha");
        m.put(Prefs.KEY_BACKUP_WEBDAV_USER, "jiwon");
        m.put(Prefs.KEY_BACKUP_HTTP_ENABLED, false);
        m.put(Prefs.KEY_BACKUP_HTTP_URL, "https://example.com/hook");
        m.put(Prefs.KEY_BACKUP_WIFI_ONLY, true);
        m.put(Prefs.KEY_BACKUP_CHARGING_ONLY, false);
        m.put(Prefs.KEY_BACKUP_SCHEDULE_MODE, "daily");
        m.put(Prefs.KEY_BACKUP_DAILY_TIME, "04:30");
        m.put(Prefs.KEY_BACKUP_INCLUDE_AUDIO, false);
        m.put(Prefs.KEY_BACKUP_AUTODELETE_DAYS, 7);
        m.put(Prefs.KEY_UPDATE_URL, "https://api.github.com/repos/test/repo/releases/latest");
        m.put(Prefs.KEY_UPDATE_AUTO_CHECK, true);
        // 비밀값(일반 설정 파일에 실수로 들어와도 내보내면 안 됨)
        m.put("backup_webdav_password", "SUPER_SECRET_PASSWORD_123");
        m.put("backup_http_token", "BearerSecretTokenXYZ");
        m.put("update_token", "ghp_secretTokenValue999");
        m.put("some_other_secret", "hidden-value");
        // 허용 목록에 없는 내부 상태
        m.put(Prefs.KEY_OPUS_UNAVAILABLE, true);
        m.put(Prefs.KEY_BACKUP_LAST_MESSAGE, "internal last run message");
        m.put(Prefs.KEY_BACKUP_LAST_STATUS, "ok");
        return m;
    }

    @Test
    public void export_excludesAllSecretValuesAndKeys() throws Exception {
        String json = SettingsJson.exportJson(samplePrefsWithSecrets(), "0.2.0", 1700000000000L);
        assertFalse(json.contains("SUPER_SECRET_PASSWORD_123"));
        assertFalse(json.contains("BearerSecretTokenXYZ"));
        assertFalse(json.contains("ghp_secretTokenValue999"));
        assertFalse(json.contains("hidden-value"));

        JSONObject settings = new JSONObject(stripGuard(json)).optJSONObject("settings");
        assertNotNull(settings);
        Iterator<String> it = settings.keys();
        while (it.hasNext()) {
            String k = it.next().toLowerCase(java.util.Locale.US);
            assertFalse("비밀 키가 내보내짐: " + k, k.contains("password"));
            assertFalse("비밀 키가 내보내짐: " + k, k.contains("token"));
            assertFalse("비밀 키가 내보내짐: " + k, k.contains("secret"));
        }
        // 허용 목록 외 내부 상태는 제외
        assertFalse(settings.has(Prefs.KEY_OPUS_UNAVAILABLE));
        assertFalse(settings.has(Prefs.KEY_BACKUP_LAST_MESSAGE));
        assertFalse(settings.has(Prefs.KEY_BACKUP_LAST_STATUS));
        // 정상 설정은 포함
        assertTrue(settings.has(Prefs.KEY_SENSITIVITY));
        assertEquals("high", settings.optString(Prefs.KEY_SENSITIVITY));
        assertTrue(settings.has(Prefs.KEY_BACKUP_WEBDAV_URL));
        assertTrue(settings.has(Prefs.KEY_UPDATE_AUTO_CHECK));
    }

    @Test
    public void export_hasMetadataAndRoundTripsThroughImport() throws Exception {
        String json = SettingsJson.exportJson(samplePrefsWithSecrets(), "0.2.0", 1700000000000L);
        JSONObject root = new JSONObject(stripGuard(json));
        assertEquals(SettingsJson.SCHEMA, root.optInt("schema"));
        assertEquals("Sylpha", root.optString("app"));
        assertEquals("0.2.0", root.optString("version"));
        assertEquals("2023-11-14T22:13:20Z", root.optString("exported_at"));

        Map<String, Object> imported = SettingsJson.parseImport(json);
        assertEquals("high", imported.get(Prefs.KEY_SENSITIVITY));
        assertEquals(24000, ((Number) imported.get(Prefs.KEY_BITRATE)).intValue());
        assertEquals(30, ((Number) imported.get(Prefs.KEY_MAX_SEGMENT_MIN)).intValue());
        assertEquals(false, imported.get(Prefs.KEY_BOOT_RESUME_NOTIFICATION));
        assertEquals("https://dav.example.com/", imported.get(Prefs.KEY_BACKUP_WEBDAV_URL));
        assertEquals(true, imported.get(Prefs.KEY_UPDATE_AUTO_CHECK));
        assertFalse(imported.containsKey("backup_webdav_password"));
        assertFalse(imported.containsKey("backup_http_token"));
        assertFalse(imported.containsKey("update_token"));
        assertFalse(imported.containsKey(Prefs.KEY_OPUS_UNAVAILABLE));
        // 내보낸 항목 수 = 허용 목록 중 비밀값 아닌 키 수 중 맵에 있던 것
        assertTrue(imported.size() > 10);
    }

    @Test
    public void import_ignoresSecretKeysEvenIfPresentInFile() {
        String json = "{"
                + "\"schema\":1,\"app\":\"Sylpha\","
                + "\"settings\":{"
                + "\"sensitivity\":\"low\","
                + "\"backup_webdav_password\":\"evil\","
                + "\"backup_http_token\":\"evil-token\","
                + "\"update_token\":\"evil-update-token\","
                + "\"unknown_key\":\"x\","
                + "\"bitrate_bps\":99999"
                + "}}";
        Map<String, Object> imported = SettingsJson.parseImport(json);
        assertEquals("low", imported.get(Prefs.KEY_SENSITIVITY));
        assertFalse(imported.containsKey("backup_webdav_password"));
        assertFalse(imported.containsKey("backup_http_token"));
        assertFalse(imported.containsKey("update_token"));
        assertFalse(imported.containsKey("unknown_key"));
        // bitrate_bps=99999는 허용 목록에 있으므로 맵에는 들어오지만 Prefs.applyImportedSettings가 범위 검사로 거른다
        assertEquals(99999, ((Number) imported.get(Prefs.KEY_BITRATE)).intValue());
    }

    @Test
    public void import_rejectsMalformedInput() {
        try {
            SettingsJson.parseImport("not json");
            fail("잘못된 JSON은 예외여야 한다");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("JSON"));
        }
        try {
            SettingsJson.parseImport("{\"schema\":99,\"settings\":{}}");
            fail("다른 schema는 예외여야 한다");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("schema"));
        }
        try {
            SettingsJson.parseImport("{\"schema\":1}");
            fail("settings 누락은 예외여야 한다");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("settings"));
        }
        try {
            SettingsJson.parseImport("   ");
            fail("빈 파일은 예외여야 한다");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void secretKeyDetection() {
        assertTrue(SettingsJson.isSecretKey("backup_webdav_password"));
        assertTrue(SettingsJson.isSecretKey("myToken"));
        assertTrue(SettingsJson.isSecretKey("client_secret"));
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_BOOT_RESUME_NOTIFICATION));
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_BACKUP_WEBDAV_USER));
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_UPDATE_URL));
        assertTrue(SettingsJson.exportableKeys().size() >= 20);
    }

    /** org.json의 toString(2)// 직렬화 결과는 유효한 JSON — 이중 인코딩 여부만 방어 */
    private static String stripGuard(String json) {
        return json;
    }
}
