package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * v0.2.6 스마트 자동 전환(미디어 재생 중 내장 마이크 유지) — 순수 자바 단위 테스트.
 *
 * - 미디어 용도(USAGE_*) 판별
 * - 옵션 조합별 라우트 결정 (chooseRouteWithMedia / mediaHoldsBuiltin)
 * - MediaHold 상태 전이·디바운스(2.5초) 경계
 * - 메인 화면 상태 문구(statusLabel)
 * - 새 설정 키의 설정 JSON 내보내기 허용 여부
 */
public class MicRouteMediaHoldTest {

    private static final int BUILTIN = MicRoutePolicy.ROUTE_BUILTIN;
    private static final int BLUETOOTH = MicRoutePolicy.ROUTE_BLUETOOTH;

    // ---------------------------------------------------------------- 미디어 용도 판별

    @Test
    public void mediaUsageMatchesOnlyMediaGameAndUnknown() {
        assertTrue(MicRoutePolicy.isMediaUsage(MicRoutePolicy.USAGE_MEDIA));   // 1 음악·영상
        assertTrue(MicRoutePolicy.isMediaUsage(MicRoutePolicy.USAGE_GAME));    // 14 게임
        assertTrue(MicRoutePolicy.isMediaUsage(MicRoutePolicy.USAGE_UNKNOWN)); // 0 일부 앱

        assertFalse(MicRoutePolicy.isMediaUsage(2));  // USAGE_VOICE_COMMUNICATION 통화
        assertFalse(MicRoutePolicy.isMediaUsage(4));  // USAGE_ALARM 알람
        assertFalse(MicRoutePolicy.isMediaUsage(5));  // USAGE_NOTIFICATION 알림
        assertFalse(MicRoutePolicy.isMediaUsage(6));  // USAGE_NOTIFICATION_RINGTONE 벨소리
        assertFalse(MicRoutePolicy.isMediaUsage(12)); // USAGE_ASSISTANCE_NAVIGATION_GUIDANCE 내비 안내
        assertEquals(1, MicRoutePolicy.USAGE_MEDIA);
        assertEquals(14, MicRoutePolicy.USAGE_GAME);
        assertEquals(0, MicRoutePolicy.USAGE_UNKNOWN);
    }

    // ---------------------------------------------------------------- 옵션 조합별 라우트

    @Test
    public void mediaHoldRequiresAutoPriorityOptionAndPlayback() {
        assertTrue(MicRoutePolicy.mediaHoldsBuiltin(true, true, true));
        assertFalse(MicRoutePolicy.mediaHoldsBuiltin(false, true, true)); // 자동 우선 OFF
        assertFalse(MicRoutePolicy.mediaHoldsBuiltin(true, false, true)); // 미디어 옵션 OFF
        assertFalse(MicRoutePolicy.mediaHoldsBuiltin(true, true, false)); // 재생 중 아님
        assertFalse(MicRoutePolicy.mediaHoldsBuiltin(false, false, false));
    }

    @Test
    public void mediaPlayingSwitchesBuiltinEvenWhenBluetoothConnected() {
        // 자동 ON · 미디어 옵션 ON · 블루투스 연결·권한 OK 라도 재생 중이면 내장 마이크
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(true, true, true, true, true));
        // 재생이 멈추면 블루투스 마이크로 복귀
        assertEquals(BLUETOOTH, MicRoutePolicy.chooseRouteWithMedia(true, true, true, true, false));
        // 미디어 옵션 OFF면 예전처럼 재생 중에도 블루투스 마이크 유지
        assertEquals(BLUETOOTH, MicRoutePolicy.chooseRouteWithMedia(true, false, true, true, true));
        // 자동 우선 OFF → 재생 여부와 무관하게 내장 마이크
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(false, true, true, true, true));
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(false, true, true, true, false));
        // 블루투스 입력 없음 → 재생 여부와 무관하게 내장 마이크
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(true, true, false, true, false));
        // 권한 없음 → 내장 마이크 폴백
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(true, true, true, false, false));
    }

    @Test
    public void legacyChooseRouteStillBehavesLikeBeforeV026() {
        assertEquals(BLUETOOTH, MicRoutePolicy.chooseRoute(true, true, true));
        assertEquals(BUILTIN, MicRoutePolicy.chooseRoute(false, true, true));
        assertEquals(BUILTIN, MicRoutePolicy.chooseRoute(true, false, true));
        assertEquals(BUILTIN, MicRoutePolicy.chooseRoute(true, true, false));
    }

    // ---------------------------------------------------------------- MediaHold 상태 전이·디바운스

    @Test
    public void startsIdleAndNotHolding() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        assertEquals(MicRoutePolicy.MEDIA_END_DEBOUNCE_MS, h.debounceMs());
        assertEquals(2500L, h.debounceMs());
        assertFalse(h.isHolding());
        assertFalse(h.isPlaying());
        assertEquals(-1L, h.resumeAtMs());
        assertFalse(h.check(1000L));
    }

    @Test
    public void playbackStartHoldsBuiltinImmediately() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        assertTrue(h.onPlayback(true, 1000L));
        assertTrue(h.isHolding());
        assertTrue(h.isPlaying());
        assertEquals(-1L, h.resumeAtMs()); // 재생 중에는 디바운스 예약 없음
        // 재생 중 계속 true여도 hold 유지
        assertTrue(h.onPlayback(true, 5000L));
        assertTrue(h.check(9000L));
    }

    @Test
    public void playbackStopKeepsHoldForDebounceThenReleases() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        h.onPlayback(true, 1000L);

        // 재생 종료 시각 2000 → 아직 hold 유지, 만료 시각은 4500
        assertTrue(h.onPlayback(false, 2000L));
        assertTrue(h.isHolding());
        assertFalse(h.isPlaying());
        assertEquals(4500L, h.resumeAtMs());

        // 경계: 4499ms까지는 유지, 4500ms(>= 2.5초)에 해제
        assertTrue(h.check(4499L));
        assertTrue(h.isHolding());
        assertFalse(h.check(4500L));
        assertFalse(h.isHolding());
        assertEquals(-1L, h.resumeAtMs());
    }

    @Test
    public void repeatedStopReportsDoNotPushDebounceDeadline() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        h.onPlayback(true, 0L);
        h.onPlayback(false, 1000L);  // 첫 종료 시각 = 1000
        h.onPlayback(false, 2000L);  // 폴링이 다시 종료를 봐도 기준은 1000 그대로
        h.onPlayback(false, 3000L);
        assertEquals(3500L, h.resumeAtMs());
        assertTrue(h.check(3499L));
        assertFalse(h.check(3500L));
    }

    @Test
    public void shortPauseThenResumeWithinDebounceKeepsHoldWithoutReleasing() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        h.onPlayback(true, 1000L);
        assertTrue(h.onPlayback(false, 2000L)); // 일시정지 — 디바운스 시작(만료 4500)
        assertEquals(4500L, h.resumeAtMs());
        // 3초 뒤 다음 곡 재생 시작 — pause 시각이 지워지고 hold 유지
        assertTrue(h.onPlayback(true, 3000L));
        assertTrue(h.isPlaying());
        assertEquals(-1L, h.resumeAtMs());
        // 원래 만료 시각을 한참 지나도 재생 중이므로 계속 hold
        assertTrue(h.check(4500L));
        assertTrue(h.check(10000L));
        // 이번에 진짜 멈추면 그 시각부터 다시 2.5초 디바운스
        assertTrue(h.onPlayback(false, 11000L));
        assertEquals(13500L, h.resumeAtMs());
        assertTrue(h.check(13499L));
        assertFalse(h.check(13500L));
    }

    @Test
    public void stopWithoutPlaybackNeverHolds() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        assertFalse(h.onPlayback(false, 1000L));
        assertFalse(h.isHolding());
        assertEquals(-1L, h.resumeAtMs());
        assertFalse(h.check(5000L));
    }

    @Test
    public void customDebounceAndReset() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold(3000L);
        h.onPlayback(true, 500L);
        assertTrue(h.onPlayback(false, 1000L));
        assertEquals(4000L, h.resumeAtMs());
        assertTrue(h.check(3999L));
        assertFalse(h.check(4000L));

        // 0 이하는 기본값(2500ms)으로 보정
        assertEquals(2500L, new MicRoutePolicy.MediaHold(0L).debounceMs());
        assertEquals(2500L, new MicRoutePolicy.MediaHold(-100L).debounceMs());
        assertEquals(2500L, new MicRoutePolicy.MediaHold().debounceMs());

        // reset — hold·디바운스·재생 상태 모두 초기화
        MicRoutePolicy.MediaHold r = new MicRoutePolicy.MediaHold();
        r.onPlayback(true, 100L);
        r.onPlayback(false, 200L);
        assertTrue(r.isHolding());
        r.reset();
        assertFalse(r.isHolding());
        assertFalse(r.isPlaying());
        assertEquals(-1L, r.resumeAtMs());
        assertFalse(r.check(10000L));
    }

    @Test
    public void fullSequenceBluetoothToBuiltinToBluetooth() {
        MicRoutePolicy.MediaHold h = new MicRoutePolicy.MediaHold();
        boolean auto = true, opt = true, bt = true, perm = true;

        // 1) 평소: 블루투스 마이크
        boolean hold = h.onPlayback(false, 0L);
        assertEquals(BLUETOOTH, MicRoutePolicy.chooseRouteWithMedia(auto, opt, bt, perm, hold));

        // 2) 영상 재생 시작 → 즉시 내장 마이크
        hold = h.onPlayback(true, 1000L);
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(auto, opt, bt, perm, hold));

        // 3) 영상 종료 2초 뒤(디바운스 중)에는 아직 내장 마이크
        hold = h.onPlayback(false, 5000L);
        hold = h.check(7000L);
        assertEquals(BUILTIN, MicRoutePolicy.chooseRouteWithMedia(auto, opt, bt, perm, hold));

        // 4) 종료 2.5초 뒤 → 블루투스 마이크 복귀
        hold = h.check(7500L);
        assertFalse(hold);
        assertEquals(BLUETOOTH, MicRoutePolicy.chooseRouteWithMedia(auto, opt, bt, perm, hold));
    }

    // ---------------------------------------------------------------- 상태 문구

    @Test
    public void statusLabelsShowReasonConcisely() {
        assertEquals("블루투스 마이크", MicRoutePolicy.statusLabel(BLUETOOTH, false));
        assertEquals("블루투스 마이크", MicRoutePolicy.statusLabel(BLUETOOTH, true)); // 라우트가 블루투스면 블루투스 표시
        assertEquals("내장 마이크 (미디어 재생 중)", MicRoutePolicy.statusLabel(BUILTIN, true));
        assertEquals("내장 마이크", MicRoutePolicy.statusLabel(BUILTIN, false));

        assertEquals(MicRoutePolicy.STATUS_BLUETOOTH, MicRoutePolicy.statusKind(BLUETOOTH, false));
        assertEquals(MicRoutePolicy.STATUS_BUILTIN_MEDIA, MicRoutePolicy.statusKind(BUILTIN, true));
        assertEquals(MicRoutePolicy.STATUS_BUILTIN, MicRoutePolicy.statusKind(BUILTIN, false));
    }

    // ---------------------------------------------------------------- 설정 키

    @Test
    public void mediaBuiltinToggleIsExportedButNotSecret() {
        assertFalse(SettingsJson.isSecretKey(Prefs.KEY_MIC_MEDIA_BUILTIN));
        assertTrue(SettingsJson.exportableKeys().contains(Prefs.KEY_MIC_MEDIA_BUILTIN));
        assertEquals("mic_media_builtin", Prefs.KEY_MIC_MEDIA_BUILTIN);
    }
}
