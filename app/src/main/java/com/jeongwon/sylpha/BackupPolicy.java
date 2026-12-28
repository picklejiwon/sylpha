package com.jeongwon.sylpha;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 백업 정책 모델 — 비밀번호·토큰 같은 비밀값은 이 모델에 담지 않는다(별도 SecretStore).
 * 순수 자바 — Android 의존 없음(단위 테스트 대상).
 */
public final class BackupPolicy {

    public static final String MODE_MANUAL = "manual";
    public static final String MODE_DAILY = "daily";
    public static final String MODE_PERIODIC_6H = "periodic6h";

    public static final int[] ALLOWED_AUTODELETE_DAYS = new int[]{0, 7, 30, 90};

    // 대상 (모두 기본 OFF)
    public boolean webDavEnabled = false;
    public String webDavUrl = "";
    public String webDavBasePath = "Sylpha";
    public String webDavUser = "";

    public boolean httpEnabled = false;
    public String httpUrl = "";

    public boolean gdriveEnabled = false;
    public String gdriveClientId = "";
    public String gdriveFolderId = "";

    // 공통 정책
    public boolean wifiOnly = true;
    public boolean chargingOnly = true;
    public String scheduleMode = MODE_MANUAL;
    public String dailyTime = "03:00";
    public boolean includeAudio = true;
    public int autoDeleteDays = 0;

    public boolean anyEnabled() {
        return webDavEnabled || httpEnabled || gdriveEnabled;
    }

    /** 켜진 대상 키 목록 ("webdav", "http", "gdrive" 순). */
    public List<String> enabledTargets() {
        List<String> out = new ArrayList<>();
        if (webDavEnabled) out.add("webdav");
        if (httpEnabled) out.add("http");
        if (gdriveEnabled) out.add("gdrive");
        return out;
    }

    public String normalizedScheduleMode() {
        return isValidScheduleMode(scheduleMode) ? scheduleMode : MODE_MANUAL;
    }

    public String normalizedDailyTime() {
        return isValidDailyTime(dailyTime) ? dailyTime : "03:00";
    }

    public int normalizedAutoDeleteDays() {
        for (int d : ALLOWED_AUTODELETE_DAYS) {
            if (d == autoDeleteDays) return d;
        }
        return 0;
    }

    public static boolean isValidScheduleMode(String s) {
        return MODE_MANUAL.equals(s) || MODE_DAILY.equals(s) || MODE_PERIODIC_6H.equals(s);
    }

    /** 24시간제 HH:mm 형식만 허용 (예: 03:00, 23:30). */
    public static boolean isValidDailyTime(String s) {
        return dailyTimeMinutes(s) >= 0;
    }

    /** "HH:mm" → 0~1439분. 형식이 틀리면 -1. */
    public static int dailyTimeMinutes(String s) {
        if (s == null || s.length() != 5 || s.charAt(2) != ':') return -1;
        int h1 = s.charAt(0) - '0';
        int h2 = s.charAt(1) - '0';
        int m1 = s.charAt(3) - '0';
        int m2 = s.charAt(4) - '0';
        if (h1 < 0 || h1 > 9 || h2 < 0 || h2 > 9 || m1 < 0 || m1 > 9 || m2 < 0 || m2 > 9) return -1;
        int h = h1 * 10 + h2;
        int m = m1 * 10 + m2;
        if (h > 23 || m > 59) return -1;
        return h * 60 + m;
    }

    public static String formatDailyTime(int minutes) {
        int m = Math.max(0, Math.min(23 * 60 + 59, minutes));
        return String.format(java.util.Locale.US, "%02d:%02d", m / 60, m % 60);
    }

    /** 이 정책의 직렬화(비밀값 없음). */
    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("webDavEnabled", webDavEnabled);
            o.put("webDavUrl", webDavUrl == null ? "" : webDavUrl);
            o.put("webDavBasePath", webDavBasePath == null ? "" : webDavBasePath);
            o.put("webDavUser", webDavUser == null ? "" : webDavUser);
            o.put("httpEnabled", httpEnabled);
            o.put("httpUrl", httpUrl == null ? "" : httpUrl);
            o.put("gdriveEnabled", gdriveEnabled);
            o.put("gdriveClientId", gdriveClientId == null ? "" : gdriveClientId);
            o.put("gdriveFolderId", gdriveFolderId == null ? "" : gdriveFolderId);
            o.put("wifiOnly", wifiOnly);
            o.put("chargingOnly", chargingOnly);
            o.put("scheduleMode", normalizedScheduleMode());
            o.put("dailyTime", normalizedDailyTime());
            o.put("includeAudio", includeAudio);
            o.put("autoDeleteDays", normalizedAutoDeleteDays());
        } catch (Exception ignored) {}
        return o;
    }

    /** 관대한 역직렬화 — 없는 항목은 기본값, 잘못된 값은 정규화. */
    public static BackupPolicy fromJson(JSONObject o) {
        BackupPolicy p = new BackupPolicy();
        if (o == null) return p;
        p.webDavEnabled = o.optBoolean("webDavEnabled", false);
        p.webDavUrl = o.optString("webDavUrl", "");
        p.webDavBasePath = o.optString("webDavBasePath", "Sylpha");
        p.webDavUser = o.optString("webDavUser", "");
        p.httpEnabled = o.optBoolean("httpEnabled", false);
        p.httpUrl = o.optString("httpUrl", "");
        p.gdriveEnabled = o.optBoolean("gdriveEnabled", false);
        p.gdriveClientId = o.optString("gdriveClientId", "");
        p.gdriveFolderId = o.optString("gdriveFolderId", "");
        p.wifiOnly = o.optBoolean("wifiOnly", true);
        p.chargingOnly = o.optBoolean("chargingOnly", true);
        String mode = o.optString("scheduleMode", MODE_MANUAL);
        p.scheduleMode = isValidScheduleMode(mode) ? mode : MODE_MANUAL;
        String time = o.optString("dailyTime", "03:00");
        p.dailyTime = isValidDailyTime(time) ? time : "03:00";
        p.includeAudio = o.optBoolean("includeAudio", true);
        p.autoDeleteDays = normalizeAutoDeleteDays(o.optInt("autoDeleteDays", 0));
        return p;
    }

    public static int normalizeAutoDeleteDays(int days) {
        for (int d : ALLOWED_AUTODELETE_DAYS) {
            if (d == days) return d;
        }
        return 0;
    }
}
