package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** 순수 자바 VAD 상태 기계 단위 테스트 (JVM에서 실행, Android 의존 없음). */
public class VadProcessorTest {

    private static final int FRAME = 320;

    private static class Rec implements VadProcessor.Listener {
        int startCount = 0;
        long lastStartMs = -1;
        int lastBufferedCount = 0;
        long lastStartSpeechMs = 0;

        int frameCount = 0;
        int limitCount = 0;
        long lastLimitMs = -1;

        int endCount = 0;
        long lastEndMs = -1;
        long lastDurationMs = -1;
        long lastEndSpeechMs = -1;

        final List<long[]> silences = new ArrayList<>();
        double lastDb = -100.0;
        boolean lastVoiced = false;

        @Override
        public void onSegmentStart(long startMs, List<short[]> bufferedPcm, long speechMs) {
            startCount++;
            lastStartMs = startMs;
            lastBufferedCount = bufferedPcm.size();
            lastStartSpeechMs = speechMs;
        }

        @Override
        public void onFrame(short[] frame, long frameStartMs) {
            frameCount++;
        }

        @Override
        public void onSegmentEnd(long endMs, long durationMs, long speechMs) {
            endCount++;
            lastEndMs = endMs;
            lastDurationMs = durationMs;
            lastEndSpeechMs = speechMs;
        }

        @Override
        public void onSegmentLimit(long endMs) {
            limitCount++;
            lastLimitMs = endMs;
        }

        @Override
        public void onSilence(long startMs, long endMs) {
            silences.add(new long[]{startMs, endMs});
        }

        @Override
        public void onLevel(double db, boolean voiced, double noiseFloorDb, double thresholdDb) {
            lastDb = db;
            lastVoiced = voiced;
        }
    }

    private static short[] frame(double amp, int phaseSeed) {
        short[] f = new short[FRAME];
        for (int i = 0; i < FRAME; i++) {
            double v = amp * Math.sin(2.0 * Math.PI * 300.0 * (i + phaseSeed) / 16000.0);
            f[i] = (short) Math.round(v);
        }
        return f;
    }

    private static final short[] SILENCE = new short[FRAME];

    private static VadProcessor.Config smallConfig() {
        VadProcessor.Config c = new VadProcessor.Config();
        c.marginDb = 12.0;
        c.floorDb = -52.0;
        c.offsetDb = 0.0;
        c.prerollMs = 200;   // 10 프레임
        c.hangoverMs = 2000; // 100 프레임
        c.minSpeechMs = 200; // 10 프레임
        c.maxSegmentMs = 600000;
        c.stationaryGuardMs = 3000;
        return c;
    }

    private static VadProcessor.Config defaultConfig() {
        VadProcessor.Config c = new VadProcessor.Config();
        c.prerollMs = 800;   // 40 프레임
        c.hangoverMs = 2000; // 100 프레임
        c.minSpeechMs = 400; // 20 프레임
        c.maxSegmentMs = 600000;
        c.stationaryGuardMs = 3000;
        return c;
    }

    /** 말소리처럼 프레임마다 크기가 출렁이는 신호 (dB 표준편차 큼) */
    private static short[] speechFrame(int i) {
        double[] amps = {9000, 2500, 5000, 1200};
        return frame(amps[i % amps.length], (i * 37) % 53);
    }

    @Test
    public void silenceOnly_recordsTimeRangeNoSegment() {
        Rec rec = new Rec();
        VadProcessor v = new VadProcessor(defaultConfig(), rec);
        v.reset(0);
        for (int i = 0; i < 100; i++) v.process(SILENCE, i * 20L);
        v.flush(2000L);

        assertEquals(0, rec.startCount);
        assertEquals(0, rec.endCount);
        assertEquals(1, rec.silences.size());
        assertEquals(0L, rec.silences.get(0)[0]);
        assertEquals(2000L, rec.silences.get(0)[1]);
    }

    @Test
    public void speechBurst_withPrerollAndHangover() {
        Rec rec = new Rec();
        VadProcessor v = new VadProcessor(defaultConfig(), rec);
        v.reset(0);

        int i = 0;
        for (int k = 0; k < 50; k++) v.process(SILENCE, (i++) * 20L);       // 무음 1000ms
        for (int k = 0; k < 30; k++) v.process(speechFrame(k), (i++) * 20L); // 말소리 600ms
        for (int k = 0; k < 150; k++) v.process(SILENCE, (i++) * 20L);      // 무음 3000ms
        v.flush(i * 20L); // 4600ms

        assertEquals(1, rec.startCount);
        assertEquals(1, rec.endCount);
        // 프리롤 800ms(40프레임) + 후보 400ms(20프레임)
        assertEquals(60, rec.lastBufferedCount);
        assertEquals(200L, rec.lastStartMs);
        assertEquals(400L, rec.lastStartSpeechMs);
        assertEquals(3600L, rec.lastEndMs);
        assertEquals(3400L, rec.lastDurationMs);
        assertEquals(600L, rec.lastEndSpeechMs);

        assertEquals(2, rec.silences.size());
        assertEquals(0L, rec.silences.get(0)[0]);
        assertEquals(200L, rec.silences.get(0)[1]);
        assertEquals(3600L, rec.silences.get(1)[0]);
        assertEquals(4600L, rec.silences.get(1)[1]);
    }

    @Test
    public void shortBlip_isIgnored() {
        Rec rec = new Rec();
        VadProcessor v = new VadProcessor(defaultConfig(), rec);
        v.reset(0);

        int i = 0;
        for (int k = 0; k < 10; k++) v.process(SILENCE, (i++) * 20L);
        for (int k = 0; k < 5; k++) v.process(speechFrame(k), (i++) * 20L); // 100ms < 최소 400ms
        for (int k = 0; k < 185; k++) v.process(SILENCE, (i++) * 20L);
        v.flush(i * 20L);

        assertEquals(0, rec.startCount);
        assertEquals(1, rec.silences.size());
        assertEquals(0L, rec.silences.get(0)[0]);
        assertEquals(i * 20L, rec.silences.get(0)[1]);
    }

    @Test
    public void shortPauseInsideHangover_staysOneSegment() {
        Rec rec = new Rec();
        VadProcessor v = new VadProcessor(defaultConfig(), rec);
        v.reset(0);

        int i = 0;
        for (int k = 0; k < 20; k++) v.process(SILENCE, (i++) * 20L);
        for (int k = 0; k < 25; k++) v.process(speechFrame(k), (i++) * 20L);
        for (int k = 0; k < 80; k++) v.process(SILENCE, (i++) * 20L); // 1600ms < 여운 2000ms
        for (int k = 0; k < 25; k++) v.process(speechFrame(k), (i++) * 20L);
        for (int k = 0; k < 150; k++) v.process(SILENCE, (i++) * 20L);
        v.flush(i * 20L);

        assertEquals(1, rec.startCount);
        assertEquals(1, rec.endCount);
        assertEquals(0L, rec.lastStartMs);
        assertEquals(5000L, rec.lastEndMs);
        assertEquals(5000L, rec.lastDurationMs);
    }

    @Test
    public void maxSegmentDuration_rollsOver() {
        Rec rec = new Rec();
        VadProcessor.Config c = smallConfig();
        c.maxSegmentMs = 1000; // 1초마다 자동 분할
        VadProcessor v = new VadProcessor(c, rec);
        v.reset(0);

        for (int i = 0; i < 150; i++) v.process(speechFrame(i), i * 20L);
        v.flush(3000L);

        assertEquals(1, rec.startCount);
        assertEquals(2, rec.limitCount);
        assertEquals(2000L, rec.lastLimitMs); // 1000ms, 2000ms 시점에 분할
        assertEquals(1, rec.endCount);
        assertEquals(3000L, rec.lastEndMs);
        assertEquals(1000L, rec.lastDurationMs);
    }

    @Test
    public void steadyNoise_isNotRecordedAndRaisesNoiseFloor() {
        Rec rec = new Rec();
        VadProcessor.Config c = smallConfig();
        c.minSpeechMs = 400;
        c.stationaryGuardMs = 3000;
        VadProcessor v = new VadProcessor(c, rec);
        v.resetAll(0);
        double before = v.getNoiseFloorDb();

        short[] steady = frame(6000, 0); // 매 프레임 동일 → dB 표준편차 0
        for (int i = 0; i < 200; i++) v.process(steady, i * 20L);
        v.flush(4000L);

        assertEquals(0, rec.startCount);
        assertEquals(0, rec.endCount);
        assertTrue("노이즈 플로어가 올라가야 함", v.getNoiseFloorDb() > before);
        assertEquals(1, rec.silences.size());
        assertEquals(0L, rec.silences.get(0)[0]);
        assertEquals(4000L, rec.silences.get(0)[1]);
    }

    @Test
    public void computeDb_knownValues() {
        assertEquals(-100.0, VadProcessor.computeDb(SILENCE, FRAME), 0.001);
        double full = VadProcessor.computeDb(frame(32767, 0), FRAME);
        // 피크 32767 사인파의 RMS ≈ 0.707 → 약 -3 dBFS
        assertTrue(full > -3.5 && full < -2.5);
    }
}
