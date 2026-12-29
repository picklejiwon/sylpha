package com.jeongwon.sylpha;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.RemoteViews;
import android.widget.Toast;

/**
 * 홈 화면 2×1 위젯 (v0.2.2, 시안 A — 은은한 버전).
 *
 * - 왼쪽: 민트 바람결 아이콘 · 가운데: 상태 점 + "활성"/"대기" + "오늘 X시간 X분" · 오른쪽: 원형 전원 버튼
 * - 위젯 본문을 누르면 MainActivity, 전원 버튼을 누르면 RecorderService 시작/중지(브로드캐스트 경유).
 * - RecorderService의 상태 변화(시작·정지·일시정지·재개·통화 대기·자정 넘김)와 부팅 수신 시 갱신하고,
 *   실행 중에는 알림 ticker가 문구가 바뀔 때마다 갱신한다.
 * - 위젯에는 "녹음"·"REC" 같은 단어를 쓰지 않는다.
 */
public class SylphaWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_TOGGLE = "com.jeongwon.sylpha.widget.ACTION_TOGGLE";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) return;
        for (int id : appWidgetIds) {
            try {
                updateWidget(context, appWidgetManager, id);
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        if (context == null || appWidgetManager == null) return;
        try {
            updateWidget(context, appWidgetManager, appWidgetId);
        } catch (Exception ignored) {}
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context != null && intent != null && ACTION_TOGGLE.equals(intent.getAction())) {
            handleToggle(context);
            return;
        }
        super.onReceive(context, intent);
    }

    /** 전원 버튼: 실행 중이면 중지, 아니면(권한이 있으면) 포그라운드 서비스로 시작. */
    private void handleToggle(Context ctx) {
        Context app = ctx.getApplicationContext();
        if (RecorderStatus.running) {
            Intent i = new Intent(app, RecorderService.class);
            i.setAction(RecorderService.ACTION_STOP);
            app.startService(i);
        } else if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // 위젯에서는 런타임 권한 창을 띄울 수 없으므로 앱을 열어 권한을 받게 한다.
            Intent i = new Intent(app, MainActivity.class);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            app.startActivity(i);
            Toast.makeText(app, "마이크 권한을 허용한 뒤 다시 눌러 주세요", Toast.LENGTH_LONG).show();
        } else {
            Intent i = new Intent(app, RecorderService.class);
            i.setAction(RecorderService.ACTION_START);
            app.startForegroundService(i);
        }
        refreshWidget(app);
    }

    /** 모든 등록된 Sylpha 위젯을 현재 상태로 다시 그린다. 위젯이 없으면 아무것도 하지 않는다. */
    public static void refreshWidget(Context ctx) {
        if (ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            AppWidgetManager mgr = AppWidgetManager.getInstance(app);
            if (mgr == null) return;
            int[] ids = mgr.getAppWidgetIds(new ComponentName(app, SylphaWidgetProvider.class));
            if (ids == null || ids.length == 0) return;
            for (int id : ids) {
                updateWidget(app, mgr, id);
            }
        } catch (Exception ignored) {}
    }

    private static void updateWidget(Context ctx, AppWidgetManager mgr, int widgetId) {
        int state = RecorderStatus.running ? RecorderStatus.state : RecorderStatus.STATE_STOPPED;
        boolean active = StatusText.isActive(state);

        long now = System.currentTimeMillis();
        String today = Formats.dayKey(now);
        long speechMs;
        long silenceMs;
        long bytes;
        if (RecorderStatus.running && today.equals(RecorderStatus.todayDay)) {
            // v0.2.5: 저장 완료분 + 지금 진행 중인 말소리·무음 구간의 오늘 몫까지 반영
            speechMs = RecorderStatus.todaySpeechLiveMs(RecorderStatus.todaySpeechMs, now);
            silenceMs = RecorderStatus.todaySilenceLiveMs(RecorderStatus.todaySilenceMs, now);
            bytes = RecorderStatus.todayBytes;
        } else {
            try {
                StorageManager.DayStats ds = StorageManager.dayStats(ctx, today);
                speechMs = ds.speechMs;
                silenceMs = ds.silenceMs;
                bytes = ds.totalBytes;
            } catch (Exception e) {
                speechMs = 0L;
                silenceMs = 0L;
                bytes = 0L;
            }
        }

        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_sylpha);
        rv.setImageViewResource(R.id.widget_dot,
                active ? R.drawable.widget_dot_on : R.drawable.widget_dot_off);
        rv.setTextViewText(R.id.widget_state, StatusText.widgetLabel(state));
        rv.setTextColor(R.id.widget_state, active ? 0xFFF2F7F5 : 0xFFA3B0B2);
        rv.setTextViewText(R.id.widget_today,
                StatusText.widgetSummary(speechMs + silenceMs, speechMs, bytes));
        rv.setTextColor(R.id.widget_today, active ? 0xFF9FB0AE : 0xFF7F8C8F);
        rv.setImageViewResource(R.id.widget_power,
                active ? R.drawable.ic_widget_power_on : R.drawable.ic_widget_power_off);
        rv.setInt(R.id.widget_power, "setBackgroundResource",
                active ? R.drawable.widget_bg_power_on : R.drawable.widget_bg_power_off);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(ctx, 101, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_root, openPi);

        Intent toggle = new Intent(ctx, SylphaWidgetProvider.class);
        toggle.setAction(ACTION_TOGGLE);
        PendingIntent togglePi = PendingIntent.getBroadcast(ctx, 102, toggle,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_power, togglePi);

        mgr.updateAppWidget(widgetId, rv);
    }
}
