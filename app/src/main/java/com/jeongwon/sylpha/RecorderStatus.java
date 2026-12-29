package com.jeongwon.sylpha;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 서비스(RecorderService)와 화면(MainActivity 등)이 같은 프로세스 안에서
 * 실시간 상태를 공유하는 홀더. 모든 필드는 volatile — 화면은 300ms마다 폴링한다.
 *
 * v0.2.5: 녹음 중에도 "오늘 요약"의 시간이 1초 단위로 누적되도록,
 *   - 아직 저장되지 않은(열려 있는) 말소리 구간의 시작 시각 openSegmentStartMs
 *   - 아직 저장되지 않은(열려 있는) 무음 구간의 시작 시각 openSilenceStartMs
 * 를 두고, 순수 헬퍼(liveTodaySpeechMs / liveTodaySilenceMs)로 nowMs 기준 오늘 몫만 계산한다.
 */
public final class RecorderStatus {

    public static final int STATE_STOPPED = 0;
    public static final int STATE_LISTENING = 1;
    public static final int STATE_RECORDING = 2;
    public static final int STATE_PAUSED_USER = 3;
    public static final int STATE_PAUSED_CALL = 4;

    /** 열려 있는 구간이 없을 때의 시작 시각 값 (v0.2.5: 0 대신 -1) */
    public static final long NONE = -1L;

    public static volatile boolean running = false;
    public static volatile int state = STATE_STOPPED;

    public static volatile double db = -100.0;
    public static volatile boolean voiced = false;
    public static volatile double noiseFloorDb = -55.0;
    public static volatile double thresholdDb = -52.0;

    public static volatile String todayDay = "";
    public static volatile long todaySpeechMs = 0;
    public static volatile long todaySilenceMs = 0;
    public static volatile long todayBytes = 0;
    public static volatile int todaySegments = 0;

    /** 현재(마지막으로 연) 구간의 실제 코덱 라벨 예: "Opus 16 kbps" */
    public static volatile String codecLabel = "";
    /** 오늘 마지막으로 저장된 구간의 코덱 라벨 */
    public static volatile String lastCodecLabel = "";
    public static volatile String lastError = "";

    /** v0.2.4: 지금 열려 있는(아직 닫히지 않아 저장 전인) 말소리 구간의 시작 시각(epoch ms). 없으면 -1. */
    public static volatile long openSegmentStartMs = NONE;
    /** v0.2.5: 지금 이어지고 있는(아직 저장 전인) 무음 구간의 시작 시각(epoch ms). 없으면 -1. */
    public static volatile long openSilenceStartMs = NONE;

    /** v0.2.6: 현재 사용 중인 입력 마이크 라우트 (MicRoutePolicy.ROUTE_*). 메인 화면 상태 표시용. */
    public static volatile int micRoute = MicRoutePolicy.ROUTE_BUILTIN;
    /** v0.2.6: 미디어 재생 때문에 내장 마이크를 유지 중인지 (전환 사유 표시용). */
    public static volatile boolean mediaHold = false;

    private RecorderStatus() {}

    // ------------------------------------------------------------------ v0.2.5 실시간 누적 헬퍼 (순수 자바)

    /** nowMs가 속한 날의 로컬 자정(0시) epoch ms. */
    public static long startOfDayMs(long nowMs) {
        return startOfDayMs(nowMs, TimeZone.getDefault());
    }

    /** 지정한 시간대 기준 자정(0시) epoch ms. */
    public static long startOfDayMs(long nowMs, TimeZone tz) {
        Calendar c = Calendar.getInstance(tz != null ? tz : TimeZone.getDefault(), Locale.KOREA);
        c.setTimeInMillis(nowMs);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /**
     * 열려 있는 구간(시작 시각 startMs)이 nowMs 기준 "오늘"에 쌓은 시간(ms).
     * <ul>
     *   <li>startMs가 없으면(NONE 이하) 0</li>
     *   <li>자정을 넘겨 열려 있으면 오늘 자정 이후 분만 합산</li>
     *   <li>시계가 뒤로 간 경우(startMs &gt; nowMs) 등 음수가 되면 0</li>
     * </ul>
     */
    public static long liveSegmentMs(long startMs, long nowMs) {
        if (startMs <= 0 || nowMs <= 0) return 0L;
        long dayStart = startOfDayMs(nowMs);
        long from = Math.max(startMs, dayStart);
        long d = nowMs - from;
        return d > 0 ? d : 0L;
    }

    /** 아직 저장 전인 말소리 구간이 오늘 자정 이후 쌓은 시간(ms). */
    public static long liveTodaySpeechMs(long nowMs) {
        return liveSegmentMs(openSegmentStartMs, nowMs);
    }

    /** 아직 저장 전인 무음 구간이 오늘 자정 이후 쌓은 시간(ms). */
    public static long liveTodaySilenceMs(long nowMs) {
        return liveSegmentMs(openSilenceStartMs, nowMs);
    }

    /** 저장된 오늘 말소리 시간 + 열려 있는 말소리 구간의 오늘 몫. */
    public static long todaySpeechLiveMs(long savedMs, long nowMs) {
        return Math.max(0L, savedMs) + liveTodaySpeechMs(nowMs);
    }

    /** 저장된 오늘 무음 시간 + 열려 있는 무음 구간의 오늘 몫. */
    public static long todaySilenceLiveMs(long savedMs, long nowMs) {
        return Math.max(0L, savedMs) + liveTodaySilenceMs(nowMs);
    }
}
