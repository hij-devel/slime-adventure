package work.akma.slime;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.content.Intent;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.JavascriptInterface;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

/** 슬라임 어드벤처: https://slime.akma.work 를 전체 화면 WebView 로 여는 래퍼 앱 */
public class MainActivity extends Activity {
    private static final String HOME = "https://slime.akma.work/";
    private static final String HOST = "slime.akma.work";

    private WebView web;
    private long lastBack = 0;
    private boolean failed = false;

    // ---- 앱 자체 업데이트 (서버의 latest.json 확인 -> APK 내려받기 -> 설치) ----
    private static final String UPDATE_JSON =
            "https://raw.githubusercontent.com/hij-devel/slime-adventure/main/android/latest.json";
    private static final String ACTION_INSTALL = "work.akma.slime.INSTALL_RESULT";
    private String pendingApkUrl = null;
    private boolean waitingPermission = false;
    private boolean updating = false;
    private BroadcastReceiver installReceiver;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#2a1f3d"));
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#2a1f3d"));
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setUserAgentString(s.getUserAgentString() + " SlimeAdventureApp/1.2");
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setLongClickable(false);
        web.setOnLongClickListener(v -> true);
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void exit() {
                runOnUiThread(() -> finishAndRemoveTask());
            }
        }, "SlimeApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    failed = true;
                    showOffline();
                }
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (!failed) hideBars();
            }
        });

        if (b != null) {
            web.restoreState(b);
        } else {
            web.loadUrl(HOME);
        }
        registerInstallReceiver();
        new Thread(this::checkForUpdate).start();
    }

    private long versionOf(PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
    }

    private long myVersionCode() {
        try {
            return versionOf(getPackageManager().getPackageInfo(getPackageName(), 0));
        } catch (Exception e) {
            return 0;
        }
    }

    private void checkForUpdate() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(UPDATE_JSON + "?t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return;
            StringBuilder sb = new StringBuilder();
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
            }
            JSONObject j = new JSONObject(sb.toString());
            long latest = j.getLong("versionCode");
            if (latest <= myVersionCode()) return;
            final String name = j.optString("versionName", "");
            final String notes = j.optString("notes", "");
            final String url = j.getString("apk");
            final boolean force = myVersionCode() < j.optLong("minVersionCode", 0);
            runOnUiThread(() -> askUpdate(name, notes, url, force));
        } catch (Exception ignored) {
            // 오프라인이거나 서버 오류면 조용히 넘어가요
        }
    }

    private void askUpdate(String name, String notes, String url, boolean force) {
        if (isFinishing()) return;
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle("새 버전이 있어요 (v" + name + ")")
                .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + "지금 업데이트할까요?")
                .setCancelable(!force)
                .setPositiveButton("업데이트", (dlg, w) -> startUpdate(url));
        if (!force) d.setNegativeButton("나중에", null);
        d.show();
    }

    private void startUpdate(String url) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApkUrl = url;
            waitingPermission = true;
            Toast.makeText(this, "'이 출처의 앱 설치 허용'을 켜고 돌아와 주세요", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        downloadAndInstall(url);
    }

    private void downloadAndInstall(final String url) {
        if (updating) return;
        updating = true;
        Toast.makeText(this, "업데이트를 내려받는 중이에요…", Toast.LENGTH_LONG).show();
        new Thread(() -> {
            try {
                File f = new File(getCacheDir(), "update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url + "?t=" + System.currentTimeMillis()).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setUseCaches(false);
                if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
                if (pi == null || !getPackageName().equals(pi.packageName) || versionOf(pi) <= myVersionCode())
                    throw new Exception("not newer");
                install(f);
            } catch (Exception e) {
                updating = false;
                runOnUiThread(() -> Toast.makeText(this, "업데이트를 받지 못했어요. 잠시 뒤 다시 시도해 주세요", Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void install(File f) throws Exception {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        int id = pi.createSession(sp);
        try (PackageInstaller.Session ses = pi.openSession(id)) {
            try (InputStream in = new java.io.FileInputStream(f); OutputStream out = ses.openWrite("slime", 0, f.length())) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                ses.fsync(out);
            }
            Intent i = new Intent(ACTION_INSTALL).setPackage(getPackageName());
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            ses.commit(PendingIntent.getBroadcast(this, id, i, fl).getIntentSender());
        }
    }

    private void registerInstallReceiver() {
        installReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(confirm);
                    }
                } else if (st != PackageInstaller.STATUS_SUCCESS) {
                    updating = false;
                    Toast.makeText(MainActivity.this, "업데이트 설치가 취소됐어요", Toast.LENGTH_LONG).show();
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION_INSTALL);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(installReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installReceiver, f);
    }

    private void showOffline() {
        String html = "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>"
                + "<body style='margin:0;height:100vh;display:flex;flex-direction:column;align-items:center;justify-content:center;"
                + "background:#2a1f3d;color:#fff;font-family:sans-serif;text-align:center'>"
                + "<div style='font-size:56px'>🟣</div><h2>인터넷에 연결되지 않았어요</h2>"
                + "<p style='opacity:.8'>슬라임 어드벤처는 인터넷이 필요해요.<br>연결을 확인한 뒤 다시 시도해 주세요.</p>"
                + "<button onclick=\"location.href='" + HOME + "'\" style='font-size:20px;padding:12px 28px;border:0;"
                + "border-radius:14px;background:#7be08f;color:#123;font-weight:bold'>다시 시도</button></body></html>";
        web.loadDataWithBaseURL(HOME, html, "text/html", "UTF-8", null);
        failed = false;
    }

    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    @Override
    public void onBackPressed() {
        // 게임 중이면 Esc(일시정지 메뉴), 시작 화면이면 두 번 눌러 종료
        String js = "(function(){var t=document.getElementById('title');"
                + "if(!t||t.classList.contains('show'))return 'exit';"
                + "document.dispatchEvent(new KeyboardEvent('keydown',{code:'Escape',key:'Escape',bubbles:true}));return 'esc';})()";
        web.evaluateJavascript(js, value -> {
            if (value != null && value.contains("esc")) return;
            long now = System.currentTimeMillis();
            if (now - lastBack < 2000) {
                finish();
            } else {
                lastBack = now;
                Toast.makeText(this, "한 번 더 누르면 종료돼요", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.evaluateJavascript("try{window.dispatchEvent(new Event('blur'))}catch(e){}", null);
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        hideBars();
        if (waitingPermission && pendingApkUrl != null) {
            waitingPermission = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) downloadAndInstall(pendingApkUrl);
        }
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(installReceiver); } catch (Exception ignored) { }
        web.destroy();
        super.onDestroy();
    }
}
