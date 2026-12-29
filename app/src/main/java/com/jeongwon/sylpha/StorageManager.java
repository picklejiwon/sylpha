package com.jeongwon.sylpha;

import android.content.Context;
import android.content.UriPermission;
import android.media.MediaPlayer;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Log;

import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 로컬 저장소(Sylpha) 관리 — 파일 경로, index.jsonl 추가, daily_stats.json, notes.jsonl, 목록, 삭제, ZIP 내보내기.
 *
 * 저장 모드 두 가지:
 *  1) 기본(내부) 저장소 — /storage/emulated/0/Android/data/com.jeongwon.sylpha/files/Sylpha/YYYY-MM-DD/
 *     · RECORD_AUDIO 외 별도 권한 없이 동작 (기존 v1.0.x와 동일한 경로 — 업그레이드 호환)
 *  2) 사용자가 고른 SAF 폴더 — 설정 → 저장 위치에서 ACTION_OPEN_DOCUMENT_TREE로 선택, 영구 읽기/쓰기 권한 보관
 *     · 권한이 취소·만료되면 safActive()가 false가 되어 자동으로 기본 저장소에 기록하고 경고를 표시한다.
 *
 * SAF 모드에서 인코더는 캐시 임시 폴더(cache/staging/YYYY-MM-DD)에 구간 파일을 만든 뒤
 * publishAudio()로 선택 폴더에 복사·검증한다(MediaMuxer는 일반 파일 경로만 받으므로).
 */
public final class StorageManager {

    public static final String ROOT_DIR = "Sylpha";
    public static final String INDEX_FILE = "index.jsonl";
    public static final String STATS_FILE = "daily_stats.json";
    public static final String NOTES_FILE = "notes.jsonl";

    /** 16kHz · 모노 · 16-bit WAV 원본 기준 초당 바이트 */
    public static final long RAW_BYTES_PER_SEC = 32000L;

    private static final Object LOCK = new Object();
    private static final String DAY_REGEX = "\\d{4}-\\d{2}-\\d{2}";
    private static final String TAG = "Sylpha";

    // SAF 날짜 폴더 DocumentFile 캐시 (선택 폴더가 바뀌면 비운다)
    private static String cachedTreeKey = "";
    private static final Map<String, DocumentFile> dayDirCache = new HashMap<>();

    private StorageManager() {}

    // ------------------------------------------------------------------ 내부(기본) 저장소

    public static File internalRoot(Context ctx) {
        File base = null;
        try {
            base = ctx.getExternalFilesDir(null);
        } catch (Exception ignored) {}
        if (base == null) base = ctx.getFilesDir();
        File r = new File(base, ROOT_DIR);
        if (!r.exists()) r.mkdirs();
        return r;
    }

    /** 기본(내부) 저장소 루트. SAF 모드에서도 경로 표시 등에 쓰이므로 항상 기본 경로를 돌려준다. */
    public static File root(Context ctx) {
        return internalRoot(ctx);
    }

    private static File internalDayDir(Context ctx, String day) {
        File d = new File(internalRoot(ctx), day);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    // ------------------------------------------------------------------ SAF 폴더 모드

    public static boolean isSafConfigured(Context ctx) {
        return !Prefs.getStorageTreeUri(ctx).isEmpty();
    }

    public static boolean hasSafPermission(Context ctx) {
        String s = Prefs.getStorageTreeUri(ctx);
        if (s.isEmpty()) return false;
        try {
            Uri uri = Uri.parse(s);
            for (UriPermission p : ctx.getContentResolver().getPersistedUriPermissions()) {
                if (p.getUri().equals(uri) && p.isReadPermission() && p.isWritePermission()) return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** SAF 폴더를 골라 두었는데 영구 권한이 사라졌거나 폴더에 쓸 수 없는 상태 → 기본 저장소로 대체 기록. */
    public static boolean safPermissionLost(Context ctx) {
        if (!isSafConfigured(ctx)) return false;
        if (!hasSafPermission(ctx)) return true;
        try {
            DocumentFile root = DocumentFile.fromTreeUri(ctx, Uri.parse(Prefs.getStorageTreeUri(ctx)));
            return root == null || !root.exists() || !root.canWrite();
        } catch (Exception e) {
            return true;
        }
    }

    /** 지금 실제로 선택 폴더(SAF)에 기록 중이면 true. */
    public static boolean safActive(Context ctx) {
        if (!isSafConfigured(ctx)) return false;
        return !safPermissionLost(ctx);
    }

    public static void setSafFolder(Context ctx, Uri treeUri) {
        if (treeUri == null) return;
        Prefs.setStorageTreeUri(ctx, treeUri.toString());
        Prefs.setStorageLabel(ctx, describeTreeUri(treeUri));
        synchronized (dayDirCache) {
            dayDirCache.clear();
            cachedTreeKey = "";
        }
    }

    public static void clearSafFolder(Context ctx) {
        Prefs.setStorageTreeUri(ctx, "");
        Prefs.setStorageLabel(ctx, "");
        synchronized (dayDirCache) {
            dayDirCache.clear();
            cachedTreeKey = "";
        }
    }

    /** 선택한 트리 URI를 사람이 읽을 수 있는 이름으로. 예: primary:SylphaBackup → "내부 저장소/SylphaBackup" */
    public static String describeTreeUri(Uri uri) {
        if (uri == null) return "";
        try {
            String docId = DocumentsContract.getTreeDocumentId(uri);
            if (docId.startsWith("primary:")) return "내부 저장소/" + docId.substring("primary:".length());
            int colon = docId.indexOf(':');
            if (colon > 0) return docId.substring(0, colon) + " 카드/" + docId.substring(colon + 1);
            return docId;
        } catch (Exception e) {
            return String.valueOf(uri);
        }
    }

    /** 지금 기록이 저장되는 곳 안내 (메인·설정 화면 표시용). */
    public static String activePathDescription(Context ctx) {
        if (safActive(ctx)) {
            return "선택 폴더: " + Prefs.getStorageLabel(ctx) + "\n(SAF 폴더 — 날짜별 하위 폴더에 저장)";
        }
        String base = "기본 저장소:\n" + internalRoot(ctx).getAbsolutePath();
        if (safPermissionLost(ctx)) {
            base += "\n⚠ 선택한 폴더(" + Prefs.getStorageLabel(ctx) + ")의 권한이 만료되어 기본 저장소로 기록 중입니다.\n설정에서 폴더를 다시 선택하세요.";
        }
        return base;
    }

    private static DocumentFile safRoot(Context ctx) {
        try {
            String key = Prefs.getStorageTreeUri(ctx);
            synchronized (dayDirCache) {
                if (!key.equals(cachedTreeKey)) {
                    dayDirCache.clear();
                    cachedTreeKey = key;
                }
            }
            if (key.isEmpty()) return null;
            return DocumentFile.fromTreeUri(ctx, Uri.parse(key));
        } catch (Exception e) {
            return null;
        }
    }

    private static DocumentFile safDay(Context ctx, String day, boolean create) {
        DocumentFile root = safRoot(ctx);
        if (root == null || !root.canWrite()) return null;
        synchronized (dayDirCache) {
            DocumentFile cached = dayDirCache.get(day);
            if (cached != null && cached.exists()) return cached;
            DocumentFile d = root.findFile(day);
            if (d == null && create) d = root.createDirectory(day);
            if (d != null && d.isDirectory()) {
                dayDirCache.put(day, d);
                return d;
            }
            return null;
        }
    }

    private static DocumentFile safFile(Context ctx, String day, String name, boolean create) {
        DocumentFile d = safDay(ctx, day, create);
        if (d == null) return null;
        DocumentFile f = findNamed(d, name);
        if (f != null && f.isFile()) return f;
        if (!create) return null;
        try {
            // .jsonl/.json 은 application/octet-stream으로 만들어야 공급자가 ".txt"를 붙이지 않는다(mimeFor 참고).
            DocumentFile created = d.createFile(mimeFor(name), name);
            if (created == null) return null;
            String actual = created.getName();
            if (actual != null && !actual.equals(name)) {
                // v0.2.4: 공급자가 이름을 바꿔 만들었으면(예: index.jsonl.txt) 원래 이름으로 되돌리거나 변형 이름으로 찾아 쓴다.
                Log.w(TAG, "SAF 파일 이름 보정: 요청=" + name + " 실제=" + actual);
                try {
                    Uri renamed = DocumentsContract.renameDocument(ctx.getContentResolver(), created.getUri(), name);
                    if (renamed != null) {
                        DocumentFile rd = DocumentFile.fromSingleUri(ctx, renamed);
                        if (rd != null && rd.isFile() && name.equals(rd.getName())) return rd;
                    }
                } catch (Exception e) {
                    Log.w(TAG, "SAF 이름 되돌리기 실패: " + name + " / " + e);
                }
                DocumentFile back = findNamed(d, name);
                if (back != null) return back;
            }
            return created;
        } catch (Exception e) {
            reportError("저장 폴더에 파일 생성 실패(" + name + ")", e);
            return null;
        }
    }

    /**
     * 디렉터리에서 요청한 이름의 파일을 찾는다.
     * 정확 일치를 먼저 보고, 없으면 SAF 공급자가 이름을 바꿔 만든 변형(index.jsonl.txt 등)까지 찾는다.
     */
    private static DocumentFile findNamed(DocumentFile dir, String name) {
        if (dir == null || name == null) return null;
        try {
            DocumentFile exact = dir.findFile(name);
            if (exact != null && exact.isFile()) return exact;
        } catch (Exception ignored) {}
        try {
            DocumentFile[] kids = dir.listFiles();
            if (kids == null) return null;
            for (int i = 0; i < kids.length; i++) {
                DocumentFile k = kids[i];
                if (k == null || !k.isFile()) continue;
                if (isSafNameVariant(name, k.getName())) return k;
            }
        } catch (Exception ignored) {}
        return null;
    }

    /** SAF 공급자가 붙인 이름 변형(요청한 이름 + ".txt" 또는 요청한 이름 + ".*")인지. 정확 일치도 포함한다. */
    public static boolean isSafNameVariant(String requested, String actual) {
        if (requested == null || actual == null) return false;
        if (actual.equals(requested)) return true;
        return actual.equals(requested + ".txt") || actual.startsWith(requested + ".");
    }

    /** SAF 문서 크기를 ContentResolver로 직접 조회한다(OpenableColumns.SIZE). 알 수 없으면 -1. */
    private static long queryDocumentSize(Context ctx, Uri uri) {
        android.database.Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Exception ignored) {}
            }
        }
        return -1L;
    }

    /**
     * v0.2.4: SAF 텍스트 쓰기.
     *  - "wt"(truncate) 우선, 공급자가 거부하면 "w"로 폴백
     *  - 크기가 기대와 다르면(옛 내용이 뒤에 남았거나 0바이트로 깨짐) 파일을 지우고 새로 만들어 다시 쓴다.
     */
    private static void safWriteText(Context ctx, String day, String name, String text) throws IOException {
        DocumentFile f = safFile(ctx, day, name, true);
        if (f == null) throw new IOException("폴더에 파일을 만들 수 없습니다: " + day + "/" + name);
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        if (writeAll(ctx, f.getUri(), data, "wt") && sizeMatchesOrUnknown(ctx, f.getUri(), data.length)) return;
        if (writeAll(ctx, f.getUri(), data, "w") && sizeMatchesOrUnknown(ctx, f.getUri(), data.length)) return;
        // 안전망: 기존 파일이 0바이트로 깨졌거나 쓰기가 계속 실패하면 지우고 새로 만들어 다시 쓴다.
        try { f.delete(); } catch (Exception ignored) {}
        DocumentFile fresh = safFile(ctx, day, name, true);
        if (fresh == null) throw new IOException("폴더에 파일을 다시 만들 수 없습니다: " + day + "/" + name);
        if (!writeAll(ctx, fresh.getUri(), data, "wt") && !writeAll(ctx, fresh.getUri(), data, "w")) {
            throw new IOException("파일에 쓸 수 없습니다: " + name);
        }
    }

    private static boolean writeAll(Context ctx, Uri uri, byte[] data, String mode) {
        OutputStream out = null;
        try {
            out = ctx.getContentResolver().openOutputStream(uri, mode);
            if (out == null) return false;
            out.write(data);
            out.flush();
            out.close();
            out = null;
            return true;
        } catch (Exception e) {
            Log.w(TAG, "SAF 텍스트 쓰기 실패(" + mode + "): " + e);
            return false;
        } finally {
            closeQuietly(out);
        }
    }

    /** 문서 크기를 알 수 없으면(-1) 통과, 알면 기대 길이와 같아야 통과. */
    private static boolean sizeMatchesOrUnknown(Context ctx, Uri uri, long expectedBytes) {
        long sz = queryDocumentSize(ctx, uri);
        return sz < 0 || sz == expectedBytes;
    }

    /** 저장 오류를 화면(상태 카드)에 보이도록 RecorderStatus.lastError에 기록하고 Log.e를 남긴다. */
    static void reportError(String where, String detail) {
        String msg = where + (detail == null || detail.isEmpty() ? "" : ": " + detail);
        RecorderStatus.lastError = msg;
        Log.e(TAG, msg);
    }

    static void reportError(String where, Throwable t) {
        String d = "";
        if (t != null) {
            d = (t.getMessage() != null && !t.getMessage().isEmpty()) ? t.getMessage() : t.getClass().getSimpleName();
        }
        String msg = where + (d.isEmpty() ? "" : ": " + d);
        RecorderStatus.lastError = msg;
        Log.e(TAG, msg, t);
    }

    private static String safReadText(Context ctx, String day, String name) {
        DocumentFile f = safFile(ctx, day, name, false);
        if (f == null) return "";
        InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(f.getUri());
            if (in == null) return "";
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            copy(in, bos);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            reportError("저장 인덱스 읽기 실패(" + name + ")", e);
            return "";
        } finally {
            closeQuietly(in);
        }
    }

    // ------------------------------------------------------------------ 공통 파일 접근 (내부/SAF 분기)

    public static boolean fileExists(Context ctx, String day, String name) {
        if (safActive(ctx)) {
            try {
                DocumentFile f = safFile(ctx, day, name, false);
                return f != null && f.isFile();
            } catch (Exception e) {
                return false;
            }
        }
        return new File(new File(internalRoot(ctx), day), name).isFile();
    }

    public static long fileSize(Context ctx, String day, String name) {
        if (safActive(ctx)) {
            try {
                DocumentFile f = safFile(ctx, day, name, false);
                return f != null ? f.length() : 0L;
            } catch (Exception e) {
                return 0L;
            }
        }
        File f = new File(new File(internalRoot(ctx), day), name);
        return f.isFile() ? f.length() : 0L;
    }

    public static InputStream openRead(Context ctx, String day, String name) throws IOException {
        if (safActive(ctx)) {
            DocumentFile f = safFile(ctx, day, name, false);
            if (f == null) throw new IOException("파일이 없습니다: " + day + "/" + name);
            InputStream in = ctx.getContentResolver().openInputStream(f.getUri());
            if (in == null) throw new IOException("읽기 스트림을 열 수 없습니다: " + name);
            return in;
        }
        File f = new File(new File(internalRoot(ctx), day), name);
        if (!f.exists()) throw new IOException("파일이 없습니다: " + day + "/" + name);
        return new FileInputStream(f);
    }

    public static String readText(Context ctx, String day, String name) {
        if (safActive(ctx)) return safReadText(ctx, day, name);
        return new String(readAllBytes(new File(new File(internalRoot(ctx), day), name)), StandardCharsets.UTF_8);
    }

    /** 날짜 폴더의 파일 이름 목록(임시 .tmp 제외, 이름순). */
    public static List<String> dayFileNames(Context ctx, String day) {
        List<String> out = new ArrayList<>();
        if (safActive(ctx)) {
            DocumentFile d = safDay(ctx, day, false);
            if (d == null) return out;
            try {
                for (DocumentFile f : d.listFiles()) {
                    String n = f.getName();
                    if (f.isFile() && n != null && !n.endsWith(".tmp")) out.add(n);
                }
            } catch (Exception ignored) {}
        } else {
            File[] files = new File(internalRoot(ctx), day).listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && !f.getName().endsWith(".tmp")) out.add(f.getName());
                }
            }
        }
        Collections.sort(out);
        return out;
    }

    public static boolean deleteDayFile(Context ctx, String day, String name) {
        synchronized (LOCK) {
            if (safActive(ctx)) {
                try {
                    DocumentFile f = safFile(ctx, day, name, false);
                    return f != null && f.delete();
                } catch (Exception e) {
                    return false;
                }
            }
            File f = new File(new File(internalRoot(ctx), day), name);
            return f.exists() && f.delete();
        }
    }

    private static void deleteWholeDay(Context ctx, String day) {
        synchronized (LOCK) {
            if (safActive(ctx)) {
                try {
                    DocumentFile d = safDay(ctx, day, false);
                    if (d != null) d.delete();
                } catch (Exception ignored) {}
                synchronized (dayDirCache) {
                    dayDirCache.remove(day);
                }
            } else {
                deleteRecursive(new File(internalRoot(ctx), day));
            }
        }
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
            appendLine(ctx, day, INDEX_FILE, o.toString());
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception e) {
            reportError("말소리 기록 저장 실패", e);
        }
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
            appendLine(ctx, day, INDEX_FILE, o.toString());
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception e) {
            reportError("무음 구간 기록 저장 실패", e);
        }
    }

    public static synchronized void appendStatus(Context ctx, String day, long atMs, String event, String note) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "status");
            o.put("at", Formats.isoTime(atMs));
            o.put("event", event);
            o.put("note", note == null ? "" : note);
            appendLine(ctx, day, INDEX_FILE, o.toString());
            writeStats(ctx, day, computeStats(ctx, day));
        } catch (Exception e) {
            reportError("상태 기록 저장 실패(" + event + ")", e);
        }
    }

    private static void appendLine(Context ctx, String day, String name, String line) throws IOException {
        synchronized (LOCK) {
            if (safActive(ctx)) {
                // SAF에는 안정적인 append 모드가 없어 기존 내용 + 새 줄을 다시 쓴다(index/notes는 작은 텍스트).
                String existing = safReadText(ctx, day, name);
                safWriteText(ctx, day, name, existing + line + "\n");
            } else {
                File dir = internalDayDir(ctx, day);
                File f = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(f, true);
                try {
                    fos.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    fos.flush();
                    try { fos.getFD().sync(); } catch (Exception ignored) {}
                } finally {
                    closeQuietly(fos);
                }
            }
        }
    }

    private static void writeWholeFile(Context ctx, String day, String name, String text) throws IOException {
        synchronized (LOCK) {
            if (safActive(ctx)) {
                safWriteText(ctx, day, name, text);
                return;
            }
            File dir = internalDayDir(ctx, day);
            File tmp = new File(dir, name + ".tmp");
            File dst = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(tmp, false);
            try {
                fos.write(text.getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try { fos.getFD().sync(); } catch (Exception ignored) {}
            } finally {
                closeQuietly(fos);
            }
            if (dst.exists()) dst.delete();
            tmp.renameTo(dst);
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
        List<String> lines = splitLines(readText(ctx, day, INDEX_FILE));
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
            writeWholeFile(ctx, day, STATS_FILE, o.toString(2));
        } catch (Exception e) {
            reportError("일별 통계 저장 실패", e);
        }
    }

    /** daily_stats.json이 있으면 읽고, 없으면 index.jsonl에서 계산해 만든다. */
    public static DayStats dayStats(Context ctx, String day) {
        String text = readText(ctx, day, STATS_FILE);
        if (!text.isEmpty()) {
            try {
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
        if (safActive(ctx)) {
            DocumentFile root = safRoot(ctx);
            if (root == null) return days;
            try {
                DocumentFile[] children = root.listFiles();
                if (children == null) return days;
                for (DocumentFile d : children) {
                    String n = d.getName();
                    if (d.isDirectory() && n != null && n.matches(DAY_REGEX)) {
                        DocumentFile idx = findNamed(d, INDEX_FILE);
                        if (idx != null && idx.isFile()) days.add(n);
                    }
                }
            } catch (Exception ignored) {}
        } else {
            File[] files = internalRoot(ctx).listFiles();
            if (files != null) {
                for (int i = 0; i < files.length; i++) {
                    File f = files[i];
                    if (f.isDirectory() && f.getName().matches(DAY_REGEX)) {
                        if (new File(f, INDEX_FILE).exists()) days.add(f.getName());
                    }
                }
            }
        }
        Collections.sort(days, Comparator.reverseOrder());
        return days;
    }

    /** 해당 날짜의 speech 항목 JSON 목록 (index.jsonl 순서 유지). */
    public static List<JSONObject> readSpeechSegments(Context ctx, String day) {
        List<JSONObject> out = new ArrayList<>();
        List<String> lines = splitLines(readText(ctx, day, INDEX_FILE));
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

    // ------------------------------------------------------------------ 구간 메모·북마크 (notes.jsonl)

    public static class Note {
        public boolean bookmark;
        public String note = "";
        public long updatedAtMs;

        public boolean isEmpty() {
            return !bookmark && (note == null || note.isEmpty());
        }
    }

    /**
     * notes.jsonl(추가 전용)에서 파일별 최신 메모·북마크를 읽는다.
     * 원본 index.jsonl은 건드리지 않는다. 마지막 항목이 비어 있으면 "지움"으로 본다.
     */
    public static Map<String, Note> readNotes(Context ctx, String day) {
        Map<String, Note> out = new HashMap<>();
        List<String> lines = splitLines(readText(ctx, day, NOTES_FILE));
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.trim().isEmpty()) continue;
            try {
                JSONObject o = new JSONObject(line);
                String file = o.optString("file", "");
                if (file.isEmpty()) continue;
                Note n = new Note();
                n.bookmark = o.optBoolean("bookmark", false);
                n.note = o.optString("note", "");
                n.updatedAtMs = Formats.parseIso(o.optString("updated_at", ""));
                if (n.isEmpty()) out.remove(file);
                else out.put(file, n);
            } catch (Exception ignored) {}
        }
        return out;
    }

    public static boolean saveNote(Context ctx, String day, String fileName, boolean bookmark, String note) {
        try {
            String clean = note == null ? "" : note.trim();
            if (clean.length() > 500) clean = clean.substring(0, 500);
            JSONObject o = new JSONObject();
            o.put("type", "note");
            o.put("file", fileName);
            o.put("bookmark", bookmark);
            o.put("note", clean);
            o.put("updated_at", Formats.isoTime(System.currentTimeMillis()));
            appendLine(ctx, day, NOTES_FILE, o.toString());
            return true;
        } catch (Exception e) {
            reportError("메모 저장 실패", e);
            return false;
        }
    }

    // ------------------------------------------------------------------ 삭제

    /** 한 구간(오디오 파일 + index.jsonl의 해당 speech 항목)을 삭제한다. */
    public static boolean deleteSegment(Context ctx, String day, String fileName) {
        synchronized (LOCK) {
            boolean deleted = deleteDayFile(ctx, day, fileName);
            if (fileExists(ctx, day, INDEX_FILE)) {
                List<String> lines = splitLines(readText(ctx, day, INDEX_FILE));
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
                    writeWholeFile(ctx, day, INDEX_FILE, sb.toString());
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
            deleteWholeDay(ctx, s.day);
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

    // ------------------------------------------------------------------ 인코더 입출력 (내부 / SAF 스테이징)

    /**
     * 인코더(AudioSegmentEncoder)가 구간 파일을 만들 폴더.
     * 기본 저장소: 날짜 폴더 그대로. SAF 모드: 캐시 임시 폴더(cache/staging/YYYY-MM-DD).
     */
    public static File encoderDir(Context ctx, String day) {
        if (safActive(ctx)) {
            File d = new File(new File(ctx.getCacheDir(), "staging"), day);
            if (!d.exists()) d.mkdirs();
            return d;
        }
        return internalDayDir(ctx, day);
    }

    /**
     * 인코더가 만든 오디오 파일을 최종 저장소에 확정한다.
     * 기본 저장소에서는 이미 제자리에 있으므로 true. SAF 모드에서는 선택 폴더로 복사하고
     * 크기를 검증한 뒤 임시 파일을 지운다. 실패하면 false(임시 파일은 캐시에 남음).
     */
    public static boolean publishAudio(Context ctx, String day, File localFile) {
        if (localFile == null || !localFile.exists()) return false;
        if (!safActive(ctx)) return true;
        InputStream in = null;
        OutputStream out = null;
        DocumentFile target = null;
        boolean success = false;
        try {
            DocumentFile existing = safFile(ctx, day, localFile.getName(), false);
            if (existing != null) existing.delete();
            target = safFile(ctx, day, localFile.getName(), true);
            if (target == null) {
                reportError("선택 폴더 저장 실패", "파일을 만들 수 없습니다: " + localFile.getName());
                return false;
            }
            long expected = localFile.length();
            long copied;
            try {
                out = openWriteStream(ctx, target.getUri(), localFile.getName());
                in = new FileInputStream(localFile);
                copied = copy(in, out);
                out.flush();
            } finally {
                closeQuietly(out);
                out = null;
                closeQuietly(in);
                in = null;
            }
            // v0.2.4: 핵심 검증은 스트림에 실제로 쓴 바이트 수(copied)와 원본 크기의 비교다.
            // SAF DocumentFile.length()는 직후 0/이전 값을 돌려줄 수 있어 그 값으로 방금 쓴 파일을 지우면
            // 저장이 통째로 사라진다(v0.2.3 버그). 0이면 보지 않고, 0보다 클 때만 보조 확인한다.
            long reported = target.length();
            if (reported <= 0) reported = queryDocumentSize(ctx, target.getUri());
            if (!isCopySizeAcceptable(expected, copied, reported)) {
                reportError("선택 폴더 저장 검증 실패",
                        "원본 " + expected + "B · 복사 " + copied + "B · 공급자 보고 " + reported + "B (" + localFile.getName() + ")");
                return false;
            }
            //noinspection ResultOfMethodCallIgnored
            localFile.delete();
            pruneEmptyDir(localFile.getParentFile());
            success = true;
            return true;
        } catch (Exception e) {
            reportError("선택 폴더 저장 실패", e);
            return false;
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            if (!success && target != null) {
                try { target.delete(); } catch (Exception ignored) {}
            }
        }
    }

    /**
     * v0.2.4: SAF 복사 검증 정책(순수 자바 — 단위 테스트 대상).
     *  - 실제로 쓴 바이트(copied)가 원본 크기(expected)와 같아야 한다.
     *  - 공급자가 보고한 크기(reported)는 0 이하(0=미확인·캐시 지연, -1=조회 불가)이면 보지 않는다.
     *    0보다 크면서 copied와 다를 때만 불일치로 본다.
     */
    public static boolean isCopySizeAcceptable(long expected, long copied, long reported) {
        if (expected < 0 || copied != expected) return false;
        if (reported <= 0) return true;
        return reported == copied;
    }

    /** "wt"(truncate) 우선, 공급자가 거부하면 "w"로 다시 연다. */
    private static OutputStream openWriteStream(Context ctx, Uri uri, String what) throws IOException {
        try {
            OutputStream o = ctx.getContentResolver().openOutputStream(uri, "wt");
            if (o != null) return o;
        } catch (Exception e) {
            Log.w(TAG, "openOutputStream(wt) 실패 → w 재시도: " + what + " / " + e);
        }
        OutputStream o = ctx.getContentResolver().openOutputStream(uri, "w");
        if (o == null) throw new IOException("출력 스트림을 열 수 없습니다: " + what);
        return o;
    }

    private static void pruneEmptyDir(File dir) {
        try {
            if (dir == null) return;
            String[] list = dir.list();
            if (list != null && list.length == 0) {
                //noinspection ResultOfMethodCallIgnored
                dir.delete();
            }
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ 재생·공유용 접근 (내부/SAF 공통)

    public static void setMediaDataSource(Context ctx, String day, String fileName, MediaPlayer mp) throws IOException {
        if (safActive(ctx)) {
            DocumentFile f = safFile(ctx, day, fileName, false);
            if (f == null) throw new IOException("파일이 없습니다");
            mp.setDataSource(ctx, f.getUri());
        } else {
            File f = new File(internalDayDir(ctx, day), fileName);
            if (!f.exists()) throw new IOException("파일이 없습니다");
            mp.setDataSource(f.getAbsolutePath());
        }
    }

    /** 다른 앱으로 공유할 수 있는 content:// URI. SAF 파일은 캐시로 복사해 FileProvider로 공유한다. */
    public static Uri shareableUri(Context ctx, String day, String fileName) throws IOException {
        if (!safActive(ctx)) {
            File f = new File(internalRoot(ctx), day + File.separator + fileName);
            if (!f.exists()) throw new IOException("파일이 없습니다");
            return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
        }
        File dir = new File(new File(ctx.getCacheDir(), "export"), "share");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, day + "_" + fileName);
        InputStream in = null;
        OutputStream os = null;
        try {
            in = openRead(ctx, day, fileName);
            os = new FileOutputStream(out, false);
            copy(in, os);
            os.flush();
        } finally {
            closeQuietly(in);
            closeQuietly(os);
        }
        return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", out);
    }

    // ------------------------------------------------------------------ 내보내기

    /** 하루치(index.jsonl + daily_stats.json + notes.jsonl + 오디오)를 cache/export/*.zip으로 묶는다. */
    public static File zipDayToCache(Context ctx, String day) throws IOException {
        File exportDir = new File(ctx.getCacheDir(), "export");
        if (!exportDir.exists()) exportDir.mkdirs();
        File zip = new File(exportDir, "sylpha-" + day + ".zip");
        List<String> names = dayFileNames(ctx, day);
        FileOutputStream fos = new FileOutputStream(zip, false);
        ZipOutputStream zos = new ZipOutputStream(fos);
        try {
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                ZipEntry e = new ZipEntry(day + "/" + name);
                zos.putNextEntry(e);
                InputStream in = null;
                try {
                    in = openRead(ctx, day, name);
                    copy(in, zos);
                } finally {
                    closeQuietly(in);
                }
                zos.closeEntry();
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
        // v0.2.4: .jsonl/.json 은 확장자에 맞는 MIME이 없다. text/plain 으로 만들면 Android ExternalStorageProvider가
        // 이름이 MIME과 안 맞는다고 "index.jsonl.txt"처럼 .txt를 붙여 findFile("index.jsonl")이 계속 null이 된다.
        // 확장자 없는 기본 MIME(application/octet-stream)으로 만들면 이름을 그대로 유지한다.
        if (n.endsWith(".jsonl")) return "application/octet-stream";
        if (n.endsWith(".json")) return "application/octet-stream";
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

    private static List<String> splitLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        int start = 0;
        int len = text.length();
        for (int i = 0; i < len; i++) {
            if (text.charAt(i) == '\n') {
                int end = i;
                if (end > start && text.charAt(end - 1) == '\r') end--;
                out.add(text.substring(start, end));
                start = i + 1;
            }
        }
        if (start < len) {
            int end = len;
            if (end > start && text.charAt(end - 1) == '\r') end--;
            out.add(text.substring(start, end));
        }
        return out;
    }

    static byte[] readAllBytes(File f) {
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                if (n > 0) bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        } finally {
            closeQuietly(fis);
        }
    }

    static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {}
    }

    private static double round(double v, int digits) {
        double p = Math.pow(10.0, digits);
        return Math.round(v * p) / p;
    }
}
