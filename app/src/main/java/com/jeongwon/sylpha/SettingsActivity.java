package com.jeongwon.sylpha;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

/**
 * 설정 화면 — VAD 민감도(프리셋+보정 슬라이더), 비트레이트, 행오버, 프리롤, 구간 최대 길이,
 * 저장 공간 자동 정리(기본 꺼짐), 배터리 최적화 예외, 저장 위치(기본 저장소 / SAF 선택 폴더),
 * 백업 정책·대상(WebDAV / HTTP 웹훅 / Google Drive 스텁 — 모두 기본 OFF),
 * 앱 업데이터(기본 OFF), 설정 JSON 내보내기·가져오기(비밀값 제외).
 *
 * 변경은 SharedPreferences에 즉시 저장되고, 실행 중인 서비스가 리스너로 바로 반영한다.
 */
public class SettingsActivity extends Activity {

    private static final int REQ_SAVE_ZIP = 2001;
    private static final int REQ_PICK_FOLDER = 2101;
    private static final int REQ_SAVE_SETTINGS = 2102;
    private static final int REQ_OPEN_SETTINGS = 2103;
    /** v0.2.3: 블루투스 마이크 우선용 근처 기기(BLUETOOTH_CONNECT) 권한 요청 */
    private static final int REQ_BT_PERMISSION = 2201;

    private TextView offsetLabel;
    private SeekBar seekOffset;
    private TextView batteryStatus;
    private TextView storagePath;
    private TextView versionText;
    private RadioGroup rgRetention;
    private RadioGroup rgSegMax;
    private Switch swBootResume;
    private Switch swMicAutoBt;
    private Switch swMicMediaBuiltin;
    private TextView micBtStatus;
    private TextView btnBtPermission;

    // 백업 UI
    private Switch swWifi;
    private Switch swCharging;
    private Switch swWebdav;
    private Switch swHttp;
    private Switch swGdrive;
    private Switch swUpdateAuto;
    private RadioGroup rgSchedule;
    private RadioGroup rgPayload;
    private RadioGroup rgAutoDel;
    private EditText etDailyTime;
    private EditText etWebdavUrl;
    private EditText etWebdavPath;
    private EditText etWebdavUser;
    private EditText etWebdavPass;
    private EditText etHttpUrl;
    private EditText etHttpToken;
    private EditText etGdriveClientId;
    private EditText etGdriveFolderId;
    private EditText etUpdateUrl;
    private EditText etUpdateToken;
    private TextView tvBackupStatus;
    private TextView tvWebdavStatus;
    private TextView tvHttpStatus;
    private TextView tvGdriveStatus;
    private TextView tvUpdateStatus;
    private TextView tvSettingsIo;
    private TextView btnBackupRunNow;
    private TextView btnUpdateDownload;

    private boolean suppressRetention = false;
    /** 프로그램적으로 라디오/스위치 값을 채우는 동안 리스너가 저장하지 않게 한다. */
    private boolean loadingUi = false;
    private boolean backupRunning = false;
    private boolean updateChecking = false;
    private boolean downloading = false;

    private File pendingZip;
    private String pendingSettingsJson;
    private Updater.ReleaseInfo pendingRelease;

    private String webdavTestResult = null;
    private String httpTestResult = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        offsetLabel = findViewById(R.id.offset_label);
        seekOffset = findViewById(R.id.seek_offset);
        batteryStatus = findViewById(R.id.battery_status);
        storagePath = findViewById(R.id.storage_path);
        versionText = findViewById(R.id.version_text);
        rgRetention = findViewById(R.id.rg_retention);
        rgSegMax = findViewById(R.id.rg_seg_max);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        setupSensitivity();
        setupBitrate();
        setupHangover();
        setupPreroll();
        setupSegmentMax();
        setupRetention();
        setupBattery();
        setupBootResume();
        setupMicInput();
        setupStorage();
        setupStorageFolder();
        setupBackup();
        setupUpdater();
        setupSettingsIo();

        versionText.setText("Sylpha v" + BuildConfig.VERSION_NAME
                + " · 온라인/백업 기능 기본 OFF (스위치 켤 때만 통신)\n모든 녹음은 이 기기에만 저장됩니다.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBatteryStatus();
        refreshStorageText();
        refreshMicInputStatus();
        refreshSecretHints();
        refreshBackupStatus();
        refreshWebdavStatus();
        refreshHttpStatus();
        refreshGdriveStatus();
        refreshUpdaterStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 매일 시각 입력칸 값을 조용히 반영(형식이 틀리면 무시)
        if (etDailyTime != null && !loadingUi) {
            BackupPolicy p = Prefs.loadBackupPolicy(this);
            String t = etDailyTime.getText().toString().trim();
            if (BackupPolicy.isValidDailyTime(t) && !t.equals(p.dailyTime)) {
                p.dailyTime = t;
                Prefs.saveBackupPolicy(this, p);
                BackupScheduler.reschedule(this);
            }
        }
    }

    // ------------------------------------------------------------------ 민감도

    private void setupSensitivity() {
        final RadioGroup rg = findViewById(R.id.rg_sensitivity);
        String sens = Prefs.getSensitivity(this);
        if (Prefs.SENS_HIGH.equals(sens)) rg.check(R.id.rb_sens_high);
        else if (Prefs.SENS_LOW.equals(sens)) rg.check(R.id.rb_sens_low);
        else rg.check(R.id.rb_sens_balanced);

        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (checkedId == R.id.rb_sens_high) Prefs.setSensitivity(SettingsActivity.this, Prefs.SENS_HIGH);
                else if (checkedId == R.id.rb_sens_low) Prefs.setSensitivity(SettingsActivity.this, Prefs.SENS_LOW);
                else if (checkedId == R.id.rb_sens_balanced) Prefs.setSensitivity(SettingsActivity.this, Prefs.SENS_BALANCED);
            }
        });

        seekOffset.setMax(12);
        seekOffset.setProgress(Prefs.getOffsetDb(this) + 6);
        offsetLabel.setText(offsetLabelText(Prefs.getOffsetDb(this)));
        seekOffset.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int offset = progress - 6;
                offsetLabel.setText(offsetLabelText(offset));
                if (fromUser) Prefs.setOffsetDb(SettingsActivity.this, offset);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private static String offsetLabelText(int offset) {
        String dir = offset < 0 ? "더 예민" : (offset > 0 ? "더 둔감" : "기본");
        String sign = offset > 0 ? "+" : "";
        return String.format(Locale.KOREA, "보정 %s%d dB · %s", sign, offset, dir);
    }

    // ------------------------------------------------------------------ 비트레이트

    private void setupBitrate() {
        final RadioGroup rg = findViewById(R.id.rg_bitrate);
        int bps = Prefs.getBitrateBps(this);
        if (bps == 24000) rg.check(R.id.rb_bit_24);
        else if (bps == 32000) rg.check(R.id.rb_bit_32);
        else rg.check(R.id.rb_bit_16);

        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (checkedId == R.id.rb_bit_24) Prefs.setBitrateBps(SettingsActivity.this, 24000);
                else if (checkedId == R.id.rb_bit_32) Prefs.setBitrateBps(SettingsActivity.this, 32000);
                else if (checkedId == R.id.rb_bit_16) Prefs.setBitrateBps(SettingsActivity.this, 16000);
            }
        });
    }

    // ------------------------------------------------------------------ 행오버

    private void setupHangover() {
        final RadioGroup rg = findViewById(R.id.rg_hangover);
        int ms = Prefs.getHangoverMs(this);
        if (ms == 1000) rg.check(R.id.rb_hang_1);
        else if (ms == 3000) rg.check(R.id.rb_hang_3);
        else rg.check(R.id.rb_hang_2);

        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (checkedId == R.id.rb_hang_1) Prefs.setHangoverMs(SettingsActivity.this, 1000);
                else if (checkedId == R.id.rb_hang_3) Prefs.setHangoverMs(SettingsActivity.this, 3000);
                else if (checkedId == R.id.rb_hang_2) Prefs.setHangoverMs(SettingsActivity.this, 2000);
            }
        });
    }

    // ------------------------------------------------------------------ 프리롤

    private void setupPreroll() {
        final RadioGroup rg = findViewById(R.id.rg_preroll);
        int ms = Prefs.getPrerollMs(this);
        if (ms == 500) rg.check(R.id.rb_pre_05);
        else if (ms == 1200) rg.check(R.id.rb_pre_12);
        else rg.check(R.id.rb_pre_08);

        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (checkedId == R.id.rb_pre_05) Prefs.setPrerollMs(SettingsActivity.this, 500);
                else if (checkedId == R.id.rb_pre_12) Prefs.setPrerollMs(SettingsActivity.this, 1200);
                else if (checkedId == R.id.rb_pre_08) Prefs.setPrerollMs(SettingsActivity.this, 800);
            }
        });
    }

    // ------------------------------------------------------------------ 구간 최대 길이

    private void setupSegmentMax() {
        rgSegMax.check(segMaxId(Prefs.getMaxSegmentMin(this)));
        rgSegMax.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (loadingUi) return;
                if (checkedId == R.id.rb_seg_5) Prefs.setMaxSegmentMin(SettingsActivity.this, 5);
                else if (checkedId == R.id.rb_seg_30) Prefs.setMaxSegmentMin(SettingsActivity.this, 30);
                else if (checkedId == R.id.rb_seg_60) Prefs.setMaxSegmentMin(SettingsActivity.this, 60);
                else Prefs.setMaxSegmentMin(SettingsActivity.this, 10);
            }
        });
    }

    private static int segMaxId(int min) {
        if (min == 5) return R.id.rb_seg_5;
        if (min == 30) return R.id.rb_seg_30;
        if (min == 60) return R.id.rb_seg_60;
        return R.id.rb_seg_10;
    }

    // ------------------------------------------------------------------ 저장 공간 자동 정리

    private void setupRetention() {
        int gb = Prefs.getAutoDeleteGb(this);
        rgRetention.check(retentionRadioId(gb));
        rgRetention.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                if (suppressRetention) return;
                final int gb2;
                if (checkedId == R.id.rb_ret_2) gb2 = 2;
                else if (checkedId == R.id.rb_ret_5) gb2 = 5;
                else if (checkedId == R.id.rb_ret_10) gb2 = 10;
                else gb2 = 0;
                if (gb2 == 0) {
                    Prefs.setAutoDeleteGb(SettingsActivity.this, 0);
                    return;
                }
                new AlertDialog.Builder(SettingsActivity.this)
                        .setTitle("자동 삭제 켜기")
                        .setMessage("저장 공간이 " + gb2 + "GB를 넘으면 가장 오래된 날짜 폴더부터 통째로 삭제합니다(오늘은 제외).\n계속할까요?")
                        .setPositiveButton("켜기", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                Prefs.setAutoDeleteGb(SettingsActivity.this, gb2);
                            }
                        })
                        .setNegativeButton("취소", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                suppressRetention = true;
                                rgRetention.check(retentionRadioId(Prefs.getAutoDeleteGb(SettingsActivity.this)));
                                suppressRetention = false;
                            }
                        })
                        .setOnCancelListener(new DialogInterface.OnCancelListener() {
                            @Override
                            public void onCancel(DialogInterface dialog) {
                                suppressRetention = true;
                                rgRetention.check(retentionRadioId(Prefs.getAutoDeleteGb(SettingsActivity.this)));
                                suppressRetention = false;
                            }
                        })
                        .show();
            }
        });
    }

    private static int retentionRadioId(int gb) {
        if (gb == 2) return R.id.rb_ret_2;
        if (gb == 5) return R.id.rb_ret_5;
        if (gb == 10) return R.id.rb_ret_10;
        return R.id.rb_ret_off;
    }

    // ------------------------------------------------------------------ 배터리 최적화

    // 배터리 최적화 예외 요청 — 24시간 연속 녹음을 위한 정상 사용 목적 (사이드로드 앱)
    @SuppressLint("BatteryLife")
    private void setupBattery() {
        findViewById(R.id.btn_battery_request).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Exception e2) {
                        Toast.makeText(SettingsActivity.this, "배터리 설정 화면을 열 수 없습니다", Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });
        findViewById(R.id.btn_app_battery).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(SettingsActivity.this, "앱 설정 화면을 열 수 없습니다", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void refreshBatteryStatus() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        if (ignoring) {
            batteryStatus.setText("상태: 배터리 최적화 제외됨 ✓");
        } else {
            batteryStatus.setText("상태: 아직 최적화 대상 — 24시간 녹음 중 시스템이 끊을 수 있습니다");
        }
    }

    // ------------------------------------------------------------------ 재부팅 후 녹음 재개 알림 (v0.2.1)

    private void setupBootResume() {
        swBootResume = findViewById(R.id.sw_boot_resume);
        swBootResume.setChecked(Prefs.isBootResumeNotificationEnabled(this));
        swBootResume.setOnCheckedChangeListener((buttonView, isChecked) -> {
            Prefs.setBootResumeNotificationEnabled(SettingsActivity.this, isChecked);
        });
    }

    // ------------------------------------------------------------------ 마이크 입력 (v0.2.3)

    private void setupMicInput() {
        swMicAutoBt = findViewById(R.id.sw_mic_auto_bt);
        swMicMediaBuiltin = findViewById(R.id.sw_mic_media_builtin);
        micBtStatus = findViewById(R.id.mic_bt_status);
        btnBtPermission = findViewById(R.id.btn_bt_permission);
        swMicAutoBt.setChecked(Prefs.isBtMicPriorityEnabled(this));
        swMicAutoBt.setOnCheckedChangeListener((buttonView, isChecked) -> {
            Prefs.setBtMicPriorityEnabled(SettingsActivity.this, isChecked);
            refreshMicInputStatus();
        });
        // v0.2.6: 미디어 재생 중 내장 마이크 유지(음질·볼륨 유지) — 기본 ON
        if (swMicMediaBuiltin != null) {
            swMicMediaBuiltin.setChecked(Prefs.isMediaBuiltinEnabled(this));
            swMicMediaBuiltin.setOnCheckedChangeListener((buttonView, isChecked) -> {
                Prefs.setMediaBuiltinEnabled(SettingsActivity.this, isChecked);
                refreshMicInputStatus();
            });
        }
        btnBtPermission.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= 31) {
                    requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_PERMISSION);
                }
            }
        });
    }

    private void refreshMicInputStatus() {
        if (micBtStatus == null || btnBtPermission == null) return;
        boolean mediaOpt = Prefs.isMediaBuiltinEnabled(this);
        String mediaNote = mediaOpt ? " 미디어 재생 중에는 내장 마이크로 자동 전환합니다." : "";
        if (!Prefs.isBtMicPriorityEnabled(this)) {
            micBtStatus.setText("내장 마이크만 사용합니다.");
            btnBtPermission.setVisibility(View.GONE);
            return;
        }
        if (Build.VERSION.SDK_INT < 31) {
            micBtStatus.setText("블루투스 이어폰이 연결되면 통화(SCO) 마이크로 자동 전환합니다." + mediaNote);
            btnBtPermission.setVisibility(View.GONE);
            return;
        }
        boolean granted = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            micBtStatus.setText("근처 기기 권한 허용됨 — 블루투스 이어폰이 연결되면 그 마이크를 먼저 사용합니다." + mediaNote);
            btnBtPermission.setVisibility(View.GONE);
        } else {
            micBtStatus.setText("Android 12+에서는 '근처 기기' 권한이 있어야 블루투스 마이크를 쓸 수 있습니다. 권한이 없으면 내장 마이크로 녹음합니다.");
            btnBtPermission.setVisibility(View.VISIBLE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_BT_PERMISSION) return;
        refreshMicInputStatus();
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        Toast.makeText(this, granted ? "근처 기기 권한 허용됨 — 블루투스 마이크를 우선 사용합니다"
                : "권한이 없어 내장 마이크로 녹음합니다", Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ 저장 위치·내보내기

    private void setupStorage() {
        findViewById(R.id.btn_share_index).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareTodayIndex();
            }
        });
        findViewById(R.id.btn_export_zip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportTodayZip();
            }
        });
        findViewById(R.id.btn_share_zip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareTodayZip();
            }
        });
    }

    private void shareTodayIndex() {
        String today = Formats.dayKey(System.currentTimeMillis());
        if (!StorageManager.fileExists(this, today, StorageManager.INDEX_FILE)) {
            Toast.makeText(this, "오늘 index.jsonl이 아직 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri = StorageManager.shareableUri(this, today, StorageManager.INDEX_FILE);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "index.jsonl 공유"));
        } catch (Exception e) {
            Toast.makeText(this, "공유할 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void shareTodayZip() {
        String today = Formats.dayKey(System.currentTimeMillis());
        try {
            File zip = StorageManager.zipDayToCache(this, today);
            shareFile(zip, "application/zip", "오늘 기록 ZIP 공유");
        } catch (Exception e) {
            Toast.makeText(this, "ZIP을 만들 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void exportTodayZip() {
        String today = Formats.dayKey(System.currentTimeMillis());
        try {
            pendingZip = StorageManager.zipDayToCache(this, today);
        } catch (Exception e) {
            Toast.makeText(this, "ZIP을 만들 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_TITLE, "sylpha-" + today + ".zip");
        try {
            startActivityForResult(i, REQ_SAVE_ZIP);
        } catch (Exception e) {
            Toast.makeText(this, "저장 화면을 열 수 없습니다", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareFile(File f, String mime, String title) {
        try {
            Uri uri = androidx.core.content.FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mime);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, title));
        } catch (Exception e) {
            Toast.makeText(this, "공유할 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ 저장 폴더(SAF)

    private void setupStorageFolder() {
        findViewById(R.id.btn_pick_folder).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFolder();
            }
        });
        findViewById(R.id.btn_reset_folder).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmResetFolder();
            }
        });
    }

    private void refreshStorageText() {
        storagePath.setText(StorageManager.activePathDescription(this));
    }

    private void pickFolder() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_PICK_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "폴더 선택 화면을 열 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmResetFolder() {
        if (!StorageManager.isSafConfigured(this)) {
            Toast.makeText(this, "이미 기본 저장소를 쓰고 있습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("기본 저장소로 되돌리기")
                .setMessage("앞으로 새 녹음은 앱 전용 기본 저장소(Android/data/com.jeongwon.sylpha/files/Sylpha)에 저장됩니다.\n선택 폴더에 있던 기존 기록은 그대로 남아 있지만 앱 목록에는 더 이상 보이지 않습니다.")
                .setPositiveButton("되돌리기", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        releaseSafPermission();
                        StorageManager.clearSafFolder(SettingsActivity.this);
                        refreshStorageText();
                        Toast.makeText(SettingsActivity.this, "기본 저장소로 되돌렸습니다", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void releaseSafPermission() {
        try {
            String s = Prefs.getStorageTreeUri(this);
            if (!s.isEmpty()) {
                getContentResolver().releasePersistableUriPermission(Uri.parse(s),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }
        } catch (Exception ignored) {}
    }

    private void onFolderPicked(Intent data) {
        Uri uri = data.getData();
        if (uri == null) return;
        String prevUri = Prefs.getStorageTreeUri(this);
        String prevLabel = Prefs.getStorageLabel(this);
        try {
            int granted = data.getFlags();
            if ((granted & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
                    || (granted & Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == 0) {
                throw new IOException("읽기/쓰기 권한이 없는 폴더입니다");
            }
            int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            getContentResolver().takePersistableUriPermission(uri, takeFlags);
            if (!prevUri.isEmpty() && !prevUri.equals(uri.toString())) {
                try {
                    getContentResolver().releasePersistableUriPermission(Uri.parse(prevUri),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {}
            }
            StorageManager.setSafFolder(this, uri);
            if (!StorageManager.safActive(this)) throw new IOException("이 폴더에 쓸 수 없습니다");
            Toast.makeText(this, "저장 폴더 변경: " + Prefs.getStorageLabel(this), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            // 실패하면 이전 설정을 그대로 되돌린다
            Prefs.setStorageTreeUri(this, prevUri);
            Prefs.setStorageLabel(this, prevLabel);
            Toast.makeText(this, "폴더를 사용할 수 없습니다: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        refreshStorageText();
    }

    // ------------------------------------------------------------------ 백업·전송

    private void setupBackup() {
        swWifi = findViewById(R.id.sw_backup_wifi);
        swCharging = findViewById(R.id.sw_backup_charging);
        swWebdav = findViewById(R.id.sw_webdav);
        swHttp = findViewById(R.id.sw_http);
        swGdrive = findViewById(R.id.sw_gdrive);
        rgSchedule = findViewById(R.id.rg_backup_schedule);
        rgPayload = findViewById(R.id.rg_backup_payload);
        rgAutoDel = findViewById(R.id.rg_backup_autodel);
        etDailyTime = findViewById(R.id.et_backup_daily_time);
        etWebdavUrl = findViewById(R.id.et_webdav_url);
        etWebdavPath = findViewById(R.id.et_webdav_path);
        etWebdavUser = findViewById(R.id.et_webdav_user);
        etWebdavPass = findViewById(R.id.et_webdav_pass);
        etHttpUrl = findViewById(R.id.et_http_url);
        etHttpToken = findViewById(R.id.et_http_token);
        etGdriveClientId = findViewById(R.id.et_gdrive_client_id);
        etGdriveFolderId = findViewById(R.id.et_gdrive_folder_id);
        tvBackupStatus = findViewById(R.id.tv_backup_status);
        tvWebdavStatus = findViewById(R.id.tv_webdav_status);
        tvHttpStatus = findViewById(R.id.tv_http_status);
        tvGdriveStatus = findViewById(R.id.tv_gdrive_status);
        btnBackupRunNow = findViewById(R.id.btn_backup_run_now);

        loadBackupUi();

        swWifi.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            savePolicyFromUi();
        });
        swCharging.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            savePolicyFromUi();
        });
        rgSchedule.setOnCheckedChangeListener((group, checkedId) -> {
            if (loadingUi) return;
            if (checkedId == R.id.rb_sched_daily && !BackupPolicy.isValidDailyTime(etDailyTime.getText().toString().trim())) {
                etDailyTime.setText("03:00");
            }
            String err = savePolicyFromUi();
            if (err != null) {
                Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                loadBackupUi();
            }
        });
        rgPayload.setOnCheckedChangeListener((group, checkedId) -> {
            if (loadingUi) return;
            savePolicyFromUi();
        });
        rgAutoDel.setOnCheckedChangeListener((group, checkedId) -> {
            if (loadingUi) return;
            int days = autoDelFromId(checkedId);
            if (days > 0) {
                new AlertDialog.Builder(this)
                        .setTitle("오디오 자동 삭제 켜기")
                        .setMessage(days + "일 지난 오디오 파일 중 켠 백업 대상 모두에 업로드가 확인된 것만 지웁니다. index.jsonl 타임라인은 남습니다.\n계속할까요?")
                        .setPositiveButton("켜기", (d, w) -> savePolicyFromUi())
                        .setNegativeButton("취소", (d, w) -> loadBackupUi())
                        .setOnCancelListener(d -> loadBackupUi())
                        .show();
            } else {
                savePolicyFromUi();
            }
        });
        etDailyTime.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && !loadingUi) savePolicyFromUi();
        });

        // ---- WebDAV
        swWebdav.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            BackupPolicy p = Prefs.loadBackupPolicy(this);
            if (isChecked) {
                String url = etWebdavUrl.getText().toString().trim();
                try {
                    WebDavTarget.normalizeBaseUrl(url);
                } catch (Exception e) {
                    loadingUi = true;
                    swWebdav.setChecked(false);
                    loadingUi = false;
                    Toast.makeText(this, "먼저 WebDAV URL을 입력하세요 (" + e.getMessage() + ")", Toast.LENGTH_LONG).show();
                    return;
                }
                String err = saveWebdavConfig();
                if (err != null) {
                    loadingUi = true;
                    swWebdav.setChecked(false);
                    loadingUi = false;
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    return;
                }
                p = Prefs.loadBackupPolicy(this);
                p.webDavEnabled = true;
                Prefs.saveBackupPolicy(this, p);
                BackupScheduler.reschedule(this);
            } else {
                p.webDavEnabled = false;
                Prefs.saveBackupPolicy(this, p);
                BackupScheduler.reschedule(this);
            }
            webdavTestResult = null;
            refreshWebdavStatus();
            refreshBackupStatus();
        });
        findViewById(R.id.btn_webdav_save).setOnClickListener(v -> {
            String err = saveWebdavConfig();
            if (err != null) {
                Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "WebDAV 설정을 저장했습니다", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btn_webdav_clear_pass).setOnClickListener(v -> {
            SecretStore.remove(this, SecretStore.WEBDAV_PASSWORD);
            refreshSecretHints();
            refreshWebdavStatus();
            Toast.makeText(this, "저장된 WebDAV 비밀번호를 삭제했습니다", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_webdav_test).setOnClickListener(v -> testWebdav());

        // ---- HTTP
        swHttp.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            BackupPolicy p = Prefs.loadBackupPolicy(this);
            if (isChecked) {
                String url = etHttpUrl.getText().toString().trim();
                try {
                    HttpTarget.normalizeUrl(url);
                } catch (Exception e) {
                    loadingUi = true;
                    swHttp.setChecked(false);
                    loadingUi = false;
                    Toast.makeText(this, "먼저 HTTP 엔드포인트 URL을 입력하세요 (" + e.getMessage() + ")", Toast.LENGTH_LONG).show();
                    return;
                }
                String err = saveHttpConfig();
                if (err != null) {
                    loadingUi = true;
                    swHttp.setChecked(false);
                    loadingUi = false;
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                    return;
                }
                p = Prefs.loadBackupPolicy(this);
                p.httpEnabled = true;
                Prefs.saveBackupPolicy(this, p);
                BackupScheduler.reschedule(this);
            } else {
                p.httpEnabled = false;
                Prefs.saveBackupPolicy(this, p);
                BackupScheduler.reschedule(this);
            }
            httpTestResult = null;
            refreshHttpStatus();
            refreshBackupStatus();
        });
        findViewById(R.id.btn_http_save).setOnClickListener(v -> {
            String err = saveHttpConfig();
            if (err != null) {
                Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this, "HTTP 백업 설정을 저장했습니다", Toast.LENGTH_SHORT).show();
            }
        });
        findViewById(R.id.btn_http_clear_token).setOnClickListener(v -> {
            SecretStore.remove(this, SecretStore.HTTP_TOKEN);
            refreshSecretHints();
            refreshHttpStatus();
            Toast.makeText(this, "저장된 HTTP 토큰을 삭제했습니다", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_http_test).setOnClickListener(v -> testHttp());

        // ---- Google Drive (스텁)
        swGdrive.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            BackupPolicy p = Prefs.loadBackupPolicy(this);
            if (isChecked && etGdriveClientId.getText().toString().trim().isEmpty()) {
                loadingUi = true;
                swGdrive.setChecked(false);
                loadingUi = false;
                Toast.makeText(this, "먼저 Google Cloud OAuth Client ID를 입력하세요", Toast.LENGTH_LONG).show();
                return;
            }
            p.gdriveEnabled = isChecked;
            p.gdriveClientId = etGdriveClientId.getText().toString().trim();
            p.gdriveFolderId = etGdriveFolderId.getText().toString().trim();
            Prefs.saveBackupPolicy(this, p);
            BackupScheduler.reschedule(this);
            refreshGdriveStatus();
            refreshBackupStatus();
            if (isChecked) {
                Toast.makeText(this, "Drive 업로드는 현재 스텁이라 실제로 전송하지 않습니다", Toast.LENGTH_LONG).show();
            }
        });
        findViewById(R.id.btn_gdrive_save).setOnClickListener(v -> {
            BackupPolicy p = Prefs.loadBackupPolicy(this);
            p.gdriveClientId = etGdriveClientId.getText().toString().trim();
            p.gdriveFolderId = etGdriveFolderId.getText().toString().trim();
            if (p.gdriveEnabled && p.gdriveClientId.isEmpty()) p.gdriveEnabled = false;
            Prefs.saveBackupPolicy(this, p);
            BackupScheduler.reschedule(this);
            refreshGdriveStatus();
            Toast.makeText(this, "Google Drive 설정을 저장했습니다 (스텁)", Toast.LENGTH_SHORT).show();
        });

        btnBackupRunNow.setOnClickListener(v -> runBackupNow());
    }

    private void loadBackupUi() {
        loadingUi = true;
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        swWifi.setChecked(p.wifiOnly);
        swCharging.setChecked(p.chargingOnly);
        rgSchedule.check(schedId(p.scheduleMode));
        etDailyTime.setText(p.dailyTime);
        rgPayload.check(p.includeAudio ? R.id.rb_payload_all : R.id.rb_payload_meta);
        rgAutoDel.check(autoDelId(p.autoDeleteDays));
        swWebdav.setChecked(p.webDavEnabled);
        etWebdavUrl.setText(p.webDavUrl);
        etWebdavPath.setText(p.webDavBasePath);
        etWebdavUser.setText(p.webDavUser);
        etWebdavPass.setText("");
        swHttp.setChecked(p.httpEnabled);
        etHttpUrl.setText(p.httpUrl);
        etHttpToken.setText("");
        swGdrive.setChecked(p.gdriveEnabled);
        etGdriveClientId.setText(p.gdriveClientId);
        etGdriveFolderId.setText(p.gdriveFolderId);
        loadingUi = false;
    }

    private String savePolicyFromUi() {
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        p.wifiOnly = swWifi.isChecked();
        p.chargingOnly = swCharging.isChecked();
        p.scheduleMode = schedModeFromId(rgSchedule.getCheckedRadioButtonId());
        p.includeAudio = rgPayload.getCheckedRadioButtonId() == R.id.rb_payload_all;
        p.autoDeleteDays = autoDelFromId(rgAutoDel.getCheckedRadioButtonId());
        String time = etDailyTime.getText().toString().trim();
        if (time.isEmpty()) time = "03:00";
        if (!BackupPolicy.isValidDailyTime(time)) {
            return "매일 시각은 HH:mm 형식(24시간제, 예: 03:00)으로 입력하세요";
        }
        p.dailyTime = time;
        Prefs.saveBackupPolicy(this, p);
        BackupScheduler.reschedule(this);
        refreshBackupStatus();
        return null;
    }

    private static int schedId(String mode) {
        if (BackupPolicy.MODE_DAILY.equals(mode)) return R.id.rb_sched_daily;
        if (BackupPolicy.MODE_PERIODIC_6H.equals(mode)) return R.id.rb_sched_6h;
        return R.id.rb_sched_manual;
    }

    private static String schedModeFromId(int id) {
        if (id == R.id.rb_sched_daily) return BackupPolicy.MODE_DAILY;
        if (id == R.id.rb_sched_6h) return BackupPolicy.MODE_PERIODIC_6H;
        return BackupPolicy.MODE_MANUAL;
    }

    private static int autoDelId(int days) {
        if (days == 7) return R.id.rb_del_7;
        if (days == 30) return R.id.rb_del_30;
        if (days == 90) return R.id.rb_del_90;
        return R.id.rb_del_off;
    }

    private static int autoDelFromId(int id) {
        if (id == R.id.rb_del_7) return 7;
        if (id == R.id.rb_del_30) return 30;
        if (id == R.id.rb_del_90) return 90;
        return 0;
    }

    private String saveWebdavConfig() {
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        String url = etWebdavUrl.getText().toString().trim();
        if (!url.isEmpty()) {
            try {
                WebDavTarget.normalizeBaseUrl(url);
            } catch (Exception e) {
                return "WebDAV URL 오류: " + e.getMessage();
            }
        }
        if (p.webDavEnabled && url.isEmpty()) return "WebDAV URL이 비어 있습니다";
        p.webDavUrl = url;
        String path = etWebdavPath.getText().toString().trim();
        p.webDavBasePath = path.isEmpty() ? "Sylpha" : path;
        p.webDavUser = etWebdavUser.getText().toString().trim();
        String pass = etWebdavPass.getText().toString();
        if (!pass.isEmpty()) {
            SecretStore.put(this, SecretStore.WEBDAV_PASSWORD, pass);
            etWebdavPass.setText("");
        }
        Prefs.saveBackupPolicy(this, p);
        webdavTestResult = null;
        refreshSecretHints();
        refreshWebdavStatus();
        BackupScheduler.reschedule(this);
        return null;
    }

    private String saveHttpConfig() {
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        String url = etHttpUrl.getText().toString().trim();
        if (!url.isEmpty()) {
            try {
                HttpTarget.normalizeUrl(url);
            } catch (Exception e) {
                return "HTTP URL 오류: " + e.getMessage();
            }
        }
        if (p.httpEnabled && url.isEmpty()) return "HTTP URL이 비어 있습니다";
        p.httpUrl = url;
        String token = etHttpToken.getText().toString();
        if (!token.isEmpty()) {
            SecretStore.put(this, SecretStore.HTTP_TOKEN, token);
            etHttpToken.setText("");
        }
        Prefs.saveBackupPolicy(this, p);
        httpTestResult = null;
        refreshSecretHints();
        refreshHttpStatus();
        BackupScheduler.reschedule(this);
        return null;
    }

    private void testWebdav() {
        String err = saveWebdavConfig();
        if (err != null) {
            webdavTestResult = "테스트 불가: " + err;
            refreshWebdavStatus();
            return;
        }
        final BackupPolicy p = Prefs.loadBackupPolicy(this);
        if (p.webDavUrl.isEmpty()) {
            webdavTestResult = "테스트 불가: URL을 입력하세요";
            refreshWebdavStatus();
            return;
        }
        webdavTestResult = "연결 테스트 중… (OPTIONS·MKCOL)";
        refreshWebdavStatus();
        final String pass = SecretStore.get(this, SecretStore.WEBDAV_PASSWORD);
        new Thread(() -> {
            String msg;
            try {
                msg = WebDavTarget.test(p.webDavUrl, p.webDavBasePath, p.webDavUser, pass);
            } catch (Exception e) {
                msg = "실패: " + (e.getMessage() == null ? "네트워크 오류" : e.getMessage());
            }
            final String out = msg;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                webdavTestResult = out;
                refreshWebdavStatus();
            });
        }, "sylpha-webdav-test").start();
    }

    private void testHttp() {
        String err = saveHttpConfig();
        if (err != null) {
            httpTestResult = "테스트 불가: " + err;
            refreshHttpStatus();
            return;
        }
        final BackupPolicy p = Prefs.loadBackupPolicy(this);
        if (p.httpUrl.isEmpty()) {
            httpTestResult = "테스트 불가: URL을 입력하세요";
            refreshHttpStatus();
            return;
        }
        httpTestResult = "테스트 POST 전송 중…";
        refreshHttpStatus();
        final String token = SecretStore.get(this, SecretStore.HTTP_TOKEN);
        new Thread(() -> {
            String msg;
            try {
                msg = HttpTarget.test(p.httpUrl, token);
            } catch (Exception e) {
                msg = "실패: " + (e.getMessage() == null ? "네트워크 오류" : e.getMessage());
            }
            final String out = msg;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                httpTestResult = out;
                refreshHttpStatus();
            });
        }, "sylpha-http-test").start();
    }

    private void runBackupNow() {
        if (backupRunning) return;
        String err = savePolicyFromUi();
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        if (!p.anyEnabled()) {
            Toast.makeText(this, "켜진 백업 대상이 없습니다 — 아래 WebDAV·HTTP·Drive 스위치를 먼저 켜세요", Toast.LENGTH_LONG).show();
            return;
        }
        backupRunning = true;
        btnBackupRunNow.setEnabled(false);
        btnBackupRunNow.setAlpha(0.5f);
        tvBackupStatus.setText("백업 실행 중… (Wi-Fi·충전 정책 확인 후 업로드)");
        BackupManager.runAsync(this, result -> runOnUiThread(() -> {
            backupRunning = false;
            if (isFinishing()) return;
            btnBackupRunNow.setEnabled(true);
            btnBackupRunNow.setAlpha(1.0f);
            refreshBackupStatus();
            String toast;
            if (result.ok && result.skipped) toast = "건너뜀: " + result.message;
            else if (result.ok) toast = "백업 완료 — 업로드 " + result.uploaded + " · 최신 " + result.upToDate;
            else toast = "백업 오류 " + result.failed + "건 — 아래 상태를 확인하세요";
            Toast.makeText(this, toast, Toast.LENGTH_LONG).show();
        }));
    }

    private void refreshSecretHints() {
        if (etWebdavPass != null) {
            etWebdavPass.setHint(SecretStore.has(this, SecretStore.WEBDAV_PASSWORD)
                    ? "비밀번호 저장됨(암호화) — 바꾸려면 새로 입력" : "비밀번호 (Keystore 암호화 저장 · 비워두면 기존 값 유지)");
        }
        if (etHttpToken != null) {
            etHttpToken.setHint(SecretStore.has(this, SecretStore.HTTP_TOKEN)
                    ? "Bearer 토큰 저장됨(암호화) — 바꾸려면 새로 입력" : "Authorization Bearer 토큰 (선택 · 비워두면 기존 값 유지)");
        }
        if (etUpdateToken != null) {
            etUpdateToken.setHint(SecretStore.has(this, SecretStore.UPDATE_TOKEN)
                    ? "GitHub 토큰 저장됨(암호화) — 바꾸려면 새로 입력" : "GitHub 토큰 (선택 · 비공개 저장소용 · 비워두면 기존 값 유지)");
        }
    }

    private void refreshBackupStatus() {
        if (tvBackupStatus == null) return;
        StringBuilder sb = new StringBuilder();
        long last = Prefs.getBackupLastRunMs(this);
        String status = Prefs.getBackupLastStatus(this);
        String msg = Prefs.getBackupLastMessage(this);
        if (last <= 0) {
            sb.append("아직 백업 실행 기록이 없습니다.");
        } else {
            sb.append("마지막 백업: ").append(DateFormat.format("yyyy-MM-dd HH:mm", last))
                    .append(" · 결과: ").append(statusLabel(status));
            if (!msg.isEmpty()) sb.append("\n").append(msg);
        }
        UploadState st = BackupManager.loadState(this);
        sb.append("\n업로드 완료 기록: WebDAV ").append(st.countFor(BackupManager.TARGET_WEBDAV))
                .append(" · HTTP ").append(st.countFor(BackupManager.TARGET_HTTP)).append("개 파일");
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        if (p.anyEnabled() && !BackupPolicy.MODE_MANUAL.equals(p.normalizedScheduleMode())) {
            sb.append("\n예약: ");
            if (BackupPolicy.MODE_DAILY.equals(p.normalizedScheduleMode())) {
                sb.append("매일 ").append(p.normalizedDailyTime());
            } else {
                sb.append("6시간마다");
            }
            sb.append(" (기기 조건 충족 시 · 재부팅 뒤에는 앱을 한 번 열면 다시 잡힘)");
        }
        tvBackupStatus.setText(sb.toString());
    }

    private static String statusLabel(String s) {
        if ("ok".equals(s)) return "성공";
        if ("error".equals(s)) return "오류";
        if ("skipped".equals(s)) return "건너뜀";
        return s == null || s.isEmpty() ? "없음" : s;
    }

    private void refreshWebdavStatus() {
        if (tvWebdavStatus == null) return;
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        StringBuilder sb = new StringBuilder();
        sb.append("상태: ").append(p.webDavEnabled ? "켜짐" : "꺼짐(기본)")
                .append(" · 비밀번호: ").append(SecretStore.has(this, SecretStore.WEBDAV_PASSWORD) ? "저장됨(암호화)" : "없음");
        if (p.webDavUrl.startsWith("http://")) {
            sb.append("\n⚠ http:// 는 암호화되지 않은 연결입니다 — 가능하면 https:// 를 쓰세요.");
        }
        if (webdavTestResult != null) sb.append("\n").append(webdavTestResult);
        tvWebdavStatus.setText(sb.toString());
    }

    private void refreshHttpStatus() {
        if (tvHttpStatus == null) return;
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        StringBuilder sb = new StringBuilder();
        sb.append("상태: ").append(p.httpEnabled ? "켜짐" : "꺼짐(기본)")
                .append(" · 토큰: ").append(SecretStore.has(this, SecretStore.HTTP_TOKEN) ? "저장됨(암호화)" : "없음");
        if (p.httpUrl.startsWith("http://")) {
            sb.append("\n⚠ http:// 는 암호화되지 않은 연결입니다 — 가능하면 https:// 를 쓰세요.");
        }
        if (httpTestResult != null) sb.append("\n").append(httpTestResult);
        tvHttpStatus.setText(sb.toString());
    }

    private void refreshGdriveStatus() {
        if (tvGdriveStatus == null) return;
        BackupPolicy p = Prefs.loadBackupPolicy(this);
        StringBuilder sb = new StringBuilder();
        sb.append("상태: ").append(p.gdriveEnabled ? "켜짐" : "꺼짐(기본)").append(" · 업로드: 미구현 스텁(실제 전송 없음)");
        if (p.gdriveClientId.isEmpty()) {
            sb.append("\nOAuth Client ID가 없습니다. Google Cloud Console에서 Android 앱용 OAuth 클라이언트 ID를 만들어 입력하면 설정을 저장할 수 있습니다. (실제 Drive 업로드는 다음 버전에서 OAuth 로그인과 함께 연결 예정)");
        } else {
            sb.append("\nClient ID 저장됨(").append(p.gdriveClientId.length()).append("자)")
                    .append(p.gdriveFolderId.isEmpty() ? "" : " · Folder ID 저장됨");
            sb.append("\n⚠ 현재 버전에는 Google OAuth 인증·업로드가 아직 연결되지 않았습니다. 스위치를 켜도 실제로 전송하지 않으며 백업 실행 시 건너뜀으로 기록됩니다.");
        }
        tvGdriveStatus.setText(sb.toString());
    }

    // ------------------------------------------------------------------ 앱 업데이터

    private void setupUpdater() {
        etUpdateUrl = findViewById(R.id.et_update_url);
        etUpdateToken = findViewById(R.id.et_update_token);
        swUpdateAuto = findViewById(R.id.sw_update_auto);
        tvUpdateStatus = findViewById(R.id.tv_update_status);
        btnUpdateDownload = findViewById(R.id.btn_update_download);

        loadingUi = true;
        etUpdateUrl.setText(Prefs.getUpdateUrl(this));
        swUpdateAuto.setChecked(Prefs.isUpdateAutoCheck(this));
        loadingUi = false;

        swUpdateAuto.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (loadingUi) return;
            Prefs.setUpdateAutoCheck(this, isChecked);
            refreshUpdaterStatus();
            Toast.makeText(this, isChecked
                    ? "자동 확인 켜짐 — 앱을 열 때 24시간마다 한 번만 확인합니다"
                    : "자동 확인 꺼짐 — 업데이트 확인 시에만 통신합니다", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_update_save).setOnClickListener(v -> {
            String err = saveUpdaterConfig();
            Toast.makeText(this, err != null ? err : "업데이트 설정을 저장했습니다", Toast.LENGTH_LONG).show();
            if (err == null) refreshUpdaterStatus();
        });
        findViewById(R.id.btn_update_clear_token).setOnClickListener(v -> {
            SecretStore.remove(this, SecretStore.UPDATE_TOKEN);
            refreshSecretHints();
            Toast.makeText(this, "저장된 GitHub 토큰을 삭제했습니다", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btn_update_check).setOnClickListener(v -> checkForUpdatesNow());
        btnUpdateDownload.setOnClickListener(v -> downloadAndInstall());
    }

    private String saveUpdaterConfig() {
        String url = etUpdateUrl.getText().toString().trim();
        if (url.isEmpty()) url = Prefs.DEFAULT_UPDATE_URL;
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return "업데이트 소스 URL은 http:// 또는 https:// 로 시작해야 합니다";
        }
        Prefs.setUpdateUrl(this, url);
        etUpdateUrl.setText(Prefs.getUpdateUrl(this));
        String token = etUpdateToken.getText().toString();
        if (!token.isEmpty()) {
            SecretStore.put(this, SecretStore.UPDATE_TOKEN, token);
            etUpdateToken.setText("");
            refreshSecretHints();
        }
        return null;
    }

    private void refreshUpdaterStatus() {
        if (tvUpdateStatus == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append("현재 버전 v").append(BuildConfig.VERSION_NAME)
                .append(" · 자동 확인: ").append(Prefs.isUpdateAutoCheck(this) ? "켜짐" : "꺼짐(기본)")
                .append(" · 토큰: ").append(SecretStore.has(this, SecretStore.UPDATE_TOKEN) ? "저장됨(암호화)" : "없음");
        long last = Prefs.getUpdateLastCheckMs(this);
        String st = Prefs.getUpdateLastStatus(this);
        if (last > 0) {
            sb.append("\n마지막 확인: ").append(DateFormat.format("yyyy-MM-dd HH:mm", last)).append(" · ").append(st);
        } else if (!st.isEmpty()) {
            sb.append("\n").append(st);
        }
        tvUpdateStatus.setText(sb.toString());
    }

    private void checkForUpdatesNow() {
        if (updateChecking) return;
        String err = saveUpdaterConfig();
        if (err != null) {
            Toast.makeText(this, err, Toast.LENGTH_LONG).show();
            return;
        }
        updateChecking = true;
        btnUpdateDownload.setVisibility(View.GONE);
        tvUpdateStatus.setText("업데이트 확인 중… (" + Prefs.getUpdateUrl(this) + ")");
        new Thread(() -> {
            Updater.ReleaseInfo info = null;
            String fail = null;
            try {
                info = Updater.checkNow(getApplicationContext());
            } catch (Exception e) {
                fail = e.getMessage() == null ? "네트워크 오류" : e.getMessage();
            }
            final Updater.ReleaseInfo finfo = info;
            final String ffail = fail;
            runOnUiThread(() -> {
                updateChecking = false;
                if (isFinishing()) return;
                if (ffail != null) {
                    tvUpdateStatus.setText("확인 실패: " + ffail + "\n현재 버전 v" + BuildConfig.VERSION_NAME);
                    return;
                }
                pendingRelease = finfo;
                StringBuilder sb = new StringBuilder();
                sb.append(Prefs.getUpdateLastStatus(SettingsActivity.this));
                if (finfo != null && !finfo.tag.isEmpty()) {
                    sb.append("\n릴리스: ").append(finfo.name.isEmpty() ? finfo.tag : finfo.name);
                    if (finfo.hasApk()) {
                        sb.append("\nAPK: ").append(finfo.apkName);
                        if (finfo.apkSize > 0) sb.append(" (").append(Formats.formatBytes(finfo.apkSize)).append(")");
                    } else {
                        sb.append("\n릴리스에 APK 자산이 없습니다.");
                    }
                }
                tvUpdateStatus.setText(sb.toString());
                if (Updater.isNewer(finfo) && finfo.hasApk()) {
                    btnUpdateDownload.setVisibility(View.VISIBLE);
                    btnUpdateDownload.setText("새 버전 " + finfo.tag + " 다운로드·설치");
                }
            });
        }, "sylpha-update-check").start();
    }

    private void downloadAndInstall() {
        if (downloading) return;
        final Updater.ReleaseInfo info = pendingRelease;
        if (info == null || !info.hasApk()) {
            Toast.makeText(this, "먼저 '지금 확인'으로 새 버전을 찾아주세요", Toast.LENGTH_SHORT).show();
            return;
        }
        downloading = true;
        btnUpdateDownload.setEnabled(false);
        btnUpdateDownload.setAlpha(0.5f);
        tvUpdateStatus.setText("APK 다운로드 중… " + info.apkName);
        final String token = SecretStore.get(this, SecretStore.UPDATE_TOKEN);
        new Thread(() -> {
            File apk = null;
            String fail = null;
            try {
                apk = Updater.downloadApk(getApplicationContext(), info, token);
            } catch (Exception e) {
                fail = e.getMessage() == null ? "네트워크 오류" : e.getMessage();
            }
            final File fapk = apk;
            final String ffail = fail;
            runOnUiThread(() -> {
                downloading = false;
                if (isFinishing()) return;
                btnUpdateDownload.setEnabled(true);
                btnUpdateDownload.setAlpha(1.0f);
                if (ffail != null || fapk == null) {
                    tvUpdateStatus.setText("다운로드 실패: " + ffail);
                    return;
                }
                tvUpdateStatus.setText("다운로드 완료 (" + Formats.formatBytes(fapk.length()) + ") — 설치 화면을 엽니다");
                Updater.installApk(SettingsActivity.this, fapk);
            });
        }, "sylpha-update-download").start();
    }

    // ------------------------------------------------------------------ 설정 JSON 내보내기/가져오기

    private void setupSettingsIo() {
        tvSettingsIo = findViewById(R.id.tv_settings_io_status);
        findViewById(R.id.btn_settings_export).setOnClickListener(v -> exportSettingsJson());
        findViewById(R.id.btn_settings_import).setOnClickListener(v -> importSettingsJson());
    }

    private void exportSettingsJson() {
        pendingSettingsJson = SettingsJson.exportJson(Prefs.sp(this).getAll(), BuildConfig.VERSION_NAME, System.currentTimeMillis());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "sylpha-settings-" + Formats.dayKey(System.currentTimeMillis()) + ".json");
        try {
            startActivityForResult(i, REQ_SAVE_SETTINGS);
        } catch (Exception e) {
            tvSettingsIo.setText("저장 화면을 열 수 없습니다: " + e.getMessage());
        }
    }

    private void importSettingsJson() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
        try {
            startActivityForResult(i, REQ_OPEN_SETTINGS);
        } catch (Exception e) {
            tvSettingsIo.setText("열기 화면을 열 수 없습니다: " + e.getMessage());
        }
    }

    private void handleSettingsImport(Uri uri) {
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("파일을 열 수 없습니다");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n > 0) bos.write(buf, 0, n);
                if (bos.size() > 512 * 1024) throw new IOException("설정 파일이 너무 큽니다");
            }
            String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            Map<String, Object> parsed = SettingsJson.parseImport(text);
            int applied = Prefs.applyImportedSettings(this, parsed);
            BackupScheduler.reschedule(this);
            Toast.makeText(this, "설정 " + applied + "개 항목을 가져왔습니다 (비밀값 제외)", Toast.LENGTH_LONG).show();
            recreate();
        } catch (Exception e) {
            String msg = e.getMessage() == null ? "알 수 없는 오류" : e.getMessage();
            tvSettingsIo.setText("가져오기 실패: " + msg);
            Toast.makeText(this, "가져오기 실패: " + msg, Toast.LENGTH_LONG).show();
        } finally {
            StorageManager.closeQuietly(in);
        }
    }

    // ------------------------------------------------------------------ onActivityResult

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;

        if (requestCode == REQ_SAVE_ZIP && data.getData() != null && pendingZip != null) {
            InputStream in = null;
            OutputStream out = null;
            try {
                in = new FileInputStream(pendingZip);
                out = getContentResolver().openOutputStream(data.getData());
                if (out == null) throw new IOException("출력 스트림을 열 수 없습니다");
                StorageManager.copy(in, out);
                out.flush();
                Toast.makeText(this, "저장 완료: " + pendingZip.getName(), Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "저장 실패: " + e.getMessage(), Toast.LENGTH_LONG).show();
            } finally {
                StorageManager.closeQuietly(in);
                StorageManager.closeQuietly(out);
                pendingZip = null;
            }
            return;
        }

        if (requestCode == REQ_PICK_FOLDER && data.getData() != null) {
            onFolderPicked(data);
            return;
        }

        if (requestCode == REQ_SAVE_SETTINGS && data.getData() != null && pendingSettingsJson != null) {
            OutputStream out = null;
            try {
                out = getContentResolver().openOutputStream(data.getData(), "wt");
                if (out == null) throw new IOException("출력 스트림을 열 수 없습니다");
                out.write(pendingSettingsJson.getBytes(StandardCharsets.UTF_8));
                out.flush();
                tvSettingsIo.setText("설정 JSON을 저장했습니다 — 비밀번호·토큰 등 비밀값은 포함되지 않았습니다.");
                Toast.makeText(this, "설정 JSON을 저장했습니다", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "알 수 없는 오류" : e.getMessage();
                tvSettingsIo.setText("저장 실패: " + msg);
            } finally {
                StorageManager.closeQuietly(out);
                pendingSettingsJson = null;
            }
            return;
        }

        if (requestCode == REQ_OPEN_SETTINGS && data.getData() != null) {
            handleSettingsImport(data.getData());
        }
    }
}
