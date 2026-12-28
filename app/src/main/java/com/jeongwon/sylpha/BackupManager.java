package com.jeongwon.sylpha;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 다중 대상 백업 실행기.
 * - RecorderService와 완전히 분리되어 별도 스레드(수동 실행) 또는 BackupJobService(예약)에서만 돈다.
 * - 백업 대상이 모두 OFF(기본값)면 어떤 네트워크 요청도 하지 않는다.
 * - Wi-Fi 전용 / 충전 중 전용 정책을 실행 직전에 한 번 더 확인한다(JobScheduler 제약과 이중 확인).
 * - 업로드 완료 파일은 upload_state.json(크기 + SHA-256)으로 기록해 같은 파일을 다시 올리지 않는다.
 */
public final class BackupManager {

    public static final String TARGET_WEBDAV = "webdav";
    public static final String TARGET_HTTP = "http";
    public static final String TARGET_GDRIVE = "gdrive";

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final Object STATE_LOCK = new Object();
    private static final String STATE_FILE = "upload_state.json";

    public interface Listener {
        void onDone(Result result);
    }

    public static final class Result {
        public boolean ok;
        public boolean skipped;
        public int uploaded;
        public int upToDate;
        public int failed;
        public int deletedAudio;
        public String message = "";
    }

    private BackupManager() {}

    public static void runAsync(final Context ctx, final Listener listener) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Result r = BackupManager.run(app);
                if (listener != null) listener.onDone(r);
            }
        }, "sylpha-backup").start();
    }

    /** 동기 실행 — 반드시 백그라운드 스레드에서 호출한다. */
    public static Result run(Context ctx) {
        Result res = new Result();
        if (!RUNNING.compareAndSet(false, true)) {
            res.ok = false;
            res.skipped = true;
            res.message = "백업이 이미 실행 중입니다";
            return res;
        }
        try {
            BackupPolicy p = Prefs.loadBackupPolicy(ctx);
            if (!p.anyEnabled()) {
                res.ok = true;
                res.skipped = true;
                res.message = "활성화된 백업 대상이 없습니다 (모든 대상 OFF) — 통신하지 않음";
                storeStatus(ctx, "skipped", res.message);
                return res;
            }
            if (p.wifiOnly && !isOnWifi(ctx)) {
                res.ok = true;
                res.skipped = true;
                res.message = "Wi-Fi 연결이 아니어서 건너뜀 (Wi-Fi 전용 정책)";
                storeStatus(ctx, "skipped", res.message);
                return res;
            }
            if (p.chargingOnly && !isCharging(ctx)) {
                res.ok = true;
                res.skipped = true;
                res.message = "충전 중이 아니어서 건너뜀 (충전 중 전용 정책)";
                storeStatus(ctx, "skipped", res.message);
                return res;
            }

            List<String> notes = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            String webdavPass = SecretStore.get(ctx, SecretStore.WEBDAV_PASSWORD);
            String httpToken = SecretStore.get(ctx, SecretStore.HTTP_TOKEN);

            boolean webdavReady = p.webDavEnabled;
            boolean httpReady = p.httpEnabled;
            if (webdavReady) {
                try {
                    WebDavTarget.normalizeBaseUrl(p.webDavUrl);
                } catch (Exception e) {
                    errors.add("WebDAV 설정 오류: " + safeMsg(e.getMessage()));
                    webdavReady = false;
                }
            }
            if (httpReady) {
                try {
                    HttpTarget.normalizeUrl(p.httpUrl);
                } catch (Exception e) {
                    errors.add("HTTP 설정 오류: " + safeMsg(e.getMessage()));
                    httpReady = false;
                }
            }
            if (p.gdriveEnabled) {
                notes.add("Google Drive: OAuth 미연결 스텁 — v0.2.0에서는 업로드하지 않음");
            }

            UploadState state = loadState(ctx);
            List<String> days = StorageManager.listDays(ctx);

            for (int di = 0; di < days.size(); di++) {
                String day = days.get(di);
                List<String> names = StorageManager.dayFileNames(ctx, day);
                List<String> files = new ArrayList<>();
                for (int i = 0; i < names.size(); i++) {
                    String n = names.get(i);
                    boolean audio = isAudio(n);
                    if (audio && !p.includeAudio) continue;
                    if (!audio && !isMetadata(n)) continue;
                    files.add(n);
                }
                if (files.isEmpty()) continue;
                boolean webdavDayReady = webdavReady;
                boolean webdavDayTried = false;

                for (int fi = 0; fi < files.size(); fi++) {
                    String name = files.get(fi);
                    byte[] data;
                    try {
                        data = readAll(ctx, day, name);
                    } catch (Exception e) {
                        res.failed++;
                        addLimited(errors, day + "/" + name + " 읽기 실패");
                        continue;
                    }
                    long size = data.length;
                    String sha = sha256Hex(data);
                    boolean audio = isAudio(name);

                    if (webdavDayReady) {
                        if (state.isUploaded(TARGET_WEBDAV, day, name, size, sha)) {
                            res.upToDate++;
                        } else {
                            try {
                                if (!webdavDayTried) {
                                    WebDavTarget.ensureDay(p.webDavUrl, p.webDavBasePath, day, p.webDavUser, webdavPass);
                                    webdavDayTried = true;
                                }
                                WebDavTarget.upload(p.webDavUrl, p.webDavBasePath, day, name, data,
                                        StorageManager.mimeFor(name), p.webDavUser, webdavPass);
                                state.markUploaded(TARGET_WEBDAV, day, name, size, sha, System.currentTimeMillis());
                                res.uploaded++;
                            } catch (Exception e) {
                                res.failed++;
                                String m = safeMsg(e.getMessage());
                                addLimited(errors, redact("WebDAV " + day + "/" + name + ": " + m, webdavPass));
                                if (m.startsWith("인증 실패")) webdavDayReady = false; // 자격 증명 오류 — 이번 실행에서는 중단
                            }
                        }
                    }
                    if (httpReady) {
                        if (state.isUploaded(TARGET_HTTP, day, name, size, sha)) {
                            res.upToDate++;
                        } else {
                            try {
                                if (audio) {
                                    HttpTarget.uploadAudio(p.httpUrl, httpToken, day, name, data, sha);
                                } else {
                                    HttpTarget.uploadMeta(p.httpUrl, httpToken, day, name,
                                            new String(data, StandardCharsets.UTF_8), sha);
                                }
                                state.markUploaded(TARGET_HTTP, day, name, size, sha, System.currentTimeMillis());
                                res.uploaded++;
                            } catch (Exception e) {
                                res.failed++;
                                String m = safeMsg(e.getMessage());
                                addLimited(errors, redact("HTTP " + day + "/" + name + ": " + m, httpToken));
                                if (m.startsWith("인증 실패") || m.contains("HTTP 401") || m.contains("HTTP 403")) httpReady = false;
                            }
                        }
                    }
                    saveState(ctx, state);
                }
            }

            // 업로드 확인된 로컬 오디오 자동 삭제 (기본 OFF: autoDeleteDays == 0)
            if (p.autoDeleteDays > 0) {
                long now = System.currentTimeMillis();
                for (int di = 0; di < days.size(); di++) {
                    String day = days.get(di);
                    long dayStart = dayStartMs(day);
                    if (dayStart <= 0) continue;
                    if (dayStart + p.autoDeleteDays * 86400000L > now) continue; // 아직 N일 지나지 않은 날짜
                    List<String> names = StorageManager.dayFileNames(ctx, day);
                    for (int i = 0; i < names.size(); i++) {
                        String name = names.get(i);
                        if (!isAudio(name)) continue;
                        byte[] data;
                        try {
                            data = readAll(ctx, day, name);
                        } catch (Exception e) {
                            continue;
                        }
                        long size = data.length;
                        String sha = sha256Hex(data);
                        boolean anyTarget = false;
                        boolean allVerified = true;
                        if (webdavReady) {
                            anyTarget = true;
                            if (!state.isUploaded(TARGET_WEBDAV, day, name, size, sha)) allVerified = false;
                        }
                        if (httpReady) {
                            anyTarget = true;
                            if (!state.isUploaded(TARGET_HTTP, day, name, size, sha)) allVerified = false;
                        }
                        if (p.gdriveEnabled) {
                            anyTarget = true;
                            allVerified = false; // Drive 스텁은 업로드를 검증할 수 없으므로 삭제하지 않음
                        }
                        if (anyTarget && allVerified) {
                            if (StorageManager.deleteDayFile(ctx, day, name)) {
                                res.deletedAudio++;
                                addLimited(notes, "업로드 확인 후 오디오 삭제: " + day + "/" + name);
                            }
                        }
                    }
                }
            }

            res.ok = res.failed == 0;
            StringBuilder sb = new StringBuilder();
            sb.append("업로드 ").append(res.uploaded)
                    .append(" · 이미 최신 ").append(res.upToDate)
                    .append(" · 실패 ").append(res.failed);
            if (res.deletedAudio > 0) sb.append(" · 오디오 정리 ").append(res.deletedAudio);
            if (!errors.isEmpty()) sb.append("\n").append(joinLines(errors));
            if (!notes.isEmpty()) sb.append("\n").append(joinLines(notes));
            res.message = sb.toString();
            storeStatus(ctx, res.ok ? "ok" : "error", res.message);
            return res;
        } catch (Throwable t) {
            res.ok = false;
            res.failed++;
            res.message = "백업 오류: " + safeMsg(t.getMessage());
            storeStatus(ctx, "error", res.message);
            return res;
        } finally {
            RUNNING.set(false);
        }
    }

    // ------------------------------------------------------------------ 정책 확인

    public static boolean isOnWifi(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            if (caps == null) return false;
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isCharging(Context ctx) {
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            if (bm == null) return false;
            int status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS);
            return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ upload_state.json

    private static File stateFile(Context ctx) {
        return new File(ctx.getFilesDir(), STATE_FILE);
    }

    public static UploadState loadState(Context ctx) {
        synchronized (STATE_LOCK) {
            File f = stateFile(ctx);
            if (!f.exists()) return new UploadState();
            try {
                return UploadState.fromJson(new String(StorageManager.readAllBytes(f), StandardCharsets.UTF_8));
            } catch (Exception e) {
                return new UploadState();
            }
        }
    }

    private static void saveState(Context ctx, UploadState state) {
        synchronized (STATE_LOCK) {
            FileOutputStream fos = null;
            try {
                File f = stateFile(ctx);
                File tmp = new File(f.getParentFile(), STATE_FILE + ".tmp");
                fos = new FileOutputStream(tmp, false);
                fos.write(state.toJson().toString(2).getBytes(StandardCharsets.UTF_8));
                fos.flush();
                try { fos.getFD().sync(); } catch (Exception ignored) {}
                StorageManager.closeQuietly(fos);
                fos = null;
                if (f.exists()) f.delete();
                if (!tmp.renameTo(f)) {
                    // rename 실패 시 직접 복사
                    try {
                        java.nio.file.Files.copy(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        //noinspection ResultOfMethodCallIgnored
                        tmp.delete();
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {
            } finally {
                StorageManager.closeQuietly(fos);
            }
        }
    }

    private static void storeStatus(Context ctx, String status, String message) {
        Prefs.setBackupLastResult(ctx, status, message, System.currentTimeMillis());
    }

    // ------------------------------------------------------------------ 유틸

    static boolean isAudio(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.endsWith(".ogg") || n.endsWith(".m4a");
    }

    static boolean isMetadata(String name) {
        return StorageManager.INDEX_FILE.equals(name)
                || StorageManager.STATS_FILE.equals(name)
                || StorageManager.NOTES_FILE.equals(name);
    }

    private static byte[] readAll(Context ctx, String day, String name) throws Exception {
        InputStream in = null;
        try {
            in = StorageManager.openRead(ctx, day, name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            StorageManager.copy(in, bos);
            return bos.toByteArray();
        } finally {
            StorageManager.closeQuietly(in);
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static long dayStartMs(String day) {
        try {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            f.setLenient(false);
            java.util.Date d = f.parse(day);
            if (d == null) return -1L;
            Calendar c = Calendar.getInstance();
            c.setTime(d);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis();
        } catch (Exception e) {
            return -1L;
        }
    }

    private static void addLimited(List<String> list, String line) {
        if (list.size() < 6) list.add(line);
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private static String redact(String msg, String secret) {
        if (secret != null && !secret.isEmpty() && msg != null && msg.contains(secret)) {
            return msg.replace(secret, "***");
        }
        return msg;
    }

    private static String safeMsg(String s) {
        if (s == null || s.isEmpty()) return "알 수 없는 오류";
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() > 200 ? t.substring(0, 200) : t;
    }
}
