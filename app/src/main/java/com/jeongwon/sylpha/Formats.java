package com.jeongwon.sylpha;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** 시간·용량·날짜 표시 포맷 유틸 (순수 자바). */
public final class Formats {

    private Formats() {}

    /** 예: 2026-12-28T16:10:05.120+09:00 */
    public static String isoTime(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms));
    }

    public static long parseIso(String iso) {
        if (iso == null) return 0L;
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US);
            f.setTimeZone(TimeZone.getDefault());
            Date d = f.parse(iso);
            return d != null ? d.getTime() : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 예: 2026-12-28 */
    public static String dayKey(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms));
    }

    /** 파일명용 타임스탬프 예: 161005_120 (HHmmss_SSS) */
    public static String fileStamp(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("HHmmss_SSS", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms));
    }

    public static String clock(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getDefault());
        return f.format(new Date(ms));
    }

    public static String formatDuration(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return String.format(Locale.KOREA, "%d시간 %02d분", h, m);
        if (m > 0) return String.format(Locale.KOREA, "%d분 %02d초", m, s);
        return String.format(Locale.KOREA, "%d초", s);
    }

    public static String formatDurationPrecise(long ms) {
        if (ms < 60000L) return String.format(Locale.US, "%.1f초", ms / 1000.0);
        return formatDuration(ms);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    /** 예: "12월 28일 (월)" / 오늘이면 "12월 28일 (월) · 오늘" */
    public static String formatDayHuman(String day, String todayKey) {
        try {
            SimpleDateFormat in = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            Date d = in.parse(day);
            if (d == null) return day;
            SimpleDateFormat out = new SimpleDateFormat("M월 d일 (E)", Locale.KOREAN);
            String s = out.format(d);
            if (day.equals(todayKey)) s = s + " · 오늘";
            return s;
        } catch (Exception e) {
            return day;
        }
    }
}
