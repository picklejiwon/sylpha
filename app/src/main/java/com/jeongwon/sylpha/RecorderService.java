package com.jeongwon.sylpha;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * 24시간 백그라운드 녹음 포그라운드 서비스(마이크 타입).
 *
 * 흐름: AudioRecord(16kHz mono PCM16, 20ms 프레임) → VadProcessor → 말소리 구간만 AudioSegmentEncoder(Opus/Ogg, 실패 시 AAC-LC/m4a)
 *       → Sylpha/YYYY-MM-DD/*.ogg + index.jsonl + daily_stats.json
 *
 * 통화·다른 앱의 마이크 점유:
 *   AudioRecordingCallback(isClientSilenced) + 2초 연속 0 샘플 감지 → paused_call 상태로 로그, 마이크 반납
 *   → 2.5초마다 프로브 재시도 → 마이크가 돌아오면 자동 재개(resumed, note=auto_after_call)
 */
public class RecorderService extends Service {

    public static final String ACTION_START = "com.jeongwon.sylpha.action.START";
    public static final String ACTION_PAUSE = "com.jeongwon.sylpha.action.PAUSE";
    public static final String ACTION_RESUME = "com.jeongwon.sylpha.action.RESUME";
    public static final String ACTION_STOP = "com.jeongwon.sylpha.action.STOP";

    private static final int SAMPLE_RATE = Prefs.SAMPLE_RATE;
    private static final int FRAME_SAMPLES = Prefs.FRAME_SAMPLES;
    private static final int FRAME_MS = Prefs.FRAME_MS;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object waitLock = new Object();

    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private NotificationManager notificationManager;
    private SharedPreferences prefs;

    private volatile VadProcessor vad;
    private volatile Thread audioThread;

    private volatile boolean started = false;
    private volatile boolean stopRequested = false;
    private volatile boolean userPaused = false;
    private volatile boolean callPaused = false;
    private volatile String callReason = null;
    private volatile String pendingResumeNote = null;
    /** 현재 AudioRecord의 오디오 세션 ID — AudioRecordingCallback에서 내 레코더를 식별하는 데 사용 */
    private volatile int currentSessionId = -1;

    // 오디오 스레드 전용
    private final short[] frameBuf = new short[FRAME_SAMPLES];
    private AudioSegmentEncoder encoder;
    private long segStartMs = -1;
    private String segDay = null;
    private boolean lastOpenAac = false;

    // 메인 스레드 전용 (알림 중복 억제)
    private String lastNotifKey = "";
    private long lastDayCheckMs = 0;

    // ------------------------------------------------------------------ 리스너

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                    if (Prefs.KEY_SENSITIVITY.equals(key) || Prefs.KEY_OFFSET_DB.equals(key)
                            || Prefs.KEY_HANGOVER_MS.equals(key) || Prefs.KEY_PREROLL_MS.equals(key)
                            || Prefs.KEY_MAX_SEGMENT_MIN.equals(key)) {
                        final VadProcessor.Config cfg = Prefs.buildVadConfig(getApplicationContext());
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                VadProcessor v = vad;
                                if (v != null) v.setConfig(cfg);
                            }
                        });
                    } else if (Prefs.KEY_AUTO_DELETE_GB.equals(key)) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                applyRetention();
                            }
                        });
                    }
                }
            };

    private final AudioManager.AudioRecordingCallback recordingCallback = new AudioManager.AudioRecordingCallback() {
        @Override
        public void onRecordingConfigChanged(List<AudioRecordingConfiguration> configs) {
            if (!started || stopRequested || userPaused || configs == null) return;
            boolean mineSilenced = false;
            boolean mineActive = false;
            int mySession = currentSessionId;
            if (mySession < 0) return;
            for (int i = 0; i < configs.size(); i++) {
                AudioRecordingConfiguration c = configs.get(i);
                if (c.getClientAudioSessionId() == mySession) {
                    if (c.isClientSilenced()) mineSilenced = true;
                    else mineActive = true;
                }
            }
            int st = RecorderStatus.state;
            if (mineSilenced && !callPaused
                    && (st == RecorderStatus.STATE_LISTENING || st == RecorderStatus.STATE_RECORDING)) {
                callReason = "mic_busy_other_app";
                callPaused = true;
                synchronized (waitLock) {
                    waitLock.notifyAll();
                }
            } else if (mineActive && callPaused) {
                // 마이크가 다시 활성 → 프로브를 즉시 재시도하도록 깨운다
                synchronized (waitLock) {
                    waitLock.notifyAll();
                }
            }
        }
    };

    private final VadProcessor.Listener vadListener = new VadProcessor.Listener() {
        @Override
        public void onSegmentStart(long startMs, List<short[]> bufferedPcm, long speechMs) {
            if (!openEncoderAt(startMs)) return;
            boolean ok = feedAll(bufferedPcm);
            if (!ok && encoder == null && !lastOpenAac && Prefs.isOpusUnavailable(RecorderService.this)) {
                // Opus가 시작 직후 실패 → 같은 구간을 AAC-LC로 한 번 더 시도
                if (openEncoderAt(startMs)) feedAll(bufferedPcm);
            }
        }

        @Override
        public void onFrame(short[] frame, long frameStartMs) {
            if (encoder != null) feedEncoder(frame);
        }

        @Override
        public void onSegmentEnd(long endMs, long durationMs, long speechMs) {
            closeCurrentEncoder(endMs);
            if (RecorderStatus.state == RecorderStatus.STATE_RECORDING) {
                RecorderStatus.state = RecorderStatus.STATE_LISTENING;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        updateNotification(true);
                    }
                });
            }
            refreshTodayStatus();
        }

        @Override
        public void onSegmentLimit(long endMs) {
            closeCurrentEncoder(endMs);
            openEncoderAt(endMs);
            if (encoder == null && RecorderStatus.state == RecorderStatus.STATE_RECORDING) {
                RecorderStatus.state = RecorderStatus.STATE_LISTENING;
            }
        }

        @Override
        public void onSilence(long startMs, long endMs) {
            if (endMs <= startMs) return;
            String day = Formats.dayKey(startMs);
            StorageManager.appendSilence(RecorderService.this, day, startMs, endMs);
            refreshTodayStatus();
        }

        @Override
        public void onLevel(double db, boolean voiced, double noiseFloorDb, double thresholdDb) {
            RecorderStatus.db = db;
            RecorderStatus.voiced = voiced;
            RecorderStatus.noiseFloorDb = noiseFloorDb;
            RecorderStatus.thresholdDb = thresholdDb;
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!started || stopRequested) return;
            long now = System.currentTimeMillis();
            if (now - lastDayCheckMs >= 2000) {
                lastDayCheckMs = now;
                String today = Formats.dayKey(now);
                if (!today.equals(RecorderStatus.todayDay)) {
                    // 자정이 지나 새 날짜로 넘어감
                    applyRetention();
                    refreshTodayStatus();
                }
            }
            updateNotification(false);
            mainHandler.postDelayed(this, 1500);
        }
    };

    // ------------------------------------------------------------------ 생명주기

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationHelper.ensureChannel(this);
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sylpha:recorder");
            wakeLock.setReferenceCounted(false);
        }
        prefs = Prefs.sp(this);
        prefs.registerOnSharedPreferenceChangeListener(prefsListener);
        if (audioManager != null) {
            try {
                audioManager.registerAudioRecordingCallback(recordingCallback, mainHandler);
            } catch (Exception ignored) {}
        }
        vad = new VadProcessor(Prefs.buildVadConfig(this), vadListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_START.equals(action)) {
            if (!started) startRecording();
        } else if (ACTION_PAUSE.equals(action)) {
            if (started) requestPauseByUser();
            else stopSelf();
        } else if (ACTION_RESUME.equals(action)) {
            if (started) requestResume();
            else stopSelf();
        } else if (ACTION_STOP.equals(action)) {
            if (started) requestStop();
            else stopSelf();
        } else {
            if (!started) stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        stopRequested = true;
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
        Thread t = audioThread;
        if (t != null) {
            try {
                t.join(1500);
            } catch (InterruptedException ignored) {}
        }
        if (encoder != null) {
            try { encoder.abort(); } catch (Exception ignored) {}
            encoder = null;
        }
        if (prefs != null) {
            try { prefs.unregisterOnSharedPreferenceChangeListener(prefsListener); } catch (Exception ignored) {}
        }
        if (audioManager != null) {
            try { audioManager.unregisterAudioRecordingCallback(recordingCallback); } catch (Exception ignored) {}
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
        mainHandler.removeCallbacks(ticker);
        started = false;
        RecorderStatus.running = false;
        RecorderStatus.state = RecorderStatus.STATE_STOPPED;
        SylphaWidgetProvider.refreshWidget(this);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ 시작·제어

    @SuppressLint("WakelockTimeout")
    private void startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            RecorderStatus.lastError = "RECORD_AUDIO 권한 없음";
            // startForegroundService로 시작된 경우 5초 내 startForeground를 호출하지 않으면 시스템 예외가 나므로
            // 가능한 범위에서 포그라운드 알림을 띄운 뒤 즉시 종료한다.
            try {
                startForeground(NotificationHelper.NOTIFICATION_ID, NotificationHelper.build(this));
            } catch (Exception ignored) {}
            stopSelf();
            return;
        }
        started = true;
        stopRequested = false;
        userPaused = false;
        callPaused = false;
        pendingResumeNote = null;
        callReason = null;
        RecorderStatus.running = true;
        RecorderStatus.state = RecorderStatus.STATE_LISTENING;
        RecorderStatus.lastError = "";
        try {
            // 마이크 포그라운드 서비스 타입은 Android 11(API 30)부터 — Android 10에서는 기본 타입으로 시작
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NotificationHelper.NOTIFICATION_ID, NotificationHelper.build(this),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(NotificationHelper.NOTIFICATION_ID, NotificationHelper.build(this));
            }
        } catch (Exception e) {
            RecorderStatus.lastError = "포그라운드 서비스 시작 실패: " + e.getMessage();
            started = false;
            RecorderStatus.running = false;
            RecorderStatus.state = RecorderStatus.STATE_STOPPED;
            stopSelf();
            return;
        }
        // v0.2.1: 녹음이 켜져 있음을 저장(재부팅 시 "녹음 다시 켜기" 알림 판단용) + 남아 있던 재부팅 알림 거둠
        Prefs.setRecordingActive(this, true);
        NotificationHelper.cancelBootResume(this);
        if (wakeLock != null && !wakeLock.isHeld()) {
            try { wakeLock.acquire(); } catch (Exception ignored) {}
        }
        long now = System.currentTimeMillis();
        VadProcessor v = vad;
        if (v != null) v.resetAll(now);
        StorageManager.appendStatus(this, Formats.dayKey(now), now, "started", "v" + BuildConfig.VERSION_NAME);
        refreshTodayStatus();
        applyRetention();
        updateNotification(true);
        mainHandler.removeCallbacks(ticker);
        mainHandler.postDelayed(ticker, 1500);
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                audioLoop();
            }
        }, "lv-audio");
        audioThread = t;
        t.start();
    }

    private void requestPauseByUser() {
        if (userPaused) return;
        if (RecorderStatus.state == RecorderStatus.STATE_PAUSED_USER) return;
        userPaused = true;
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
        if (RecorderStatus.state == RecorderStatus.STATE_PAUSED_CALL) {
            // 통화 대기 중 사용자가 멈춤 → 사용자 일시정지로 전환
            RecorderStatus.state = RecorderStatus.STATE_PAUSED_USER;
            long now = System.currentTimeMillis();
            StorageManager.appendStatus(this, Formats.dayKey(now), now, "paused_user", "user");
            updateNotification(true);
        }
    }

    private void requestResume() {
        if (!started) return;
        boolean wasUser = userPaused;
        userPaused = false;
        if (wasUser) pendingResumeNote = "user";
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
    }

    private void requestStop() {
        stopRequested = true;
        userPaused = false;
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
        if (audioThread == null) finishStop();
    }

    private void finishStop() {
        if (!started) {
            stopSelf();
            return;
        }
        long now = System.currentTimeMillis();
        StorageManager.appendStatus(this, Formats.dayKey(now), now, "stopped", "user");
        // v0.2.1: 사용자가 직접 중지했으므로 재부팅 후 알림을 띄우지 않는다
        Prefs.setRecordingActive(this, false);
        refreshTodayStatus();
        started = false;
        RecorderStatus.running = false;
        RecorderStatus.state = RecorderStatus.STATE_STOPPED;
        RecorderStatus.db = -100.0;
        RecorderStatus.voiced = false;
        mainHandler.removeCallbacks(ticker);
        lastNotifKey = "";
        if (notificationManager != null) {
            try { notificationManager.cancel(NotificationHelper.NOTIFICATION_ID); } catch (Exception ignored) {}
        }
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (Exception ignored) {}
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
        // v0.2.2: 중지 즉시 위젯을 "대기"로
        SylphaWidgetProvider.refreshWidget(this);
        stopSelf();
    }

    // ------------------------------------------------------------------ 오디오 루프 (전용 스레드)

    private void audioLoop() {
        while (!stopRequested) {
            if (userPaused) {
                synchronized (waitLock) {
                    try { waitLock.wait(250); } catch (InterruptedException ignored) {}
                }
                continue;
            }
            if (callPaused) {
                // 통화·다른 앱이 마이크를 쓰는 중: 잠시 기다렸다가 프로브
                synchronized (waitLock) {
                    try { waitLock.wait(2500); } catch (InterruptedException ignored) {}
                }
                if (stopRequested || userPaused) continue;
                if (!probeMic()) continue;
                callPaused = false;
                pendingResumeNote = "auto_after_call";
                if (RecorderStatus.state == RecorderStatus.STATE_PAUSED_CALL) {
                    RecorderStatus.state = RecorderStatus.STATE_LISTENING;
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        updateNotification(true);
                    }
                });
                continue;
            }

            AudioRecord rec = openRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION);
            if (rec == null) rec = openRecorder(MediaRecorder.AudioSource.MIC);
            if (rec == null) {
                failSleep(1000);
                continue;
            }
            boolean startedOk = false;
            try {
                rec.startRecording();
                startedOk = rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
            } catch (Exception e) {
                startedOk = false;
            }
            if (!startedOk) {
                try { rec.release(); } catch (Exception ignored) {}
                failSleep(1000);
                continue;
            }

            final long openNow = System.currentTimeMillis();
            try {
                currentSessionId = rec.getAudioSessionId();
            } catch (Exception ignored) {}
            VadProcessor v = vad;
            if (v != null) v.reset(openNow);
            RecorderStatus.state = RecorderStatus.STATE_LISTENING;
            RecorderStatus.db = -100.0;
            RecorderStatus.voiced = false;
            final String resumeNote = pendingResumeNote;
            pendingResumeNote = null;
            if (resumeNote != null) {
                StorageManager.appendStatus(this, Formats.dayKey(openNow), openNow, "resumed", resumeNote);
            }
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    updateNotification(true);
                }
            });

            int zeroRun = 0;
            int errorRun = 0;
            boolean readErrorExit = false;
            while (!stopRequested && !userPaused && !callPaused) {
                int n;
                try {
                    n = rec.read(frameBuf, 0, FRAME_SAMPLES);
                } catch (Exception e) {
                    n = AudioRecord.ERROR_INVALID_OPERATION;
                }
                if (n == FRAME_SAMPLES) {
                    errorRun = 0;
                    long frameStart = System.currentTimeMillis() - FRAME_MS;
                    if (isAllZero(frameBuf, FRAME_SAMPLES)) {
                        zeroRun++;
                        if (zeroRun >= Prefs.ZERO_RUN_FRAMES) {
                            // 2초 연속 완전 무음(0 샘플) → OS/통화가 마이크를 막은 것으로 판단
                            callReason = "mic_silent";
                            callPaused = true;
                            break;
                        }
                    } else {
                        zeroRun = 0;
                    }
                    VadProcessor vp = vad;
                    if (vp != null) vp.process(frameBuf, frameStart);
                } else {
                    errorRun++;
                    readErrorExit = true;
                    if (n == AudioRecord.ERROR_DEAD_OBJECT || errorRun >= 5) break;
                    failSleep(20);
                }
            }

            try { rec.stop(); } catch (Exception ignored) {}
            try { rec.release(); } catch (Exception ignored) {}
            currentSessionId = -1;
            long now = System.currentTimeMillis();
            VadProcessor vp2 = vad;
            if (vp2 != null) vp2.flush(now);

            if (stopRequested) break;

            if (userPaused) {
                RecorderStatus.state = RecorderStatus.STATE_PAUSED_USER;
                StorageManager.appendStatus(this, Formats.dayKey(now), now, "paused_user", "user");
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshTodayStatus();
                        updateNotification(true);
                    }
                });
            } else if (callPaused) {
                RecorderStatus.state = RecorderStatus.STATE_PAUSED_CALL;
                String reason = callReason != null ? callReason : "mic_busy";
                callReason = null;
                StorageManager.appendStatus(this, Formats.dayKey(now), now, "paused_call", reason);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshTodayStatus();
                        updateNotification(true);
                    }
                });
            } else if (readErrorExit) {
                failSleep(300);
            }
        }
        if (stopRequested) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    finishStop();
                }
            });
        }
    }

    private AudioRecord openRecorder(int source) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null;
        try {
            int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minBuf <= 0) minBuf = 4096;
            int bufBytes = Math.max(minBuf * 8, 32768); // 약 1초 버퍼 — 구간 시작 시 인코더를 여는 동안의 지연 흡수
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            AudioRecord rec = new AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufBytes)
                    .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                try { rec.release(); } catch (Exception ignored) {}
                return null;
            }
            return rec;
        } catch (Exception e) {
            return null;
        }
    }

    /** 마이크가 실제로 살아났는지 0.5초 샘플링으로 확인한다. */
    private boolean probeMic() {
        AudioRecord rec = openRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION);
        if (rec == null) rec = openRecorder(MediaRecorder.AudioSource.MIC);
        if (rec == null) return false;
        try {
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) return false;
            int reads = 0;
            int nonZero = 0;
            int frames = 25; // 약 0.5초
            for (int i = 0; i < frames; i++) {
                if (stopRequested || userPaused) return false;
                int n = rec.read(frameBuf, 0, FRAME_SAMPLES);
                if (n == FRAME_SAMPLES) {
                    reads++;
                    if (!isAllZero(frameBuf, FRAME_SAMPLES)) nonZero++;
                } else if (n < 0) {
                    break;
                }
            }
            return reads >= 10 && nonZero >= 5;
        } catch (Exception e) {
            return false;
        } finally {
            try { rec.stop(); } catch (Exception ignored) {}
            try { rec.release(); } catch (Exception ignored) {}
        }
    }

    private static boolean isAllZero(short[] buf, int len) {
        for (int i = 0; i < len; i++) {
            if (buf[i] != 0) return false;
        }
        return true;
    }

    private static void failSleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    // ------------------------------------------------------------------ 인코더·인덱스 (오디오 스레드)

    private boolean openEncoderAt(long startMs) {
        String day = Formats.dayKey(startMs);
        // 기본 저장소: 날짜 폴더 그대로 · SAF 선택 폴더: 캐시 임시 폴더에 인코딩 후 publishAudio()로 복사
        File dir = StorageManager.encoderDir(this, day);
        String base = Formats.fileStamp(startMs);
        int bitrate = Prefs.getBitrateBps(this);
        boolean preferOpus = !Prefs.isOpusUnavailable(this);
        try {
            AudioSegmentEncoder enc = AudioSegmentEncoder.open(dir, base, bitrate, preferOpus);
            if (preferOpus && AudioSegmentEncoder.CODEC_AAC.equals(enc.getCodecKey())) {
                // Opus가 안 돼 AAC로 대체됨 → 다음부터는 Opus 시도를 건너뜀
                Prefs.setOpusUnavailable(this, true);
            }
            encoder = enc;
            segStartMs = startMs;
            segDay = day;
            lastOpenAac = AudioSegmentEncoder.CODEC_AAC.equals(enc.getCodecKey());
            RecorderStatus.codecLabel = enc.getLabel();
            RecorderStatus.state = RecorderStatus.STATE_RECORDING;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    updateNotification(true);
                }
            });
            return true;
        } catch (IOException e) {
            encoder = null;
            long now = System.currentTimeMillis();
            StorageManager.appendStatus(this, day, now, "encoder_error", shortMsg(e.getMessage()));
            refreshTodayStatus();
            return false;
        }
    }

    private boolean feedAll(List<short[]> frames) {
        for (int i = 0; i < frames.size(); i++) {
            if (encoder == null) return false;
            if (!feedEncoder(frames.get(i))) return false;
        }
        return encoder != null;
    }

    private boolean feedEncoder(short[] pcm) {
        AudioSegmentEncoder enc = encoder;
        if (enc == null) return false;
        try {
            enc.feed(pcm, Math.min(pcm.length, FRAME_SAMPLES));
            return true;
        } catch (IOException e) {
            handleEncoderFailure(enc, e);
            return false;
        } catch (RuntimeException e) {
            handleEncoderFailure(enc, new IOException(String.valueOf(e)));
            return false;
        }
    }

    private void handleEncoderFailure(AudioSegmentEncoder enc, IOException e) {
        if (AudioSegmentEncoder.CODEC_OPUS.equals(enc.getCodecKey())) {
            Prefs.setOpusUnavailable(this, true);
        }
        try { enc.abort(); } catch (Exception ignored) {}
        if (encoder == enc) encoder = null;
        long now = System.currentTimeMillis();
        String day = segDay != null ? segDay : Formats.dayKey(now);
        StorageManager.appendStatus(this, day, now, "encoder_error", shortMsg(e.getMessage()));
        refreshTodayStatus();
    }

    private void closeCurrentEncoder(long endMs) {
        AudioSegmentEncoder enc = encoder;
        encoder = null;
        if (enc == null) return;
        long start = segStartMs;
        String day = segDay != null ? segDay : Formats.dayKey(start);
        try {
            long bytes = enc.finish();
            if (bytes > 0) {
                // SAF 선택 폴더 모드면 여기서 선택 폴더로 복사·검증한다(기본 저장소는 이미 제자리 → 항상 true).
                if (StorageManager.publishAudio(this, day, enc.getFile())) {
                    StorageManager.appendSpeech(this, day, start, endMs, enc.getFile().getName(),
                            enc.getCodecKey(), enc.getBitrateBps(), bytes);
                } else {
                    long now = System.currentTimeMillis();
                    StorageManager.appendStatus(this, day, now, "storage_error",
                            "선택 폴더에 저장 실패 — 임시 파일 보관: " + enc.getFile().getName());
                }
            } else {
                enc.abort();
            }
        } catch (Exception e) {
            try { enc.abort(); } catch (Exception ignored) {}
            long now = System.currentTimeMillis();
            StorageManager.appendStatus(this, day, now, "encoder_error", shortMsg(String.valueOf(e.getMessage())));
        }
        segStartMs = -1;
        segDay = null;
        refreshTodayStatus();
    }

    private static String shortMsg(String s) {
        if (s == null) return "";
        if (s.length() > 200) return s.substring(0, 200);
        return s;
    }

    // ------------------------------------------------------------------ 상태·알림 (메인 스레드 중심)

    private void refreshTodayStatus() {
        long now = System.currentTimeMillis();
        String today = Formats.dayKey(now);
        StorageManager.DayStats ds = StorageManager.dayStats(this, today);
        RecorderStatus.todayDay = today;
        RecorderStatus.todaySpeechMs = ds.speechMs;
        RecorderStatus.todaySilenceMs = ds.silenceMs;
        RecorderStatus.todayBytes = ds.totalBytes;
        RecorderStatus.todaySegments = ds.speechCount;
        if (ds.lastCodec != null && !ds.lastCodec.isEmpty()) {
            String label = Prefs.codecLabel(ds.lastCodec, ds.lastBitrateBps);
            RecorderStatus.lastCodecLabel = label;
            if (RecorderStatus.state != RecorderStatus.STATE_RECORDING) {
                RecorderStatus.codecLabel = label;
            }
        }
    }

    private void applyRetention() {
        int gb = Prefs.getAutoDeleteGb(this);
        if (gb <= 0) return;
        try {
            StorageManager.enforceRetention(this, gb * 1024L * 1024L * 1024L);
        } catch (Exception ignored) {}
    }

    private void updateNotification(boolean force) {
        if (notificationManager == null || !started) return;
        try {
            Notification n = NotificationHelper.build(this);
            CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
            String key = RecorderStatus.state + "|" + title + "|" + text;
            if (!force && key.equals(lastNotifKey)) return;
            lastNotifKey = key;
            notificationManager.notify(NotificationHelper.NOTIFICATION_ID, n);
            // v0.2.2: 상태·문구가 바뀔 때마다 홈 위젯도 같은 상태로 갱신
            SylphaWidgetProvider.refreshWidget(this);
        } catch (Exception ignored) {}
    }
}
