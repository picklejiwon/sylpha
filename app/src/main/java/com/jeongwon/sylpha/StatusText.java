package com.jeongwon.sylpha;

import java.util.Locale;

/**
 * v0.2.2 (시안 A — 은은한 버전): 상단 상태 알림·홈 위젯에 쓰는 조용한 문구 포맷.
 *
 * - 상태 표시줄 알림: "Sylpha · 활성" / "Sylpha · 대기", "백그라운드 실행 중 · 오늘 X시간 X분"
 * - 홈 위젯: "활성" / "대기", "오늘 X시간 X분" (또는 "오늘 X분")
 * - 위젯·알림에는 "녹음"·"REC"·마이크 모양을 쓰지 않는다.
 *
 * 순수 자바 — 단위 테스트 대상(StatusTextTest).
 */
public final class StatusText {

    private StatusText() {}

    /** 서비스가 살아서 말소리를 감시/저장 중인 상태인지 (활성). 일시정지·중지는 대기. */
    public static boolean isActive(int state) {
        return state == RecorderStatus.STATE_LISTENING || state == RecorderStatus.STATE_RECORDING;
    }

    /**
     * "오늘 X시간 X분" / "오늘 X분" — 분 단위로 내림.
     * 예: 0분 → "오늘 0분", 84분 → "오늘 1시간 24분", 60분 → "오늘 1시간 0분".
     */
    public static String todayShort(long ms) {
        if (ms < 0) ms = 0;
        long totalMin = ms / 60000L;
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        if (h > 0) return String.format(Locale.KOREA, "오늘 %d시간 %d분", h, m);
        return String.format(Locale.KOREA, "오늘 %d분", m);
    }

    /** 위젯 중앙의 한 단어 상태: "활성" / "대기". */
    public static String widgetLabel(int state) {
        return isActive(state) ? "활성" : "대기";
    }

    // ------------------------------------------------------------------ v0.2.5: 위젯 요약 한 줄

    /**
     * 위젯용 짧은 시간 표기.
     * 1분 미만이면 초("45초") — 녹음 중 실시간으로 올라가는 것이 보이게,
     * 1시간 이상이면 "1시간 24분", 그 외 "12분".
     */
    public static String compactDuration(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000L;
        if (totalSec < 60L) return String.format(Locale.KOREA, "%d초", totalSec);
        long totalMin = totalSec / 60L;
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        if (h > 0) return String.format(Locale.KOREA, "%d시간 %d분", h, m);
        return String.format(Locale.KOREA, "%d분", m);
    }

    /** 위젯용 짧은 용량 표기: "360KB" · "1.2MB" · "1.25GB". */
    public static String compactBytes(long bytes) {
        if (bytes < 0) bytes = 0;
        if (bytes < 1024L) return bytes + "B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) {
            if (kb >= 100.0) return String.format(Locale.US, "%.0fKB", kb);
            return String.format(Locale.US, "%.1fKB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.1fMB", mb);
        return String.format(Locale.US, "%.2fGB", mb / 1024.0);
    }

    /** 위젯 아래 한 줄: "전체 12분 · 음성 3분 · 360KB". */
    public static String widgetSummary(long totalMs, long speechMs, long bytes) {
        return "전체 " + compactDuration(totalMs) + " · 음성 " + compactDuration(speechMs)
                + " · " + compactBytes(bytes);
    }

    /** 상태 표시줄 알림 제목: "Sylpha · 활성" / "Sylpha · 대기". */
    public static String notificationTitle(int state) {
        return isActive(state) ? "Sylpha · 활성" : "Sylpha · 대기";
    }

    /** 상태 표시줄 알림 본문: 조용한 표현만 사용한다("녹음"·"REC" 없음). */
    public static String notificationText(int state, long todaySpeechMs) {
        String today = todayShort(todaySpeechMs);
        switch (state) {
            case RecorderStatus.STATE_LISTENING:
            case RecorderStatus.STATE_RECORDING:
                return "백그라운드 실행 중 · " + today;
            case RecorderStatus.STATE_PAUSED_USER:
                return "일시정지됨 · " + today;
            case RecorderStatus.STATE_PAUSED_CALL:
                return "잠시 멈춤 · " + today;
            default:
                return "대기 중 · " + today;
        }
    }
}
