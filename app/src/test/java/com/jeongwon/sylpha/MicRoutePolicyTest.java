package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** v0.2.3 마이크 입력 라우팅 정책(블루투스 우선 → 내장 마이크 폴백) — 순수 자바 단위 테스트. */
public class MicRoutePolicyTest {

    @Test
    public void bluetoothPreferredOnlyWhenAutoOnDeviceConnectedAndPermissionGranted() {
        assertTrue(MicRoutePolicy.chooseRoute(true, true, true) == MicRoutePolicy.ROUTE_BLUETOOTH);
        // 스위치를 끄면(내장 고정) 블루투스가 연결돼 있어도 내장 마이크
        assertTrue(MicRoutePolicy.chooseRoute(false, true, true) == MicRoutePolicy.ROUTE_BUILTIN);
        // 블루투스 입력 없음 → 내장 마이크
        assertTrue(MicRoutePolicy.chooseRoute(true, false, true) == MicRoutePolicy.ROUTE_BUILTIN);
        // 권한 없음 → 절대 실패하지 않고 내장 마이크로 폴백
        assertTrue(MicRoutePolicy.chooseRoute(true, true, false) == MicRoutePolicy.ROUTE_BUILTIN);
        assertTrue(MicRoutePolicy.chooseRoute(true, false, false) == MicRoutePolicy.ROUTE_BUILTIN);
        assertTrue(MicRoutePolicy.chooseRoute(false, false, false) == MicRoutePolicy.ROUTE_BUILTIN);
    }

    @Test
    public void audioDeviceTypesMapToKindsAndOnlyScoAndBleAreBluetoothMics() {
        assertEquals(MicRoutePolicy.KIND_BLUETOOTH_SCO, MicRoutePolicy.kindOf(7));   // TYPE_BLUETOOTH_SCO
        assertEquals(MicRoutePolicy.KIND_BLE_HEADSET, MicRoutePolicy.kindOf(26));      // TYPE_BLE_HEADSET
        assertEquals(MicRoutePolicy.KIND_BUILTIN_MIC, MicRoutePolicy.kindOf(15));      // TYPE_BUILTIN_MIC
        assertEquals(MicRoutePolicy.KIND_OTHER, MicRoutePolicy.kindOf(8));             // TYPE_BLUETOOTH_A2DP (출력 전용)
        assertEquals(MicRoutePolicy.KIND_OTHER, MicRoutePolicy.kindOf(2));             // TYPE_BUILTIN_SPEAKER

        assertTrue(MicRoutePolicy.isBluetoothMicKind(MicRoutePolicy.KIND_BLUETOOTH_SCO));
        assertTrue(MicRoutePolicy.isBluetoothMicKind(MicRoutePolicy.KIND_BLE_HEADSET));
        assertFalse(MicRoutePolicy.isBluetoothMicKind(MicRoutePolicy.KIND_BUILTIN_MIC));
        assertFalse(MicRoutePolicy.isBluetoothMicKind(MicRoutePolicy.KIND_OTHER));
    }

    @Test
    public void pickBluetoothInputPrefersScoThenBleAndIgnoresOthers() {
        int o = MicRoutePolicy.KIND_OTHER;
        int b = MicRoutePolicy.KIND_BUILTIN_MIC;
        int sco = MicRoutePolicy.KIND_BLUETOOTH_SCO;
        int ble = MicRoutePolicy.KIND_BLE_HEADSET;

        assertEquals(1, MicRoutePolicy.pickBluetoothInput(new int[]{o, ble}));
        assertEquals(1, MicRoutePolicy.pickBluetoothInput(new int[]{ble, sco})); // SCO 우선
        assertEquals(1, MicRoutePolicy.pickBluetoothInput(new int[]{b, sco, ble}));
        assertEquals(0, MicRoutePolicy.pickBluetoothInput(new int[]{ble, ble}));
        assertEquals(-1, MicRoutePolicy.pickBluetoothInput(new int[]{b, o}));
        assertEquals(-1, MicRoutePolicy.pickBluetoothInput(new int[0]));
        assertEquals(-1, MicRoutePolicy.pickBluetoothInput(null));
    }

    @Test
    public void reconnectNeededWhenRouteChangesOrBluetoothDeviceSwaps() {
        // 내장 → 블루투스(연결됨) → 세션 재연결 필요
        assertTrue(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BUILTIN, MicRoutePolicy.ROUTE_BLUETOOTH, false));
        // 블루투스 → 내장(연결 해제) → 세션 재연결 필요
        assertTrue(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BLUETOOTH, MicRoutePolicy.ROUTE_BUILTIN, true));
        // 같은 라우트·같은 장치 → 그대로 유지
        assertFalse(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BLUETOOTH, MicRoutePolicy.ROUTE_BLUETOOTH, true));
        assertFalse(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BUILTIN, MicRoutePolicy.ROUTE_BUILTIN, false));
        // 블루투스 라우트인데 다른 이어폰으로 바뀜 → 재연결
        assertTrue(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BLUETOOTH, MicRoutePolicy.ROUTE_BLUETOOTH, false));
        // 내장 라우트는 장치 비교와 무관
        assertFalse(MicRoutePolicy.needsReconnect(MicRoutePolicy.ROUTE_BUILTIN, MicRoutePolicy.ROUTE_BUILTIN, true));
    }

    @Test
    public void legacyScoWaitHelpers() {
        assertTrue(MicRoutePolicy.isScoConnected(1));   // SCO_AUDIO_STATE_CONNECTED
        assertFalse(MicRoutePolicy.isScoConnected(2));  // CONNECTING
        assertFalse(MicRoutePolicy.isScoConnected(0));  // DISCONNECTED
        assertTrue(MicRoutePolicy.isScoFailed(-1));     // SCO_AUDIO_STATE_ERROR
        assertFalse(MicRoutePolicy.isScoFailed(0));

        assertFalse(MicRoutePolicy.scoWaitExpired(0));
        assertFalse(MicRoutePolicy.scoWaitExpired(2499));
        assertTrue(MicRoutePolicy.scoWaitExpired(2500));
        assertTrue(MicRoutePolicy.scoWaitExpired(2600));
        assertEquals(2500L, MicRoutePolicy.SCO_CONNECT_TIMEOUT_MS);
    }

    @Test
    public void routeNamesForStatusLog() {
        assertEquals("bluetooth", MicRoutePolicy.routeName(MicRoutePolicy.ROUTE_BLUETOOTH));
        assertEquals("builtin", MicRoutePolicy.routeName(MicRoutePolicy.ROUTE_BUILTIN));
    }

    @Test
    public void micPriorityToggleIsExportedButNotSecret() {
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_MIC_BT_PRIORITY));
        assertTrue(SettingsJson.exportableKeys().contains(Prefs.KEY_MIC_BT_PRIORITY));
    }
}
