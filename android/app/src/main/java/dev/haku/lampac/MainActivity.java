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
import android.view.View;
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
    private static final String TV_NAV_SCRIPT =
            "(function(){"
            + "if(window.__lampacTvNavInstalled)return;window.__lampacTvNavInstalled=true;"
            + "var style=document.createElement('style');"
            + "style.textContent=':focus{outline:3px solid #6ff5d3!important;outline-offset:3px!important;}"
            + "button:focus,a:focus,[role=button]:focus{box-shadow:0 0 0 3px rgba(111,245,211,.28)!important;}';"
            + "document.documentElement.appendChild(style);"
            + "function items(){return Array.prototype.slice.call(document.querySelectorAll('a[href],button,input:not([type=hidden]),select,textarea,[role=button],[tabindex]:not([tabindex=\"-1\"])'))"
            + ".filter(function(el){var r=el.getBoundingClientRect(),s=getComputedStyle(el);return !el.disabled&&s.visibility!=='hidden'&&s.display!=='none'&&r.width>0&&r.height>0;});}"
            + "function editable(el){return el&&(el.tagName==='INPUT'||el.tagName==='TEXTAREA'||el.isContentEditable);}"
            + "function move(dir){var list=items(),cur=document.activeElement;if(!list.length)return;"
            + "if(list.indexOf(cur)<0){list[0].focus();list[0].scrollIntoView({block:'nearest',inline:'nearest'});return;}"
            + "var a=cur.getBoundingClientRect(),ax=a.left+a.width/2,ay=a.top+a.height/2,best=null,bestScore=Infinity;"
            + "list.forEach(function(el){if(el===cur)return;var r=el.getBoundingClientRect(),dx=r.left+r.width/2-ax,dy=r.top+r.height/2-ay;"
            + "var primary=dir==='ArrowRight'?dx:dir==='ArrowLeft'?-dx:dir==='ArrowDown'?dy:-dy;"
            + "if(primary<=2)return;var secondary=dir==='ArrowLeft'||dir==='ArrowRight'?Math.abs(dy):Math.abs(dx);"
            + "var score=primary*1000+secondary*4;if(score<bestScore){bestScore=score;best=el;}});"
            + "if(!best){var i=list.indexOf(cur);best=list[(i+(dir==='ArrowLeft'||dir==='ArrowUp'?-1:1)+list.length)%list.length];}"
            + "best.focus();best.scrollIntoView({block:'nearest',inline:'nearest'});}"
            + "window.__lampacTvHandleKey=function(k){var el=document.activeElement;"
            + "if(k.indexOf('Arrow')===0){if(editable(el))return false;move(k);return true;}"
            + "if((k==='Enter'||k===' ')&&!editable(el)&&el&&el!==document.body){if(typeof el.click==='function')el.click();return true;}return false;};"
            + "document.addEventListener('keydown',function(e){if(window.__lampacTvHandleKey(e.key)){e.preventDefault();e.stopPropagation();}},true);"
            + "setTimeout(function(){if(!document.activeElement||document.activeElement===document.body){var l=items();if(l.length)l[0].focus();}},500);"
            + "})();";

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

    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private android.graphics.drawable.GradientDrawable shape(int color, int stroke) {
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(16));
        if(stroke!=Color.TRANSPARENT)d.setStroke(dp(1),stroke); return d;
    }
    private Button actionButton(String label, boolean primary, Runnable action) {
        Button b=new Button(this); b.setText(label); b.setAllCaps(false); b.setTextSize(16);
        b.setTextColor(primary?Color.rgb(8,25,27):Color.WHITE); b.setPadding(dp(18),dp(12),dp(18),dp(12)); b.setMinHeight(dp(54));
        b.setFocusable(true);
        b.setBackground(shape(primary?Color.rgb(111,245,211):Color.rgb(31,43,58),primary?Color.TRANSPARENT:Color.rgb(57,76,96)));
        b.setOnFocusChangeListener((v, focused) -> {
            b.setBackground(shape(focused?Color.rgb(111,245,211):(primary?Color.rgb(111,245,211):Color.rgb(31,43,58)),
                    focused?Color.WHITE:(primary?Color.TRANSPARENT:Color.rgb(57,76,96))));
            b.setTextColor(focused||primary?Color.rgb(8,25,27):Color.WHITE);
            if (focused) b.post(() -> b.requestRectangleOnScreen(new android.graphics.Rect(0,0,b.getWidth(),b.getHeight()), true));
        });
        b.setOnClickListener(v->action.run()); return b;
    }
    private LinearLayout.LayoutParams fullWidth(){return new LinearLayout.LayoutParams(-1,-2);}
    private void addGap(LinearLayout parent,int h){View v=new View(this);parent.addView(v,new LinearLayout.LayoutParams(1,dp(h)));}
    private void showSetup() {
        web=null; android.widget.ScrollView scroll=new android.widget.ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(Color.rgb(10,15,24)); scroll.setFocusable(false);
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(28),dp(20),dp(28),dp(28));
        scroll.addView(root,new android.widget.ScrollView.LayoutParams(-1,-2));
        LinearLayout top=new LinearLayout(this); top.setOrientation(LinearLayout.HORIZONTAL); top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=new TextView(this); title.setText("Lampac"); title.setTextColor(Color.WHITE); title.setTextSize(30); title.setTypeface(null,android.graphics.Typeface.BOLD);
        top.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        root.addView(top);
        TextView subtitle=new TextView(this); subtitle.setText("Медиасервер прямо на проекторе"); subtitle.setTextColor(Color.rgb(164,178,196)); subtitle.setTextSize(15); subtitle.setPadding(0,dp(2),0,dp(18)); root.addView(subtitle);
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL); card.setPadding(dp(18),dp(14),dp(18),dp(14)); card.setBackground(shape(Color.rgb(22,32,46),Color.rgb(49,68,87)));
        TextView label=new TextView(this); label.setText("СОСТОЯНИЕ СЕРВЕРА"); label.setTextColor(Color.rgb(135,157,180)); label.setTextSize(11); label.setLetterSpacing(0.08f); card.addView(label);
        status=new TextView(this); status.setTextColor(Color.rgb(111,245,211)); status.setTextSize(16); status.setPadding(0,dp(6),0,0); status.setText(prefs.getString("runtime_status","Lampac ещё не установлен")); card.addView(status);
        LinearLayout.LayoutParams cp=fullWidth();cp.bottomMargin=dp(18);root.addView(card,cp);
        TextView local=new TextView(this);local.setText("ЛОКАЛЬНЫЙ СЕРВЕР");local.setTextColor(Color.rgb(135,157,180));local.setTextSize(12);local.setLetterSpacing(0.08f);local.setPadding(0,0,0,dp(10));root.addView(local);
        root.addView(actionButton("Установить и запустить Lampac",true,()->startRuntime(LampacRuntimeService.ACTION_INSTALL_START)),fullWidth());addGap(root,8);
        root.addView(actionButton("Запустить установленный сервер",false,()->startRuntime(LampacRuntimeService.ACTION_START)),fullWidth());addGap(root,8);
        root.addView(actionButton("Остановить сервер",false,()->{Intent i=new Intent(this,LampacRuntimeService.class).setAction(LampacRuntimeService.ACTION_STOP);if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);}),fullWidth());addGap(root,8);
        root.addView(actionButton("Открыть Lampac  ·  127.0.0.1:9118",false,()->openServer(LOCAL_SERVER)),fullWidth());
        TextView remote=new TextView(this);remote.setText("ДРУГОЙ СЕРВЕР В СЕТИ");remote.setTextColor(Color.rgb(135,157,180));remote.setTextSize(12);remote.setLetterSpacing(0.08f);remote.setPadding(0,dp(22),0,dp(8));root.addView(remote);
        address=new EditText(this);address.setSingleLine(true);address.setTextSize(16);address.setTextColor(Color.WHITE);address.setHintTextColor(Color.rgb(130,145,162));address.setHint("http://192.168.1.20:9118");address.setPadding(dp(14),dp(10),dp(14),dp(10));address.setBackground(shape(Color.rgb(22,32,46),Color.rgb(57,76,96)));address.setText(prefs.getString("server",""));
        LinearLayout.LayoutParams ap=fullWidth();ap.height=dp(54);root.addView(address,ap);addGap(root,8);
        TextView hint=new TextView(this);hint.setText("Укажите адрес сервера с http:// или https://");hint.setTextColor(Color.rgb(144,158,176));hint.setTextSize(13);root.addView(hint);addGap(root,8);
        root.addView(actionButton("Подключиться",false,()->{String url=normalize(address.getText().toString().trim());if(url!=null){prefs.edit().putString("server",url).apply();openServer(url);}else{hint.setText("Проверьте адрес: http:// или https:// без пробелов");hint.setTextColor(Color.rgb(255,150,150));}}),fullWidth());
        setContentView(scroll);handler.removeCallbacks(statusRefresh);handler.post(statusRefresh);
        scroll.post(() -> { View first=root.getChildAt(0); for(int i=0;i<root.getChildCount();i++){View child=root.getChildAt(i);if(child.isFocusable()&&child.getVisibility()==View.VISIBLE){child.requestFocus();break;}} });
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
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.evaluateJavascript(TV_NAV_SCRIPT, null);
                view.requestFocus(View.FOCUS_DOWN);
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        android.widget.FrameLayout browser = new android.widget.FrameLayout(this);
        browser.addView(web, new android.widget.FrameLayout.LayoutParams(-1, -1));
        // Full-screen WebView: no overlay controls; navigation is handled by the remote.
        setContentView(browser);
        web.requestFocus(View.FOCUS_DOWN);
        web.loadUrl(base + "/");
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_UP) {
            if (web != null) {
                web.destroy();
                web = null;
            }
            showSetup();
            return true;
        }
        if (web != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            String key = null;
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_UP: key = "ArrowUp"; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: key = "ArrowDown"; break;
                case KeyEvent.KEYCODE_DPAD_LEFT: key = "ArrowLeft"; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: key = "ArrowRight"; break;
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER: key = "Enter"; break;
                default: break;
            }
            if (key != null) {
                web.evaluateJavascript("window.__lampacTvHandleKey && window.__lampacTvHandleKey('" + key + "')", null);
                return true;
            }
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
