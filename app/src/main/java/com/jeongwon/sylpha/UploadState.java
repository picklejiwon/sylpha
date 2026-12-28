package com.jeongwon.sylpha;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 업로드 완료 파일 매니페스트(upload_state.json) 모델.
 * 대상별·파일별로 {크기, SHA-256, 업로드 시각}을 기록해 같은 파일을 다시 올리지 않게 한다.
 * 순수 자바 — Android 의존 없음(단위 테스트 대상).
 */
public final class UploadState {

    public static final int VERSION = 1;

    public static final class Entry {
        public long size;
        public String sha256 = "";
        public long uploadedAtMs;
    }

    /** target → ("YYYY-MM-DD/파일명" → Entry) */
    private final Map<String, Map<String, Entry>> targets = new LinkedHashMap<>();

    public static String key(String day, String fileName) {
        return day + "/" + fileName;
    }

    public boolean isUploaded(String target, String day, String fileName, long size, String sha256) {
        Map<String, Entry> m = targets.get(target);
        if (m == null) return false;
        Entry e = m.get(key(day, fileName));
        if (e == null) return false;
        return e.size == size && safe(e.sha256).equalsIgnoreCase(safe(sha256));
    }

    public void markUploaded(String target, String day, String fileName, long size, String sha256, long nowMs) {
        Map<String, Entry> m = targets.get(target);
        if (m == null) {
            m = new LinkedHashMap<>();
            targets.put(target, m);
        }
        Entry e = new Entry();
        e.size = size;
        e.sha256 = safe(sha256);
        e.uploadedAtMs = nowMs;
        m.put(key(day, fileName), e);
    }

    public void removeUploaded(String target, String day, String fileName) {
        Map<String, Entry> m = targets.get(target);
        if (m != null) m.remove(key(day, fileName));
    }

    public int countFor(String target) {
        Map<String, Entry> m = targets.get(target);
        return m == null ? 0 : m.size();
    }

    public int totalCount() {
        int n = 0;
        for (Map<String, Entry> m : targets.values()) n += m.size();
        return n;
    }

    public JSONObject toJson() {
        JSONObject root = new JSONObject();
        JSONObject t = new JSONObject();
        try {
            root.put("version", VERSION);
            for (Map.Entry<String, Map<String, Entry>> te : targets.entrySet()) {
                JSONObject files = new JSONObject();
                for (Map.Entry<String, Entry> fe : te.getValue().entrySet()) {
                    JSONObject e = new JSONObject();
                    e.put("size", fe.getValue().size);
                    e.put("sha256", safe(fe.getValue().sha256));
                    e.put("uploaded_at", fe.getValue().uploadedAtMs);
                    files.put(fe.getKey(), e);
                }
                t.put(te.getKey(), files);
            }
            root.put("targets", t);
        } catch (Exception ignored) {}
        return root;
    }

    /** 관대한 역직렬화 — 형식이 깨졌으면 빈 상태를 돌려준다(업로드 기록만 잃고 백업은 계속 가능). */
    public static UploadState fromJson(String text) {
        if (text == null || text.trim().isEmpty()) return new UploadState();
        try {
            return fromJson(new JSONObject(text));
        } catch (Exception e) {
            return new UploadState();
        }
    }

    public static UploadState fromJson(JSONObject root) {
        UploadState s = new UploadState();
        if (root == null) return s;
        JSONObject t = root.optJSONObject("targets");
        if (t == null) return s;
        Iterator<String> tit = t.keys();
        while (tit.hasNext()) {
            String target = tit.next();
            JSONObject files = t.optJSONObject(target);
            if (files == null) continue;
            Iterator<String> fit = files.keys();
            Map<String, Entry> m = new LinkedHashMap<>();
            while (fit.hasNext()) {
                String k = fit.next();
                JSONObject eo = files.optJSONObject(k);
                if (eo == null) continue;
                Entry e = new Entry();
                e.size = eo.optLong("size", -1L);
                e.sha256 = eo.optString("sha256", "");
                e.uploadedAtMs = eo.optLong("uploaded_at", 0L);
                if (e.size >= 0) m.put(k, e);
            }
            if (!m.isEmpty()) s.targets.put(target, m);
        }
        return s;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
