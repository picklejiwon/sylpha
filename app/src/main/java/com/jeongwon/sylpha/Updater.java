package com.jeongwon.sylpha;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 앱 내 업데이터 — 업데이트 소스 URL(GitHub Releases API 형식)에서 최신 릴리스를 확인하고
 * APK를 캐시로 내려받아 기존 FileProvider로 설치 화면을 연다.
 *
 * - 자동 확인 토글은 기본 OFF — 꺼져 있으면 어떤 네트워크 요청도 하지 않는다.
 * - 비공개 저장소용 Bearer 토큰은 SecretStore에만 저장하고 로그·오류 메시지에 남기지 않는다.
 */
public final class Updater {

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final long AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    public static final class ReleaseInfo {
        public String tag = "";
        public String name = "";
        public String notes = "";
        public String htmlUrl = "";
        public String apkName = "";
        public String apkUrl = "";        // 자산 API URL (Accept: application/octet-stream)
        public String apkBrowserUrl = ""; // 브라우저 다운로드 URL
        public long apkSize = 0;

        public boolean hasApk() {
            return (apkUrl != null && !apkUrl.isEmpty()) || (apkBrowserUrl != null && !apkBrowserUrl.isEmpty());
        }
    }

    private Updater() {}

    public static ReleaseInfo fetchLatest(String url, String token) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url.trim()).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(READ_TIMEOUT_MS);
            c.setRequestMethod("GET");
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "Sylpha/" + BuildConfig.VERSION_NAME);
            if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
            int code = c.getResponseCode();
            if (code == 401 || code == 403) throw new IOException("인증 실패(" + code + ") — 비공개 저장소는 토큰이 필요합니다");
            if (code == 404) throw new IOException("업데이트 정보 없음(404) — 저장소·릴리스를 확인하세요");
            if (code < 200 || code >= 300) throw new IOException("업데이트 확인 실패 HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (n > 0) bos.write(buf, 0, n);
                    if (bos.size() > 1024 * 1024) throw new IOException("응답이 너무 큽니다");
                }
            } finally {
                try { in.close(); } catch (IOException ignored) {}
            }
            JSONObject o = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            ReleaseInfo r = new ReleaseInfo();
            r.tag = o.optString("tag_name", "").trim();
            r.name = o.optString("name", r.tag);
            r.notes = o.optString("body", "");
            r.htmlUrl = o.optString("html_url", "");
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String an = a.optString("name", "");
                    if (!an.toLowerCase(Locale.US).endsWith(".apk")) continue;
                    r.apkName = an;
                    r.apkUrl = a.optString("url", "");
                    r.apkBrowserUrl = a.optString("browser_download_url", "");
                    r.apkSize = a.optLong("size", 0);
                    break;
                }
            }
            return r;
        } catch (org.json.JSONException e) {
            throw new IOException("업데이트 응답을 해석할 수 없습니다");
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 저장된 URL·토큰으로 확인하고 결과 문구를 Prefs에 저장한다. 새 버전이면 ReleaseInfo.tag가 현재보다 높다. */
    public static ReleaseInfo checkNow(Context ctx) throws IOException {
        String url = Prefs.getUpdateUrl(ctx);
        String token = SecretStore.get(ctx, SecretStore.UPDATE_TOKEN);
        ReleaseInfo r = fetchLatest(url, token);
        String cur = BuildConfig.VERSION_NAME;
        String status;
        boolean newer = false;
        if (r.tag.isEmpty()) {
            status = "릴리스 태그가 비어 있습니다";
        } else if (SemVer.isNewer(r.tag, cur)) {
            newer = true;
            status = "새 버전 " + r.tag + " 있음 (현재 v" + cur + ")";
        } else {
            status = "최신 버전입니다 (현재 v" + cur + " · 최신 " + r.tag + ")";
        }
        Prefs.setUpdateLastCheckMs(ctx, System.currentTimeMillis());
        Prefs.setUpdateLastStatus(ctx, status);
        // v0.2.2: 상단 바 업데이트 아이콘의 빨간 점 상태를 저장(설치된 버전보다 높을 때만 남음)
        Prefs.setUpdateLatestTag(ctx, newer ? r.tag : "");
        return r;
    }

    public static boolean isNewer(ReleaseInfo r) {
        return r != null && !r.tag.isEmpty() && SemVer.isNewer(r.tag, BuildConfig.VERSION_NAME);
    }

    /** 마지막 확인에서 발견한 새 버전 태그가 현재 설치 버전보다 높은지 (빨간 점 표시 조건). */
    public static boolean hasCachedUpdate(Context ctx) {
        return SemVer.isNewer(Prefs.getUpdateLatestTag(ctx), BuildConfig.VERSION_NAME);
    }

    /** APK를 cache/apk/ 로 내려받는다. */
    public static File downloadApk(Context ctx, ReleaseInfo info, String token) throws IOException {
        if (info == null || !info.hasApk()) throw new IOException("릴리스에 APK 자산이 없습니다");
        String target = (info.apkUrl != null && !info.apkUrl.isEmpty()) ? info.apkUrl : info.apkBrowserUrl;
        File dir = new File(ctx.getCacheDir(), "apk");
        if (!dir.exists()) dir.mkdirs();
        String safeName = info.apkName == null ? "" : info.apkName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeName.isEmpty()) safeName = "sylpha-update.apk";
        File out = new File(dir, safeName);
        HttpURLConnection c = null;
        InputStream in = null;
        OutputStream os = null;
        try {
            c = (HttpURLConnection) new URL(target).openConnection();
            c.setConnectTimeout(CONNECT_TIMEOUT_MS);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("Accept", "application/octet-stream");
            c.setRequestProperty("User-Agent", "Sylpha/" + BuildConfig.VERSION_NAME);
            if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("APK 다운로드 실패 HTTP " + code);
            in = c.getInputStream();
            os = new FileOutputStream(out, false);
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n > 0) os.write(buf, 0, n);
            }
            os.flush();
            if (out.length() <= 0) throw new IOException("받은 APK가 비어 있습니다");
            return out;
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
            try { if (os != null) os.close(); } catch (Exception ignored) {}
            if (c != null) c.disconnect();
        }
    }

    /** 설치 화면 열기 — '알 수 없는 앱 설치' 권한이 없으면 설정 화면으로 안내한다. */
    public static void installApk(Context ctx, File apk) {
        try {
            if (!ctx.getPackageManager().canRequestPackageInstalls()) {
                Toast.makeText(ctx, "설정에서 '알 수 없는 앱 설치'를 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show();
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return;
            }
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(ctx, "설치 화면을 열 수 없습니다: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 자동 확인 토글이 ON이고 마지막 확인에서 24시간이 지났을 때만 조용히 확인한다.
     * 토글이 OFF(기본)면 즉시 반환 — 네트워크 요청 없음.
     */
    public static void maybeAutoCheck(final Context ctx) {
        if (!Prefs.isUpdateAutoCheck(ctx)) return;
        final Context app = ctx.getApplicationContext();
        long last = Prefs.getUpdateLastCheckMs(app);
        if (System.currentTimeMillis() - last < AUTO_CHECK_INTERVAL_MS) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final ReleaseInfo r = checkNow(app);
                    if (isNewer(r)) {
                        new Handler(Looper.getMainLooper()).post(new Runnable() {
                            @Override
                            public void run() {
                                Toast.makeText(app, "Sylpha 새 버전 " + r.tag + "이 있습니다 — 설정에서 업데이트를 확인하세요", Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                } catch (Exception e) {
                    Prefs.setUpdateLastCheckMs(app, System.currentTimeMillis());
                    String m = e.getMessage() == null ? "네트워크 오류" : e.getMessage();
                    Prefs.setUpdateLastStatus(app, "자동 확인 실패: " + m);
                }
            }
        }, "sylpha-update-check").start();
    }
}
