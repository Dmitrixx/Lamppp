package dev.haku.lampac;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final String LOCAL_SERVER = "http://127.0.0.1:9118";
    private WebView web;
    private EditText address;
    private TextView status;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable statusRefresh = new Runnable() {
        @Override public void run() {
            if (status != null) {
                String value = prefs.getString("runtime_status", "Lampac ещё не установлен");
                status.setText(value);
                handler.postDelayed(this, 1200);
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        showSetup();
    }

    private void showSetup() {
        web = null;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(42, 24, 42, 24);
        root.setBackgroundColor(Color.rgb(12, 18, 28));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("LAMPAC HAKU");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button exit = new Button(this);
        exit.setText("ВЫЙТИ");
        exit.setOnClickListener(v -> finish());
        topBar.addView(exit, new LinearLayout.LayoutParams(-2, -2));
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        TextView hint = new TextView(this);
        hint.setText("Локальный сервер запускается непосредственно на проекторе");
        hint.setTextColor(Color.LTGRAY);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        root.addView(hint);

        status = new TextView(this);
        status.setTextColor(Color.rgb(111, 245, 211));
        status.setTextSize(16);
        status.setPadding(0, 18, 0, 18);
        status.setText(prefs.getString("runtime_status", "Lampac ещё не установлен"));
        root.addView(status);

        Button install = new Button(this);
        install.setText("УСТАНОВИТЬ И ЗАПУСТИТЬ LAMPAC");
        install.setOnClickListener(v -> startRuntime(LampacRuntimeService.ACTION_INSTALL_START));
        root.addView(install);

        Button start = new Button(this);
        start.setText("ЗАПУСТИТЬ УСТАНОВЛЕННЫЙ СЕРВЕР");
        start.setOnClickListener(v -> startRuntime(LampacRuntimeService.ACTION_START));
        root.addView(start);

        Button stop = new Button(this);
        stop.setText("ОСТАНОВИТЬ LAMPAC");
        stop.setOnClickListener(v -> {
            Intent intent = new Intent(this, LampacRuntimeService.class).setAction(LampacRuntimeService.ACTION_STOP);
            startService(intent);
        });
        root.addView(stop);

        Button openLocal = new Button(this);
        openLocal.setText("ОТКРЫТЬ LAMPA • 127.0.0.1:9118");
        openLocal.setOnClickListener(v -> openServer(LOCAL_SERVER));
        root.addView(openLocal);

        TextView remoteLabel = new TextView(this);
        remoteLabel.setText("Или подключиться к другому серверу:");
        remoteLabel.setTextColor(Color.LTGRAY);
        remoteLabel.setPadding(0, 16, 0, 4);
        root.addView(remoteLabel);

        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextColor(Color.WHITE);
        address.setHintTextColor(Color.GRAY);
        address.setHint("http://192.168.1.20:9118");
        address.setText(prefs.getString("server", ""));
        root.addView(address);

        Button connect = new Button(this);
        connect.setText("ПОДКЛЮЧИТЬСЯ К СЕРВЕРУ В СЕТИ");
        connect.setOnClickListener(v -> {
            String url = normalize(address.getText().toString().trim());
            if (url != null) {
                prefs.edit().putString("server", url).apply();
                openServer(url);
            } else {
                remoteLabel.setText("Введите корректный адрес http:// или https://");
            }
        });
        root.addView(connect);
        setContentView(root);
        handler.removeCallbacks(statusRefresh);
        handler.post(statusRefresh);
    }

    private void startRuntime(String action) {
        Intent intent = new Intent(this, LampacRuntimeService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
        if (status != null) status.setText("Передаём команду встроенному серверу…");
    }

    private String normalize(String value) {
        if (value.isEmpty()) return null;
        if (!value.startsWith("http://") && !value.startsWith("https://")) return null;
        if (value.contains(" ")) return null;
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value;
    }

    private void openServer(String base) {
        handler.removeCallbacks(statusRefresh);
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        setContentView(web);
        web.loadUrl(base + "/");
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP) {
            showSetup();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        if (web != null) {
            web.destroy();
            web = null;
            showSetup();
            return;
        }
        finish();
    }

    @Override protected void onResume() {
        super.onResume();
        if (status != null) handler.post(statusRefresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(statusRefresh);
        super.onPause();
    }
}
