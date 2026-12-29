package com.jeongwon.sylpha;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * 설정 JSON 내보내기/가져오기 — 비밀번호·Bearer 토큰·시크릿은 절대 내보내지 않고 가져오지도 않는다.
 * 허용 목록(EXPORT_KEYS)에 있는 일반 설정만 다룬다. 순수 자바 — 단위 테스트 대상.
 */
public final class SettingsJson {

    public static final int SCHEMA = 1;

    /** 내보내기 허용 키 목록(비밀값 키는 애초에 포함되지 않는다). */
    public static final List<String> EXPORT_KEYS = Collections.unmodifiableList(Arrays.asList(
            Prefs.KEY_SENSITIVITY,
            Prefs.KEY_OFFSET_DB,
            Prefs.KEY_BITRATE,
            Prefs.KEY_HANGOVER_MS,
            Prefs.KEY_PREROLL_MS,
            Prefs.KEY_AUTO_DELETE_GB,
            Prefs.KEY_MAX_SEGMENT_MIN,
            Prefs.KEY_BOOT_RESUME_NOTIFICATION,
            Prefs.KEY_MIC_BT_PRIORITY,
            Prefs.KEY_MIC_MEDIA_BUILTIN,
            Prefs.KEY_BACKUP_WEBDAV_ENABLED,
            Prefs.KEY_BACKUP_WEBDAV_URL,
            Prefs.KEY_BACKUP_WEBDAV_BASE_PATH,
            Prefs.KEY_BACKUP_WEBDAV_USER,
            Prefs.KEY_BACKUP_HTTP_ENABLED,
            Prefs.KEY_BACKUP_HTTP_URL,
            Prefs.KEY_BACKUP_GDRIVE_ENABLED,
            Prefs.KEY_BACKUP_GDRIVE_CLIENT_ID,
            Prefs.KEY_BACKUP_GDRIVE_FOLDER_ID,
            Prefs.KEY_BACKUP_WIFI_ONLY,
            Prefs.KEY_BACKUP_CHARGING_ONLY,
            Prefs.KEY_BACKUP_SCHEDULE_MODE,
            Prefs.KEY_BACKUP_DAILY_TIME,
            Prefs.KEY_BACKUP_INCLUDE_AUDIO,
            Prefs.KEY_BACKUP_AUTODELETE_DAYS,
            Prefs.KEY_UPDATE_URL,
            Prefs.KEY_UPDATE_AUTO_CHECK
    ));

    /** 방어용: 키 이름에 이런 단어가 들어가면 내보내기·가져오기 모두에서 제외한다. */
    private static final String[] SECRET_MARKERS = {"password", "passwd", "token", "secret", "credential"};

    private static final int MAX_VALUE_LENGTH = 2048;

    private SettingsJson() {}

    public static boolean isSecretKey(String key) {
        if (key == null) return true;
        String lower = key.toLowerCase(Locale.US);
        for (String m : SECRET_MARKERS) {
            if (lower.contains(m)) return true;
        }
        return false;
    }

    /**
     * 설정 JSON 문자열 생성. prefsMap에는 SharedPreferences.getAll() 같은 맵을 넘긴다.
     * 허용 목록 + 비밀값 아님 + 단순 타입(Boolean/Number/String)인 값만 포함된다.
     */
    public static String exportJson(Map<String, ?> prefsMap, String appVersion, long nowMs) {
        JSONObject root = new JSONObject();
        JSONObject settings = new JSONObject();
        try {
            if (prefsMap != null) {
                for (String key : EXPORT_KEYS) {
                    if (isSecretKey(key)) continue;
                    Object v = prefsMap.get(key);
                    if (v == null) continue;
                    if (!(v instanceof Boolean || v instanceof Number || v instanceof String)) continue;
                    settings.put(key, v);
                }
            }
            root.put("schema", SCHEMA);
            root.put("app", "Sylpha");
            root.put("version", appVersion == null ? "" : appVersion);
            root.put("exported_at", isoUtc(nowMs));
            root.put("settings", settings);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * 설정 JSON 가져오기 — 허용 목록에 있고 비밀값이 아닌 항목만 Map으로 돌려준다.
     * 형식이 잘못되었으면 IllegalArgumentException.
     */
    public static Map<String, Object> parseImport(String json) {
        if (json == null || json.trim().isEmpty()) throw new IllegalArgumentException("빈 파일입니다");
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 형식이 아닙니다");
        }
        int schema = root.optInt("schema", -1);
        if (schema != SCHEMA) throw new IllegalArgumentException("지원하지 않는 설정 파일입니다 (schema=" + schema + ")");
        JSONObject settings = root.optJSONObject("settings");
        if (settings == null) throw new IllegalArgumentException("settings 항목이 없습니다");
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : EXPORT_KEYS) {
            if (isSecretKey(key)) continue;
            if (!settings.has(key) || settings.isNull(key)) continue;
            Object v = settings.opt(key);
            if (v instanceof Boolean || v instanceof Number) {
                out.put(key, v);
            } else if (v instanceof String) {
                String s = (String) v;
                if (s.length() > MAX_VALUE_LENGTH) s = s.substring(0, MAX_VALUE_LENGTH);
                out.put(key, s);
            }
        }
        return out;
    }

    /** 내보낼 항목 이름 목록(테스트·문서용). */
    public static List<String> exportableKeys() {
        List<String> out = new ArrayList<>();
        for (String k : EXPORT_KEYS) {
            if (!isSecretKey(k)) out.add(k);
        }
        return out;
    }

    private static String isoUtc(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }
}
