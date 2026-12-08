package dev.haku.lampac;

import android.app.Activity;
import android.app.AlertDialog;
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
                addButton("Открыть Lampa APK",true,()->openLampaApp());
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
                heading("Источники","Включение и отключение установленных видеопровайдеров Lampac");
                renderConfigEntries(true);
                break;
            case 3:
                heading("Модули","Управление загрузкой установленных модулей Lampac");
                renderConfigEntries(false);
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
                gap(content,16);
                content.addView(text("ПАРАМЕТРЫ СЕРВЕРА LAMPAC",12,Color.rgb(135,157,180),true));
                addButton("Порт TorrServer: 9085",false,()->editServerPort("TorrServer","tsport",9085));
                gap(content,10);
                content.addView(text("РАСШИРЕННАЯ КОНФИГУРАЦИЯ",12,Color.rgb(135,157,180),true));
                addButton("Открыть редактор init.conf (JSON)",false,()->editRawConfig());
                addButton("Восстановить резервную копию init.conf",false,()->restoreConfigBackup());
                content.addView(text("Редактор предназначен для опытной настройки Lampac. Перед каждым сохранением текущий init.conf копируется в init.conf.android-backup. Некорректный JSON не будет сохранён.",13,Color.rgb(164,178,196),false));
                content.addView(text("Изменение параметров сервера и переключателей модулей записывается в init.conf. Для применения потребуется перезапуск Lampac; текущий просмотр при этом остановится.",13,Color.rgb(164,178,196),false));
                break;
        }
    }

    private void renderConfigEntries(boolean sources) {
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            java.util.List<LampacConfigStore.Entry> entries = store.list(sources);
            if (entries.isEmpty()) {
                content.addView(text("Установленные элементы не найдены. Сначала установите и запустите Lampac.",15,Color.rgb(164,178,196),false));
                return;
            }
            String previous = "";
            for (LampacConfigStore.Entry entry : entries) {
                if (!entry.category.equals(previous)) {
                    previous = entry.category;
                    gap(content,10);
                    content.addView(text(categoryTitle(previous),13,Color.rgb(111,245,211),true));
                    gap(content,4);
                }
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12),dp(5),dp(12),dp(5));
                row.setBackground(shape(PANEL,Color.rgb(49,68,87)));
                TextView name = text(entry.name,15,Color.WHITE,true);
                row.addView(name,new LinearLayout.LayoutParams(0,dp(48),1));
                Switch toggle = new Switch(this);
                toggle.setText(entry.enabled ? "Вкл." : "Выкл.");
                toggle.setTextColor(Color.rgb(164,178,196));
                toggle.setChecked(entry.enabled);
                toggle.setOnCheckedChangeListener((v,on)->{
                    try {
                        store.setEnabled(entry.name,sources,on);
                        toggle.setText(on ? "Вкл." : "Выкл.");
                        prefs.edit().putBoolean("config_restart_pending",true).apply();
                        if(status!=null) status.setText("Конфигурация изменена • нужен перезапуск Lampac");
                    } catch(Exception error) {
                        toggle.setOnCheckedChangeListener(null);
                        toggle.setChecked(!on);
                        Toast.makeText(this,"Не удалось сохранить: "+error.getMessage(),Toast.LENGTH_LONG).show();
                    }
                });
                row.addView(toggle);
                LinearLayout.LayoutParams rp=lp(-1,-2);rp.bottomMargin=dp(5);content.addView(row,rp);
            }
            gap(content,14);
            addButton("Применить изменения • перезапустить Lampac",true,()->confirmRestartForConfig());
            content.addView(text("Настройки сохраняются сразу в init.conf. Перезапуск нужен, чтобы Lampac перечитал список модулей и источников.",13,Color.rgb(164,178,196),false));
        } catch(Exception error) {
            content.addView(text("Не удалось прочитать конфигурацию Lampac: "+error.getMessage(),14,Color.rgb(255,170,120),false));
            addButton("Открыть Lampa",false,()->openServer(LOCAL_SERVER));
        }
    }

    private String categoryTitle(String category) {
        if(category.equals("OnlineRUS"))return "РОССИЙСКИЕ ИСТОЧНИКИ";
        if(category.equals("OnlineENG"))return "АНГЛОЯЗЫЧНЫЕ ИСТОЧНИКИ";
        if(category.equals("OnlinePaid"))return "ПЛАТНЫЕ ИСТОЧНИКИ";
        if(category.equals("OnlineGEO"))return "РЕГИОНАЛЬНЫЕ ИСТОЧНИКИ";
        if(category.equals("OnlineAnime"))return "АНИМЕ";
        return category.toUpperCase(java.util.Locale.ROOT);
    }

    private void confirmRestartForConfig() {
        new AlertDialog.Builder(this)
                .setTitle("Перезапустить Lampac?")
                .setMessage("Текущий просмотр остановится. Сервер перечитает init.conf и запустится с новыми настройками.")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Перезапустить",(dialog,which)->{
                    prefs.edit().putBoolean("config_restart_pending",false).apply();
                    stopRuntime();
                    handler.postDelayed(()->startRuntime(LampacRuntimeService.ACTION_START),1800);
                    showDashboard(selectedSection);
                }).show();
    }

    private void editServerPort(String section,String field,int defaultValue) {
        EditText input=new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        try { input.setText(String.valueOf(new LampacConfigStore(this).getPort(section,field,defaultValue))); }
        catch(Exception ignored) { input.setText(String.valueOf(defaultValue)); }
        new AlertDialog.Builder(this).setTitle("Порт "+(field.equals("port")?"HTTP":"TorrServer"))
                .setView(input).setNegativeButton("Отмена",null)
                .setPositiveButton("Сохранить",(dialog,which)->{
                    try {
                        int value=Integer.parseInt(input.getText().toString().trim());
                        if(value<1024||value>65535)throw new IllegalArgumentException("Допустим порт от 1024 до 65535.");
                        LampacConfigStore store=new LampacConfigStore(this);
                        store.setPort(section,field,value);
                        prefs.edit().putBoolean("config_restart_pending",true).apply();
                        Toast.makeText(this,"Сохранено. Для применения перезапустите Lampac.",Toast.LENGTH_LONG).show();
                    } catch(Exception error) {
                        Toast.makeText(this,"Ошибка: "+error.getMessage(),Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void editRawConfig() {
        final LampacConfigStore store;
        final EditText editor = new EditText(this);
        try {
            store = new LampacConfigStore(this);
            editor.setText(store.readRaw());
        } catch (Exception error) {
            Toast.makeText(this, "Не удалось открыть init.conf: " + error.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        editor.setTextColor(Color.WHITE);
        editor.setHintTextColor(Color.GRAY);
        editor.setTextSize(13);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setMinLines(12);
        editor.setPadding(dp(12),dp(10),dp(12),dp(10));
        editor.setBackground(shape(PANEL,Color.rgb(57,76,96)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(editor);
        new AlertDialog.Builder(this)
                .setTitle("Расширенный редактор init.conf")
                .setMessage("Изменяйте только известные параметры Lampac. Ошибки в конфигурации могут помешать запуску сервера.")
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setNeutralButton("Проверить JSON",(dialog,which)->{
                    try {
                        new org.json.JSONObject(editor.getText().toString());
                        Toast.makeText(this,"JSON корректен. Нажмите «Сохранить» для записи.",Toast.LENGTH_LONG).show();
                    } catch(Exception invalid) {
                        Toast.makeText(this,"Ошибка JSON: "+invalid.getMessage(),Toast.LENGTH_LONG).show();
                    }
                    editRawConfigWithText(editor.getText().toString());
                })
                .setPositiveButton("Сохранить",(dialog,which)->{
                    try {
                        store.saveRaw(editor.getText().toString());
                        prefs.edit().putBoolean("config_restart_pending",true).apply();
                        Toast.makeText(this,"Конфигурация сохранена с резервной копией. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                    } catch(Exception error) {
                        Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void editRawConfigWithText(String value) {
        // Reopen the editor with the user's text intact after the validation action.
        try {
            final LampacConfigStore store = new LampacConfigStore(this);
            EditText editor = new EditText(this);
            editor.setText(value);
            editor.setTextColor(Color.WHITE);
            editor.setTextSize(13);
            editor.setGravity(Gravity.TOP | Gravity.START);
            editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            editor.setTypeface(android.graphics.Typeface.MONOSPACE);
            editor.setMinLines(12);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(editor);
            new AlertDialog.Builder(this).setTitle("Продолжить редактирование init.conf")
                    .setView(scroll).setNegativeButton("Отмена",null)
                    .setPositiveButton("Сохранить",(d,w)->{
                        try { store.saveRaw(editor.getText().toString()); prefs.edit().putBoolean("config_restart_pending",true).apply(); Toast.makeText(this,"Сохранено. Нужен перезапуск Lampac.",Toast.LENGTH_LONG).show(); }
                        catch(Exception e){Toast.makeText(this,"Не сохранено: "+e.getMessage(),Toast.LENGTH_LONG).show();}
                    }).show();
        } catch(Exception e) { Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show(); }
    }

    private void restoreConfigBackup() {
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            if (!store.hasBackup()) {
                Toast.makeText(this,"Резервная копия ещё не создана.",Toast.LENGTH_LONG).show();
                return;
            }
            new AlertDialog.Builder(this).setTitle("Восстановить init.conf?")
                    .setMessage("Текущая конфигурация будет заменена последней резервной копией. Перед восстановлением текущий файл также будет сохранён.")
                    .setNegativeButton("Отмена",null)
                    .setPositiveButton("Восстановить",(dialog,which)->{
                        try {
                            new LampacConfigStore(this).restoreBackup();
                            prefs.edit().putBoolean("config_restart_pending",true).apply();
                            Toast.makeText(this,"Резервная копия восстановлена. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                        } catch(Exception error) { Toast.makeText(this,"Ошибка восстановления: "+error.getMessage(),Toast.LENGTH_LONG).show(); }
                    }).show();
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось проверить резервную копию: "+error.getMessage(),Toast.LENGTH_LONG).show();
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
    private static final String LAMPA_PACKAGE = "top.rootu.lampa";
    private static final String LAMPA_APK_URL = "https://github.com/lampa-app/LAMPA/releases/latest/download/app-lite-release.apk";

    private void openLampaApp() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(LAMPA_PACKAGE);
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                Toast.makeText(this, "Открываем установленную Lampa APK. Сервер Lampac продолжает работать.", Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Exception error) {
            Toast.makeText(this, "Не удалось запустить Lampa APK: " + error.getMessage(), Toast.LENGTH_LONG).show();
        }

        new AlertDialog.Builder(this)
                .setTitle("Приложение Lampa не установлено")
                .setMessage("Установите официальный APK Lampa. После установки кнопка будет открывать отдельное приложение, а не Media Station X. Пока можно открыть веб-версию.")
                .setNegativeButton("Веб-версия", (dialog, which) -> openServer(LOCAL_SERVER))
                .setNeutralButton("Позже", null)
                .setPositiveButton("Скачать APK", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(LAMPA_APK_URL)));
                    } catch (Exception e) {
                        Toast.makeText(this, "Не удалось открыть страницу загрузки APK.", Toast.LENGTH_LONG).show();
                    }
                })
                .show();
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
