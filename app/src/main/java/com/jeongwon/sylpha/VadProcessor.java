package com.jeongwon.sylpha;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 순수 자바 경량 적응형 VAD(말소리 구간 검출기) — Android API에 의존하지 않아 단위 테스트 가능.
 *
 * <ul>
 *   <li>프레임(20ms · 16kHz mono PCM16)별 RMS → dBFS 계산</li>
 *   <li>무음 구간에서 노이즈 플로어를 천천히 상·하향 추적 (적응형 임계값)</li>
 *   <li>프리롤 링 버퍼: 말소리 감지 직전 오디오(최대 1.2초)도 함께 포함해 앞부분이 잘리지 않음</li>
 *   <li>후보 확인: 최소 말소리 길이(0.4초) + dB 변동성(일정한 생활 소음은 말소리로 보지 않음)</li>
 *   <li>행오버(무음 여운): 말소리가 끝난 뒤 이만큼 조용하면 구간 종료</li>
 *   <li>최대 구간 길이(10분): onSegmentLimit → 서비스가 새 파일로 이어서 저장</li>
 * </ul>
 *
 * 상태: SILENCE → CANDIDATE(프리롤+후보 버퍼링) → RECORDING → (행오버 만료) → SILENCE
 */
public class VadProcessor {

    public interface Listener {
        /** 말소리 구간 확정 — bufferedPcm은 프리롤 + 후보 프레임(시간순) */
        void onSegmentStart(long startMs, List<short[]> bufferedPcm, long speechMs);

        /** 녹음 중인 구간에 다음 프레임 전달 */
        void onFrame(short[] frame, long frameStartMs);

        /** 구간 종료 — endMs는 마지막 프레임 끝 시각 */
        void onSegmentEnd(long endMs, long durationMs, long speechMs);

        /** 최대 구간 길이 도달 — 현재 구간을 닫고 새 구간을 이어서 시작해야 함 */
        void onSegmentLimit(long endMs);

        /** 무음 구간(오디오 없음) — startMs ~ endMs */
        void onSilence(long startMs, long endMs);

        /** 프레임별 레벨(UI 미터용) */
        void onLevel(double db, boolean voiced, double noiseFloorDb, double thresholdDb);
    }

    public static class Config {
        public int sampleRate = 16000;
        public int frameSamples = 320;
        public int frameMs = 20;
        public double marginDb = 12.0;
        public double floorDb = -52.0;
        public double offsetDb = 0.0;
        public double releaseHysteresisDb = 3.0;
        /** 후보 프레임 dB 표준편차가 이 값보다 작으면 정지 소음으로 판단 (말소리는 보통 수 dB 이상 출렁임) */
        public double stationaryStdDb = 1.2;
        /** 정지 소음 후보를 이만큼 지켜봐도 변동이 없으면 노이즈 플로어를 올리고 후보 취소 */
        public int stationaryGuardMs = 3000;
        public int prerollMs = 800;
        public int hangoverMs = 2000;
        public int minSpeechMs = 400;
        public int maxSegmentMs = 600000;
    }

    private static class Frame {
        final short[] pcm;
        final long t;

        Frame(short[] pcm, long t) {
            this.pcm = pcm;
            this.t = t;
        }
    }

    private static final int ST_SILENCE = 0;
    private static final int ST_CANDIDATE = 1;
    private static final int ST_RECORDING = 2;

    private static final int RING_MAX = 64; // 최대 1.2초(60프레임) 수용
    private static final double NOISE_MIN_DB = -90.0;
    private static final double NOISE_MAX_DB = -25.0;
    private static final double INITIAL_NOISE_DB = -55.0;

    private volatile Config cfg;
    private Listener listener;

    private int state = ST_SILENCE;
    private double noiseFloorDb = INITIAL_NOISE_DB;
    private boolean prevVoiced = false;
    private long silenceStartMs = -1;
    private long lastFrameEndMs = -1;

    // 프리롤 링 버퍼 (고정 크기, 평소 무음 구간에서는 할당 없음)
    private final short[][] ringBuf = new short[RING_MAX][];
    private final long[] ringTime = new long[RING_MAX];
    private int ringCount = 0;
    private int ringNext = 0;

    // 후보(프리롤 + 후보 프레임) 버퍼
    private final List<Frame> pending = new ArrayList<>();
    private int candidateFrames = 0;
    private double candDbSum = 0.0;
    private double candDbSqSum = 0.0;
    private long pendingSpeechMs = 0;
    private long lastSpeechMs = -1;

    // 현재 녹음 구간
    private long segmentStartMs = -1;
    private long segSpeechMs = 0;

    public VadProcessor(Config config, Listener listener) {
        this.cfg = config != null ? config : new Config();
        this.listener = listener;
    }

    public void setConfig(Config config) {
        if (config != null) this.cfg = config;
    }

    public int getState() {
        return state;
    }

    public double getNoiseFloorDb() {
        return noiseFloorDb;
    }

    public double thresholdDb() {
        Config c = cfg;
        double base = Math.max(noiseFloorDb + c.marginDb, c.floorDb);
        return clamp(base + c.offsetDb, -80.0, -10.0);
    }

    /** 서비스 시작·재개 시 상태 초기화. 노이즈 플로어 학습값은 유지. */
    public void reset(long nowMs) {
        state = ST_SILENCE;
        pending.clear();
        candidateFrames = 0;
        candDbSum = 0.0;
        candDbSqSum = 0.0;
        pendingSpeechMs = 0;
        lastSpeechMs = -1;
        clearRing();
        prevVoiced = false;
        silenceStartMs = nowMs;
        segmentStartMs = -1;
        segSpeechMs = 0;
        lastFrameEndMs = nowMs;
    }

    /** 서비스 첫 시작: 노이즈 플로어까지 초기값으로. */
    public void resetAll(long nowMs) {
        noiseFloorDb = INITIAL_NOISE_DB;
        reset(nowMs);
    }

    /** 프레임 하나 처리. pcm은 재사용 버퍼여도 됨(필요 시 내부에서 복사). */
    public void process(short[] pcm, long frameStartMs) {
        Config c = cfg;
        int n = Math.min(pcm.length, c.frameSamples);
        double db = computeDb(pcm, n);
        double threshold = thresholdDb();
        double release = threshold - c.releaseHysteresisDb;
        boolean voiced = db >= (prevVoiced ? release : threshold);
        prevVoiced = voiced;
        long frameEndMs = frameStartMs + c.frameMs;
        if (frameEndMs > lastFrameEndMs) lastFrameEndMs = frameEndMs;

        if (state == ST_SILENCE) {
            if (voiced) {
                beginCandidate(pcm, n, frameStartMs, frameEndMs, db);
            } else {
                pushRing(pcm, n, frameStartMs);
                adaptNoise(db);
            }
        } else if (state == ST_CANDIDATE) {
            addCandidateFrame(pcm, n, frameStartMs, frameEndMs, db, voiced);
        } else { // ST_RECORDING
            if (frameStartMs - segmentStartMs >= c.maxSegmentMs) {
                if (listener != null) listener.onSegmentLimit(frameStartMs);
                segmentStartMs = frameStartMs;
                segSpeechMs = 0;
            }
            if (listener != null) listener.onFrame(pcm, frameStartMs);
            if (voiced) {
                lastSpeechMs = frameEndMs;
                segSpeechMs += c.frameMs;
            }
            if (frameEndMs - lastSpeechMs >= c.hangoverMs) {
                long endMs = frameEndMs;
                if (listener != null) listener.onSegmentEnd(endMs, endMs - segmentStartMs, segSpeechMs);
                state = ST_SILENCE;
                silenceStartMs = endMs;
                segmentStartMs = -1;
                segSpeechMs = 0;
                clearRing();
                pushRing(pcm, n, frameStartMs);
            }
        }
        if (listener != null) listener.onLevel(db, voiced, noiseFloorDb, threshold);
    }

    /** 일시정지·중지 시 호출: 열려 있는 구간을 닫고 열려 있는 무음 간격을 기록한 뒤 초기화. */
    public void flush(long endMs) {
        if (state == ST_RECORDING) {
            long e = lastFrameEndMs > 0 ? lastFrameEndMs : endMs;
            if (listener != null) listener.onSegmentEnd(e, e - segmentStartMs, segSpeechMs);
            silenceStartMs = -1;
        } else {
            if (silenceStartMs >= 0 && endMs > silenceStartMs && listener != null) {
                listener.onSilence(silenceStartMs, endMs);
            }
            silenceStartMs = -1;
        }
        state = ST_SILENCE;
        pending.clear();
        clearRing();
        candidateFrames = 0;
        candDbSum = 0.0;
        candDbSqSum = 0.0;
        pendingSpeechMs = 0;
        lastSpeechMs = -1;
        segmentStartMs = -1;
        segSpeechMs = 0;
        prevVoiced = false;
    }

    // ---------------------------------------------------------------------

    private void beginCandidate(short[] pcm, int n, long frameStartMs, long frameEndMs, double db) {
        Config c = cfg;
        pending.clear();
        int startIdx = (ringNext - ringCount + RING_MAX) % RING_MAX;
        for (int i = 0; i < ringCount; i++) {
            int idx = (startIdx + i) % RING_MAX;
            if (ringBuf[idx] != null) {
                pending.add(new Frame(Arrays.copyOf(ringBuf[idx], ringBuf[idx].length), ringTime[idx]));
            }
        }
        pending.add(new Frame(Arrays.copyOf(pcm, n), frameStartMs));
        candidateFrames = 1;
        candDbSum = db;
        candDbSqSum = db * db;
        pendingSpeechMs = c.frameMs;
        lastSpeechMs = frameEndMs;
        state = ST_CANDIDATE;
        clearRing();
    }

    private void addCandidateFrame(short[] pcm, int n, long frameStartMs, long frameEndMs, double db, boolean voiced) {
        Config c = cfg;
        pending.add(new Frame(Arrays.copyOf(pcm, n), frameStartMs));
        candidateFrames++;
        candDbSum += db;
        candDbSqSum += db * db;
        if (voiced) {
            pendingSpeechMs += c.frameMs;
            lastSpeechMs = frameEndMs;
        }
        if (pendingSpeechMs >= c.minSpeechMs) {
            double mean = candDbSum / candidateFrames;
            double var = Math.max(0.0, candDbSqSum / candidateFrames - mean * mean);
            double sd = Math.sqrt(var);
            if (sd >= c.stationaryStdDb) {
                confirm();
                return;
            }
            if (candidateFrames * c.frameMs >= c.stationaryGuardMs) {
                // 지속적으로 일정한 생활 소음(선풍기·도로·청소기 등) → 노이즈 플로어를 끌어올리고 후보 취소
                noiseFloorDb = clamp(Math.max(noiseFloorDb, mean), NOISE_MIN_DB, NOISE_MAX_DB);
                abandonCandidateToRing();
                return;
            }
        }
        if (frameEndMs - lastSpeechMs > c.hangoverMs) {
            // 확정 전에 말소리가 멈춤 → 짧은 소음으로 버림
            abandonCandidateToRing();
        }
    }

    private void abandonCandidateToRing() {
        refillRingFromTail();
        pending.clear();
        candidateFrames = 0;
        candDbSum = 0.0;
        candDbSqSum = 0.0;
        pendingSpeechMs = 0;
        lastSpeechMs = -1;
        state = ST_SILENCE;
    }

    private void confirm() {
        long startMs = pending.get(0).t;
        long speechMs = pendingSpeechMs;
        if (silenceStartMs >= 0 && startMs > silenceStartMs && listener != null) {
            listener.onSilence(silenceStartMs, startMs);
        }
        silenceStartMs = -1;
        List<short[]> pcms = new ArrayList<>(pending.size());
        for (int i = 0; i < pending.size(); i++) pcms.add(pending.get(i).pcm);
        pending.clear();
        state = ST_RECORDING;
        segmentStartMs = startMs;
        segSpeechMs = speechMs;
        candidateFrames = 0;
        candDbSum = 0.0;
        candDbSqSum = 0.0;
        pendingSpeechMs = 0;
        if (listener != null) listener.onSegmentStart(startMs, pcms, speechMs);
    }

    private void adaptNoise(double db) {
        double delta = db - noiseFloorDb;
        double step;
        if (delta > 0) step = Math.min(delta * 0.05, 0.2);
        else step = Math.max(delta * 0.01, -0.25);
        noiseFloorDb = clamp(noiseFloorDb + step, NOISE_MIN_DB, NOISE_MAX_DB);
    }

    private int ringCapacity() {
        Config c = cfg;
        int cap = c.prerollMs / Math.max(1, c.frameMs);
        if (cap < 0) cap = 0;
        if (cap > RING_MAX) cap = RING_MAX;
        return cap;
    }

    private void pushRing(short[] pcm, int n, long t) {
        int cap = ringCapacity();
        if (cap <= 0) return;
        ringBuf[ringNext] = Arrays.copyOf(pcm, n);
        ringTime[ringNext] = t;
        ringNext = (ringNext + 1) % RING_MAX;
        if (ringCount < cap) ringCount++;
        else ringCount = cap;
    }

    private void clearRing() {
        ringCount = 0;
        ringNext = 0;
        for (int i = 0; i < RING_MAX; i++) {
            ringBuf[i] = null;
            ringTime[i] = 0;
        }
    }

    private void refillRingFromTail() {
        clearRing();
        int cap = ringCapacity();
        if (cap <= 0) return;
        int from = Math.max(0, pending.size() - cap);
        for (int i = from; i < pending.size(); i++) {
            Frame f = pending.get(i);
            pushRing(f.pcm, f.pcm.length, f.t);
        }
    }

    /** n개 샘플(16-bit) RMS → dBFS. 무음(전부 0)은 -100. */
    public static double computeDb(short[] pcm, int n) {
        if (n <= 0) return -100.0;
        double sum = 0.0;
        for (int i = 0; i < n; i++) {
            double s = pcm[i] / 32768.0;
            sum += s * s;
        }
        double rms = Math.sqrt(sum / n);
        if (rms < 1e-7) return -100.0;
        double db = 20.0 * Math.log10(rms);
        if (db < -100.0) db = -100.0;
        if (db > 0.0) db = 0.0;
        return db;
    }

    private static double clamp(double v, double lo, double hi) {
        if (v < lo) return lo;
        if (v > hi) return hi;
        return v;
    }
}
