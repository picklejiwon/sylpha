package com.jeongwon.sylpha;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 로컬 저장소(Sylpha) 관리 — 파일 경로, index.jsonl 추가, daily_stats.json, 목록, 삭제, ZIP 내보내기.
 *
 * 저장 위치(스코프 저장소, 권한 0개):
 *   /storage/emulated/0/Android/data/com.jeongwon.sylpha/files/Sylpha/
 *     └─ YYYY-MM-DD/
 *          ├─ HHmmss_SSS_opus.ogg  (또는 _aac.m4a)
 *          ├─ index.jsonl
 *          └─ daily_stats.json
 */
public final class StorageManager {

    public static final String ROOT_DIR = "Sylpha";
    public static final String INDEX_FILE = "index.jsonl";
    public static final String STATS_FILE = "daily_stats.json";

    /** 16kHz · 모노 · 16-bit WAV 원본 기준 초당 바이트 */
    public static final long RAW_BYTES_PER_SEC = 32000L;

    private static final Object LOCK = new Object();

    private StorageManager() {}

    // ------------------------------------------------------------------ 경로

    public static File root(Context ctx) {
        File base = null;
        try {
            base = ctx.getExternalFilesDir(null);
        } catch (Exception ignored) {}
        if (base == null) base = ctx.getFilesDir();
        File r = new File(base, ROOT_DIR);
        if (!r.exists()) r.mkdirs();
        return r;
    }

    /** 날짜 폴더 (필요 시 mkdirs). */
    public static File dayDir(Context ctx, String day) {
        File d = new File(root(ctx), day);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File indexFile(Context ctx, String day) {
        return new File(new File(root(ctx), day), INDEX_FILE);
    }

    public static File statsFile(Context ctx, String day) {
        return new File(new File(root(ctx), day), STATS_FILE);
    }

    // ------------------------------------------------------------------ index.jsonl 추가

    public static synchronized void appendSpeech(Context ctx, String day, long startMs, long endMs,
                                                 String fileName, String codec, int bitrateBps, long bytes) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "speech");
            o.put("start", Formats.isoTime(startMs));
            o.put("end", Formats.isoTime(endMs));
            o.put("duration_ms", Math.max(0L, endMs - startMs));
            o.put("file", fileName);
            o.put("codec", codec);
            o.put("bitrate_bps", bitrateBps);
            o.put("bytes", bytes);
            appendLine(ctx, day, o);
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception ignored) {}
    }

    public static synchronized void appendSilence(Context ctx, String day, long startMs, long endMs) {
        long dur = endMs - startMs;
        if (dur <= 0) return;
        try {
            JSONObject o = new JSONObject();
            o.put("type", "silence");
            o.put("start", Formats.isoTime(startMs));
            o.put("end", Formats.isoTime(endMs));
            o.put("duration_ms", dur);
            appendLine(ctx, day, o);
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception ignored) {}
    }

    public static synchronized void appendStatus(Context ctx, String day, long atMs, String event, String note) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "status");
            o.put("at", Formats.isoTime(atMs));
            o.put("event", event);
            o.put("note", note == null ? "" : note);
            appendLine(ctx, day, o);
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception ignored) {}
    }

    private static void appendLine(Context ctx, String day, JSONObject o) throws IOException {
        File dir = new File(root(ctx), day);
        if (!dir.exists()) dir.mkdirs();
        File f = new File(dir, INDEX_FILE);
        FileOutputStream fos = new FileOutputStream(f, true);
        try {
            fos.write((o.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            fos.flush();
            try { fos.getFD().sync(); } catch (Exception ignored) {}
        } finally {
            try { fos.close(); } catch (IOException ignored) {}
        }
    }

    // ------------------------------------------------------------------ 일별 통계

    public static class DayStats {
        public String day;
        public long speechMs;
        public long silenceMs;
        public int speechCount;
        public int silenceCount;
        public long totalBytes;
        public String lastCodec = "";
        public int lastBitrateBps = 0;

        public DayStats(String day) {
            this.day = day;
        }
    }

    public static DayStats computeStats(Context ctx, String day) {
        DayStats s = new DayStats(day);
        File f = new File(new File(root(ctx), day), INDEX_FILE);
        if (!f.exists()) return s;
        List<String> lines = readLines(f);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject(line);
                String type = o.optString("type");
                if ("speech".equals(type)) {
                    s.speechMs += o.optLong("duration_ms");
                    s.totalBytes += o.optLong("bytes");
                    s.speechCount++;
                    String c = o.optString("codec", "");
                    if (!c.isEmpty()) {
                        s.lastCodec = c;
                        s.lastBitrateBps = o.optInt("bitrate_bps");
                    }
                } else if ("silence".equals(type)) {
                    s.silenceMs += o.optLong("duration_ms");
                    s.silenceCount++;
                }
            } catch (Exception ignored) {}
        }
        return s;
    }

    public static void writeStats(Context ctx, String day, DayStats s) {
        try {
            File dir = new File(root(ctx), day);
            if (!dir.exists()) dir.mkdirs();
            JSONObject o = new JSONObject();
            o.put("date", day);
            o.put("updated_at", Formats.isoTime(System.currentTimeMillis()));
            o.put("speech_ms", s.speechMs);
            o.put("speech_segments", s.speechCount);
            o.put("silence_ms", s.silenceMs);
            o.put("silence_events", s.silenceCount);
            o.put("total_bytes", s.totalBytes);
            o.put("last_codec", s.lastCodec);
            o.put("last_bitrate_bps", s.lastBitrateBps);
            long rawSpeechBytes = s.speechMs / 1000L * RAW_BYTES_PER_SEC;
            o.put("raw_bytes_for_speech_ms", rawSpeechBytes);
            double ratio = rawSpeechBytes > 0 ? (double) s.totalBytes / (double) rawSpeechBytes : 0.0;
            o.put("compression_ratio", round(ratio, 4));
            o.put("saved_vs_raw_for_speech_pct", round(rawSpeechBytes > 0 ? (1.0 - ratio) * 100.0 : 0.0, 2));
            File tmp = new File(dir, STATS_FILE + ".tmp");
            File dst = new File(dir, STATS_FILE);
            FileOutputStream fos = new FileOutputStream(tmp, false);
            try {
                fos.write(o.toString(2).getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try { fos.getFD().sync(); } catch (Exception ignored) {}
            } finally {
                try { fos.close(); } catch (IOException ignored) {}
            }
            if (dst.exists()) dst.delete();
            tmp.renameTo(dst);
        } catch (Exception ignored) {}
    }

    /** daily_stats.json이 있으면 읽고, 없으면 index.jsonl에서 계산해 만든다. */
    public static DayStats dayStats(Context ctx, String day) {
        File f = new File(new File(root(ctx), day), STATS_FILE);
        if (f.exists()) {
            try {
                String text = new String(readAllBytes(f), StandardCharsets.UTF_8);
                JSONObject o = new JSONObject(text);
                DayStats s = new DayStats(day);
                s.speechMs = o.optLong("speech_ms");
                s.silenceMs = o.optLong("silence_ms");
                s.speechCount = o.optInt("speech_segments");
                s.silenceCount = o.optInt("silence_events");
                s.totalBytes = o.optLong("total_bytes");
                s.lastCodec = o.optString("last_codec", "");
                s.lastBitrateBps = o.optInt("last_bitrate_bps");
                return s;
            } catch (Exception ignored) {}
        }
        DayStats s = computeStats(ctx, day);
        if (s.speechCount > 0 || s.silenceCount > 0) writeStats(ctx, day, s);
        return s;
    }

    // ------------------------------------------------------------------ 목록·조회

    /** 최신 날짜가 앞에 오는 YYYY-MM-DD 목록. index.jsonl이 있는 폴더만. */
    public static List<String> listDays(Context ctx) {
        List<String> days = new ArrayList<>();
        File[] files = root(ctx).listFiles();
        if (files == null) return days;
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (f.isDirectory() && f.getName().matches("\\d{4}-\\d{2}-\\d{2}")) {
                if (new File(f, INDEX_FILE).exists()) days.add(f.getName());
            }
        }
        days.sort(Comparator.reverseOrder());
        return days;
    }

    /** 해당 날짜의 speech 항목 JSON 목록 (index.jsonl 순서 유지). */
    public static List<JSONObject> readSpeechSegments(Context ctx, String day) {
        List<JSONObject> out = new ArrayList<>();
        File f = new File(new File(root(ctx), day), INDEX_FILE);
        List<String> lines = readLines(f);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject(line);
                if ("speech".equals(o.optString("type"))) out.add(o);
            } catch (Exception ignored) {}
        }
        return out;
    }

    // ------------------------------------------------------------------ 삭제

    /** 한 구간(오디오 파일 + index.jsonl의 해당 speech 항목)을 삭제한다. */
    public static boolean deleteSegment(Context ctx, String day, String fileName) {
        synchronized (LOCK) {
            File dir = new File(root(ctx), day);
            File audio = new File(dir, fileName);
            boolean deleted = false;
            try {
                if (audio.exists()) deleted = audio.delete();
            } catch (Exception ignored) {}
            File idx = new File(dir, INDEX_FILE);
            if (idx.exists()) {
                List<String> lines = readLines(idx);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    boolean drop = false;
                    try {
                        JSONObject o = new JSONObject(line);
                        if ("speech".equals(o.optString("type")) && fileName.equals(o.optString("file"))) drop = true;
                    } catch (Exception ignored) {}
                    if (!drop) sb.append(line).append('\n');
                }
                try {
                    File tmp = new File(dir, INDEX_FILE + ".tmp");
                    FileOutputStream fos = new FileOutputStream(tmp, false);
                    try {
                        fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                        fos.flush();
                        try { fos.getFD().sync(); } catch (Exception ignored) {}
                    } finally {
                        try { fos.close(); } catch (IOException ignored) {}
                    }
                    if (idx.exists()) idx.delete();
                    tmp.renameTo(idx);
                } catch (Exception ignored) {}
                writeStats(ctx, day, computeStats(ctx, day));
            }
            return deleted;
        }
    }

    /**
     * 저장 공간 한도(maxBytes)를 넘으면 가장 오래된 날짜 폴더부터 통째로 삭제한다. 오늘은 절대 삭제하지 않음.
     * maxBytes <= 0이면 아무것도 하지 않는다(기본 꺼짐).
     */
    public static int enforceRetention(Context ctx, long maxBytes) {
        if (maxBytes <= 0) return 0;
        String today = Formats.dayKey(System.currentTimeMillis());
        List<String> days = listDays(ctx); // 최신 → 과거
        long total = 0;
        List<DayStats> stats = new ArrayList<>();
        for (int i = 0; i < days.size(); i++) {
            DayStats s = dayStats(ctx, days.get(i));
            stats.add(s);
            total += s.totalBytes;
        }
        int deletedDays = 0;
        for (int i = stats.size() - 1; i >= 0 && total > maxBytes; i--) {
            DayStats s = stats.get(i);
            if (today.equals(s.day)) continue;
            deleteRecursive(new File(root(ctx), s.day));
            total -= s.totalBytes;
            deletedDays++;
        }
        return deletedDays;
    }

    public static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (int i = 0; i < children.length; i++) deleteRecursive(children[i]);
            }
        }
        f.delete();
    }

    // ------------------------------------------------------------------ 내보내기

    /** 하루치(index.jsonl + daily_stats.json + 오디오)를 cache/export/*.zip으로 묶는다. */
    public static File zipDayToCache(Context ctx, String day) throws IOException {
        File exportDir = new File(ctx.getCacheDir(), "export");
        if (!exportDir.exists()) exportDir.mkdirs();
        File zip = new File(exportDir, "sylpha-" + day + ".zip");
        File src = new File(root(ctx), day);
        FileOutputStream fos = new FileOutputStream(zip, false);
        ZipOutputStream zos = new ZipOutputStream(fos);
        try {
            if (src.isDirectory()) {
                File[] files = src.listFiles();
                if (files != null) {
                    Arrays.sort(files, Comparator.comparing(File::getName));
                    for (int i = 0; i < files.length; i++) {
                        File f = files[i];
                        if (!f.isFile()) continue;
                        if (f.getName().endsWith(".tmp")) continue;
                        ZipEntry e = new ZipEntry(day + "/" + f.getName());
                        zos.putNextEntry(e);
                        FileInputStream fis = new FileInputStream(f);
                        try {
                            copy(fis, zos);
                        } finally {
                            try { fis.close(); } catch (IOException ignored) {}
                        }
                        zos.closeEntry();
                    }
                }
            }
        } finally {
            try { zos.close(); } catch (IOException ignored) {}
        }
        return zip;
    }

    public static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        long total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            if (n > 0) {
                out.write(buf, 0, n);
                total += n;
            }
        }
        return total;
    }

    public static String mimeFor(String fileName) {
        String n = fileName == null ? "" : fileName.toLowerCase(Locale.US);
        if (n.endsWith(".ogg")) return "audio/ogg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".jsonl")) return "text/plain";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".zip")) return "application/zip";
        return "application/octet-stream";
    }

    // ------------------------------------------------------------------ 파일 유틸

    public static List<String> readLines(File f) {
        List<String> out = new ArrayList<>();
        if (f == null || !f.exists()) return out;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) out.add(line);
        } catch (Exception ignored) {
        } finally {
            if (br != null) {
                try { br.close(); } catch (IOException ignored) {}
            }
        }
        return out;
    }

    private static byte[] readAllBytes(File f) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                if (n > 0) bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        } finally {
            if (fis != null) {
                try { fis.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static double round(double v, int digits) {
        double p = Math.pow(10.0, digits);
        return Math.round(v * p) / p;
    }
}
