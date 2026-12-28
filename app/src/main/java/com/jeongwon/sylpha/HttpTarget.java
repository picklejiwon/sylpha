package com.jeongwon.sylpha;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 사용자 지정 HTTP/웹훅 대상.
 * - 메타데이터(index.jsonl · daily_stats.json · notes.jsonl): application/json POST (내용을 content 필드에 담음)
 * - 오디오(.ogg · .m4a): multipart/form-data POST (day · file · sha256 · size 필드 + file 파트)
 * - 연결 테스트: {"type":"test"} JSON POST
 * Authorization Bearer 토큰은 선택이며 오류 메시지에 노출하지 않는다.
 */
final class HttpTarget {

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 30000;

    private HttpTarget() {}

    static String normalizeUrl(String url) throws IOException {
        String s = url == null ? "" : url.trim();
        if (s.isEmpty()) throw new IOException("URL이 비어 있습니다");
        if (!s.startsWith("http://") && !s.startsWith("https://")) throw new IOException("http:// 또는 https:// 로 시작해야 합니다");
        URL u;
        try {
            u = new URL(s);
        } catch (Exception e) {
            throw new IOException("URL 형식이 올바르지 않습니다");
        }
        if (u.getHost() == null || u.getHost().isEmpty()) throw new IOException("호스트가 없습니다");
        return s;
    }

    static String test(String url, String token) throws IOException {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "Sylpha");
            o.put("version", BuildConfig.VERSION_NAME);
            o.put("type", "test");
            o.put("at", Formats.isoTime(System.currentTimeMillis()));
        } catch (Exception ignored) {}
        Response r = post(url, token, "application/json; charset=utf-8", o.toString().getBytes(StandardCharsets.UTF_8));
        if (r.code < 200 || r.code >= 300) {
            throw new IOException("서버 응답 HTTP " + r.code + (r.snippet.isEmpty() ? "" : " · " + r.snippet));
        }
        return "테스트 POST 성공 (HTTP " + r.code + ")";
    }

    static void uploadMeta(String url, String token, String day, String fileName, String text, String sha256) throws IOException {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "Sylpha");
            o.put("version", BuildConfig.VERSION_NAME);
            o.put("type", "backup");
            o.put("day", day);
            o.put("file", fileName);
            o.put("sha256", sha256);
            o.put("size", text.getBytes(StandardCharsets.UTF_8).length);
            o.put("content", text);
        } catch (Exception e) {
            throw new IOException("JSON 생성 실패");
        }
        Response r = post(url, token, "application/json; charset=utf-8", o.toString().getBytes(StandardCharsets.UTF_8));
        check(r, fileName);
    }

    static void uploadAudio(String url, String token, String day, String fileName, byte[] data, String sha256) throws IOException {
        String boundary = "----Sylpha" + UUID.randomUUID().toString().replace("-", "");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writeField(bos, boundary, "day", day);
        writeField(bos, boundary, "file", fileName);
        writeField(bos, boundary, "sha256", sha256);
        writeField(bos, boundary, "size", String.valueOf(data.length));
        String safeName = fileName.replace("\"", "").replace("\r", "").replace("\n", "");
        String partHead = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + safeName + "\"\r\n"
                + "Content-Type: " + StorageManager.mimeFor(fileName) + "\r\n\r\n";
        bos.write(partHead.getBytes(StandardCharsets.UTF_8));
        bos.write(data);
        bos.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        Response r = post(url, token, "multipart/form-data; boundary=" + boundary, bos.toByteArray());
        check(r, fileName);
    }

    private static void check(Response r, String fileName) throws IOException {
        if (r.code < 200 || r.code >= 300) {
            throw new IOException("업로드 실패 HTTP " + r.code + (r.snippet.isEmpty() ? "" : " · " + r.snippet));
        }
    }

    private static void writeField(ByteArrayOutputStream bos, String boundary, String name, String value) throws IOException {
        String s = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n";
        bos.write(s.getBytes(StandardCharsets.UTF_8));
    }

    private static final class Response {
        int code;
        String snippet = "";
    }

    private static Response post(String url, String token, String contentType, byte[] body) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", contentType);
            c.setRequestProperty("Accept", "application/json, */*");
            c.setRequestProperty("User-Agent", "Sylpha/" + BuildConfig.VERSION_NAME);
            if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
            c.setFixedLengthStreamingMode(body.length);
            OutputStream out = c.getOutputStream();
            try {
                out.write(body);
                out.flush();
            } finally {
                try { out.close(); } catch (IOException ignored) {}
            }
            Response r = new Response();
            r.code = c.getResponseCode();
            InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream();
            r.snippet = readSnippet(in);
            if (token != null && !token.isEmpty() && r.snippet.contains(token)) {
                r.snippet = r.snippet.replace(token, "***");
            }
            return r;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String readSnippet(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int total = 0;
            int n;
            while (total < 300) {
                n = in.read(buf, 0, Math.min(buf.length, 300 - total));
                if (n <= 0) break;
                b.write(buf, 0, n);
                total += n;
            }
            return new String(b.toByteArray(), StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
        } catch (Exception e) {
            return "";
        } finally {
            try { in.close(); } catch (IOException ignored) {}
        }
    }
}
