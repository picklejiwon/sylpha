package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * v0.2.5: 녹음 중 실시간 시간 누적 헬퍼(RecorderStatus.liveTodaySpeechMs / liveTodaySilenceMs) 단위 테스트.
 * 자정 클램프 · 음수 방지 · 없는 구간(-1) · 저장분 합산을 확인한다.
 */
public class RecorderStatusLiveTest {

    private TimeZone origTz;
    private long origOpenSegment;
    private long origOpenSilence;

    @Before
    public void setUp() {
        origTz = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
        origOpenSegment = RecorderStatus.openSegmentStartMs;
        origOpenSilence = RecorderStatus.openSilenceStartMs;
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
    }

    @After
    public void tearDown() {
        RecorderStatus.openSegmentStartMs = origOpenSegment;
        RecorderStatus.openSilenceStartMs = origOpenSilence;
        TimeZone.setDefault(origTz);
    }

    private static long kst(int y, int month1, int d, int h, int min, int sec) {
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Seoul"));
        c.set(y, month1 - 1, d, h, min, sec);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    @Test
    public void startOfDayIsLocalMidnight() {
        long noon = kst(2026, 12, 29, 12, 0, 0);
        assertEquals(kst(2026, 12, 29, 0, 0, 0), RecorderStatus.startOfDayMs(noon));
        long beforeMidnight = kst(2026, 12, 29, 0, 0, 0) - 1; // 12-28 23:59:59.999
        assertEquals(kst(2026, 12, 28, 0, 0, 0), RecorderStatus.startOfDayMs(beforeMidnight));
    }

    @Test
    public void liveSegmentCountsFromStart() {
        long now = kst(2026, 12, 29, 10, 0, 30);
        long start = now - 5_000L;
        assertEquals(5_000L, RecorderStatus.liveSegmentMs(start, now));
    }

    @Test
    public void noneOrInvalidStartGivesZero() {
        long now = kst(2026, 12, 29, 10, 0, 0);
        assertEquals(0L, RecorderStatus.liveSegmentMs(RecorderStatus.NONE, now));
        assertEquals(0L, RecorderStatus.liveSegmentMs(0L, now));
        assertEquals(0L, RecorderStatus.liveSegmentMs(-12345L, now));
    }

    @Test
    public void negativeWhenClockGoesBackIsClampedToZero() {
        long now = kst(2026, 12, 29, 10, 0, 0);
        long future = now + 60_000L;
        assertEquals(0L, RecorderStatus.liveSegmentMs(future, now));
    }

    @Test
    public void openSegmentFromYesterdayClampsToMidnight() {
        long start = kst(2026, 12, 28, 23, 59, 30); // 자정 30초 전 시작
        long now = kst(2026, 12, 29, 0, 1, 0);        // 자정 후 1분
        // 어제 30초는 빼고, 오늘 0시부터 60초만
        assertEquals(60_000L, RecorderStatus.liveSegmentMs(start, now));
    }

    @Test
    public void openSegmentStartedLongAgoCountsOnlyToday() {
        long start = kst(2026, 12, 27, 23, 0, 0);
        long now = kst(2026, 12, 29, 0, 0, 12); // 12-29 00:00:12
        assertEquals(12_000L, RecorderStatus.liveSegmentMs(start, now));
    }

    @Test
    public void liveTodaySpeechAndSilenceUseTheirOwnStart() {
        long now = kst(2026, 12, 29, 15, 30, 0);
        RecorderStatus.openSegmentStartMs = now - 3_000L;
        RecorderStatus.openSilenceStartMs = now - 10_000L;
        assertEquals(3_000L, RecorderStatus.liveTodaySpeechMs(now));
        assertEquals(10_000L, RecorderStatus.liveTodaySilenceMs(now));
    }

    @Test
    public void liveTodaySpeechIsZeroWhenNoSegmentOpen() {
        long now = kst(2026, 12, 29, 15, 30, 0);
        RecorderStatus.openSegmentStartMs = RecorderStatus.NONE;
        RecorderStatus.openSilenceStartMs = RecorderStatus.NONE;
        assertEquals(0L, RecorderStatus.liveTodaySpeechMs(now));
        assertEquals(0L, RecorderStatus.liveTodaySilenceMs(now));
    }

    @Test
    public void totalsAddSavedAndLiveAndNeverNegative() {
        long now = kst(2026, 12, 29, 15, 30, 0);
        RecorderStatus.openSegmentStartMs = now - 2_000L;
        RecorderStatus.openSilenceStartMs = now - 4_000L;
        assertEquals(12_000L, RecorderStatus.todaySpeechLiveMs(10_000L, now));
        assertEquals(14_000L, RecorderStatus.todaySilenceLiveMs(10_000L, now));
        assertEquals(0L, RecorderStatus.todaySpeechLiveMs(-5_000L, now) - 2_000L);
        // 전체 녹음 시간 = 실제 음성 + 무음
        long total = RecorderStatus.todaySpeechLiveMs(10_000L, now)
                + RecorderStatus.todaySilenceLiveMs(10_000L, now);
        assertEquals(26_000L, total);
    }

    @Test
    public void afterMidnightSavedIsYesterdaySoLiveIsTodayOnly() {
        // 23:59:50에 열린 말소리 구간이 자정을 넘겨 00:00:10까지 이어짐
        long start = kst(2026, 12, 28, 23, 59, 50);
        long now = kst(2026, 12, 29, 0, 0, 10);
        RecorderStatus.openSegmentStartMs = start;
        long live = RecorderStatus.liveTodaySpeechMs(now);
        assertEquals(10_000L, live);
        assertTrue(live >= 0L);
    }
}
