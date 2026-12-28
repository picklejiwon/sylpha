package com.jeongwon.sylpha;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * 설정 화면 — VAD 민감도(프리셋+보정 슬라이더), 비트레이트, 행오버, 프리롤,
 * 저장 공간 자동 정리(기본 꺼짐), 배터리 최적화 예외, 저장 위치·내보내기.
 * 변경은 SharedPreferences에 즉시 저장되고, 실행 중인 서비스가 리스너로 바로 반영한다.
 */
public class SettingsActivity extends Activity {

    private static final int REQ_SAVE_ZIP = 2001;

    private TextView offsetLabel;
    private SeekBar seekOffset;
    private TextView batteryStatus;
    private TextView storagePath;
    private TextView versionText;
    private RadioGroup rgRetention;

    private boolean suppressRetention = false;
    private File pendingZip;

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
        setupRetention();
        setupBattery();
        setupStorage();

        versionText.setText("Sylpha (실파) v" + BuildConfig.VERSION_NAME
                + " · 인터넷 권한 없음 · 서버 전송 없음\n모든 데이터는 이 기기에만 저장됩니다.");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshBatteryStatus();
        storagePath.setText("현재 경로:\n" + StorageManager.root(this).getAbsolutePath());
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
        File f = StorageManager.indexFile(this, today);
        if (!f.exists()) {
            Toast.makeText(this, "오늘 index.jsonl이 아직 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        shareFile(f, "text/plain", "index.jsonl 공유");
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
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mime);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, title));
        } catch (Exception e) {
            Toast.makeText(this, "공유할 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SAVE_ZIP && resultCode == RESULT_OK && data != null
                && data.getData() != null && pendingZip != null) {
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
                if (in != null) {
                    try { in.close(); } catch (IOException ignored) {}
                }
                if (out != null) {
                    try { out.close(); } catch (IOException ignored) {}
                }
                pendingZip = null;
            }
        }
    }
}
