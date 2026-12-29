package com.jeongwon.sylpha;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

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
 *
 * v0.2.3 블루투스 마이크 자동 전환:
 *   블루투스 입력 장치(TYPE_BLUETOOTH_SCO / TYPE_BLE_HEADSET)가 연결돼 있으면 우선 라우팅
 *   (Android 12+: setCommunicationDevice, 11 이하: startBluetoothSco) + AudioRecord.setPreferredDevice →
 *   연결 해제·실패·권한 거부 시 내장 마이크로 자동 폴백. 일시정지·중지 시 라우팅을 해제한다.
 *
 * v0.2.6 스마트 자동 전환(미디어 재생 중 내장 마이크 유지):
 *   AudioPlaybackCallback(API 26+) + isMusicActive()로 외부 영상·음악 재생을 감지한다.
 *   재생이 시작되면 블루투스 통신 장치를 즉시 풀고 내장 마이크로 녹음해 A2DP 음질·볼륨을 유지하고,
 *   재생이 멈추면 디바운스(MicRoutePolicy.MEDIA_END_DEBOUNCE_MS = 2.5초) 뒤에 블루투스 마이크로 복귀한다.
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

    // ---- v0.2.3: 마이크 입력 라우팅 (블루투스 우선 → 내장 마이크 폴백)
    private AudioDeviceCallback deviceCallback;
    private BroadcastReceiver scoStateReceiver;
    /** 현재 오디오 루프가 실제로 사용 중인 입력 라우트 (MicRoutePolicy.ROUTE_*) */
    private volatile int currentMicRoute = MicRoutePolicy.ROUTE_BUILTIN;
    /** 현재 라우트에 묶인 블루투스 입력 장치 id (없으면 -1) */
    private volatile int currentBtDeviceId = -1;
    /** 장치 콜백·권한 변경·SCO 브로드캐스트가 보내는 "라우트를 다시 계산해 세션을 재연결하라" 신호 */
    private volatile boolean routeRecheckRequested = false;
    /** 구형(Android 11 이하) SCO 상태 브로드캐스트의 최신값 */
    private volatile int scoState = MicRoutePolicy.SCO_STATE_ERROR;

    // ---- v0.2.6: 미디어 재생 중 내장 마이크 유지 (스마트 자동 전환)
    private AudioManager.AudioPlaybackCallback playbackCallback;
    /** 미디어 재생 hold/디바운스 상태 기계 (메인 스레드 갱신 · 동기화됨) */
    private final MicRoutePolicy.MediaHold mediaHold =
            new MicRoutePolicy.MediaHold(MicRoutePolicy.MEDIA_END_DEBOUNCE_MS);
    /** 오디오 재생 콜백이 마지막으로 본 재생 구성 중 미디어 용도(USAGE_MEDIA·GAME·UNKNOWN)가 있는지 */
    private volatile boolean callbackMediaUsage = false;
    /** 오디오 재생 콜백을 한 번이라도 받았는지 (등록 직후 현재 목록이 한 번 온다) */
    private volatile boolean callbackSeen = false;
    /** 미디어 재생 때문에 지금 내장 마이크를 유지 중인지 (메인 스레드 갱신 · 오디오 스레드가 읽는다) */
    private volatile boolean mediaHoldActive = false;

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
                    } else if (Prefs.KEY_MIC_BT_PRIORITY.equals(key)
                            || Prefs.KEY_MIC_MEDIA_BUILTIN.equals(key)) {
                        // v0.2.3: 설정에서 블루투스 우선 스위치를 바꾸면 실행 중인 세션에 바로 반영
                        // v0.2.6: '미디어 재생 중 내장 마이크' 스위치 변경도 바로 반영
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                evaluateMicRoute();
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
            // v0.2.5: 무음 구간이 끝나고 말소리 구간이 열린다 — 실시간 무음 누적 중지
            RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
            // v0.2.5: 방금 저장된 무음은 todaySilenceMs에 반영됐으므로 열려 있는 무음 시작을 endMs로 옮긴다(이중 합산 방지).
            RecorderStatus.openSilenceStartMs = endMs;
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
            // v0.2.6: 미디어 재생 상태 폴링(백업) — 콜백이 놓쳤거나 콜백 없이 재생 중인 경우 대비
            updateMediaState(isMediaActiveNow(), now);
            updateNotification(false);
            mainHandler.postDelayed(this, 1500);
        }
    };

    /** v0.2.6: 미디어 재생 종료 디바운스 만료 시점에 다시 확인한다. */
    private final Runnable mediaDebounce = new Runnable() {
        @Override
        public void run() {
            if (!started || stopRequested) return;
            updateMediaState(isMediaActiveNow(), System.currentTimeMillis());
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
            registerMicRouteListeners();
            registerPlaybackListener();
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
            if (deviceCallback != null) {
                try { audioManager.unregisterAudioDeviceCallback(deviceCallback); } catch (Exception ignored) {}
                deviceCallback = null;
            }
        }
        if (scoStateReceiver != null) {
            try { unregisterReceiver(scoStateReceiver); } catch (Exception ignored) {}
            scoStateReceiver = null;
        }
        // v0.2.6: 미디어 재생 콜백·디바운스 타이머 정리
        unregisterPlaybackListener();
        // v0.2.3: 서비스가 끝나면 블루투스 오디오 모드를 반드시 해제
        releaseBluetoothRouting();
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
        mainHandler.removeCallbacks(ticker);
        started = false;
        RecorderStatus.running = false;
        RecorderStatus.state = RecorderStatus.STATE_STOPPED;
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
        // v0.2.6: 새 세션은 미디어 상태부터 다시 본다(이전 세션의 hold·디바운스 흔적 제거)
        mediaHold.reset();
        mediaHoldActive = false;
        RecorderStatus.mediaHold = false;
        RecorderStatus.micRoute = MicRoutePolicy.ROUTE_BUILTIN;
        // v0.2.5: VAD가 무음 구간을 열고 시작한다 — 실시간 무음 누적 시작
        RecorderStatus.openSilenceStartMs = now;
        StorageManager.appendStatus(this, Formats.dayKey(now), now, "started", "v" + BuildConfig.VERSION_NAME);
        refreshTodayStatus();
        applyRetention();
        updateNotification(true);
        mainHandler.removeCallbacks(ticker);
        mainHandler.postDelayed(ticker, 1500);
        // v0.2.6: 시작 시점의 미디어 재생 상태를 먼저 반영(재생 중이면 처음부터 내장 마이크)
        updateMediaState(isMediaActiveNow(), System.currentTimeMillis());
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
            RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
            RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
        RecorderStatus.db = -100.0;
        RecorderStatus.voiced = false;
        mainHandler.removeCallbacks(ticker);
        lastNotifKey = "";
        // v0.2.6: 중지 시 미디어 재생 콜백·디바운스 타이머 정리
        unregisterPlaybackListener();
        // v0.2.3: 중지 시 블루투스 라우팅 해제 — 이어폰이 통화(HFP) 모드로 묶이지 않게
        releaseBluetoothRouting();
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

            // v0.2.3: 세션을 열기 전에 입력 라우트를 결정·적용 (블루투스 우선 → 실패하면 내장 마이크)
            int desiredRoute = computeDesiredRoute();
            AudioDeviceInfo btDevice = null;
            if (desiredRoute == MicRoutePolicy.ROUTE_BLUETOOTH) {
                btDevice = applyBluetoothRoute();
                if (btDevice == null) desiredRoute = MicRoutePolicy.ROUTE_BUILTIN; // 연결 실패·시간 초과 → 폴백
            }
            int prevRoute = currentMicRoute;
            if (desiredRoute == MicRoutePolicy.ROUTE_BUILTIN
                    && (prevRoute == MicRoutePolicy.ROUTE_BLUETOOTH || currentBtDeviceId != -1)) {
                clearCommunicationDeviceQuietly();
                stopBluetoothScoQuietly();
            }
            currentMicRoute = desiredRoute;
            currentBtDeviceId = btDevice != null ? btDevice.getId() : -1;
            routeRecheckRequested = false;
            // v0.2.6: 메인 화면 상태 표시용 라우트·전환 사유 갱신
            RecorderStatus.micRoute = desiredRoute;
            RecorderStatus.mediaHold = MicRoutePolicy.mediaHoldsBuiltin(
                    Prefs.isBtMicPriorityEnabled(this), Prefs.isMediaBuiltinEnabled(this), mediaHoldActive);
            if (prevRoute != desiredRoute) {
                long routeNow = System.currentTimeMillis();
                StorageManager.appendStatus(this, Formats.dayKey(routeNow), routeNow,
                        "mic_route", MicRoutePolicy.routeName(desiredRoute));
            }

            AudioRecord rec = openRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, btDevice);
            if (rec == null) rec = openRecorder(MediaRecorder.AudioSource.MIC, btDevice);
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
            // v0.2.5: 세션 시작·재개 시 VAD가 무음 구간을 openNow부터 연다 — 실시간 무음 누적 시작
            RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
            RecorderStatus.openSilenceStartMs = openNow;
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
            while (!stopRequested && !userPaused && !callPaused && !routeRecheckRequested) {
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
                // 일시정지 중에는 이어폰이 통화(HFP) 모드로 묶이지 않게 블루투스 라우팅을 해제한다
                releaseBluetoothRouting();
                RecorderStatus.state = RecorderStatus.STATE_PAUSED_USER;
                // v0.2.5: 일시정지 중에는 실시간 누적을 멈춘다(열린 구간은 flush가 이미 닫았다)
                RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
                RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
                StorageManager.appendStatus(this, Formats.dayKey(now), now, "paused_user", "user");
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        refreshTodayStatus();
                        updateNotification(true);
                    }
                });
            } else if (callPaused) {
                // 다른 앱·통화에 마이크를 반납할 때도 라우팅을 해제한다
                releaseBluetoothRouting();
                RecorderStatus.state = RecorderStatus.STATE_PAUSED_CALL;
                // v0.2.5: 통화 대기 중에는 실시간 누적을 멈춘다(열린 구간은 flush가 이미 닫았다)
                RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
                RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
            } else if (routeRecheckRequested) {
                // 블루투스 연결/해제·설정 변경 → 위 flush로 현재 구간을 닫고 다음 반복에서 새 라우트로 재연결
                continue;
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

    private AudioRecord openRecorder(int source, AudioDeviceInfo preferredInput) {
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
            // v0.2.3: 블루투스 라우트면 이 레코더의 입력을 그 장치로 고정 (실패해도 예외 없이 기본 라우팅 유지)
            if (preferredInput != null) {
                try {
                    if (preferredInput.isSource()) rec.setPreferredDevice(preferredInput);
                } catch (Exception ignored) {}
            }
            return rec;
        } catch (Exception e) {
            return null;
        }
    }

    /** 마이크가 실제로 살아났는지 0.5초 샘플링으로 확인한다. */
    private boolean probeMic() {
        AudioRecord rec = openRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, null);
        if (rec == null) rec = openRecorder(MediaRecorder.AudioSource.MIC, null);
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

    // ------------------------------------------------------------------ v0.2.3 마이크 입력 라우팅

    /** 블루투스 이어폰 연결/해제(AudioDeviceCallback)와 구형 SCO 상태 브로드캐스트를 등록한다. */
    private void registerMicRouteListeners() {
        if (audioManager == null || deviceCallback != null) return;
        deviceCallback = new AudioDeviceCallback() {
            @Override
            public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
                onMicDevicesChanged();
            }

            @Override
            public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
                onMicDevicesChanged();
            }
        };
        try {
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler);
        } catch (Exception e) {
            deviceCallback = null;
        }
        // Android 11 이하 SCO 연결 상태 브로드캐스트 (시스템 브로드캐스트 → Android 13+은 RECEIVER_EXPORTED)
        scoStateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) return;
                int st = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, MicRoutePolicy.SCO_STATE_ERROR);
                onScoStateChanged(st);
            }
        };
        try {
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(scoStateReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(scoStateReceiver, filter);
            }
        } catch (Exception e) {
            scoStateReceiver = null;
        }
    }

    private void onMicDevicesChanged() {
        evaluateMicRoute();
    }

    /** 장치·설정·권한을 다시 보고, 라우트가 달라졌으면 오디오 루프가 세션을 다시 열게 한다. */
    private void evaluateMicRoute() {
        if (!started || stopRequested || userPaused || callPaused) return;
        RecorderStatus.mediaHold = isMediaHoldEffective();
        int desired = computeDesiredRoute();
        boolean sameDevice = true;
        if (desired == MicRoutePolicy.ROUTE_BLUETOOTH) {
            AudioDeviceInfo dev = findBluetoothInput();
            int id = dev != null ? dev.getId() : -1;
            sameDevice = (id == currentBtDeviceId);
        }
        if (MicRoutePolicy.needsReconnect(currentMicRoute, desired, sameDevice)) {
            requestRouteRecheck();
        }
    }

    private void onScoStateChanged(int st) {
        scoState = st;
        // 구형 경로의 SCO 연결 대기(awaitScoConnected)를 깨운다
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
        if (Build.VERSION.SDK_INT >= 31) return; // Android 12+는 AudioDeviceCallback·setCommunicationDevice로 처리
        if (!started || stopRequested || userPaused || callPaused) return;
        if (st == AudioManager.SCO_AUDIO_STATE_DISCONNECTED || st == AudioManager.SCO_AUDIO_STATE_ERROR) {
            // 블루투스 라우트를 쓰던 중 SCO가 끊김 → 내장 마이크 전환 검사
            if (currentMicRoute == MicRoutePolicy.ROUTE_BLUETOOTH) requestRouteRecheck();
        } else if (st == AudioManager.SCO_AUDIO_STATE_CONNECTED) {
            if (currentMicRoute == MicRoutePolicy.ROUTE_BUILTIN
                    && computeDesiredRoute() == MicRoutePolicy.ROUTE_BLUETOOTH) {
                requestRouteRecheck();
            }
        }
    }

    private void requestRouteRecheck() {
        routeRecheckRequested = true;
        synchronized (waitLock) {
            waitLock.notifyAll();
        }
    }

    /** 지금 써야 할 마이크 라우트 — 자동 우선 ON · 블루투스 입력 연결 · (Android 12+는) 권한 허용 · 미디어 재생 중이 아님. */
    private int computeDesiredRoute() {
        boolean auto = Prefs.isBtMicPriorityEnabled(this);
        boolean mediaOpt = Prefs.isMediaBuiltinEnabled(this);
        boolean perm = hasBluetoothConnectPermission();
        AudioDeviceInfo dev = perm ? findBluetoothInput() : null;
        return MicRoutePolicy.chooseRouteWithMedia(auto, mediaOpt, dev != null, perm, mediaHoldActive);
    }

    // ------------------------------------------------------------------ v0.2.6 스마트 자동 전환 (미디어 재생 중 내장 마이크)

    /** 지금 미디어 재생 때문에 내장 마이크를 유지하는 것이 실제로 유효한지(자동 우선 ON · 옵션 ON · 재생 중). */
    private boolean isMediaHoldEffective() {
        return MicRoutePolicy.mediaHoldsBuiltin(Prefs.isBtMicPriorityEnabled(this),
                Prefs.isMediaBuiltinEnabled(this), mediaHoldActive);
    }

    /** 외부 앱의 미디어 재생이 지금 활성인지 — isMusicActive + 재생 콜백의 용도(미디어) 정보를 합산. */
    private boolean isMediaActiveNow() {
        if (!isMusicActiveRaw()) return false;
        // 콜백을 받은 적이 있으면 미디어 용도 구성이 있을 때만 미디어 재생으로 본다(내비 안내·벨소리 등 제외)
        return !callbackSeen || callbackMediaUsage;
    }

    /** AudioManager.isMusicActive() 안전 호출. */
    private boolean isMusicActiveRaw() {
        if (audioManager == null) return false;
        try {
            return audioManager.isMusicActive();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * v0.2.6: 외부 앱 오디오 재생 상태 콜백 등록(API 26+).
     * 재생 구성이 바뀔 때마다 호출되며, 미디어 용도(USAGE_MEDIA·GAME·UNKNOWN)가 있고
     * 실제로 소리가 재생 중(isMusicActive)일 때만 미디어 재생으로 본다.
     * (AudioPlaybackConfiguration 은 공개 API에 활성 여부 메서드가 없어 isMusicActive 로 판별한다.)
     */
    private void registerPlaybackListener() {
        if (audioManager == null || playbackCallback != null) return;
        playbackCallback = new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                try {
                    boolean anyMediaUsage = false;
                    if (configs != null) {
                        for (int i = 0; i < configs.size(); i++) {
                            AudioPlaybackConfiguration c = configs.get(i);
                            if (c == null) continue;
                            AudioAttributes attrs = c.getAudioAttributes();
                            int usage = attrs != null ? attrs.getUsage() : MicRoutePolicy.USAGE_UNKNOWN;
                            if (MicRoutePolicy.isMediaUsage(usage)) {
                                anyMediaUsage = true;
                                break;
                            }
                        }
                    }
                    callbackMediaUsage = anyMediaUsage;
                    callbackSeen = true;
                    updateMediaState(isMediaActiveNow(), System.currentTimeMillis());
                    if (anyMediaUsage && !isMusicActiveRaw()) {
                        // 재생 시작 직후 아직 오디오가 출력되기 전일 수 있어 잠시 뒤 한 번 더 확인한다
                        mainHandler.removeCallbacks(mediaDebounce);
                        mainHandler.postDelayed(mediaDebounce, 400L);
                    }
                } catch (Exception ignored) {}
            }
        };
        try {
            audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler);
        } catch (Exception e) {
            playbackCallback = null;
        }
    }

    /** v0.2.6: 재생 콜백·디바운스 타이머를 정리하고 미디어 유지 상태를 초기화한다(여러 번 불러도 안전). */
    private void unregisterPlaybackListener() {
        mainHandler.removeCallbacks(mediaDebounce);
        if (playbackCallback != null && audioManager != null) {
            try { audioManager.unregisterAudioPlaybackCallback(playbackCallback); } catch (Exception ignored) {}
        }
        playbackCallback = null;
        callbackMediaUsage = false;
        callbackSeen = false;
        mediaHold.reset();
        mediaHoldActive = false;
        RecorderStatus.mediaHold = false;
    }

    /**
     * v0.2.6: 미디어 재생 상태를 정책(MediaHold)에 반영하고, hold 상태가 바뀌면 라우트를 다시 계산한다.
     * 재생이 멈추면 디바운스(MEDIA_END_DEBOUNCE_MS)가 끝나는 시점에 다시 확인하도록 예약한다.
     * 메인 스레드에서만 호출한다.
     */
    private void updateMediaState(boolean playingNow, long nowMs) {
        boolean wasHold = mediaHoldActive;
        boolean hold = mediaHold.onPlayback(playingNow, nowMs);
        mediaHoldActive = hold;
        RecorderStatus.mediaHold = isMediaHoldEffective();
        mainHandler.removeCallbacks(mediaDebounce);
        if (hold && mediaHold.resumeAtMs() > 0L) {
            long delay = Math.max(1L, mediaHold.resumeAtMs() - nowMs);
            mainHandler.postDelayed(mediaDebounce, delay);
        }
        if (wasHold != hold && started && !stopRequested && !userPaused && !callPaused) {
            evaluateMicRoute();
        }
    }

    /** Android 12+에서 블루투스 기기 조회에 필요한 런타임 권한. 그 이하는 런타임 권한 없음 → true. */
    private boolean hasBluetoothConnectPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        try {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 연결된 블루투스 마이크 입력 장치를 찾는다. 없거나 권한이 없으면 null (예외를 밖으로 내지 않는다).
     * Android 12+: getAvailableCommunicationDevices() 우선(SCO > BLE 헤드셋) → getDevices(INPUTS) 폴백.
     * Android 11 이하: getDevices(INPUTS)에서 TYPE_BLUETOOTH_SCO.
     */
    private AudioDeviceInfo findBluetoothInput() {
        if (audioManager == null || !hasBluetoothConnectPermission()) return null;
        try {
            AudioDeviceInfo nonSource = null;
            if (Build.VERSION.SDK_INT >= 31) {
                List<AudioDeviceInfo> comm = audioManager.getAvailableCommunicationDevices();
                if (comm != null && !comm.isEmpty()) {
                    AudioDeviceInfo[] arr = comm.toArray(new AudioDeviceInfo[0]);
                    AudioDeviceInfo src = pickBluetoothSource(arr);
                    if (src != null) return src;
                    nonSource = pickBluetoothAny(arr);
                }
            }
            AudioDeviceInfo[] inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS);
            AudioDeviceInfo src = pickBluetoothSource(inputs);
            if (src != null) return src;
            return nonSource;
        } catch (Exception e) {
            return null;
        }
    }

    /** 입력(소스)으로 쓸 수 있는 블루투스 장치 중 SCO 우선·BLE 다음. */
    private static AudioDeviceInfo pickBluetoothSource(AudioDeviceInfo[] devices) {
        if (devices == null || devices.length == 0) return null;
        int[] kinds = new int[devices.length];
        for (int i = 0; i < devices.length; i++) {
            AudioDeviceInfo d = devices[i];
            int k = d == null ? MicRoutePolicy.KIND_OTHER : MicRoutePolicy.kindOf(d.getType());
            kinds[i] = (d != null && MicRoutePolicy.isBluetoothMicKind(k) && d.isSource())
                    ? k : MicRoutePolicy.KIND_OTHER;
        }
        int idx = MicRoutePolicy.pickBluetoothInput(kinds);
        return idx >= 0 ? devices[idx] : null;
    }

    private static AudioDeviceInfo pickBluetoothAny(AudioDeviceInfo[] devices) {
        if (devices == null || devices.length == 0) return null;
        int[] kinds = new int[devices.length];
        for (int i = 0; i < devices.length; i++) {
            AudioDeviceInfo d = devices[i];
            kinds[i] = d == null ? MicRoutePolicy.KIND_OTHER : MicRoutePolicy.kindOf(d.getType());
        }
        int idx = MicRoutePolicy.pickBluetoothInput(kinds);
        return idx >= 0 ? devices[idx] : null;
    }

    /**
     * 블루투스 라우트를 적용한다. 성공하면 묶은 입력 장치를, 실패·시간 초과·권한 거부면 null을 돌려준다.
     * Android 12+: setCommunicationDevice(btDevice) / Android 11 이하: startBluetoothSco() + SCO 연결 대기.
     */
    @SuppressWarnings("deprecation")
    private AudioDeviceInfo applyBluetoothRoute() {
        if (audioManager == null || !hasBluetoothConnectPermission()) return null;
        AudioDeviceInfo dev = findBluetoothInput();
        if (dev == null) return null;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                if (audioManager.setCommunicationDevice(dev)) return dev;
            } catch (Exception ignored) {}
            return null;
        }
        try {
            scoState = AudioManager.SCO_AUDIO_STATE_DISCONNECTED;
            audioManager.setBluetoothScoOn(true);
            audioManager.startBluetoothSco();
        } catch (Exception e) {
            stopBluetoothScoQuietly();
            return null;
        }
        if (!awaitScoConnected()) {
            stopBluetoothScoQuietly();
            return null;
        }
        return dev;
    }

    /** 구형 경로: SCO 연결 완료 브로드캐스트를 최대 SCO_CONNECT_TIMEOUT_MS(2.5초)까지 기다린다. */
    private boolean awaitScoConnected() {
        long startMs = SystemClock.elapsedRealtime();
        synchronized (waitLock) {
            while (!stopRequested && !userPaused && !callPaused) {
                int st = scoState;
                if (MicRoutePolicy.isScoConnected(st)) return true;
                if (MicRoutePolicy.isScoFailed(st)) return false;
                long waited = SystemClock.elapsedRealtime() - startMs;
                if (MicRoutePolicy.scoWaitExpired(waited)) return false;
                try {
                    waitLock.wait(Math.min(100L, Math.max(1L, MicRoutePolicy.SCO_CONNECT_TIMEOUT_MS - waited)));
                } catch (InterruptedException ignored) {}
            }
        }
        return false;
    }

    /** Android 12+: 앱이 고른 통신 장치를 해제해 기본 라우팅으로 되돌린다. */
    private void clearCommunicationDeviceQuietly() {
        if (audioManager == null || Build.VERSION.SDK_INT < 31) return;
        try {
            audioManager.clearCommunicationDevice();
        } catch (Exception ignored) {}
    }

    /** Android 11 이하: 블루투스 SCO(HFP) 오디오 모드를 끈다. */
    @SuppressWarnings("deprecation")
    private void stopBluetoothScoQuietly() {
        if (audioManager == null || Build.VERSION.SDK_INT >= 31) return;
        try {
            audioManager.stopBluetoothSco();
        } catch (Exception ignored) {}
        try {
            audioManager.setBluetoothScoOn(false);
        } catch (Exception ignored) {}
    }

    /** 일시정지·중지·서비스 종료 시 블루투스 라우팅을 해제하고 현재 라우트를 내장으로 되돌린다. */
    private void releaseBluetoothRouting() {
        clearCommunicationDeviceQuietly();
        stopBluetoothScoQuietly();
        currentMicRoute = MicRoutePolicy.ROUTE_BUILTIN;
        currentBtDeviceId = -1;
        RecorderStatus.micRoute = MicRoutePolicy.ROUTE_BUILTIN;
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
        // v0.2.5: 말소리 구간이 열리면 무음 열린 구간은 없다
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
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
            RecorderStatus.openSegmentStartMs = startMs;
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
            RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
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
        if (encoder == enc) {
            encoder = null;
            RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        }
        long now = System.currentTimeMillis();
        String day = segDay != null ? segDay : Formats.dayKey(now);
        StorageManager.appendStatus(this, day, now, "encoder_error", shortMsg(e.getMessage()));
        refreshTodayStatus();
    }

    private void closeCurrentEncoder(long endMs) {
        AudioSegmentEncoder enc = encoder;
        encoder = null;
        if (enc == null) {
            // v0.2.5: 열린 말소리 구간이 없으니 실시간 누적 해제, 무음 구간은 endMs부터 이어진다
            RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
            RecorderStatus.openSilenceStartMs = endMs;
            return;
        }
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
        // v0.2.5: 닫힌 구간은 저장됐으므로 실시간 말소리 누적 해제 → 무음 구간이 endMs부터 이어진다
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = endMs;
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
        // v0.2.4: 말소리 구간이 저장돼 오늘 시간·용량이 바뀌면 홈 위젯에도 즉시 반영한다.
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                SylphaWidgetProvider.refreshWidget(RecorderService.this);
            }
        });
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
