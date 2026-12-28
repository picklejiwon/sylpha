package com.jeongwon.sylpha;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 앱 설정(SharedPreferences)과 고정 VAD 파라미터 모음.
 * 서비스는 OnSharedPreferenceChangeListener로 변경을 감지해 실행 중에도 바로 반영한다.
 */
public final class Prefs {

    private static final String NAME = "sylpha_prefs";

    public static final String KEY_SENSITIVITY = "sensitivity";
    public static final String KEY_OFFSET_DB = "offset_db";
    public static final String KEY_BITRATE = "bitrate_bps";
    public static final String KEY_HANGOVER_MS = "hangover_ms";
    public static final String KEY_PREROLL_MS = "preroll_ms";
    public static final String KEY_AUTO_DELETE_GB = "auto_delete_gb";
    public static final String KEY_OPUS_UNAVAILABLE = "opus_unavailable";

    public static final String SENS_HIGH = "high";
    public static final String SENS_BALANCED = "balanced";
    public static final String SENS_LOW = "low";

    public static final int DEFAULT_BITRATE_BPS = 16000;
    public static final int DEFAULT_HANGOVER_MS = 2000;
    public static final int DEFAULT_PREROLL_MS = 800;

    // 고정 VAD 파라미터
    public static final int SAMPLE_RATE = 16000;
    public static final int FRAME_MS = 20;
    public static final int FRAME_SAMPLES = 320; // 20ms @ 16kHz mono
    public static final int MIN_SPEECH_MS = 400;
    public static final int MAX_SEGMENT_MS = 10 * 60 * 1000; // 10분마다 새 파일로 분할
    public static final int ZERO_RUN_FRAMES = 100; // 2초 연속 0 샘플 → 마이크 차단/통화로 판단

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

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

    /** 이 기기에서 Opus 인코더가 실패해 AAC-LC 대체가 확정된 경우 true. */
    public static boolean isOpusUnavailable(Context c) {
        return sp(c).getBoolean(KEY_OPUS_UNAVAILABLE, false);
    }

    public static void setOpusUnavailable(Context c, boolean v) {
        sp(c).edit().putBoolean(KEY_OPUS_UNAVAILABLE, v).apply();
    }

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
        cfg.maxSegmentMs = MAX_SEGMENT_MS;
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

    private static int clamp(int v, int lo, int hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
}
