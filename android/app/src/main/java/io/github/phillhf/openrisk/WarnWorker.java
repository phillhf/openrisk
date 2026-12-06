package io.github.phillhf.openrisk;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;

/** Hintergrundjob (etwa alle 15 Minuten): neue Warnungen von NINA/KATWARN und vom DWD als Benachrichtigung. */
public class WarnWorker extends Worker {
    static final String CHANNEL = "warnungen";

    public WarnWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        try {
            synchronized (MainActivity.class) {
                if (!Python.isStarted()) Python.start(new AndroidPlatform(ctx));
            }
            String dir = new File(ctx.getFilesDir(), "app").getAbsolutePath();
            String json = Python.getInstance().getModule("openrisk.android_main")
                    .callAttr("check_warnings", dir).toString();
            JSONArray list = new JSONArray(json);
            for (int i = 0; i < list.length(); i++) {
                JSONObject w = list.getJSONObject(i);
                notify(ctx, w.getString("id").hashCode(), w.getString("title"), w.optString("text"));
            }
            return Result.success();
        } catch (Throwable t) {
            Log.e("OpenRisk", "Warnungen prüfen fehlgeschlagen", t);
            return Result.retry();
        }
    }

    static void notify(Context ctx, int id, String title, String text) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Warnungen", NotificationManager.IMPORTANCE_HIGH));
        }
        PendingIntent open = PendingIntent.getActivity(ctx, 0, new Intent(ctx, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(id, new NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title).setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build());
    }
}
