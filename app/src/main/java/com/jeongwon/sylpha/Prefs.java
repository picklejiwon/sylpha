package com.jeongwon.sylpha;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/**
 * 앱 설정(SharedPreferences)과 고정 VAD 파라미터 모음.
 * 서비스는 OnSharedPreferenceChangeListener로 변경을 감지해 실행 중에도 바로 반영한다.
 *
 * 비밀번호·토큰 같은 비밀값은 여기(일반 설정 파일)에 저장하지 않는다 → SecretStore 참고.
 * 설정 JSON 내보내기는 SettingsJson의 허용 목록만 사용하므로 비밀값은 구조적으로 제외된다.
 */
public final class Prefs {

    private static final String NAME = "sylpha_prefs";

    // ---- 녹음/VAD 설정
    public static final String KEY_SENSITIVITY = "sensitivity";
    public static final String KEY_OFFSET_DB = "offset_db";
    public static final String KEY_BITRATE = "bitrate_bps";
    public static final String KEY_HANGOVER_MS = "hangover_ms";
    public static final String KEY_PREROLL_MS = "preroll_ms";
    public static final String KEY_AUTO_DELETE_GB = "auto_delete_gb";
    public static final String KEY_OPUS_UNAVAILABLE = "opus_unavailable";
    public static final String KEY_MAX_SEGMENT_MIN = "max_segment_min";

    // ---- 재부팅 후 "녹음 다시 켜기" 알림 (v0.2.1)
    /** 재부팅 직전에 녹음이 켜져 있었고 사용자가 직접 중지하지 않았는지 (내부 상태 — 설정 JSON 제외). */
    public static final String KEY_WAS_RECORDING_ACTIVE = "was_recording_active";
    /** 재부팅 후 녹음 재개 알림 스위치 (기본 ON). */
    public static final String KEY_BOOT_RESUME_NOTIFICATION = "boot_resume_notification_enabled";

    // ---- 마이크 입력 (v0.2.3)
    /** 블루투스 이어폰 마이크 우선(자동) 스위치 — 기본 ON. 끄면 내장 마이크 고정. */
    public static final String KEY_MIC_BT_PRIORITY = "mic_bt_priority";
    // ---- 마이크 입력 (v0.2.6)
    /** 미디어 재생 중 내장 마이크 유지(음질·볼륨 유지) 스위치 — 기본 ON. */
    public static final String KEY_MIC_MEDIA_BUILTIN = "mic_media_builtin";

    // ---- 저장 폴더(SAF)
    public static final String KEY_STORAGE_TREE_URI = "storage_tree_uri";
    public static final String KEY_STORAGE_LABEL = "storage_label";

    // ---- 백업 정책 (대상 스위치는 모두 기본 OFF)
    public static final String KEY_BACKUP_WEBDAV_ENABLED = "backup_webdav_enabled";
    public static final String KEY_BACKUP_WEBDAV_URL = "backup_webdav_url";
    public static final String KEY_BACKUP_WEBDAV_BASE_PATH = "backup_webdav_path";
    public static final String KEY_BACKUP_WEBDAV_USER = "backup_webdav_user";
    public static final String KEY_BACKUP_HTTP_ENABLED = "backup_http_enabled";
    public static final String KEY_BACKUP_HTTP_URL = "backup_http_url";
    public static final String KEY_BACKUP_GDRIVE_ENABLED = "backup_gdrive_enabled";
    public static final String KEY_BACKUP_GDRIVE_CLIENT_ID = "backup_gdrive_client_id";
    public static final String KEY_BACKUP_GDRIVE_FOLDER_ID = "backup_gdrive_folder_id";
    public static final String KEY_BACKUP_WIFI_ONLY = "backup_wifi_only";
    public static final String KEY_BACKUP_CHARGING_ONLY = "backup_charging_only";
    public static final String KEY_BACKUP_SCHEDULE_MODE = "backup_schedule_mode";
    public static final String KEY_BACKUP_DAILY_TIME = "backup_daily_time";
    public static final String KEY_BACKUP_INCLUDE_AUDIO = "backup_include_audio";
    public static final String KEY_BACKUP_AUTODELETE_DAYS = "backup_autodelete_days";

    // ---- 백업 마지막 실행 상태 (내보내기 제외)
    public static final String KEY_BACKUP_LAST_RUN_MS = "backup_last_run_ms";
    public static final String KEY_BACKUP_LAST_STATUS = "backup_last_status";
    public static final String KEY_BACKUP_LAST_MESSAGE = "backup_last_message";

    // ---- 앱 업데이터
    public static final String DEFAULT_UPDATE_URL = "https://api.github.com/repos/picklejiwon/sylpha/releases/latest";
    public static final String KEY_UPDATE_URL = "update_url";
    public static final String KEY_UPDATE_AUTO_CHECK = "update_auto_check";
    public static final String KEY_UPDATE_LAST_CHECK_MS = "update_last_check_ms";
    public static final String KEY_UPDATE_LAST_STATUS = "update_last_status";
    /** v0.2.2: 마지막 확인에서 발견한 더 새로운 릴리스 태그(없으면 "") — 상단 바 빨간 점 표시용. 설정 JSON 제외. */
    public static final String KEY_UPDATE_LATEST_TAG = "update_latest_tag";

    public static final String SENS_HIGH = "high";
    public static final String SENS_BALANCED = "balanced";
    public static final String SENS_LOW = "low";

    public static final int DEFAULT_BITRATE_BPS = 16000;
    public static final int DEFAULT_HANGOVER_MS = 2000;
    public static final int DEFAULT_PREROLL_MS = 800;
    public static final int DEFAULT_MAX_SEGMENT_MIN = 10;

    // 고정 VAD 파라미터
    public static final int SAMPLE_RATE = 16000;
    public static final int FRAME_MS = 20;
    public static final int FRAME_SAMPLES = 320; // 20ms @ 16kHz mono
    public static final int MIN_SPEECH_MS = 400;
    public static final int MAX_SEGMENT_MS = 10 * 60 * 1000; // 기본 분할 길이(10분) — 설정으로 5/10/30/60분 변경
    public static final int ZERO_RUN_FRAMES = 100; // 2초 연속 0 샘플 → 마이크 차단/통화로 판단

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ VAD·녹음

    public static String getSensitivity(Context c) {
        String v = sp(c).getString(KEY_SENSITIVITY, SENS_BALANCED);
        if (SENS_HIGH.equals(v) || SENS_LOW.equals(v)) return v;
        return SENS_BALANCED;
    }

    public static void setSensitivity(Context c, String v) {
        sp(c).edit().putString(KEY_SENSITIVITY, v).apply();
    }

    public static int getOffsetDb(Context c) {
        return clamp(sp(c).getInt(KEY_OFFSET_DB, 0), -6, 6);
    }

    public static void setOffsetDb(Context c, int v) {
        sp(c).edit().putInt(KEY_OFFSET_DB, clamp(v, -6, 6)).apply();
    }

    public static int getBitrateBps(Context c) {
        int v = sp(c).getInt(KEY_BITRATE, DEFAULT_BITRATE_BPS);
        if (v == 16000 || v == 24000 || v == 32000) return v;
        return DEFAULT_BITRATE_BPS;
    }

    public static void setBitrateBps(Context c, int v) {
        int n = (v == 16000 || v == 24000 || v == 32000) ? v : DEFAULT_BITRATE_BPS;
        sp(c).edit().putInt(KEY_BITRATE, n).apply();
    }

    public static int getHangoverMs(Context c) {
        int v = sp(c).getInt(KEY_HANGOVER_MS, DEFAULT_HANGOVER_MS);
        if (v == 1000 || v == 2000 || v == 3000) return v;
        return DEFAULT_HANGOVER_MS;
    }

    public static void setHangoverMs(Context c, int v) {
        int n = (v == 1000 || v == 2000 || v == 3000) ? v : DEFAULT_HANGOVER_MS;
        sp(c).edit().putInt(KEY_HANGOVER_MS, n).apply();
    }

    public static int getPrerollMs(Context c) {
        int v = sp(c).getInt(KEY_PREROLL_MS, DEFAULT_PREROLL_MS);
        if (v == 500 || v == 800 || v == 1200) return v;
        return DEFAULT_PREROLL_MS;
    }

    public static void setPrerollMs(Context c, int v) {
        int n = (v == 500 || v == 800 || v == 1200) ? v : DEFAULT_PREROLL_MS;
        sp(c).edit().putInt(KEY_PREROLL_MS, n).apply();
    }

    /** 0 = 끔(기본). 1 이상이면 그 GB를 넘을 때 가장 오래된 날짜부터 삭제. */
    public static int getAutoDeleteGb(Context c) {
        int v = sp(c).getInt(KEY_AUTO_DELETE_GB, 0);
        if (v == 0 || v == 2 || v == 5 || v == 10) return v;
        return 0;
    }

    public static void setAutoDeleteGb(Context c, int v) {
        int n = (v == 2 || v == 5 || v == 10) ? v : 0;
        sp(c).edit().putInt(KEY_AUTO_DELETE_GB, n).apply();
    }

    /** 구간 최대 분할 길이(분) — 5 / 10 / 30 / 60 (기본 10). */
    public static int getMaxSegmentMin(Context c) {
        int v = sp(c).getInt(KEY_MAX_SEGMENT_MIN, DEFAULT_MAX_SEGMENT_MIN);
        if (v == 5 || v == 10 || v == 30 || v == 60) return v;
        return DEFAULT_MAX_SEGMENT_MIN;
    }

    public static void setMaxSegmentMin(Context c, int v) {
        int n = (v == 5 || v == 10 || v == 30 || v == 60) ? v : DEFAULT_MAX_SEGMENT_MIN;
        sp(c).edit().putInt(KEY_MAX_SEGMENT_MIN, n).apply();
    }

    /** 이 기기에서 Opus 인코더가 실패해 AAC-LC 대체가 확정된 경우 true. */
    public static boolean isOpusUnavailable(Context c) {
        return sp(c).getBoolean(KEY_OPUS_UNAVAILABLE, false);
    }

    public static void setOpusUnavailable(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_OPUS_UNAVAILABLE, v).apply();
    }

    // ------------------------------------------------------------------ 재부팅 후 녹음 재개 알림

    /** 사용자가 녹음을 시작해 켜 둔 상태인지. 부팅 후 알림을 띄울지 판단한다. */
    public static boolean wasRecordingActive(Context c) {
        return sp(c).getBoolean(KEY_WAS_RECORDING_ACTIVE, false);
    }

    /**
     * 녹음 시작이 성공했을 때 true, 사용자가 직접 중지했을 때 false 로 저장한다.
     * 재부팅으로 강제 종료된 경우에는 onDestroy 에서 건드리지 않으므로 true 가 그대로 남는다.
     */
    public static void setRecordingActive(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_WAS_RECORDING_ACTIVE, v).apply();
    }

    /** "재부팅 후 녹음 재개 알림" 스위치 — 기본 ON. */
    public static boolean isBootResumeNotificationEnabled(Context c) {
        return sp(c).getBoolean(KEY_BOOT_RESUME_NOTIFICATION, true);
    }

    public static void setBootResumeNotificationEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_BOOT_RESUME_NOTIFICATION, v).apply();
    }

    // ------------------------------------------------------------------ 마이크 입력 (v0.2.3)

    /** 블루투스 이어폰 마이크 우선(자동) — 기본 ON. 끄면 내장 마이크 고정. */
    public static boolean isBtMicPriorityEnabled(Context c) {
        return sp(c).getBoolean(KEY_MIC_BT_PRIORITY, true);
    }

    public static void setBtMicPriorityEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_MIC_BT_PRIORITY, v).apply();
    }

    /** v0.2.6: 미디어 재생 중 내장 마이크 유지(음질·볼륨 유지) — 기본 ON. */
    public static boolean isMediaBuiltinEnabled(Context c) {
        return sp(c).getBoolean(KEY_MIC_MEDIA_BUILTIN, true);
    }

    public static void setMediaBuiltinEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_MIC_MEDIA_BUILTIN, v).apply();
    }

    // ------------------------------------------------------------------ 저장 폴더(SAF)

    public static String getStorageTreeUri(Context c) {
        String v = sp(c).getString(KEY_STORAGE_TREE_URI, "");
        return v == null ? "" : v;
    }

    public static void setStorageTreeUri(Context c, String v) {
        sp(c).edit().putString(KEY_STORAGE_TREE_URI, v == null ? "" : v).apply();
    }

    public static String getStorageLabel(Context c) {
        String v = sp(c).getString(KEY_STORAGE_LABEL, "");
        return v == null ? "" : v;
    }

    public static void setStorageLabel(Context c, String v) {
        sp(c).edit().putString(KEY_STORAGE_LABEL, v == null ? "" : v).apply();
    }

    // ------------------------------------------------------------------ 백업 정책

    public static BackupPolicy loadBackupPolicy(Context c) {
        SharedPreferences p = sp(c);
        BackupPolicy b = new BackupPolicy();
        b.webDavEnabled = p.getBoolean(KEY_BACKUP_WEBDAV_ENABLED, false);
        b.webDavUrl = safe(p.getString(KEY_BACKUP_WEBDAV_URL, ""));
        b.webDavBasePath = safe(p.getString(KEY_BACKUP_WEBDAV_BASE_PATH, "Sylpha"));
        b.webDavUser = safe(p.getString(KEY_BACKUP_WEBDAV_USER, ""));
        b.httpEnabled = p.getBoolean(KEY_BACKUP_HTTP_ENABLED, false);
        b.httpUrl = safe(p.getString(KEY_BACKUP_HTTP_URL, ""));
        b.gdriveEnabled = p.getBoolean(KEY_BACKUP_GDRIVE_ENABLED, false);
        b.gdriveClientId = safe(p.getString(KEY_BACKUP_GDRIVE_CLIENT_ID, ""));
        b.gdriveFolderId = safe(p.getString(KEY_BACKUP_GDRIVE_FOLDER_ID, ""));
        b.wifiOnly = p.getBoolean(KEY_BACKUP_WIFI_ONLY, true);
        b.chargingOnly = p.getBoolean(KEY_BACKUP_CHARGING_ONLY, true);
        String mode = p.getString(KEY_BACKUP_SCHEDULE_MODE, BackupPolicy.MODE_MANUAL);
        b.scheduleMode = BackupPolicy.isValidScheduleMode(mode) ? mode : BackupPolicy.MODE_MANUAL;
        String time = p.getString(KEY_BACKUP_DAILY_TIME, "03:00");
        b.dailyTime = BackupPolicy.isValidDailyTime(time) ? time : "03:00";
        b.includeAudio = p.getBoolean(KEY_BACKUP_INCLUDE_AUDIO, true);
        b.autoDeleteDays = BackupPolicy.normalizeAutoDeleteDays(p.getInt(KEY_BACKUP_AUTODELETE_DAYS, 0));
        return b;
    }

    public static void saveBackupPolicy(Context c, BackupPolicy b) {
        if (b == null) return;
        sp(c).edit()
                .putBoolean(KEY_BACKUP_WEBDAV_ENABLED, b.webDavEnabled)
                .putString(KEY_BACKUP_WEBDAV_URL, safe(b.webDavUrl))
                .putString(KEY_BACKUP_WEBDAV_BASE_PATH, safe(b.webDavBasePath))
                .putString(KEY_BACKUP_WEBDAV_USER, safe(b.webDavUser))
                .putBoolean(KEY_BACKUP_HTTP_ENABLED, b.httpEnabled)
                .putString(KEY_BACKUP_HTTP_URL, safe(b.httpUrl))
                .putBoolean(KEY_BACKUP_GDRIVE_ENABLED, b.gdriveEnabled)
                .putString(KEY_BACKUP_GDRIVE_CLIENT_ID, safe(b.gdriveClientId))
                .putString(KEY_BACKUP_GDRIVE_FOLDER_ID, safe(b.gdriveFolderId))
                .putBoolean(KEY_BACKUP_WIFI_ONLY, b.wifiOnly)
                .putBoolean(KEY_BACKUP_CHARGING_ONLY, b.chargingOnly)
                .putString(KEY_BACKUP_SCHEDULE_MODE, b.normalizedScheduleMode())
                .putString(KEY_BACKUP_DAILY_TIME, b.normalizedDailyTime())
                .putBoolean(KEY_BACKUP_INCLUDE_AUDIO, b.includeAudio)
                .putInt(KEY_BACKUP_AUTODELETE_DAYS, b.normalizedAutoDeleteDays())
                .apply();
    }

    public static long getBackupLastRunMs(Context c) {
        return sp(c).getLong(KEY_BACKUP_LAST_RUN_MS, 0L);
    }

    public static String getBackupLastStatus(Context c) {
        return safe(sp(c).getString(KEY_BACKUP_LAST_STATUS, ""));
    }

    public static String getBackupLastMessage(Context c) {
        return safe(sp(c).getString(KEY_BACKUP_LAST_MESSAGE, ""));
    }

    public static void setBackupLastResult(Context c, String status, String message, long runMs) {
        String msg = safe(message);
        if (msg.length() > 2000) msg = msg.substring(0, 2000);
        sp(c).edit()
                .putLong(KEY_BACKUP_LAST_RUN_MS, runMs)
                .putString(KEY_BACKUP_LAST_STATUS, safe(status))
                .putString(KEY_BACKUP_LAST_MESSAGE, msg)
                .apply();
    }

    // ------------------------------------------------------------------ 업데이터

    public static String getUpdateUrl(Context c) {
        String v = sp(c).getString(KEY_UPDATE_URL, DEFAULT_UPDATE_URL);
        if (v == null || v.trim().isEmpty()) return DEFAULT_UPDATE_URL;
        return v.trim();
    }

    public static void setUpdateUrl(Context c, String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty()) s = DEFAULT_UPDATE_URL;
        sp(c).edit().putString(KEY_UPDATE_URL, s).apply();
    }

    public static boolean isUpdateAutoCheck(Context c) {
        return sp(c).getBoolean(KEY_UPDATE_AUTO_CHECK, false);
    }

    public static void setUpdateAutoCheck(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_UPDATE_AUTO_CHECK, v).apply();
    }

    public static long getUpdateLastCheckMs(Context c) {
        return sp(c).getLong(KEY_UPDATE_LAST_CHECK_MS, 0L);
    }

    public static void setUpdateLastCheckMs(Context c, long v) {
        sp(c).edit().putLong(KEY_UPDATE_LAST_CHECK_MS, v).apply();
    }

    public static String getUpdateLastStatus(Context c) {
        return safe(sp(c).getString(KEY_UPDATE_LAST_STATUS, ""));
    }

    public static void setUpdateLastStatus(Context c, String v) {
        sp(c).edit().putString(KEY_UPDATE_LAST_STATUS, safe(v)).apply();
    }

    /** 마지막으로 확인한 "더 새로운" 릴리스 태그. 새 버전이 없거나 확인 전이면 빈 문자열. */
    public static String getUpdateLatestTag(Context c) {
        return safe(sp(c).getString(KEY_UPDATE_LATEST_TAG, ""));
    }

    public static void setUpdateLatestTag(Context c, String v) {
        sp(c).edit().putString(KEY_UPDATE_LATEST_TAG, safe(v)).apply();
    }

    // ------------------------------------------------------------------ 설정 JSON 가져오기 적용

    /**
     * SettingsJson.parseImport 결과(허용된 비밀값 없는 키만)를 검증해 반영한다.
     * 값이 형식에 맞지 않으면 그 항목은 건너뛴다. 적용한 항목 수를 돌려준다.
     */
    public static int applyImportedSettings(Context c, Map<String, Object> m) {
        if (m == null) return 0;
        int applied = 0;
        for (Map.Entry<String, Object> e : m.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (SettingsJson.isSecretKey(k)) continue;
            switch (k) {
                case KEY_SENSITIVITY:
                    if (v instanceof String && (SENS_HIGH.equals(v) || SENS_BALANCED.equals(v) || SENS_LOW.equals(v))) {
                        setSensitivity(c, (String) v);
                        applied++;
                    }
                    break;
                case KEY_OFFSET_DB:
                    if (v instanceof Number) {
                        setOffsetDb(c, ((Number) v).intValue());
                        applied++;
                    }
                    break;
                case KEY_BITRATE:
                    if (v instanceof Number) {
                        int x = ((Number) v).intValue();
                        if (x == 16000 || x == 24000 || x == 32000) {
                            setBitrateBps(c, x);
                            applied++;
                        }
                    }
                    break;
                case KEY_HANGOVER_MS:
                    if (v instanceof Number) {
                        int x = ((Number) v).intValue();
                        if (x == 1000 || x == 2000 || x == 3000) {
                            setHangoverMs(c, x);
                            applied++;
                        }
                    }
                    break;
                case KEY_PREROLL_MS:
                    if (v instanceof Number) {
                        int x = ((Number) v).intValue();
                        if (x == 500 || x == 800 || x == 1200) {
                            setPrerollMs(c, x);
                            applied++;
                        }
                    }
                    break;
                case KEY_AUTO_DELETE_GB:
                    if (v instanceof Number) {
                        int x = ((Number) v).intValue();
                        if (x == 0 || x == 2 || x == 5 || x == 10) {
                            setAutoDeleteGb(c, x);
                            applied++;
                        }
                    }
                    break;
                case KEY_MAX_SEGMENT_MIN:
                    if (v instanceof Number) {
                        int x = ((Number) v).intValue();
                        if (x == 5 || x == 10 || x == 30 || x == 60) {
                            setMaxSegmentMin(c, x);
                            applied++;
                        }
                    }
                    break;
                case KEY_BOOT_RESUME_NOTIFICATION:
                case KEY_MIC_BT_PRIORITY:
                case KEY_MIC_MEDIA_BUILTIN:
                case KEY_BACKUP_WEBDAV_ENABLED:
                    if (v instanceof Boolean) {
                        sp(c).edit().putBoolean(k, (Boolean) v).apply();
                        applied++;
                    }
                    break;
                case KEY_BACKUP_WEBDAV_URL:
                case KEY_BACKUP_WEBDAV_BASE_PATH:
                case KEY_BACKUP_WEBDAV_USER:
                case KEY_BACKUP_HTTP_URL:
                case KEY_BACKUP_GDRIVE_CLIENT_ID:
                case KEY_BACKUP_GDRIVE_FOLDER_ID:
                case KEY_UPDATE_URL:
                    if (v instanceof String) {
                        String s = ((String) v).trim();
                        if (s.length() > 1000) s = s.substring(0, 1000);
                        if (KEY_UPDATE_URL.equals(k) && s.isEmpty()) s = DEFAULT_UPDATE_URL;
                        if (s.startsWith("javascript:") || s.startsWith("file:")) break;
                        sp(c).edit().putString(k, s).apply();
                        applied++;
                    }
                    break;
                case KEY_BACKUP_HTTP_ENABLED:
                case KEY_BACKUP_GDRIVE_ENABLED:
                case KEY_BACKUP_WIFI_ONLY:
                case KEY_BACKUP_CHARGING_ONLY:
                case KEY_BACKUP_INCLUDE_AUDIO:
                case KEY_UPDATE_AUTO_CHECK:
                    if (v instanceof Boolean) {
                        sp(c).edit().putBoolean(k, (Boolean) v).apply();
                        applied++;
                    }
                    break;
                case KEY_BACKUP_SCHEDULE_MODE:
                    if (v instanceof String && BackupPolicy.isValidScheduleMode((String) v)) {
                        sp(c).edit().putString(k, (String) v).apply();
                        applied++;
                    }
                    break;
                case KEY_BACKUP_DAILY_TIME:
                    if (v instanceof String && BackupPolicy.isValidDailyTime((String) v)) {
                        sp(c).edit().putString(k, (String) v).apply();
                        applied++;
                    }
                    break;
                case KEY_BACKUP_AUTODELETE_DAYS:
                    if (v instanceof Number) {
                        int x = BackupPolicy.normalizeAutoDeleteDays(((Number) v).intValue());
                        sp(c).edit().putInt(k, x).apply();
                        applied++;
                    }
                    break;
                default:
                    break;
            }
        }
        return applied;
    }

    // ------------------------------------------------------------------ VAD 설정 빌드

    /** 민감도 프리셋별 노이즈 플로어 위 마진(dB) — 클수록 둔감. */
    public static double marginDb(String sens) {
        if (SENS_HIGH.equals(sens)) return 7.0;
        if (SENS_LOW.equals(sens)) return 18.0;
        return 12.0;
    }

    /** 민감도 프리셋별 절대 임계 하한(dBFS) — 아주 조용한 방에서도 이보다 더 예민해지지 않게. */
    public static double floorDb(String sens) {
        if (SENS_HIGH.equals(sens)) return -58.0;
        if (SENS_LOW.equals(sens)) return -45.0;
        return -52.0;
    }

    public static VadProcessor.Config buildVadConfig(Context c) {
        VadProcessor.Config cfg = new VadProcessor.Config();
        String sens = getSensitivity(c);
        cfg.sampleRate = SAMPLE_RATE;
        cfg.frameSamples = FRAME_SAMPLES;
        cfg.frameMs = FRAME_MS;
        cfg.marginDb = marginDb(sens);
        cfg.floorDb = floorDb(sens);
        cfg.offsetDb = getOffsetDb(c);
        cfg.prerollMs = getPrerollMs(c);
        cfg.hangoverMs = getHangoverMs(c);
        cfg.minSpeechMs = MIN_SPEECH_MS;
        cfg.maxSegmentMs = getMaxSegmentMin(c) * 60 * 1000;
        return cfg;
    }

    public static String bitrateKbpsLabel(int bps) {
        return (bps / 1000) + " kbps";
    }

    public static String codecLabel(String codecKey, int bitrateBps) {
        String name;
        if ("opus".equals(codecKey)) name = "Opus";
        else if ("aac".equals(codecKey)) name = "AAC-LC";
        else name = codecKey == null ? "" : codecKey;
        if (bitrateBps <= 0) bitrateBps = DEFAULT_BITRATE_BPS;
        return name + " " + bitrateKbpsLabel(bitrateBps);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static int clamp(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
}
