package com.jeongwon.sylpha;

/**
 * v0.2.3: 마이크 입력 라우팅 정책 (순수 자바 — Android 클래스 의존 없음 · 단위 테스트 대상).
 *
 * 기본 동작: 블루투스 이어폰(마이크)이 연결되어 있으면 그 입력을 우선 사용하고,
 * 연결이 없거나 · 권한이 없거나 · 자동 우선 스위치가 꺼져 있으면 내장 마이크를 쓴다.
 *
 * 실제 AudioManager / AudioRecord 호출은 RecorderService가 하고, 여기서는
 * "어느 라우트를 골라야 하는지 · 녹음 세션을 다시 열어야 하는지 · 구형 SCO 대기가 끝났는지"만 판단한다.
 */
public final class MicRoutePolicy {

    // ---------------------------------------------------------------- 라우트
    /** 내장 마이크(기본값) */
    public static final int ROUTE_BUILTIN = 0;
    /** 블루투스 이어폰 마이크 (SCO / BLE 헤드셋) */
    public static final int ROUTE_BLUETOOTH = 1;

    // ---------------------------------------------------------------- 입력 장치 종류
    public static final int KIND_OTHER = 0;
    public static final int KIND_BUILTIN_MIC = 1;
    public static final int KIND_BLUETOOTH_SCO = 2;
    public static final int KIND_BLE_HEADSET = 3;

    // android.media.AudioDeviceInfo.TYPE_* 값 (컴파일 상수 — 순수 자바 테스트를 위해 정책 안에 둔다)
    /** AudioDeviceInfo.TYPE_BLUETOOTH_SCO = 7 (핸즈프리·헤드셋 HFP 마이크) */
    public static final int ANDROID_TYPE_BLUETOOTH_SCO = 7;
    /** AudioDeviceInfo.TYPE_BUILTIN_MIC = 15 */
    public static final int ANDROID_TYPE_BUILTIN_MIC = 15;
    /** AudioDeviceInfo.TYPE_BLE_HEADSET = 26 (Android 12+ LE Audio 헤드셋) */
    public static final int ANDROID_TYPE_BLE_HEADSET = 26;

    // ---------------------------------------------------------------- 구형 SCO 상태 (android.media.AudioManager.SCO_AUDIO_STATE_*)
    public static final int SCO_STATE_ERROR = -1;
    public static final int SCO_STATE_DISCONNECTED = 0;
    public static final int SCO_STATE_CONNECTED = 1;
    public static final int SCO_STATE_CONNECTING = 2;

    /** Android 11 이하에서 startBluetoothSco() 후 SCO 연결을 기다리는 최대 시간. */
    public static final long SCO_CONNECT_TIMEOUT_MS = 2500L;

    // ---------------------------------------------------------------- v0.2.6: 미디어 재생 중 내장 마이크 유지
    /** 미디어 재생이 멈춘 뒤 블루투스 마이크로 복귀하기까지의 디바운스(2.5초). */
    public static final long MEDIA_END_DEBOUNCE_MS = 2500L;

    // AudioAttributes.USAGE_* 값 (컴파일 상수 — 순수 자바 테스트를 위해 정책 안에 둔다)
    /** AudioAttributes.USAGE_UNKNOWN = 0 (일부 미디어 앱이 사용) */
    public static final int USAGE_UNKNOWN = 0;
    /** AudioAttributes.USAGE_MEDIA = 1 (음악·영상) */
    public static final int USAGE_MEDIA = 1;
    /** AudioAttributes.USAGE_GAME = 14 (게임 영상·효과음) */
    public static final int USAGE_GAME = 14;

    private MicRoutePolicy() {}

    // ---------------------------------------------------------------- 장치 종류 판별

    /** android.media.AudioDeviceInfo.getType() 값을 정책용 종류로 바꾼다. */
    public static int kindOf(int audioDeviceType) {
        if (audioDeviceType == ANDROID_TYPE_BUILTIN_MIC) return KIND_BUILTIN_MIC;
        if (audioDeviceType == ANDROID_TYPE_BLUETOOTH_SCO) return KIND_BLUETOOTH_SCO;
        if (audioDeviceType == ANDROID_TYPE_BLE_HEADSET) return KIND_BLE_HEADSET;
        return KIND_OTHER; // A2DP(출력 전용) · 스피커 · 유선 · USB 등은 마이크 우선 대상이 아니다
    }

    /** 마이크 입력으로 쓸 수 있는 블루투스 장치 종류인지. */
    public static boolean isBluetoothMicKind(int kind) {
        return kind == KIND_BLUETOOTH_SCO || kind == KIND_BLE_HEADSET;
    }

    /**
     * 입력 장치 목록(종류 배열)에서 우선 사용할 블루투스 입력의 인덱스.
     * SCO(HFP)를 BLE 헤드셋보다 먼저 고르고, 블루투스 입력이 없으면 -1.
     */
    public static int pickBluetoothInput(int[] kinds) {
        if (kinds == null) return -1;
        int ble = -1;
        for (int i = 0; i < kinds.length; i++) {
            int k = kinds[i];
            if (k == KIND_BLUETOOTH_SCO) return i;
            if (k == KIND_BLE_HEADSET && ble < 0) ble = i;
        }
        return ble;
    }

    // ---------------------------------------------------------------- v0.2.6: 미디어 감지 도우미

    /**
     * 이 오디오 사용 용도(USAGE_*)가 "영상·음악 미디어 재생"으로 볼 것인지.
     * 미디어·게임·미지정(일부 앱)만 해당하고, 통화·벨소리·알림·내비 안내 음성 등은 제외한다.
     */
    public static boolean isMediaUsage(int usage) {
        return usage == USAGE_MEDIA || usage == USAGE_GAME || usage == USAGE_UNKNOWN;
    }

    /**
     * 미디어 재생 때문에 내장 마이크를 유지해야 하는지.
     * 블루투스 마이크 우선이 켜져 있고 · '미디어 재생 중 내장 마이크' 옵션이 켜져 있고 · 지금 미디어가 재생 중일 때만 true.
     */
    public static boolean mediaHoldsBuiltin(boolean autoBluetoothPriority, boolean mediaHoldEnabled,
                                            boolean mediaPlaying) {
        return autoBluetoothPriority && mediaHoldEnabled && mediaPlaying;
    }

    // ---------------------------------------------------------------- 라우트 결정·재연결

    /**
     * 지금 써야 할 라우트.
     * - 자동 우선이 꺼져 있으면(내장 마이크 고정) → 내장 마이크
     * - 블루투스 입력 장치가 연결되어 있지 않으면 → 내장 마이크
     * - Android 12+ 에서 BLUETOOTH_CONNECT 권한이 없으면 → 내장 마이크 (절대 실패하지 않는 폴백)
     * - 셋 다 충족하면 → 블루투스 우선
     */
    public static int chooseRoute(boolean autoBluetoothPriority, boolean bluetoothMicConnected,
                                  boolean bluetoothPermissionGranted) {
        return chooseRouteWithMedia(autoBluetoothPriority, false,
                bluetoothMicConnected, bluetoothPermissionGranted, false);
    }

    /**
     * v0.2.6: 미디어 재생 상태까지 반영한 라우트 결정.
     * 블루투스 마이크(HFP/SCO)를 잡고 있으면 미디어 출력이 통화 음질로 강등되고 볼륨도 따로 논다.
     * 그래서 재생 중에는 블루투스 통신 장치를 풀고 내장 마이크로 녹음해 A2DP 음질·볼륨을 지킨다.
     */
    public static int chooseRouteWithMedia(boolean autoBluetoothPriority, boolean mediaHoldEnabled,
                                           boolean bluetoothMicConnected, boolean bluetoothPermissionGranted,
                                           boolean mediaPlaying) {
        if (mediaHoldsBuiltin(autoBluetoothPriority, mediaHoldEnabled, mediaPlaying)) return ROUTE_BUILTIN;
        if (!autoBluetoothPriority) return ROUTE_BUILTIN;
        if (!bluetoothMicConnected) return ROUTE_BUILTIN;
        if (!bluetoothPermissionGranted) return ROUTE_BUILTIN;
        return ROUTE_BLUETOOTH;
    }

    /**
     * 녹음 세션을 다시 열어야 하는지.
     * 원하는 라우트가 현재 라우트와 다르거나, 블루투스 라우트인데 연결된 장치가 바뀌었으면 true.
     */
    public static boolean needsReconnect(int currentRoute, int desiredRoute, boolean sameBluetoothDevice) {
        if (currentRoute != desiredRoute) return true;
        return desiredRoute == ROUTE_BLUETOOTH && !sameBluetoothDevice;
    }

    /** 상태 로그(index.jsonl status.note)용 라우트 이름. */
    public static String routeName(int route) {
        return route == ROUTE_BLUETOOTH ? "bluetooth" : "builtin";
    }

    // ---------------------------------------------------------------- v0.2.6: 상태 표시 문구

    /** 마이크 상태 문구 종류: 내장 / 블루투스 / 내장(미디어 재생 중) */
    public static final int STATUS_BUILTIN = 0;
    public static final int STATUS_BLUETOOTH = 1;
    public static final int STATUS_BUILTIN_MEDIA = 2;

    /** 현재 라우트와 미디어 유지 여부로 상태 문구 종류를 고른다. (라우트가 블루투스면 언제나 블루투스) */
    public static int statusKind(int route, boolean mediaHold) {
        if (route == ROUTE_BLUETOOTH) return STATUS_BLUETOOTH;
        return mediaHold ? STATUS_BUILTIN_MEDIA : STATUS_BUILTIN;
    }

    /** 메인 화면 상태 표시용 짧은 문구. 예: "내장 마이크 (미디어 재생 중)" / "블루투스 마이크" / "내장 마이크". */
    public static String statusLabel(int route, boolean mediaHold) {
        int kind = statusKind(route, mediaHold);
        if (kind == STATUS_BLUETOOTH) return "블루투스 마이크";
        if (kind == STATUS_BUILTIN_MEDIA) return "내장 마이크 (미디어 재생 중)";
        return "내장 마이크";
    }

    // ---------------------------------------------------------------- 구형 SCO 연결 대기

    public static boolean isScoConnected(int scoState) {
        return scoState == SCO_STATE_CONNECTED;
    }

    public static boolean isScoFailed(int scoState) {
        return scoState == SCO_STATE_ERROR;
    }

    /** SCO 연결 대기 상한(2.5초)을 넘겼는지 — 넘기면 내장 마이크로 폴백. */
    public static boolean scoWaitExpired(long waitedMs) {
        return waitedMs >= SCO_CONNECT_TIMEOUT_MS;
    }

    // ---------------------------------------------------------------- v0.2.6: 미디어 재생 감지 상태 기계 (순수 자바)

    /**
     * 미디어 재생 시작·종료에 따른 "내장 마이크 유지(hold)" 상태 기계.
     *
     * - 재생 시작: 즉시 hold=true (블루투스 통신 장치를 풀고 내장 마이크로 전환).
     * - 재생 종료: 그 시각부터 debounceMs 동안 hold 유지 (잠깐 멈춤·다음 곡 전환에 따른 끊김 방지).
     * - 재생이 debounceMs 안에 다시 시작되면 pause 시각을 지우고 hold를 계속 유지한다.
     * - debounceMs가 지나도록 재생이 없으면 hold=false (블루투스 마이크로 복귀).
     *
     * 모든 메서드는 동기화되어 메인 스레드(콜백·타이머)와 오디오 스레드가 함께 읽어도 안전하다.
     */
    public static final class MediaHold {
        private final long debounceMs;
        private boolean holding = false;
        private boolean playing = false;
        private long pauseSinceMs = -1L;

        public MediaHold() {
            this(MEDIA_END_DEBOUNCE_MS);
        }

        public MediaHold(long debounceMs) {
            this.debounceMs = debounceMs > 0L ? debounceMs : MEDIA_END_DEBOUNCE_MS;
        }

        public long debounceMs() {
            return debounceMs;
        }

        /**
         * 재생 상태(콜백 이벤트 또는 폴링 결과)를 반영하고, 지금 내장 마이크를 유지해야 하는지 돌려준다.
         */
        public synchronized boolean onPlayback(boolean playingNow, long nowMs) {
            if (playingNow) {
                playing = true;
                pauseSinceMs = -1L;
                holding = true;
                return true;
            }
            playing = false;
            if (!holding) {
                pauseSinceMs = -1L;
                return false;
            }
            if (pauseSinceMs < 0L) pauseSinceMs = nowMs;
            return checkLocked(nowMs);
        }

        /** 디바운스 만료 확인. 재생 중이 아니고 종료 후 debounceMs가 지났으면 hold를 푼다. */
        public synchronized boolean check(long nowMs) {
            if (!holding) return false;
            if (playing) return true;
            return checkLocked(nowMs);
        }

        private boolean checkLocked(long nowMs) {
            if (pauseSinceMs >= 0L && nowMs - pauseSinceMs >= debounceMs) {
                holding = false;
                pauseSinceMs = -1L;
                return false;
            }
            return holding;
        }

        /** 지금 내장 마이크 유지(hold) 중인지. */
        public synchronized boolean isHolding() {
            return holding;
        }

        /** 마지막으로 본 상태가 "재생 중"인지. */
        public synchronized boolean isPlaying() {
            return playing;
        }

        /** 디바운스가 끝나는 시각(epoch ms). 재생 중이거나 hold 중이 아니면 -1. */
        public synchronized long resumeAtMs() {
            if (!holding || playing || pauseSinceMs < 0L) return -1L;
            return pauseSinceMs + debounceMs;
        }

        /** 일시정지·중지 등으로 상태를 초기화한다. */
        public synchronized void reset() {
            holding = false;
            playing = false;
            pauseSinceMs = -1L;
        }
    }
}
