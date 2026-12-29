package com.jeongwon.sylpha;

/**
 * 서비스(RecorderService)와 화면(MainActivity 등)이 같은 프로세스 안에서
 * 실시간 상태를 공유하는 홀더. 모든 필드는 volatile — 화면은 300ms마다 폴링한다.
 */
public final class RecorderStatus {

    public static final int STATE_STOPPED = 0;
    public static final int STATE_LISTENING = 1;
    public static final int STATE_RECORDING = 2;
    public static final int STATE_PAUSED_USER = 3;
    public static final int STATE_PAUSED_CALL = 4;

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

    /** v0.2.4: 지금 열려 있는(아직 닫히지 않아 저장 전인) 말소리 구간의 시작 시각(epoch ms). 없으면 0. */
    public static volatile long openSegmentStartMs = 0;

    private RecorderStatus() {}
}
