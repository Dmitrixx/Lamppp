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
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String LOCAL_SERVER = "http://127.0.0.1:9118";
    private static final int BG = Color.rgb(10,15,24), PANEL = Color.rgb(22,32,46);
    private WebView web;
    private EditText address;
    private TextView status, pageTitle, pageDescription;
    private LinearLayout content, nav;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String[] sections = {"Главная","Обновления","Источники","Модули","Диагностика","Настройки"};
    private int selectedSection = 0;
    private final Runnable statusRefresh = new Runnable() {
        @Override public void run() {
            if (status != null) {
                status.setText(prefs.getString("runtime_status", "Lampac ещё не установлен"));
                handler.postDelayed(this, 1200);
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        prefs = getSharedPreferences("lampac_haku", MODE_PRIVATE);
        if (prefs.getBoolean("keep_screen_on", true)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showDashboard(0);
        if (prefs.getBoolean("auto_start", false)) startRuntime(LampacRuntimeService.ACTION_START);
    }
    private int dp(float v) { return (int)(v*getResources().getDisplayMetrics().density+0.5f); }
    private android.graphics.drawable.GradientDrawable shape(int color,int stroke) {
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(14)); if(stroke!=Color.TRANSPARENT)d.setStroke(dp(1),stroke); return d;
    }
    private LinearLayout.LayoutParams lp(int w,int h) { return new LinearLayout.LayoutParams(w,h); }
    private void gap(LinearLayout p,int h) { View v=new View(this); p.addView(v,lp(1,dp(h))); }
    private TextView text(String value,int size,int color,boolean bold) {
        TextView t=new TextView(this); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        if(bold)t.setTypeface(null,android.graphics.Typeface.BOLD); return t;
    }
    private Button button(String label,boolean primary,Runnable action) {
        Button b=new Button(this); b.setText(label); b.setAllCaps(false); b.setTextSize(15);
        b.setTextColor(primary?Color.rgb(8,25,27):Color.WHITE); b.setMinHeight(dp(50)); b.setPadding(dp(14),dp(8),dp(14),dp(8));
        b.setFocusable(true); b.setBackground(shape(primary?Color.rgb(111,245,211):Color.rgb(31,43,58),Color.rgb(57,76,96)));
        b.setOnFocusChangeListener((v,focus)->{b.setBackground(shape(focus?Color.rgb(111,245,211):(primary?Color.rgb(111,245,211):Color.rgb(31,43,58)),focus?Color.WHITE:Color.rgb(57,76,96)));b.setTextColor(focus||primary?Color.rgb(8,25,27):Color.WHITE);});
        b.setOnClickListener(v->action.run()); return b;
    }
    private void addButton(String label,boolean primary,Runnable action) {
        content.addView(button(label,primary,action),new LinearLayout.LayoutParams(-1,-2)); gap(content,8);
    }
    private void heading(String title,String description) {
        pageTitle.setText(title); pageDescription.setText(description);
    }
    private void showDashboard(int section) {
        web=null; selectedSection=section;
        ScrollView outer=new ScrollView(this); outer.setFillViewport(true); outer.setBackgroundColor(BG); outer.setFocusable(false);
        LinearLayout shell=new LinearLayout(this); shell.setOrientation(LinearLayout.HORIZONTAL); shell.setPadding(dp(22),dp(18),dp(22),dp(18));
        outer.addView(shell,new ScrollView.LayoutParams(-1,-2));
        nav=new LinearLayout(this); nav.setOrientation(LinearLayout.VERTICAL); nav.setPadding(dp(10),dp(12),dp(10),dp(12)); nav.setBackground(shape(PANEL,Color.rgb(49,68,87)));
        shell.addView(nav,new LinearLayout.LayoutParams(dp(205),-1));
        TextView brand=text("LAMPAC",22,Color.WHITE,true); brand.setPadding(dp(10),dp(8),0,dp(18)); nav.addView(brand);
        for(int i=0;i<sections.length;i++) {
            final int index=i;
            Button item=button((i==section?"●  ":"   ")+sections[i],i==section,()->showDashboard(index));
            item.setGravity(Gravity.CENTER_VERTICAL); item.setTextSize(14);
            LinearLayout.LayoutParams np=lp(-1,dp(48)); np.bottomMargin=dp(5); nav.addView(item,np);
        }
        LinearLayout right=new LinearLayout(this); right.setOrientation(LinearLayout.VERTICAL); right.setPadding(dp(24),dp(12),dp(12),dp(18));
        shell.addView(right,new LinearLayout.LayoutParams(0,-2,1));
        pageTitle=text("",28,Color.WHITE,true); right.addView(pageTitle);
        pageDescription=text("",15,Color.rgb(164,178,196),false); pageDescription.setPadding(0,dp(5),0,dp(18)); right.addView(pageDescription);
        LinearLayout stateCard=new LinearLayout(this); stateCard.setOrientation(LinearLayout.VERTICAL); stateCard.setPadding(dp(16),dp(12),dp(16),dp(12)); stateCard.setBackground(shape(PANEL,Color.rgb(49,68,87)));
        stateCard.addView(text("СОСТОЯНИЕ СЕРВЕРА",11,Color.rgb(135,157,180),true));
        status=text(prefs.getString("runtime_status","Lampac ещё не установлен"),15,Color.rgb(111,245,211),true);
        status.setPadding(0,dp(5),0,0); stateCard.addView(status); LinearLayout.LayoutParams sp=lp(-1,-2);sp.bottomMargin=dp(16);right.addView(stateCard,sp);
        content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL); right.addView(content,lp(-1,-2));
        renderSection(section);
        setContentView(outer);
        handler.removeCallbacks(statusRefresh); handler.post(statusRefresh);
        outer.post(()->{if(nav.getChildCount()>1)nav.getChildAt(1).requestFocus();});
    }
    private void renderSection(int section) {
        switch(section) {
            case 0:
                heading("Главная","Управление медиасервером на проекторе HAKU");
                addButton("Установить и запустить Lampac",true,()->startRuntime(LampacRuntimeService.ACTION_INSTALL_START));
                addButton("Запустить установленный сервер",false,()->startRuntime(LampacRuntimeService.ACTION_START));
                addButton("Остановить сервер",false,()->stopRuntime());
                addButton("Открыть Lampa",true,()->openServer(LOCAL_SERVER));
                content.addView(text("Локальный адрес: 127.0.0.1:9118",13,Color.rgb(164,178,196),false));
                gap(content,18); content.addView(text("ПОДКЛЮЧЕНИЕ К ДРУГОМУ СЕРВЕРУ",12,Color.rgb(135,157,180),true)); gap(content,8);
                address=new EditText(this); address.setSingleLine(true); address.setTextColor(Color.WHITE); address.setHintTextColor(Color.GRAY);
                address.setHint("http://192.168.1.20:9118"); address.setText(prefs.getString("server","")); address.setPadding(dp(12),dp(8),dp(12),dp(8)); address.setBackground(shape(PANEL,Color.rgb(57,76,96)));
                content.addView(address,lp(-1,dp(52))); gap(content,8);
                addButton("Подключиться",false,()->{String url=normalize(address.getText().toString().trim());if(url==null)Toast.makeText(this,"Введите полный адрес http:// или https://",Toast.LENGTH_LONG).show();else{prefs.edit().putString("server",url).apply();openServer(url);}});
                break;
            case 1:
                heading("Обновления","Версии приложения и встроенного медиасервера");
                addButton("Проверить обновления приложения",true,()->openServer("https://github.com/Dmitrixx/Lamppp/releases"));
                addButton("Открыть сборки APK",false,()->openServer("https://github.com/Dmitrixx/Lamppp/actions"));
                addButton("Проверить и обновить Lampac",true,()->{stopRuntime();handler.postDelayed(()->startRuntime(LampacRuntimeService.ACTION_INSTALL_START),2500);});
                content.addView(text("При запуске сервера приложение проверяет официальный релиз Lampac NextGen. Если доступна новая версия, она загружается с проверкой SHA-256 и устанавливается с сохранением init.conf. Для ручной проверки сервер будет перезапущен.",13,Color.rgb(164,178,196),false));
                break;
            case 2:
                heading("Источники","Управление каталогами и провайдерами Lampac");
                addButton("Открыть каталог источников Lampac",true,()->openServer(LOCAL_SERVER));
                content.addView(text("Выбор и настройка источников выполняются в интерфейсе самого Lampac. Здесь открывается локальный сервер без выхода во внешний браузер.",14,Color.rgb(164,178,196),false));
                break;
            case 3:
                heading("Модули","Каталог и доступность модулей медиасервера");
                addButton("Открыть управление модулями Lampac",true,()->openServer(LOCAL_SERVER));
                content.addView(text("Список модулей и их настройки загружаются из установленного Lampac. Отдельное включение и отключение модулей из Android-панели ещё не подключено.",14,Color.rgb(164,178,196),false));
                break;
            case 4:
                heading("Диагностика","Проверка локального HTTP-сервера и состояния приложения");
                addButton("Проверить порт 9118",true,()->probeServer());
                addButton("Открыть локальный адрес",false,()->openServer(LOCAL_SERVER));
                addButton("Остановить сервер",false,()->stopRuntime());
                content.addView(text("Если проверка не проходит, проверьте состояние выше и запустите сервер на вкладке «Главная».",13,Color.rgb(164,178,196),false));
                break;
            case 5:
                heading("Настройки","Поведение приложения на Android TV");
                Switch keep=new Switch(this); keep.setText("Не выключать экран при работе"); keep.setTextColor(Color.WHITE); keep.setTextSize(15);
                keep.setChecked(prefs.getBoolean("keep_screen_on",true)); keep.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("keep_screen_on",on).apply();if(on)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);});
                content.addView(keep); gap(content,14);
                Switch updates=new Switch(this); updates.setText("Автоматически обновлять Lampac при запуске сервера"); updates.setTextColor(Color.WHITE); updates.setTextSize(15); updates.setChecked(prefs.getBoolean("auto_update",true)); updates.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto_update",on).apply()); content.addView(updates); gap(content,14);
                Switch auto=new Switch(this); auto.setText("Запускать сервер при открытии приложения"); auto.setTextColor(Color.WHITE); auto.setTextSize(15);
                auto.setChecked(prefs.getBoolean("auto_start",false)); auto.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto_start",on).apply()); content.addView(auto);
                content.addView(text("Автообновление проверяет официальный релиз при каждом запуске сервера, но не прерывает активный просмотр. Автозапуск сохраняет настройку; запуск при старте Android пока не включён.",13,Color.rgb(164,178,196),false));
                break;
        }
    }
    private void startRuntime(String action) {
        Intent i=new Intent(this,LampacRuntimeService.class).setAction(action);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
        if(status!=null)status.setText("Передаём команду встроенному серверу…");
    }
    private void stopRuntime() {
        Intent i=new Intent(this,LampacRuntimeService.class).setAction(LampacRuntimeService.ACTION_STOP);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
    }
    private void probeServer() {
        if(status!=null)status.setText("Проверяем 127.0.0.1:9118…");
        new Thread(()->{
            HttpURLConnection c=null; String result;
            try { c=(HttpURLConnection)new URL(LOCAL_SERVER+"/version?type=hash").openConnection();c.setConnectTimeout(2500);c.setReadTimeout(2500);int code=c.getResponseCode();result=code>=200&&code<300?"Проверка пройдена • HTTP "+code:"Сервер ответил • HTTP "+code; }
            catch(Exception e){result="Нет ответа на 127.0.0.1:9118 • "+e.getClass().getSimpleName();}
            finally { if(c!=null)c.disconnect(); }
            final String message=result; runOnUiThread(()->{if(status!=null)status.setText(message);prefs.edit().putString("runtime_status",message).apply();});
        }).start();
    }
    private String normalize(String value) {
        if(value.isEmpty()||(!value.startsWith("http://")&&!value.startsWith("https://"))||value.contains(" "))return null;
        while(value.endsWith("/"))value=value.substring(0,value.length()-1);return value;
    }
    private void openServer(String base) {
        handler.removeCallbacks(statusRefresh);
        web=new WebView(this);web.setFocusable(true);web.setFocusableInTouchMode(true);
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);s.setMediaPlaybackRequiresUserGesture(false);s.setLoadWithOverviewMode(true);s.setUseWideViewPort(true);s.setSupportZoom(false);
        web.setWebChromeClient(new WebChromeClient());web.setWebViewClient(new WebViewClient(){@Override public void onPageFinished(WebView v,String url){super.onPageFinished(v,url);v.requestFocus(View.FOCUS_DOWN);}});
        setContentView(web);web.loadUrl(base.endsWith("/")?base:base+"/");
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if(web!=null&&e.getAction()==KeyEvent.ACTION_DOWN&&e.getKeyCode()==KeyEvent.KEYCODE_MENU){web.destroy();web=null;showDashboard(selectedSection);return true;}
        return super.dispatchKeyEvent(e);
    }
    @Override public void onBackPressed() {
        if(web!=null&&web.canGoBack()){web.goBack();return;}
        if(web!=null){web.destroy();web=null;showDashboard(selectedSection);return;}
        if(selectedSection!=0){showDashboard(0);return;} finish();
    }
    @Override protected void onResume(){super.onResume();if(status!=null)handler.post(statusRefresh);}
    @Override protected void onPause(){handler.removeCallbacks(statusRefresh);super.onPause();}
}
