package com.jeongwon.sylpha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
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
import java.util.Map;

/**
 * 날짜 상세 화면 — 그 날의 말소리 구간 목록(재생·공유·삭제·메모/북마크)과
 * index.jsonl/ZIP 내보내기. 기본 저장소와 SAF 선택 폴더 모두에서 동작한다.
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
                + " · 무음 이벤트 " + ds.silenceCount + "건"
                + (StorageManager.safActive(this) ? "\n저장 폴더: " + Prefs.getStorageLabel(this) : ""));

        List<JSONObject> segs = StorageManager.readSpeechSegments(this, day);
        Map<String, StorageManager.Note> notes = StorageManager.readNotes(this, day);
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

            final StorageManager.Note note = notes.get(file);
            boolean bookmarked = note != null && note.bookmark;
            String memo = note != null ? note.note : "";

            View row = inflater.inflate(R.layout.item_segment, segmentsContainer, false);
            TextView segTitle = row.findViewById(R.id.seg_title);
            TextView segMeta = row.findViewById(R.id.seg_meta);
            TextView segPlay = row.findViewById(R.id.seg_play);
            TextView segShare = row.findViewById(R.id.seg_share);
            TextView segDelete = row.findViewById(R.id.seg_delete);
            TextView segNoteBtn = row.findViewById(R.id.seg_note_btn);
            TextView segNote = row.findViewById(R.id.seg_note);

            segTitle.setText((bookmarked ? "★ " : "") + "#" + index + " · " + Formats.clock(startMs) + " – " + Formats.clock(endMs)
                    + " · " + Formats.formatDurationPrecise(durMs));
            segMeta.setText(Prefs.codecLabel(codec, br) + " · " + Formats.formatBytes(bytes) + " · " + file);
            if (file.equals(playingFile)) segPlay.setText("■ 정지");
            else segPlay.setText("▶ 재생");

            if (bookmarked || !memo.isEmpty()) {
                segNote.setVisibility(View.VISIBLE);
                String prefix = bookmarked ? "★ 북마크" : "";
                if (!memo.isEmpty()) prefix = prefix.isEmpty() ? "📝 " + memo : prefix + " · 📝 " + memo;
                segNote.setText(prefix);
                segNoteBtn.setText("메모 수정");
            } else {
                segNote.setVisibility(View.GONE);
                segNoteBtn.setText("★ 메모/북마크");
            }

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
            segNoteBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editNote(file, index, bookmarked, memo);
                }
            });
            segmentsContainer.addView(row);
        }
    }

    // ------------------------------------------------------------------ 재생

    private void startPlayback(String file) {
        stopPlayback();
        try {
            final MediaPlayer mp = new MediaPlayer();
            StorageManager.setMediaDataSource(this, day, file, mp);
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

    // ------------------------------------------------------------------ 메모·북마크

    private void editNote(final String file, final int index, boolean bookmarked, String memo) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);

        final CheckBox cb = new CheckBox(this);
        cb.setText("★ 북마크");
        cb.setChecked(bookmarked);
        box.addView(cb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText et = new EditText(this);
        et.setHint("메모 (예: 회의 내용, 나중에 찾을 구간)");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(2);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        et.setText(memo == null ? "" : memo);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("#" + index + " 구간 메모·북마크")
                .setMessage("메모는 index.jsonl을 건드리지 않고 같은 폴더의 notes.jsonl에 따로 저장되며, ZIP 내보내기에도 함께 들어갑니다.")
                .setView(box)
                .setPositiveButton("저장", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        boolean saved = StorageManager.saveNote(DayDetailActivity.this, day, file,
                                cb.isChecked(), et.getText().toString());
                        Toast.makeText(DayDetailActivity.this, saved ? "메모를 저장했습니다" : "메모를 저장하지 못했습니다",
                                Toast.LENGTH_SHORT).show();
                        load();
                    }
                })
                .setNeutralButton("지우기", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        StorageManager.saveNote(DayDetailActivity.this, day, file, false, "");
                        load();
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // ------------------------------------------------------------------ 구간 공유·삭제

    private void shareSegment(String file) {
        try {
            Uri uri = StorageManager.shareableUri(this, day, file);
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
        if (!StorageManager.fileExists(this, day, StorageManager.INDEX_FILE)) {
            Toast.makeText(this, "index.jsonl이 없습니다", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Uri uri = StorageManager.shareableUri(this, day, StorageManager.INDEX_FILE);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(send, day + " index.jsonl 공유"));
        } catch (Exception e) {
            Toast.makeText(this, "공유할 수 없습니다: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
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
