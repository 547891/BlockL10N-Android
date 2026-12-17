package com.blockl10n.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

/**
 * 前台服务：翻译大包可能持续几十分钟，靠它把进程优先级提上去，
 * 避免用户切到后台后系统回收进程导致本地引擎中断。
 */
public class EngineService extends Service {

    private static final String TAG = "BlockL10N";
    private static final String CHANNEL_ID = "blockl10n-engine";
    private static final int NOTIFICATION_ID = 1001;

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            NotificationManager manager =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "本地翻译引擎", NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("保持翻译任务在后台继续运行");
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }

            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            builder.setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("译方块正在运行")
                    .setContentText("本地引擎运行中 · 可切到后台")
                    .setOngoing(true);
            startForeground(NOTIFICATION_ID, builder.build());
        } catch (Throwable t) {
            // 个别 ROM 限制前台服务，失败也不影响主流程
            Log.w(TAG, "startForeground failed", t);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
