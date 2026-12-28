package com.jeongwon.sylpha;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * MKCOL 요청을 지원하기 위한 아주 작은 HTTP/1.1 클라이언트(WebDAV 전용).
 * HttpURLConnection은 MKCOL 같은 확장 메서드를 거부하므로 최소한의 소켓 구현을 쓴다.
 *
 * - HTTPS: 기본 신뢰 저장소 + 호스트명 검증(엔드포인트 식별 "HTTPS") 사용
 * - Connection: close, Content-Length 본문, 리다이렉트 미추적
 * - 응답 본문은 최대 64KB만 읽는다(오류 메시지·상태 확인용)
 */
final class HttpRaw {

    private static final int MAX_BODY_BYTES = 64 * 1024;

    static final class Response {
        int code;
        String reason = "";
        final Map<String, String> headers = new LinkedHashMap<>();
        byte[] body = new byte[0];

        String header(String name) {
            return headers.get(name.toLowerCase(Locale.US));
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    private HttpRaw() {}

    static Response request(String method, URL url, Map<String, String> headers, byte[] body,
                            int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String scheme = url.getProtocol() == null ? "" : url.getProtocol().toLowerCase(Locale.US);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new IOException("http/https URL만 지원합니다");
        }
        String host = url.getHost();
        if (host == null || host.isEmpty()) throw new IOException("호스트가 없습니다");
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        int port = url.getPort() > 0 ? url.getPort() : defaultPort;
        String file = url.getFile();
        if (file == null || file.isEmpty()) file = "/";
        String path = encodeIllegalPathChars(file);

        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            socket.setSoTimeout(readTimeoutMs);
            Socket io = socket;
            if ("https".equals(scheme)) {
                SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
                SSLSocket ssl = (SSLSocket) f.createSocket(socket, host, port, true);
                SSLParameters sp = ssl.getSSLParameters();
                sp.setEndpointIdentificationAlgorithm("HTTPS");
                ssl.setSSLParameters(sp);
                ssl.startHandshake();
                io = ssl;
            }
            OutputStream out = io.getOutputStream();
            StringBuilder sb = new StringBuilder();
            sb.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            String hostHeader = host.indexOf(':') >= 0 && !host.startsWith("[") ? "[" + host + "]" : host;
            if (url.getPort() > 0 && url.getPort() != defaultPort) hostHeader = hostHeader + ":" + url.getPort();
            sb.append("Host: ").append(hostHeader).append("\r\n");
            sb.append("User-Agent: Sylpha/").append(BuildConfig.VERSION_NAME).append("\r\n");
            sb.append("Connection: close\r\n");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
                }
            }
            byte[] b = body != null ? body : new byte[0];
            sb.append("Content-Length: ").append(b.length).append("\r\n\r\n");
            out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (b.length > 0) out.write(b);
            out.flush();

            BufferedInputStream in = new BufferedInputStream(io.getInputStream());
            Response r = new Response();
            String statusLine = readLine(in);
            if (statusLine == null || statusLine.isEmpty()) throw new IOException("응답이 비어 있습니다");
            String[] parts = statusLine.split(" ", 3);
            if (parts.length < 2) throw new IOException("잘못된 HTTP 응답");
            try {
                r.code = Integer.parseInt(parts[1].trim());
            } catch (NumberFormatException e) {
                throw new IOException("잘못된 HTTP 상태 코드");
            }
            r.reason = parts.length > 2 ? parts[2].trim() : "";
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    r.headers.put(line.substring(0, colon).trim().toLowerCase(Locale.US), line.substring(colon + 1).trim());
                }
            }
            boolean noBody = "HEAD".equals(method) || r.code == 204 || r.code == 304;
            String cl = r.header("content-length");
            int want = MAX_BODY_BYTES;
            if (cl != null) {
                try {
                    want = Math.max(0, Math.min(MAX_BODY_BYTES, Integer.parseInt(cl.trim())));
                } catch (Exception ignored) {}
                if (want == 0) noBody = true;
            }
            if (!noBody && want > 0) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int total = 0;
                while (total < want) {
                    int n = in.read(buf, 0, Math.min(buf.length, want - total));
                    if (n <= 0) break;
                    bos.write(buf, 0, n);
                    total += n;
                }
                r.body = bos.toByteArray();
            }
            return r;
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') bos.write(c);
            if (bos.size() > 8192) throw new IOException("헤더 줄이 너무 깁니다");
        }
        if (c == -1 && bos.size() == 0) return null;
        return new String(bos.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    /** 이미 퍼센트 인코딩된 경로는 그대로 두고, 비ASCII·공백 등 불법 문자만 UTF-8 퍼센트 인코딩한다. */
    static String encodeIllegalPathChars(String path) {
        StringBuilder sb = new StringBuilder(path.length());
        for (int i = 0; i < path.length(); i++) {
            char ch = path.charAt(i);
            if (ch == '%') {
                sb.append(ch);
            } else if (ch <= 0x20 || ch >= 0x7F || "\"<>\\^`{|}".indexOf(ch) >= 0) {
                byte[] utf8;
                try {
                    utf8 = String.valueOf(ch).getBytes(StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
                for (byte bb : utf8) {
                    sb.append('%').append(String.format(Locale.US, "%02X", bb & 0xFF));
                }
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }
}
