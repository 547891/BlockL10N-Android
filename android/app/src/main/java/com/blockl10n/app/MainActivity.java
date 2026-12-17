package com.blockl10n.app;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.method.ScrollingMovementMethod;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 译方块 BLOCKL10N 安卓外壳。
 *
 * 应用进程内用 Chaquopy 启动 FastAPI 本地服务（127.0.0.1:8765），
 * 再用 WebView 承载现有网页界面，因此桌面版与手机版共用同一套后端与前端。
 */
public class MainActivity extends Activity {

    private static final String TAG = "BlockL10N";
    /** 首选端口；被占用时 Python 侧会自动顺延，真实端口由 start() 返回。 */
    private static final int PORT = 8765;
    private static final String ASSET_ROOT = "blockl10n";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_STORAGE = 1002;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicBoolean engineStarting = new AtomicBoolean(false);

    private FrameLayout root;
    private WebView web;
    private LinearLayout splash;
    private TextView splashStatus;
    private TextView splashError;
    private Button splashRetry;
    private ProgressBar splashSpinner;

    private ValueCallback<Uri[]> fileCallback;
    private String pendingDownloadUrl;
    private String pendingDownloadName;
    private String pendingDownloadMime;
    private String pendingDownloadAgent;

    private volatile String engineError;
    private volatile int enginePort;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("blockl10n", MODE_PRIVATE);
        buildUi();
        startEngineService();
        startEngine();
    }

    // ---------------------------------------------------------------- UI

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0B0D08"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0B0D08"));
        web.setVisibility(View.INVISIBLE);
        configureWebView(web);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        splash = new LinearLayout(this);
        splash.setOrientation(LinearLayout.VERTICAL);
        splash.setGravity(Gravity.CENTER_HORIZONTAL);
        splash.setPadding(dp(32), dp(72), dp(32), dp(32));
        splash.setBackgroundColor(Color.parseColor("#0B0D08"));

        TextView title = new TextView(this);
        title.setText("译方块");
        title.setTextColor(Color.parseColor("#E0A83C"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        splash.addView(title, wrap());

        TextView sub = new TextView(this);
        sub.setText("BLOCKL10N  ·  MINECRAFT 汉化工作台");
        sub.setTextColor(Color.parseColor("#6E7A5E"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        sub.setLetterSpacing(0.16f);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = wrap();
        subLp.topMargin = dp(8);
        splash.addView(sub, subLp);

        splashSpinner = new ProgressBar(this);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        spLp.topMargin = dp(36);
        splash.addView(splashSpinner, spLp);

        splashStatus = new TextView(this);
        splashStatus.setText("正在启动本地引擎…");
        splashStatus.setTextColor(Color.parseColor("#A9B39A"));
        splashStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        splashStatus.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = wrap();
        stLp.topMargin = dp(20);
        splash.addView(splashStatus, stLp);

        splashError = new TextView(this);
        splashError.setVisibility(View.GONE);
        splashError.setTextColor(Color.parseColor("#D98A6A"));
        splashError.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        splashError.setTypeface(Typeface.MONOSPACE);
        splashError.setMovementMethod(new ScrollingMovementMethod());
        splashError.setGravity(Gravity.START);
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        erLp.topMargin = dp(18);
        splash.addView(splashError, erLp);

        splashRetry = new Button(this);
        splashRetry.setText("重新启动");
        splashRetry.setVisibility(View.GONE);
        splashRetry.setOnClickListener(v -> retryEngine());
        LinearLayout.LayoutParams rtLp = wrap();
        rtLp.topMargin = dp(16);
        splash.addView(splashRetry, rtLp);

        root.addView(splash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(root);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void toast(String message) {
        ui.post(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
    }

    private void startEngineService() {
        try {
            Intent intent = new Intent(this, EngineService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Throwable t) {
            Log.w(TAG, "foreground service unavailable", t);
        }
    }

    // ---------------------------------------------------------------- engine

    /**
     * 拉起本地引擎。Python 侧是进程级单例：重复调用只会返回已有端口，
     * 不会再 bind 一次 8765（那正是之前 Errno 98 的来源）。
     */
    private void startEngine() {
        if (!engineStarting.compareAndSet(false, true)) {
            return;
        }
        new Thread(() -> {
            int port;
            try {
                File appDir = new File(getFilesDir(), "app");
                File dataDir = new File(getFilesDir(), "data");
                File cacheDir = getCacheDir();
                dataDir.mkdirs();
                cacheDir.mkdirs();

                int versionCode = getPackageManager()
                        .getPackageInfo(getPackageName(), 0).versionCode;
                File stamp = new File(appDir, ".version");
                boolean fresh = !stamp.exists()
                        || !String.valueOf(versionCode).equals(readSmallFile(stamp));
                if (fresh) {
                    deleteRecursively(appDir);
                    appDir.mkdirs();
                    copyAssetDir(ASSET_ROOT, appDir);
                    writeSmallFile(stamp, String.valueOf(versionCode));
                }

                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(getApplicationContext()));
                }

                ui.post(() -> splashStatus.setText("正在加载翻译引擎…"));
                PyObject result = Python.getInstance().getModule("boot").callAttr(
                        "start",
                        appDir.getAbsolutePath(),
                        dataDir.getAbsolutePath(),
                        cacheDir.getAbsolutePath(),
                        PORT);
                port = toPort(result, PORT);
                enginePort = port;
            } catch (Throwable t) {
                Log.e(TAG, "engine failed", t);
                String detail = Log.getStackTraceString(t);
                File errFile = new File(new File(getFilesDir(), "data"), "last_error.txt");
                if (errFile.exists()) {
                    String saved = readSmallFile(errFile);
                    if (saved != null && !saved.trim().isEmpty()) {
                        detail = saved;
                    }
                }
                engineError = detail;
                engineStarting.set(false);
                ui.post(this::showError);
                return;
            }
            engineStarting.set(false);
            final int readyPort = port;
            ui.post(() -> onEngineReady(readyPort));
        }, "blockl10n-engine").start();
    }

    private static int toPort(PyObject value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            Integer port = value.toJava(Integer.class);
            if (port != null && port > 0) {
                return port;
            }
        } catch (Throwable ignored) {
            // 退回字符串解析
        }
        try {
            int port = Integer.parseInt(String.valueOf(value).trim());
            return port > 0 ? port : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private void retryEngine() {
        if (engineStarting.get()) {
            toast("引擎正在启动，请稍候…");
            return;
        }
        engineError = null;
        splashError.setVisibility(View.GONE);
        splashRetry.setVisibility(View.GONE);
        splashSpinner.setVisibility(View.VISIBLE);
        splashStatus.setText("正在重新启动本地引擎…");
        startEngine();
    }

    private void onEngineReady(int port) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String url = "http://127.0.0.1:" + (port > 0 ? port : PORT) + "/";
        web.loadUrl(url);
        web.setVisibility(View.VISIBLE);
        splash.setVisibility(View.GONE);
        // 版本升级后 Python 侧会留一份自动备份，这里再往「下载」复制一份，
        // 万一以后要卸载重装，也能从这个 zip 里把数据导回来。
        new Thread(this::exportLatestBackup, "blockl10n-backup").start();
    }

    /** 把最新的自动备份复制到「下载/BlockL10N」，卸载重装也找得回来。 */
    private void exportLatestBackup() {
        try {
            File dir = new File(new File(getFilesDir(), "data"), "backups");
            File[] files = dir.listFiles((d, n) -> n.startsWith("blockl10n-") && n.endsWith(".zip"));
            if (files == null || files.length == 0) {
                return;
            }
            File latest = files[0];
            for (File f : files) {
                if (f.lastModified() > latest.lastModified()) {
                    latest = f;
                }
            }
            if (latest.getName().equals(prefs.getString("exported_backup", ""))) {
                return;
            }

            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                    .format(new java.util.Date(latest.lastModified()));
            String name = "BlockL10N-backup-" + stamp + ".zip";
            boolean ok;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/BlockL10N");
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    return;
                }
                try (InputStream in = new FileInputStream(latest);
                     OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        return;
                    }
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                ok = true;
            } else {
                if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    return;
                }
                File dest = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "BlockL10N");
                if (!dest.exists() && !dest.mkdirs()) {
                    return;
                }
                try (InputStream in = new FileInputStream(latest);
                     OutputStream out = new FileOutputStream(new File(dest, name))) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                ok = true;
            }

            if (ok) {
                prefs.edit().putString("exported_backup", latest.getName()).apply();
                toast("已自动备份到 下载/BlockL10N");
            }
        } catch (Throwable t) {
            Log.w(TAG, "export backup failed", t);
        }
    }

    private void showError() {
        if (splash.getVisibility() != View.VISIBLE) {
            splash.setVisibility(View.VISIBLE);
        }
        splashSpinner.setVisibility(View.GONE);
        splashStatus.setText("本地引擎启动失败");
        splashError.setVisibility(View.VISIBLE);
        splashError.setText(engineError == null ? "未知错误" : engineError);
        splashRetry.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------------- assets

    private void copyAssetDir(String assetPath, File dest) throws IOException {
        AssetManager am = getAssets();
        String[] children = am.list(assetPath);
        if (children == null || children.length == 0) {
            dest.getParentFile().mkdirs();
            try (InputStream in = am.open(assetPath);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return;
        }
        if (!dest.exists() && !dest.mkdirs()) {
            throw new IOException("无法创建目录：" + dest);
        }
        for (String child : children) {
            copyAssetDir(assetPath + "/" + child, new File(dest, child));
        }
    }

    private static void deleteRecursively(File target) {
        if (target == null || !target.exists()) {
            return;
        }
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        target.delete();
    }

    private static String readSmallFile(File file) {
        if (!file.exists()) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(file.length(), 512 * 1024)];
            int read = in.read(buffer);
            return read > 0 ? new String(buffer, 0, read, "UTF-8") : "";
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeSmallFile(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
        } catch (IOException ignored) {
        }
    }

    // ---------------------------------------------------------------- webview

    private void configureWebView(WebView view) {
        WebSettings s = view.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        // 本地引擎随 APK 更新，禁用 WebView 缓存，避免升级后仍加载旧版 JS/CSS
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            s.setForceDark(WebSettings.FORCE_DARK_ON);
        }

        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true);

        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView wv, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme();
                if (scheme.startsWith("http")) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView wv, String url) {
                if (splash.getVisibility() == View.VISIBLE) {
                    splash.setVisibility(View.GONE);
                }
            }

            @Override
            public void onReceivedError(WebView wv, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    engineError = "页面加载失败：" + error.getDescription();
                    showError();
                }
            }
        });

        view.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(intent, "选择文件"), REQ_FILE_CHOOSER);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    toast("没有可用的文件选择器");
                    return false;
                }
            }
        });

        view.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
            if (name == null || name.isEmpty()) {
                name = "blockl10n-output.zip";
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingDownloadUrl = url;
                pendingDownloadName = name;
                pendingDownloadMime = mimeType;
                pendingDownloadAgent = userAgent;
                requestPermissions(
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
                return;
            }
            if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
                // 本地服务：应用内直连下载，文件名取自响应头，不再让系统 DownloadManager
                // 在拿不到 Content-Disposition 时把名字猜成 download.bin
                downloadLocally(url, userAgent, null);
                return;
            }
            enqueueDownload(url, name, mimeType, userAgent);
        });

        // JS 桥：网页点「下载」时把地址与文件名直接交给原生，彻底绕开
        // WebView 下载监听拿不到 Content-Disposition、文件名被猜成 download.bin 的问题
        view.addJavascriptInterface(new WebBridge(), "BlockL10N");
    }

    private class WebBridge {
        @JavascriptInterface
        public void saveFile(String path, String name) {
            final String url = resolveUrl(path);
            if (url == null) {
                toast("下载地址无效");
                return;
            }
            String safe = name == null || name.trim().isEmpty() ? null : name.trim();
            if (safe != null) {
                safe = safe.replaceAll("[\\\\/:*?\"<>|]", "_");
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingDownloadUrl = url;
                pendingDownloadName = safe != null ? safe : "blockl10n-output.zip";
                pendingDownloadMime = "application/octet-stream";
                pendingDownloadAgent = null;
                requestPermissions(
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
                return;
            }
            downloadLocally(url, null, safe);
        }
    }

    /** 把网页里的相对地址解析成本地服务的绝对地址。 */
    private String resolveUrl(String path) {
        if (path == null || path.trim().isEmpty()) {
            return null;
        }
        String p = path.trim();
        if (p.startsWith("http://") || p.startsWith("https://")) {
            return p;
        }
        String base = "http://127.0.0.1:" + (enginePort > 0 ? enginePort : PORT) + "/";
        return base + (p.startsWith("/") ? p.substring(1) : p);
    }

    /** 解析 Content-Disposition 里的文件名（兼容 filename*=UTF-8'' 与 filename=）。 */
    private static String filenameFromDisposition(String disp) {
        if (disp == null || disp.isEmpty()) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("filename\\*=(?:UTF-8|utf-8)''([^;]+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(disp);
        if (m.find()) {
            try {
                String dec = java.net.URLDecoder.decode(m.group(1).trim(), "UTF-8");
                if (!dec.isEmpty()) {
                    return dec;
                }
            } catch (Exception ignored) {
            }
        }
        m = java.util.regex.Pattern.compile("filename=\"?([^\";]+)\"?").matcher(disp);
        if (m.find()) {
            String v = m.group(1).trim();
            return v.isEmpty() ? null : v;
        }
        return null;
    }

    /** 应用内直连本地服务下载：先下到缓存，成功后写入「下载/BlockL10N」；失败自动回退系统下载通道。 */
    private void downloadLocally(String url, String userAgent, String fallbackName) {
        ui.post(() -> toast("开始下载…"));
        new Thread(() -> {
            String name = null;
            String mime = "application/octet-stream";
            String err = null;
            Uri saved = null;
            long size = 0;
            File tmp = null;
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(true);
                if (userAgent != null && !userAgent.isEmpty()) {
                    conn.setRequestProperty("User-Agent", userAgent);
                }
                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                String disp = conn.getHeaderField("Content-Disposition");
                String ctype = conn.getContentType();
                if (ctype != null && !ctype.isEmpty()) {
                    mime = ctype;
                }
                name = filenameFromDisposition(disp);
                if (name == null || name.isEmpty()) {
                    name = fallbackName;
                }
                if (name == null || name.isEmpty()) {
                    name = URLUtil.guessFileName(url, disp, mime);
                }
                if (name == null || name.isEmpty()) {
                    name = "blockl10n-output.zip";
                }
                name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
                tmp = File.createTempFile("b10n-dl", null, getCacheDir());
                try (InputStream in = conn.getInputStream();
                     OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buffer = new byte[64 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                saved = saveToDownloads(tmp, name, mime);
                size = tmp.length();
            } catch (Throwable t) {
                err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                Log.w(TAG, "in-app download failed, fallback to DownloadManager: " + url, t);
            } finally {
                if (tmp != null && tmp.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                }
            }
            if (err != null) {
                // 回退：交给系统 DownloadManager。地址里带了真实文件名，就算这层
                // 也拿不到头，名字至少是对的扩展名
                String fb = fallbackName != null ? fallbackName
                        : URLUtil.guessFileName(url, null, mime);
                final String fbName = fb == null || fb.isEmpty() ? "blockl10n-output.zip" : fb;
                final String ferr = err;
                final String fmime = mime;
                Log.i(TAG, "fallback download via DownloadManager as " + fbName);
                ui.post(() -> {
                    toast("应用内下载失败（" + ferr + "），已改用系统下载");
                    enqueueDownload(url, fbName, fmime, userAgent);
                });
                return;
            }
            final String fname = name;
            final Uri fsaved = saved;
            final String fmime2 = mime;
            final long fsize = size;
            final String ferr2 = err;
            ui.post(() -> {
                if (fsaved != null && fname != null) {
                    toast("已保存到 内部存储/Download/" + fname);
                    showSavedDialog(fname, fsaved, fmime2, fsize);
                } else {
                    toast("下载失败：" + (ferr2 != null ? ferr2 : "未知错误"));
                }
            });
        }, "b10n-download").start();
    }

    /** 把缓存文件写入公共「下载」目录根（Q+ 走 MediaStore），返回可用于打开/分享的 Uri。 */
    private Uri saveToDownloads(File src, String name, String mime) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) {
                throw new IOException("无法创建下载条目");
            }
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    throw new IOException("输出流不可用");
                }
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return uri;
        } else {
            File dest = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS);
            if (!dest.exists() && !dest.mkdirs()) {
                throw new IOException("无法创建下载目录");
            }
            File target = new File(dest, name);
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
            return Uri.fromFile(target);
        }
    }

    /** 下载完成后弹窗：写明完整路径，并提供「打开 / 分享 / 打开下载目录」，不用再去文件管理器里翻。 */
    private void showSavedDialog(String name, Uri uri, String mime, long size) {
        if (isFinishing() || web == null) {
            return;
        }
        String path = "内部存储/Download/" + name
                + (size > 0 ? String.format("\n大小：%.1f KB", size / 1024.0) : "");
        new android.app.AlertDialog.Builder(this)
                .setTitle("下载完成")
                .setMessage(path + "\n\n文件已直接放在手机「下载」目录里。")
                .setPositiveButton("打开", (d, w) -> openSavedFile(uri, mime, name))
                .setNeutralButton("分享", (d, w) -> shareSavedFile(uri, mime, name))
                .setNegativeButton("打开下载目录", (d, w) -> openDownloadsApp())
                .show();
    }

    /** 用系统查看器打开已保存的文件；没有能打开的 App 时退回下载列表。 */
    private void openSavedFile(Uri uri, String mime, String name) {
        try {
            Intent it = new Intent(Intent.ACTION_VIEW);
            it.setDataAndType(uri, mime == null ? "*/*" : mime);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(it);
        } catch (Exception e) {
            Log.w(TAG, "open saved file failed for " + name, e);
            openDownloadsApp();
        }
    }

    /** 通过系统分享面板把文件发出去（微信/QQ 直接发文件很方便）。 */
    private void shareSavedFile(Uri uri, String mime, String name) {
        try {
            Intent it = new Intent(Intent.ACTION_SEND);
            it.setType(mime == null ? "*/*" : mime);
            it.putExtra(Intent.EXTRA_STREAM, uri);
            it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(it, "分享 " + name));
        } catch (Exception e) {
            Log.w(TAG, "share saved file failed for " + name, e);
            toast("此系统不支持分享，文件在 Download/" + name);
        }
    }

    /** 打开系统「下载」应用（里面能看到 BlockL10N 文件夹与历史下载）。 */
    private void openDownloadsApp() {
        try {
            startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS));
        } catch (Exception e) {
            toast("文件在内部存储的 Download/BlockL10N 文件夹里");
        }
    }

    private void enqueueDownload(String url, String name, String mimeType, String userAgent) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            request.setMimeType(mimeType);
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            request.setTitle(name);
            request.setDescription("译方块输出文件");
            request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            manager.enqueue(request);
            toast("已交给系统下载：" + name + "（完成后通知栏可点查看，文件在「下载」目录）");
        } catch (Exception e) {
            toast("下载失败：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE_CHOOSER) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) {
                        results[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            if (fileCallback != null) {
                fileCallback.onReceiveValue(results);
                fileCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_STORAGE && pendingDownloadUrl != null) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                String url = pendingDownloadUrl;
                if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) {
                    downloadLocally(url, pendingDownloadAgent, pendingDownloadName);
                } else {
                    enqueueDownload(url, pendingDownloadName,
                            pendingDownloadMime, pendingDownloadAgent);
                }
            } else {
                toast("未授予存储权限，无法保存到“下载”目录");
            }
            pendingDownloadUrl = null;
            pendingDownloadName = null;
            pendingDownloadMime = null;
            pendingDownloadAgent = null;
        }
    }

    // ---------------------------------------------------------------- lifecycle

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (isFinishing()) {
            try {
                stopService(new Intent(this, EngineService.class));
            } catch (Throwable ignored) {
            }
        }
        if (web != null) {
            root.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
