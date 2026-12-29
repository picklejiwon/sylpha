package com.jeongwon.sylpha;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** v0.2.2 시안 A(은은한 버전) — 위젯·알림 문구 포맷 단위 테스트(순수 자바). */
public class StatusTextTest {

    @Test
    public void activeOnlyWhenListeningOrRecording() {
        assertTrue(StatusText.isActive(RecorderStatus.STATE_LISTENING));
        assertTrue(StatusText.isActive(RecorderStatus.STATE_RECORDING));
        assertFalse(StatusText.isActive(RecorderStatus.STATE_PAUSED_USER));
        assertFalse(StatusText.isActive(RecorderStatus.STATE_PAUSED_CALL));
        assertFalse(StatusText.isActive(RecorderStatus.STATE_STOPPED));
    }

    @Test
    public void widgetLabelIsActiveOrStandby() {
        assertEquals("활성", StatusText.widgetLabel(RecorderStatus.STATE_LISTENING));
        assertEquals("활성", StatusText.widgetLabel(RecorderStatus.STATE_RECORDING));
        assertEquals("대기", StatusText.widgetLabel(RecorderStatus.STATE_PAUSED_USER));
        assertEquals("대기", StatusText.widgetLabel(RecorderStatus.STATE_PAUSED_CALL));
        assertEquals("대기", StatusText.widgetLabel(RecorderStatus.STATE_STOPPED));
    }

    @Test
    public void todayShortFormatsHoursAndMinutes() {
        assertEquals("오늘 0분", StatusText.todayShort(0));
        assertEquals("오늘 0분", StatusText.todayShort(59_999));
        assertEquals("오늘 1분", StatusText.todayShort(60_000));
        assertEquals("오늘 24분", StatusText.todayShort(24 * 60_000L + 30_000));
        assertEquals("오늘 1시간 0분", StatusText.todayShort(60 * 60_000L));
        assertEquals("오늘 1시간 24분", StatusText.todayShort(84 * 60_000L));
        assertEquals("오늘 24시간 0분", StatusText.todayShort(24 * 60 * 60_000L));
    }

    @Test
    public void negativeDurationIsClampedToZero() {
        assertEquals("오늘 0분", StatusText.todayShort(-5_000));
    }

    @Test
    public void notificationTitleIsCalm() {
        assertEquals("Sylpha · 활성", StatusText.notificationTitle(RecorderStatus.STATE_LISTENING));
        assertEquals("Sylpha · 활성", StatusText.notificationTitle(RecorderStatus.STATE_RECORDING));
        assertEquals("Sylpha · 대기", StatusText.notificationTitle(RecorderStatus.STATE_PAUSED_USER));
        assertEquals("Sylpha · 대기", StatusText.notificationTitle(RecorderStatus.STATE_PAUSED_CALL));
        assertEquals("Sylpha · 대기", StatusText.notificationTitle(RecorderStatus.STATE_STOPPED));
    }

    @Test
    public void notificationTextMatchesBrief() {
        long ms = 84 * 60_000L;
        assertEquals("백그라운드 실행 중 · 오늘 1시간 24분",
                StatusText.notificationText(RecorderStatus.STATE_LISTENING, ms));
        assertEquals("백그라운드 실행 중 · 오늘 1시간 24분",
                StatusText.notificationText(RecorderStatus.STATE_RECORDING, ms));
        assertEquals("일시정지됨 · 오늘 24분",
                StatusText.notificationText(RecorderStatus.STATE_PAUSED_USER, 24 * 60_000L));
        assertEquals("잠시 멈춤 · 오늘 24분",
                StatusText.notificationText(RecorderStatus.STATE_PAUSED_CALL, 24 * 60_000L));
        assertEquals("대기 중 · 오늘 0분",
                StatusText.notificationText(RecorderStatus.STATE_STOPPED, 0));
    }

    @Test
    public void discreetWordingHasNoRecordingOrRec() {
        int[] states = {
                RecorderStatus.STATE_LISTENING, RecorderStatus.STATE_RECORDING,
                RecorderStatus.STATE_PAUSED_USER, RecorderStatus.STATE_PAUSED_CALL,
                RecorderStatus.STATE_STOPPED
        };
        for (int st : states) {
            String title = StatusText.notificationTitle(st);
            String text = StatusText.notificationText(st, 12 * 60_000L);
            String label = StatusText.widgetLabel(st);
            String today = StatusText.todayShort(12 * 60_000L);
            assertFalse(title.contains("녹음"));
            assertFalse(title.contains("REC"));
            assertFalse(text.contains("녹음"));
            assertFalse(text.toUpperCase().contains("REC"));
            assertFalse(label.contains("녹음"));
            assertFalse(today.contains("녹음"));
        }
    }

    // ------------------------------------------------------------------ v0.2.5: 위젯 요약 한 줄

    @Test
    public void compactDurationShowsSecondsUnderOneMinute() {
        assertEquals("0초", StatusText.compactDuration(0));
        assertEquals("45초", StatusText.compactDuration(45_900));
        assertEquals("59초", StatusText.compactDuration(59_999));
        assertEquals("1분", StatusText.compactDuration(60_000));
        assertEquals("12분", StatusText.compactDuration(12 * 60_000L + 59_000));
        assertEquals("1시간 24분", StatusText.compactDuration(84 * 60_000L));
        assertEquals("0초", StatusText.compactDuration(-5));
    }

    @Test
    public void compactBytesFormatsKbMbGb() {
        assertEquals("0B", StatusText.compactBytes(0));
        assertEquals("512B", StatusText.compactBytes(512));
        assertEquals("1.2KB", StatusText.compactBytes(1229));
        assertEquals("360KB", StatusText.compactBytes(360 * 1024));
        assertEquals("1.5MB", StatusText.compactBytes(1536 * 1024));
        assertEquals("1.25GB", StatusText.compactBytes(1280L * 1024 * 1024));
        assertEquals("0B", StatusText.compactBytes(-1));
    }

    @Test
    public void widgetSummaryShowsTotalSpeechAndBytes() {
        String s = StatusText.widgetSummary(12 * 60_000L, 3 * 60_000L, 360 * 1024);
        assertEquals("전체 12분 · 음성 3분 · 360KB", s);
        assertEquals("전체 0초 · 음성 0초 · 0B", StatusText.widgetSummary(0, 0, 0));
    }
}
