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
}
