package com.jeongwon.sylpha;

import android.util.Base64;

import java.io.IOException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * WebDAV 대상 — OPTIONS(연결 테스트) · MKCOL(폴더 준비) · PUT(업로드).
 * 비밀번호는 Authorization 헤더에만 쓰고 로그·오류 메시지에 남기지 않는다.
 */
final class WebDavTarget {

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 20000;

    private WebDavTarget() {}

    static String normalizeBaseUrl(String url) throws IOException {
        String s = url == null ? "" : url.trim();
        if (s.isEmpty()) throw new IOException("URL이 비어 있습니다");
        if (!s.startsWith("http://") && !s.startsWith("https://")) throw new IOException("http:// 또는 https:// 로 시작해야 합니다");
        if (!s.endsWith("/")) s = s + "/";
        URL u;
        try {
            u = new URL(s);
        } catch (Exception e) {
            throw new IOException("URL 형식이 올바르지 않습니다");
        }
        if (u.getHost() == null || u.getHost().isEmpty()) throw new IOException("호스트가 없습니다");
        return s;
    }

    private static Map<String, String> authHeaders(String user, String pass) {
        Map<String, String> h = new LinkedHashMap<>();
        if (user != null && !user.isEmpty()) {
            String raw = user + ":" + (pass == null ? "" : pass);
            String enc = Base64.encodeToString(raw.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            h.put("Authorization", "Basic " + enc);
        }
        return h;
    }

    /** 연결 테스트: OPTIONS → 2xx/3xx면 성공, 401/403은 인증 실패. 기본 폴더도 준비(MKCOL)한다. */
    static String test(String url, String basePath, String user, String pass) throws IOException {
        String base = normalizeBaseUrl(url);
        HttpRaw.Response r = HttpRaw.request("OPTIONS", new URL(base), authHeaders(user, pass), null,
                CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        if (r.code == 401 || r.code == 403) throw new IOException("인증 실패(" + r.code + ") — 아이디/비밀번호를 확인하세요");
        if (r.code == 405 || r.code == 501) {
            r = HttpRaw.request("HEAD", new URL(base), authHeaders(user, pass), null, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
            if (r.code == 401 || r.code == 403) throw new IOException("인증 실패(" + r.code + ") — 아이디/비밀번호를 확인하세요");
        }
        if (r.code < 200 || r.code >= 400) {
            throw new IOException("서버 응답 HTTP " + r.code + (r.reason.isEmpty() ? "" : " " + r.reason));
        }
        String dav = r.header("dav");
        if (dav != null && !dav.contains("1")) {
            throw new IOException("WebDAV를 지원하지 않는 서버로 보입니다 (DAV: " + dav + ")");
        }
        ensureBase(base, basePath, user, pass);
        return "연결 성공 (HTTP " + r.code + (dav != null ? ", DAV: " + dav : "") + ") · 폴더 준비됨";
    }

    static void ensureBase(String base, String basePath, String user, String pass) throws IOException {
        StringBuilder url = new StringBuilder(base);
        for (String seg : pathSegments(basePath)) {
            url.append(encodeSegment(seg)).append('/');
            mkcol(url.toString(), user, pass);
        }
    }

    /** 기본 경로 + 날짜 폴더를 MKCOL로 준비한다(이미 있으면 405를 성공으로 처리). */
    static void ensureDay(String baseUrl, String basePath, String day, String user, String pass) throws IOException {
        String base = normalizeBaseUrl(baseUrl);
        StringBuilder url = new StringBuilder(base);
        for (String seg : pathSegments(basePath)) {
            url.append(encodeSegment(seg)).append('/');
            mkcol(url.toString(), user, pass);
        }
        url.append(encodeSegment(day)).append('/');
        mkcol(url.toString(), user, pass);
    }

    private static void mkcol(String url, String user, String pass) throws IOException {
        HttpRaw.Response r = HttpRaw.request("MKCOL", new URL(url), authHeaders(user, pass), null,
                CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        if (r.code >= 200 && r.code < 400) return;
        if (r.code == 405) return; // 이미 존재
        if (r.code == 401 || r.code == 403) throw new IOException("인증 실패(" + r.code + ")");
        if (r.code == 409) throw new IOException("상위 폴더가 없어 폴더를 만들 수 없습니다 (409)");
        throw new IOException("폴더 생성 실패 HTTP " + r.code);
    }

    static void upload(String baseUrl, String basePath, String day, String fileName, byte[] data, String mime,
                       String user, String pass) throws IOException {
        String base = normalizeBaseUrl(baseUrl);
        String url = fileUrl(base, basePath, day, fileName);
        Map<String, String> h = authHeaders(user, pass);
        h.put("Content-Type", mime == null ? "application/octet-stream" : mime);
        HttpRaw.Response r = HttpRaw.request("PUT", new URL(url), h, data, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        if (r.code >= 200 && r.code < 300) return;
        if (r.code == 401 || r.code == 403) throw new IOException("인증 실패(" + r.code + ")");
        if (r.code == 409) {
            // 날짜 폴더가 없으면 만들고 한 번 더 시도
            ensureDay(baseUrl, basePath, day, user, pass);
            r = HttpRaw.request("PUT", new URL(url), h, data, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
            if (r.code >= 200 && r.code < 300) return;
        }
        throw new IOException("업로드 실패 HTTP " + r.code + (r.reason.isEmpty() ? "" : " " + r.reason));
    }

    private static String fileUrl(String base, String basePath, String day, String fileName) {
        StringBuilder url = new StringBuilder(base);
        for (String seg : pathSegments(basePath)) url.append(encodeSegment(seg)).append('/');
        url.append(encodeSegment(day)).append('/').append(encodeSegment(fileName));
        return url.toString();
    }

    private static List<String> pathSegments(String basePath) {
        List<String> segs = new ArrayList<>();
        if (basePath == null) return segs;
        for (String s : basePath.replace('\\', '/').split("/")) {
            String t = s.trim();
            if (!t.isEmpty() && !".".equals(t) && !"..".equals(t)) segs.add(t);
        }
        return segs;
    }

    static String encodeSegment(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return s;
        }
    }
}
