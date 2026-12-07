package dev.haku.lampac;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Button;
import android.widget.TextView;
import android.graphics.Color;
import android.view.Gravity;
import android.content.SharedPreferences;
import android.view.WindowManager;

public class MainActivity extends Activity {
    private WebView web;
    private EditText address;
    private SharedPreferences prefs;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        String saved = prefs.getString("server", "");
        if (saved.isEmpty()) showSetup(); else openServer(saved);
    }

    private void showSetup() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 36, 48, 36);
        root.setBackgroundColor(Color.rgb(12, 18, 28));
        TextView title = new TextView(this);
        title.setText("LAMPAC HAKU");
        title.setTextColor(Color.WHITE);
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);
        root.addView(title);
        TextView hint = new TextView(this);
        hint.setText("Введите адрес Lampac-сервера в домашней сети");
        hint.setTextColor(Color.LTGRAY);
        hint.setTextSize(18);
        root.addView(hint);
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextColor(Color.WHITE);
        address.setHintTextColor(Color.GRAY);
        address.setHint("http://192.168.1.20:9118");
        address.setText(savedAddress());
        root.addView(address);
        Button connect = new Button(this);
        connect.setText("ПОДКЛЮЧИТЬСЯ");
        connect.setOnClickListener(v -> {
            String url = normalize(address.getText().toString().trim());
            if (url != null) {
                prefs.edit().putString("server", url).apply();
                openServer(url);
            } else {
                hint.setText("Нужен корректный адрес http:// или https://");
            }
        });
        root.addView(connect);
        setContentView(root);
    }

    private String savedAddress() { return prefs.getString("server", ""); }

    private String normalize(String value) {
        if (value.isEmpty()) return null;
        if (!value.startsWith("http://") && !value.startsWith("https://")) return null;
        if (value.contains(" ")) return null;
        while (value.endsWith("/")) value = value.substring(0, value.length()-1);
        return value;
    }

    private void openServer(String base) {
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient());
        setContentView(web);
        web.loadUrl(base + "/");
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP) {
            showSetup(); return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else showSetup();
    }
}
