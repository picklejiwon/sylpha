package com.jeongwon.sylpha;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * 메인 화면 — 상태 배지, 실시간 dB 레벨 미터, 시작/중지·일시정지/재개,
 * 오늘 요약(말소리 저장 시간·무음 타임스탬프·용량·코덱·절감률), 최근 날짜 목록.
 */
public class MainActivity extends Activity {

    private static final int REQ_PERMISSIONS = 1001;
    /** v0.2.3: Android 12+ 블루투스 마이크 우선에 필요한 BLUETOOTH_CONNECT 요청 */
    private static final int REQ_BT_CONNECT = 1002;
    /** v0.2.1: 재부팅 후 알림에서 열렸을 때 즉시 녹음을 시작하라는 표시 */
    public static final String EXTRA_AUTO_START_RECORDING = "com.jeongwon.sylpha.extra.AUTO_START_RECORDING";

    private TextView statusBadge;
    private TextView heroMeta;
    private TextView micStatus;
    private ProgressBar levelBar;
    private TextView levelText;
    private TextView thresholdText;
    private TextView heroHint;
    private TextView btnToggle;
    private TextView btnPause;
    private TextView todayTitle;
    private TextView todayTotal;
    private TextView todaySpeech;
    private TextView todaySilence;
    private TextView todaySize;
    private TextView todayCodec;
    private TextView todaySaved;
    private TextView todayProgress;
    private TextView errorText;
    private TextView daysEmpty;
    private LinearLayout daysContainer;
    private TextView pathText;
    private View btnUpdate;
    private View updateDot;
    private boolean updateChecking = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private int tick = 0;
    private int lastDaysTick = -100;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refreshUi();
            // v0.2.5: 녹음 중에는 300ms마다 메모리 값만으로 오늘 시간·용량을 실시간 누적 표시(디스크/SAF 접근 없음)
            refreshTodayLive();
            tick++;
            if (tick - lastDaysTick >= 10) {
                lastDaysTick = tick;
                refreshTodayCard();
                refreshDays();
                refreshUpdateDot();
            }
            uiHandler.postDelayed(this, 300);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusBadge = findViewById(R.id.status_badge);
        heroMeta = findViewById(R.id.hero_meta);
        micStatus = findViewById(R.id.mic_status);
        levelBar = findViewById(R.id.level_bar);
        levelText = findViewById(R.id.level_text);
        thresholdText = findViewById(R.id.threshold_text);
        heroHint = findViewById(R.id.hero_hint);
        btnToggle = findViewById(R.id.btn_toggle);
        btnPause = findViewById(R.id.btn_pause);
        todayTitle = findViewById(R.id.today_title);
        todayTotal = findViewById(R.id.today_total);
        todaySpeech = findViewById(R.id.today_speech);
        todaySilence = findViewById(R.id.today_silence);
        todaySize = findViewById(R.id.today_size);
        todayCodec = findViewById(R.id.today_codec);
        todaySaved = findViewById(R.id.today_saved);
        todayProgress = findViewById(R.id.today_progress);
        errorText = findViewById(R.id.error_text);
        daysEmpty = findViewById(R.id.days_empty);
        daysContainer = findViewById(R.id.days_container);
        pathText = findViewById(R.id.path_text);

        pathText.setText(StorageManager.activePathDescription(this));

        findViewById(R.id.btn_settings).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        // v0.2.2 시안 A: 왼쪽 원형 업데이트 버튼 — 누르면 확인, 새 버전이면 설치 안내 창(빨간 점은 캐시된 상태)
        btnUpdate = findViewById(R.id.btn_update);
        updateDot = findViewById(R.id.update_dot);
        btnUpdate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onUpdateButtonClick();
            }
        });

        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggleClick();
            }
        });

        btnPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPauseClick();
            }
        });

        // 백업 예약 재장전(재부팅 후 앱을 열 때 다시 잡힘) — 대상이 모두 OFF면 아무것도 등록하지 않는다.
        BackupScheduler.reschedule(this);
        // 자동 업데이트 확인은 토글이 ON일 때만(기본 OFF → 통신 없음).
        Updater.maybeAutoCheck(this);
        if (StorageManager.safPermissionLost(this)) {
            Toast.makeText(this, "선택한 저장 폴더의 권한이 만료되어 기본 저장소로 기록합니다. 설정에서 폴더를 다시 선택하세요.", Toast.LENGTH_LONG).show();
        }
        // v0.2.1: 재부팅 후 "녹음 다시 켜기" 알림을 탭해 열린 경우 바로 녹음을 재개한다.
        handleAutoStartRecordingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoStartRecordingIntent(intent);
    }

    /**
     * 재부팅 알림에서 넘어온 경우(EXTRA_AUTO_START_RECORDING=true) 즉시 녹음을 시작한다.
     * 마이크 권한이 없으면 기존 권한 요청 흐름으로 이끌고, 허용되면 onRequestPermissionsResult에서 시작된다.
     */
    private void handleAutoStartRecordingIntent(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_AUTO_START_RECORDING, false)) return;
        intent.removeExtra(EXTRA_AUTO_START_RECORDING);
        NotificationHelper.cancelBootResume(this);
        if (RecorderStatus.running) return;
        startOrRequestPermissions();
    }

    private void requestRecorderPermissions() {
        List<String> perms = new ArrayList<>();
        perms.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 31) perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS);
        requestPermissions(perms.toArray(new String[0]), REQ_PERMISSIONS);
    }

    /**
     * 녹음 시작 전 권한 흐름. 마이크 권한이 없으면 함께 요청하고,
     * v0.2.3: Android 12+에서는 '근처 기기'(BLUETOOTH_CONNECT) 권한이 없으면 한 번 요청한다.
     * 거부해도 녹음은 시작하며 서비스가 내장 마이크로 안전하게 동작한다.
     */
    private void startOrRequestPermissions() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestRecorderPermissions();
            return;
        }
        if (needsBluetoothConnectPrompt()) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_CONNECT);
            return;
        }
        startRecorderService();
    }

    private boolean needsBluetoothConnectPrompt() {
        if (Build.VERSION.SDK_INT < 31) return false;
        if (!Prefs.isBtMicPriorityEnabled(this)) return false;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED;
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiHandler.removeCallbacks(poll);
        tick = 0;
        lastDaysTick = -100;
        pathText.setText(StorageManager.activePathDescription(this));
        refreshUpdateDot();
        uiHandler.post(poll);
    }

    // ------------------------------------------------------------------ 상단 바 업데이트 버튼 (v0.2.2)

    private void refreshUpdateDot() {
        if (updateDot == null) return;
        updateDot.setVisibility(Updater.hasCachedUpdate(this) ? View.VISIBLE : View.GONE);
    }

    private void onUpdateButtonClick() {
        if (updateChecking) return;
        updateChecking = true;
        if (btnUpdate != null) btnUpdate.setEnabled(false);
        Toast.makeText(this, "업데이트 확인 중…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Updater.ReleaseInfo info = null;
                String fail = null;
                try {
                    info = Updater.checkNow(getApplicationContext());
                } catch (Exception e) {
                    fail = e.getMessage() == null ? "네트워크 오류" : e.getMessage();
                }
                final Updater.ReleaseInfo finfo = info;
                final String ffail = fail;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        updateChecking = false;
                        if (btnUpdate != null) btnUpdate.setEnabled(true);
                        if (isFinishing()) return;
                        refreshUpdateDot();
                        if (ffail != null) {
                            Toast.makeText(MainActivity.this, "업데이트 확인 실패: " + ffail, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (Updater.isNewer(finfo)) {
                            if (finfo.hasApk()) {
                                showUpdateDialog(finfo);
                            } else {
                                Toast.makeText(MainActivity.this,
                                        "새 버전 " + finfo.tag + " 이 있지만 APK가 첨부되지 않았습니다", Toast.LENGTH_LONG).show();
                            }
                        } else {
                            String st = Prefs.getUpdateLastStatus(MainActivity.this);
                            Toast.makeText(MainActivity.this,
                                    st.isEmpty() ? "최신 버전입니다 (v" + BuildConfig.VERSION_NAME + ")" : st,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }, "sylpha-update-check").start();
    }

    private void showUpdateDialog(final Updater.ReleaseInfo info) {
        String notes = info.notes == null ? "" : info.notes.trim();
        if (notes.length() > 1200) notes = notes.substring(0, 1200) + "…";
        StringBuilder msg = new StringBuilder();
        msg.append("새 버전 ").append(info.tag).append("이 있습니다.");
        if (info.apkSize > 0) msg.append(" (").append(Formats.formatBytes(info.apkSize)).append(")");
        if (!notes.isEmpty()) msg.append("\n\n").append(notes);
        new AlertDialog.Builder(this)
                .setTitle("Sylpha 업데이트")
                .setMessage(msg.toString())
                .setPositiveButton("다운로드·설치", (d, w) -> downloadAndInstallFromMain(info))
                .setNegativeButton("나중에", null)
                .show();
    }

    private void downloadAndInstallFromMain(final Updater.ReleaseInfo info) {
        Toast.makeText(this, "새 버전을 내려받는 중…", Toast.LENGTH_SHORT).show();
        final String token = SecretStore.get(this, SecretStore.UPDATE_TOKEN);
        new Thread(new Runnable() {
            @Override
            public void run() {
                File apk = null;
                String fail = null;
                try {
                    apk = Updater.downloadApk(getApplicationContext(), info, token);
                } catch (Exception e) {
                    fail = e.getMessage() == null ? "네트워크 오류" : e.getMessage();
                }
                final File fapk = apk;
                final String ffail = fail;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        if (ffail != null || fapk == null) {
                            Toast.makeText(MainActivity.this, "다운로드 실패: " + ffail, Toast.LENGTH_LONG).show();
                            return;
                        }
                        Toast.makeText(MainActivity.this, "다운로드 완료 — 설치 화면을 엽니다", Toast.LENGTH_SHORT).show();
                        Updater.installApk(MainActivity.this, fapk);
                    }
                });
            }
        }, "sylpha-update-download").start();
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(poll);
        super.onPause();
    }

    private void onToggleClick() {
        if (RecorderStatus.running) {
            Intent i = new Intent(this, RecorderService.class);
            i.setAction(RecorderService.ACTION_STOP);
            startService(i);
            Toast.makeText(this, "녹음을 중지합니다", Toast.LENGTH_SHORT).show();
            return;
        }
        startOrRequestPermissions();
    }

    private void startRecorderService() {
        Intent i = new Intent(this, RecorderService.class);
        i.setAction(RecorderService.ACTION_START);
        startForegroundService(i);
        Toast.makeText(this, "말소리 감시를 시작합니다", Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_CONNECT) {
            // 허용하든 거부하든 녹음은 시작한다 — 거부 시 서비스가 내장 마이크로 안전하게 동작
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                if (grantResults.length > 0 && grantResults[0] != PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "근처 기기 권한이 없어 블루투스 대신 내장 마이크로 녹음합니다", Toast.LENGTH_LONG).show();
                }
                startRecorderService();
            }
            return;
        }
        if (requestCode != REQ_PERMISSIONS) return;
        boolean mic = false;
        for (int i = 0; i < permissions.length && i < grantResults.length; i++) {
            if (Manifest.permission.RECORD_AUDIO.equals(permissions[i])
                    && grantResults[i] == PackageManager.PERMISSION_GRANTED) {
                mic = true;
            }
        }
        if (mic) startRecorderService();
        else Toast.makeText(this, "마이크 권한이 필요합니다", Toast.LENGTH_LONG).show();
    }

    private void onPauseClick() {
        if (!RecorderStatus.running) return;
        int st = RecorderStatus.state;
        Intent i = new Intent(this, RecorderService.class);
        if (st == RecorderStatus.STATE_PAUSED_USER || st == RecorderStatus.STATE_PAUSED_CALL) {
            i.setAction(RecorderService.ACTION_RESUME);
        } else {
            i.setAction(RecorderService.ACTION_PAUSE);
        }
        startService(i);
    }

    // ------------------------------------------------------------------ UI 갱신

    private void refreshUi() {
        boolean running = RecorderStatus.running;
        int st = running ? RecorderStatus.state : RecorderStatus.STATE_STOPPED;

        String badgeText;
        int badgeBg;
        int badgeFg;
        int meterColor;
        String hint;
        switch (st) {
            case RecorderStatus.STATE_LISTENING:
                badgeText = "말소리 대기 중";
                badgeBg = R.drawable.bg_pill_gray;
                badgeFg = R.color.text_primary;
                meterColor = 0xFF94A3B8;
                hint = "말소리를 기다리는 중… 무음 구간은 저장하지 않고 시작·끝 시각만 기록합니다.";
                break;
            case RecorderStatus.STATE_RECORDING:
                badgeText = "녹음 중";
                badgeBg = R.drawable.bg_pill_green;
                badgeFg = R.color.green;
                meterColor = 0xFF4ADE80;
                hint = "말소리를 압축 저장하는 중 · 짧은 멈춤은 같은 구간으로 이어서 저장됩니다.";
                break;
            case RecorderStatus.STATE_PAUSED_USER:
                badgeText = "일시정지됨";
                badgeBg = R.drawable.bg_pill_amber;
                badgeFg = R.color.amber;
                meterColor = 0xFF64748B;
                hint = "사용자가 일시정지했습니다. '재개'를 누르면 다시 감시를 시작합니다.";
                break;
            case RecorderStatus.STATE_PAUSED_CALL:
                badgeText = "통화 중 일시정지";
                badgeBg = R.drawable.bg_pill_amber;
                badgeFg = R.color.amber;
                meterColor = 0xFF64748B;
                hint = "통화 또는 다른 앱이 마이크를 사용 중입니다. 끝나면 자동으로 다시 감시를 시작합니다.";
                break;
            default:
                badgeText = "중지됨";
                badgeBg = R.drawable.bg_pill_gray;
                badgeFg = R.color.text_quiet;
                meterColor = 0xFF64748B;
                hint = "주변 소리를 감시하다가 말소리가 있는 구간만 Opus로 압축 저장합니다. 무음 구간은 오디오 없이 타임스탬프만 남깁니다.";
                break;
        }

        statusBadge.setText(badgeText);
        statusBadge.setBackgroundResource(badgeBg);
        statusBadge.setTextColor(getColor(badgeFg));
        heroHint.setText(hint);

        double db = running ? RecorderStatus.db : -100.0;
        int prog = (int) Math.max(0, Math.min(1000, ((db + 90.0) / 90.0) * 1000.0));
        levelBar.setProgress(prog);
        levelBar.setProgressTintList(ColorStateList.valueOf(meterColor));
        if (running && RecorderStatus.voiced) {
            levelText.setText(String.format(Locale.KOREA, "소리 레벨 %.1f dBFS · 말소리 감지", db));
        } else {
            levelText.setText(String.format(Locale.KOREA, "소리 레벨 %.1f dBFS", db));
        }
        if (running) {
            thresholdText.setText(String.format(Locale.KOREA, "무음 기준 %.1f dBFS", RecorderStatus.thresholdDb));
        } else {
            thresholdText.setText("무음 기준 자동(적응형)");
        }

        String codecLabel = RecorderStatus.codecLabel;
        if (codecLabel == null || codecLabel.isEmpty()) {
            codecLabel = Prefs.codecLabel("opus", Prefs.getBitrateBps(this));
        }
        heroMeta.setText("16 kHz · " + codecLabel);

        // v0.2.6: 현재 마이크 입력과 전환 사유 — "블루투스 마이크" / "내장 마이크 (미디어 재생 중)" / "내장 마이크"
        if (micStatus != null) {
            micStatus.setText("마이크 · " + MicRoutePolicy.statusLabel(RecorderStatus.micRoute, RecorderStatus.mediaHold));
        }

        // v0.2.4: 저장 오류가 있으면 상단 상태 카드 아래에 작은 경고 문구로 보여 준다(조용히 삼키지 않는다).
        String err = RecorderStatus.lastError;
        if (errorText != null) {
            if (err != null && !err.trim().isEmpty()) {
                errorText.setText("⚠ " + err.trim());
                errorText.setVisibility(View.VISIBLE);
            } else {
                errorText.setVisibility(View.GONE);
            }
        }

        // v0.2.4: 아직 닫히지 않아 저장 전인 말소리 구간의 경과 시간을 표시한다.
        if (todayProgress != null) {
            long openStart = RecorderStatus.openSegmentStartMs;
            if (running && st == RecorderStatus.STATE_RECORDING && openStart > 0) {
                // v0.2.5: 자정을 넘겨 열린 구간도 오늘 몫만 표시(liveTodaySpeechMs와 같은 기준)
                long openMs = RecorderStatus.liveTodaySpeechMs(System.currentTimeMillis());
                todayProgress.setText("이번 구간 저장 중 · " + Formats.formatDuration(openMs));
                todayProgress.setVisibility(View.VISIBLE);
            } else {
                todayProgress.setVisibility(View.GONE);
            }
        }

        if (running) {
            btnToggle.setText("녹음 중지");
            btnToggle.setBackgroundResource(R.drawable.bg_btn_danger);
            btnPause.setEnabled(true);
            btnPause.setAlpha(1.0f);
            if (st == RecorderStatus.STATE_PAUSED_USER || st == RecorderStatus.STATE_PAUSED_CALL) {
                btnPause.setText("재개");
            } else {
                btnPause.setText("일시정지");
            }
        } else {
            btnToggle.setText("녹음 시작");
            btnToggle.setBackgroundResource(R.drawable.bg_btn_key);
            btnPause.setEnabled(false);
            btnPause.setAlpha(0.4f);
            btnPause.setText("일시정지");
        }
    }

    /**
     * v0.2.5: 녹음 중일 때 오늘 요약(전체 녹음 시간·실제 음성 시간·무음 구간·저장 용량)을
     * 300ms마다 메모리 값(RecorderStatus)만으로 실시간 누적 표시한다. 디스크·SAF 읽기 없음.
     */
    private void refreshTodayLive() {
        if (!RecorderStatus.running) return;
        long now = System.currentTimeMillis();
        if (!Formats.dayKey(now).equals(RecorderStatus.todayDay)) return; // 자정 직후 — refreshTodayCard가 정리
        long speechMs = RecorderStatus.todaySpeechLiveMs(RecorderStatus.todaySpeechMs, now);
        long silenceMs = RecorderStatus.todaySilenceLiveMs(RecorderStatus.todaySilenceMs, now);
        long openSpeechMs = RecorderStatus.liveTodaySpeechMs(now);
        if (todayTotal != null) todayTotal.setText(Formats.formatDuration(speechMs + silenceMs));
        todaySpeech.setText(Formats.formatDuration(speechMs));
        todaySilence.setText(Formats.formatDuration(silenceMs) + " · 타임스탬프만");
        todaySize.setText(sizeWithPending(RecorderStatus.todayBytes, openSpeechMs));
    }

    /** v0.2.5: 저장 완료 바이트(실제 파일) + 진행 중 말소리 구간 추정 용량 — 완료분과 추정분을 구분해 표기. */
    private String sizeWithPending(long savedBytes, long openSpeechMs) {
        String saved = Formats.formatBytes(savedBytes);
        long est = estimateOpenBytes(openSpeechMs);
        if (est <= 0) return saved;
        return saved + " (+약 " + Formats.formatBytes(est) + ")";
    }

    /** 진행 중 말소리 구간의 예상 용량: 비트레이트(bps) ÷ 8 × 초. */
    private long estimateOpenBytes(long openSpeechMs) {
        if (openSpeechMs <= 0) return 0L;
        int bps = Prefs.getBitrateBps(this);
        if (bps <= 0) return 0L;
        return (long) bps / 8L * openSpeechMs / 1000L;
    }

    private void refreshTodayCard() {
        long now = System.currentTimeMillis();
        String today = Formats.dayKey(now);
        long speechMs;
        long silenceMs;
        long bytes;
        long openSpeechMs = 0L;
        String codecLabel;
        if (RecorderStatus.running && today.equals(RecorderStatus.todayDay)) {
            // v0.2.5: 저장 완료분 + 열려 있는 구간(말소리·무음)의 오늘 몫
            speechMs = RecorderStatus.todaySpeechLiveMs(RecorderStatus.todaySpeechMs, now);
            silenceMs = RecorderStatus.todaySilenceLiveMs(RecorderStatus.todaySilenceMs, now);
            bytes = RecorderStatus.todayBytes;
            openSpeechMs = RecorderStatus.liveTodaySpeechMs(now);
            codecLabel = RecorderStatus.codecLabel;
        } else {
            StorageManager.DayStats ds = StorageManager.dayStats(this, today);
            speechMs = ds.speechMs;
            silenceMs = ds.silenceMs;
            bytes = ds.totalBytes;
            codecLabel = ds.lastCodec != null && !ds.lastCodec.isEmpty()
                    ? Prefs.codecLabel(ds.lastCodec, ds.lastBitrateBps) : "";
        }

        todayTitle.setText("오늘 요약 · " + Formats.formatDayHuman(today, today));
        if (todayTotal != null) todayTotal.setText(Formats.formatDuration(speechMs + silenceMs));
        todaySpeech.setText(Formats.formatDuration(speechMs));
        todaySilence.setText(Formats.formatDuration(silenceMs) + " · 타임스탬프만");
        todaySize.setText(sizeWithPending(bytes, openSpeechMs));
        if (codecLabel == null || codecLabel.isEmpty()) {
            todayCodec.setText(Prefs.codecLabel("opus", Prefs.getBitrateBps(this)) + " (예정)");
        } else {
            todayCodec.setText(codecLabel);
        }

        // 지금까지 경과한 오늘 시간을 16kHz WAV로 저장했다면 필요한 용량과 비교
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long elapsedSec = Math.max(1L, (now - cal.getTimeInMillis()) / 1000L);
        long rawBytes = elapsedSec * StorageManager.RAW_BYTES_PER_SEC;
        double savedPct = rawBytes > 0 ? Math.max(0.0, (1.0 - (double) bytes / (double) rawBytes) * 100.0) : 0.0;
        if (savedPct > 99.999) savedPct = 99.999;
        todaySaved.setText(String.format(Locale.US, "%.2f%%", savedPct));
    }

    private void refreshDays() {
        List<String> days = StorageManager.listDays(this);
        daysContainer.removeAllViews();
        if (days.isEmpty()) {
            daysEmpty.setVisibility(View.VISIBLE);
            return;
        }
        daysEmpty.setVisibility(View.GONE);
        String today = Formats.dayKey(System.currentTimeMillis());
        LayoutInflater inflater = LayoutInflater.from(this);
        int shown = 0;
        for (final String day : days) {
            if (shown >= 30) break;
            StorageManager.DayStats ds = StorageManager.dayStats(this, day);
            View row = inflater.inflate(R.layout.item_day, daysContainer, false);
            TextView title = row.findViewById(R.id.day_title);
            TextView sub = row.findViewById(R.id.day_sub);
            title.setText(Formats.formatDayHuman(day, today));
            sub.setText("말소리 " + Formats.formatDuration(ds.speechMs) + " · " + Formats.formatBytes(ds.totalBytes)
                    + " · " + ds.speechCount + "구간");
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Intent i = new Intent(MainActivity.this, DayDetailActivity.class);
                    i.putExtra(DayDetailActivity.EXTRA_DAY, day);
                    startActivity(i);
                }
            });
            daysContainer.addView(row);
            shown++;
        }
    }
}
