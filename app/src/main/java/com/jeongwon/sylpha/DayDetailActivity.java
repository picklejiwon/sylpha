package com.jeongwon.sylpha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/**
 * 날짜 상세 화면 — 그 날의 말소리 구간 목록(재생·공유·삭제)과
 * index.jsonl/ZIP 내보내기.
 */
public class DayDetailActivity extends Activity {

    public static final String EXTRA_DAY = "day";
    private static final int REQ_SAVE_ZIP = 2002;

    private String day;
    private TextView detailTitle;
    private TextView detailStats;
    private TextView segmentsEmpty;
    private LinearLayout segmentsContainer;

    private MediaPlayer player;
    private String playingFile;
    private File pendingZip;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        day = getIntent() != null ? getIntent().getStringExtra(EXTRA_DAY) : null;
        if (day == null || !day.matches("\\d{4}-\\d{2}-\\d{2}")) {
            finish();
            return;
        }
        setContentView(R.layout.activity_day_detail);

        detailTitle = findViewById(R.id.detail_title);
        detailStats = findViewById(R.id.detail_stats);
        segmentsEmpty = findViewById(R.id.segments_empty);
        segmentsContainer = findViewById(R.id.segments_container);

        findViewById(R.id.btn_back).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        findViewById(R.id.btn_share_index).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareIndex();
            }
        });
        findViewById(R.id.btn_export_zip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exportZip();
            }
        });
        findViewById(R.id.btn_share_zip).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shareZip();
            }
        });

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    @Override
    protected void onDestroy() {
        stopPlayback();
        super.onDestroy();
    }

    private void load() {
        String today = Formats.dayKey(System.currentTimeMillis());
        detailTitle.setText(Formats.formatDayHuman(day, today));

        StorageManager.DayStats ds = StorageManager.dayStats(this, day);
        detailStats.setText("말소리 " + Formats.formatDuration(ds.speechMs)
                + " · 구간 " + ds.speechCount + "개 · " + Formats.formatBytes(ds.totalBytes)
                + "\n무음(타임스탬프만 기록) " + Formats.formatDuration(ds.silenceMs)
                + " · 무음 이벤트 " + ds.silenceCount + "건");

        List<JSONObject> segs = StorageManager.readSpeechSegments(this, day);
        segmentsContainer.removeAllViews();
        segmentsEmpty.setVisibility(segs.isEmpty() ? View.VISIBLE : View.GONE);

        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < segs.size(); i++) {
            JSONObject o = segs.get(i);
            final String file = o.optString("file");
            final long startMs = Formats.parseIso(o.optString("start"));
            final long durMs = o.optLong("duration_ms");
            long endMs = startMs + durMs;
            long bytes = o.optLong("bytes");
            String codec = o.optString("codec");
            int br = o.optInt("bitrate_bps");
            final int index = i + 1;

            View row = inflater.inflate(R.layout.item_segment, segmentsContainer, false);
            TextView segTitle = row.findViewById(R.id.seg_title);
            TextView segMeta = row.findViewById(R.id.seg_meta);
            TextView segPlay = row.findViewById(R.id.seg_play);
            TextView segShare = row.findViewById(R.id.seg_share);
            TextView segDelete = row.findViewById(R.id.seg_delete);

            segTitle.setText("#" + index + " · " + Formats.clock(startMs) + " – " + Formats.clock(endMs)
                    + " · " + Formats.formatDurationPrecise(durMs));
            segMeta.setText(Prefs.codecLabel(codec, br) + " · " + Formats.formatBytes(bytes) + " · " + file);
            if (file.equals(playingFile)) segPlay.setText("■ 정지");
            else segPlay.setText("▶ 재생");

            segPlay.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (file.equals(playingFile)) {
                        stopPlayback();
                        load();
                    } else {
                        startPlayback(file);
                        load();
                    }
                }
            });
            segShare.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    shareSegment(file);
                }
            });
            segDelete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete(file, durMs, index);
                }
            });
            segmentsContainer.addView(row);
        }
    }

    // ------------------------------------------------------------------ 재생

    private void startPlayback(String file) {
        stopPlayback();
        File f = new File(StorageManager.dayDir(this, day), file);
        if (!f.exists()) {
            Toast.makeText(this, "파일이 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            final MediaPlayer mp = new MediaPlayer();
            mp.setDataSource(f.getAbsolutePath());
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer m) {
                    stopPlayback();
                    load();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer m, int what, int extra) {
                    stopPlayback();
                    load();
                    Toast.makeText(DayDetailActivity.this, "이 기기에서 재생할 수 없는 형식입니다", Toast.LENGTH_SHORT).show();
                    return true;
                }
            });
            mp.prepare();
            mp.start();
            player = mp;
            playingFile = file;
        } catch (Exception e) {
            stopPlayback();
            Toast.makeText(this, "재생 실패: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopPlayback() {
        MediaPlayer mp = player;
        player = null;
        playingFile = null;
        if (mp != null) {
            try {
                if (mp.isPlaying()) mp.stop();
            } catch (Exception ignored) {}
            try {
                mp.release();
            } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------------ 구간 공유·삭제

    private void shareSegment(String file) {
        File f = new File(StorageManager.dayDir(this, day), file);
        if (!f.exists()) {
            Toast.makeText(this, "파일이 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(StorageManager.mimeFor(file));
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, "녹음 구간 공유"));
        } catch (Exception e) {
            Toast.makeText(this, "공유할 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete(final String file, long durMs, int index) {
        new AlertDialog.Builder(this)
                .setTitle("구간 삭제")
                .setMessage("#" + index + " 구간(" + Formats.formatDurationPrecise(durMs) + ")의 오디오 파일과 index.jsonl 항목을 삭제할까요?\n되돌릴 수 없습니다.")
                .setPositiveButton("삭제", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (file.equals(playingFile)) stopPlayback();
                        StorageManager.deleteSegment(DayDetailActivity.this, day, file);
                        Toast.makeText(DayDetailActivity.this, "삭제했습니다", Toast.LENGTH_SHORT).show();
                        load();
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ------------------------------------------------------------------ 내보내기

    private void shareIndex() {
        File f = StorageManager.indexFile(this, day);
        if (!f.exists()) {
            Toast.makeText(this, "index.jsonl이 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        shareFile(f, "text/plain", day + " index.jsonl 공유");
    }

    private void shareZip() {
        try {
            File zip = StorageManager.zipDayToCache(this, day);
            shareFile(zip, "application/zip", day + " 기록 ZIP 공유");
        } catch (Exception e) {
            Toast.makeText(this, "ZIP을 만들 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void exportZip() {
        try {
            pendingZip = StorageManager.zipDayToCache(this, day);
        } catch (Exception e) {
            Toast.makeText(this, "ZIP을 만들 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/zip");
        i.putExtra(Intent.EXTRA_TITLE, "sylpha-" + day + ".zip");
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
