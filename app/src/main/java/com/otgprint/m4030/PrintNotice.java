package com.otgprint.m4030;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

/**
 * 인쇄 진행 알림 (이 앱에서 인쇄하든 다른 앱에서 인쇄하든 상단 알림에 작게 표시).
 * 알림의 [중지] 버튼을 누르면 지금 면까지만 보내고 멈춤.
 */
public final class PrintNotice {
    private static final String CHANNEL = "print_progress";
    private static final int ID = 4030;
    static final String ACTION_STOP = "com.otgprint.m4030.STOP_PRINT";
    /** 알림의 [중지]를 눌렀는지 (인쇄 작업이 확인) */
    public static volatile boolean stopRequested;

    private final Context ctx;
    private final NotificationManager nm;
    private final String printer, source;
    private long lastPost;

    public PrintNotice(Context c, String printer, String source) {
        ctx = c.getApplicationContext();
        nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        this.printer = printer == null || printer.isEmpty() ? "프린터" : printer;
        this.source = source;
        stopRequested = false;
        if (nm != null && Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "인쇄 진행", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("인쇄가 얼마나 진행됐는지 보여줘요");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    private boolean allowed() {
        if (nm == null) return false;
        return Build.VERSION.SDK_INT < 33
                || ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
    }

    private Notification.Builder base() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(ctx, CHANNEL) : new Notification.Builder(ctx);
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        Intent open = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        b.setSmallIcon(R.drawable.ic_stat_print)
                .setContentIntent(PendingIntent.getActivity(ctx, 0, open, pf))
                .setColor(0xFF1565C0)
                .setShowWhen(false)
                .setOnlyAlertOnce(true);
        return b;
    }

    /** done = 보낸 면 수, total = 전체 면 수 */
    public void progress(int done, int total) {
        if (!allowed()) return;
        long now = SystemClock.uptimeMillis();
        if (done > 0 && done < total && now - lastPost < 300) return;   // 너무 자주 바꾸지 않게
        lastPost = now;
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent stop = PendingIntent.getBroadcast(ctx, 1,
                new Intent(ctx, StopReceiver.class).setAction(ACTION_STOP), pf);
        String title = stopRequested ? "인쇄를 멈추는 중…" : "🖨 인쇄 중 · " + printer;
        String text = total <= 0 ? "준비 중…"
                : done < total ? (done + 1) + " / " + total + "면 보내는 중" + (source.isEmpty() ? "" : "  ·  " + source)
                : "마무리 중…";
        Notification.Builder b = base()
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setProgress(Math.max(1, total), Math.max(0, done), total <= 0);
        if (!stopRequested) b.addAction(new Notification.Action.Builder(null, "중지", stop).build());
        try { nm.notify(ID, b.build()); } catch (Exception ignored) { }
    }

    /** ok = 끝까지 보냄 / 아니면 message 가 이유 */
    public void finish(boolean ok, String message) {
        if (!allowed()) return;
        Notification.Builder b = base()
                .setContentTitle(ok ? "✓ 인쇄 전송 완료" : "인쇄가 끝나지 않았어요")
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setOngoing(false);
        if (ok && Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(10_000);
        try { nm.notify(ID, b.build()); } catch (Exception ignored) { }
    }

    /** 알림의 [중지] 버튼 */
    public static class StopReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (ACTION_STOP.equals(i.getAction())) stopRequested = true;
        }
    }
}
