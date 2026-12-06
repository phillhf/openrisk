package io.github.phillhf.openrisk;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.TextView;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** Startet den OpenRisk-Server im Gerät (Python) und zeigt die Oberfläche in einer WebView. */
public class MainActivity extends Activity {
    private static final String TAG = "OpenRisk";
    private static final int PORT = 8642;
    private static boolean serverStarted = false;
    private WebView web;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        status = new TextView(this);
        status.setText("OpenRisk startet …");
        status.setPadding(48, 96, 48, 48);
        setContentView(status);
        new Thread(this::boot, "openrisk-boot").start();
    }

    private void boot() {
        try {
            File appDir = new File(getFilesDir(), "app");
            copyAssets(appDir);
            synchronized (MainActivity.class) {
                if (!serverStarted) {
                    serverStarted = true;
                    if (!Python.isStarted()) Python.start(new AndroidPlatform(this));
                    final String dir = appDir.getAbsolutePath();
                    new Thread(() -> {
                        try {
                            Python.getInstance().getModule("openrisk.android_main").callAttr("start", dir, PORT);
                        } catch (Throwable t) {
                            Log.e(TAG, "Server beendet", t);
                        }
                    }, "openrisk-server").start();
                }
            }
            for (int i = 0; i < 240 && !portOpen(); i++) Thread.sleep(250);
            if (!portOpen()) throw new IOException("Server antwortet nicht");
            runOnUiThread(this::showWeb);
        } catch (Throwable t) {
            Log.e(TAG, "Start fehlgeschlagen", t);
            runOnUiThread(() -> status.setText("Start fehlgeschlagen:\n" + t));
        }
    }

    private boolean portOpen() {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", PORT), 300);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void showWeb() {
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient());
        setContentView(web);
        web.loadUrl("http://127.0.0.1:" + PORT + "/");
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    /** Oberfläche (web/) und Werkzeuge (tools/) aus der APK in den App-Ordner kopieren, wenn die Version wechselt.
     *  Daten (data/) bleiben dabei unberührt. */
    private void copyAssets(File appDir) throws IOException {
        String version;
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime + "";
        } catch (Exception e) {
            version = "0";
        }
        // Grundausstattung der Daten nur anlegen, wenn sie fehlt (nie vorhandene Daten überschreiben)
        File geo = new File(appDir, "data/geo");
        String[] seeds = getAssets().list("seed/geo");
        if (seeds != null) {
            geo.mkdirs();
            for (String name : seeds) {
                File target = new File(geo, name);
                if (!target.exists()) copyTree("seed/geo/" + name, target);
            }
        }
        File stamp = new File(appDir, ".stand");
        if (stamp.exists() && version.equals(read(stamp))) return;
        for (String dir : new String[] {"web", "tools"}) {
            deleteTree(new File(appDir, dir));
            copyTree(dir, new File(appDir, dir));
        }
        try (OutputStream out = new FileOutputStream(stamp)) {
            out.write(version.getBytes());
        }
    }

    private String read(File f) throws IOException {
        try (InputStream in = new java.io.FileInputStream(f)) {
            return new String(in.readAllBytes());
        }
    }

    private void copyTree(String asset, File target) throws IOException {
        String[] children = getAssets().list(asset);
        if (children != null && children.length > 0) {
            target.mkdirs();
            for (String child : children) copyTree(asset + "/" + child, new File(target, child));
        } else {
            target.getParentFile().mkdirs();
            try (InputStream in = getAssets().open(asset); OutputStream out = new FileOutputStream(target)) {
                in.transferTo(out);
            }
        }
    }

    private void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
