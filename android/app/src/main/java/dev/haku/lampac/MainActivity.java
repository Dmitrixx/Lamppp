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
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final String LOCAL_SERVER = "http://127.0.0.1:9118";
    private static final int BG = Color.rgb(7,12,22);
    private static final int PANEL = Color.rgb(15,26,42);
    private static final int SURFACE = Color.rgb(23,37,56);
    private static final int FOCUS_SURFACE = Color.rgb(32,53,77);
    private static final int NAV_SELECTED = Color.rgb(12,62,68);
    private static final int NAV_FOCUSED = Color.rgb(18,91,96);
    private static final int OUTLINE = Color.rgb(48,67,91);
    private static final int ACCENT = Color.rgb(28,211,190);
    private static final int ACCENT_FOCUS = Color.rgb(61,235,211);
    private static final int TEXT_PRIMARY = Color.rgb(242,247,252);
    private static final int TEXT_MUTED = Color.rgb(163,179,198);
    private static final int DANGER_SURFACE = Color.rgb(58,27,38);
    private static final int DANGER_FOCUSED = Color.rgb(111,38,53);
    private static final int DANGER_OUTLINE = Color.rgb(145,61,78);
    private static final int DANGER_TEXT = Color.rgb(255,185,194);
    private WebView web;
    private LampaAndroidBridge lampaBridge;
    private EditText address;
    private TextView status, pageTitle, pageDescription;
    private LinearLayout content, nav;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String[] sections = {"Главная","Обновления","Источники","Торренты","Аккаунты","Модули","Диагностика","Настройки"};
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

    private int dp(float value) {
        return (int)(value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private android.graphics.drawable.GradientDrawable shape(int color, int stroke) {
        return shape(color, stroke, 1, 16);
    }

    private android.graphics.drawable.GradientDrawable shape(int color, int stroke, int strokeWidth, float radius) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT && strokeWidth > 0) drawable.setStroke(dp(strokeWidth), stroke);
        return drawable;
    }

    private LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    private void gap(LinearLayout parent, int height) {
        View spacer = new View(this);
        parent.addView(spacer, lp(1, dp(height)));
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(android.graphics.Typeface.create(
                "sans-serif", bold ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }


    private void styleField(EditText field) {
        field.setTextColor(TEXT_PRIMARY);
        field.setHintTextColor(TEXT_MUTED);
        if (field.getTextSize() < dp(14)) field.setTextSize(15);
        field.setMinHeight(dp(54));
        field.setPadding(dp(14), dp(8), dp(14), dp(8));
        field.setBackground(shape(SURFACE, OUTLINE));
        field.setOnFocusChangeListener((view, focused) ->
                field.setBackground(shape(
                        focused ? FOCUS_SURFACE : SURFACE,
                        focused ? ACCENT_FOCUS : OUTLINE,
                        focused ? 2 : 1,
                        14)));
    }

    private void styleSwitch(Switch toggle) {
        toggle.setTextColor(TEXT_PRIMARY);
        toggle.setTextSize(15);
        toggle.setMinHeight(dp(52));
        toggle.setPadding(dp(8), dp(6), dp(8), dp(6));
        toggle.setFocusable(true);
        toggle.setFocusableInTouchMode(true);
        toggle.setStateListAnimator(null);
        int[][] states = new int[][] {
                new int[] { android.R.attr.state_checked },
                new int[] { -android.R.attr.state_checked }
        };
        toggle.setThumbTintList(new android.content.res.ColorStateList(
                states, new int[] { ACCENT_FOCUS, TEXT_MUTED }));
        toggle.setTrackTintList(new android.content.res.ColorStateList(
                states, new int[] { Color.rgb(14,104,98), OUTLINE }));
        toggle.setOnFocusChangeListener((view, focused) ->
                toggle.setBackground(focused
                        ? shape(FOCUS_SURFACE, ACCENT_FOCUS, 2, 12)
                        : shape(Color.TRANSPARENT, Color.TRANSPARENT, 0, 12)));
    }

    private void styleSpinner(android.widget.Spinner spinner) {
        spinner.setPadding(dp(10), dp(6), dp(10), dp(6));
        spinner.setBackground(shape(SURFACE, OUTLINE, 1, 12));
        spinner.setFocusable(true);
        spinner.setFocusableInTouchMode(true);
        spinner.setOnFocusChangeListener((view, focused) ->
                spinner.setBackground(shape(
                        focused ? FOCUS_SURFACE : SURFACE,
                        focused ? ACCENT_FOCUS : OUTLINE,
                        focused ? 2 : 1,
                        12)));
    }

    private void showStyledDialog(AlertDialog dialog) {
        dialog.show();
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(shape(PANEL, OUTLINE, 1, 18));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.58f;
            window.setAttributes(attributes);
        }

        int titleId = dialog.getContext().getResources()
                .getIdentifier("alertTitle", "id", "android");
        TextView title = titleId != 0 ? dialog.findViewById(titleId) : null;
        if (title != null) {
            title.setTextColor(TEXT_PRIMARY);
            title.setTextSize(19);
            title.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
        }
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) {
            message.setTextColor(TEXT_MUTED);
            message.setTextSize(15);
            message.setLineSpacing(dp(3), 1f);
        }

        int[] buttonIds = {
                AlertDialog.BUTTON_POSITIVE,
                AlertDialog.BUTTON_NEGATIVE,
                AlertDialog.BUTTON_NEUTRAL
        };
        for (int id : buttonIds) {
            Button action = dialog.getButton(id);
            if (action == null) continue;
            boolean primary = id == AlertDialog.BUTTON_POSITIVE;
            action.setAllCaps(false);
            action.setTextSize(14);
            action.setMinHeight(dp(48));
            action.setPadding(dp(14), dp(8), dp(14), dp(8));
            action.setStateListAnimator(null);
            action.setTextColor(primary ? Color.rgb(5,31,32) : TEXT_PRIMARY);
            action.setBackground(shape(primary ? ACCENT : SURFACE,
                    primary ? ACCENT : OUTLINE, 1, 12));
            action.setOnFocusChangeListener((view, focused) ->
                    action.setBackground(shape(
                            primary
                                    ? (focused ? ACCENT_FOCUS : ACCENT)
                                    : (focused ? FOCUS_SURFACE : SURFACE),
                            focused ? Color.WHITE : (primary ? ACCENT : OUTLINE),
                            focused ? 2 : 1,
                            12)));
        }
    }

    private Button button(String label, boolean primary, Runnable action) {
        return actionButton(label, primary ? 1 : 0, action);
    }

    private Button dangerButton(String label, Runnable action) {
        return actionButton(label, 2, action);
    }

    private Button actionButton(String label, int tone, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextSize(15);
        view.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(dp(58));
        view.setPadding(dp(14), dp(10), dp(14), dp(10));
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setStateListAnimator(null);

        final int normalBackground = tone == 1 ? ACCENT : tone == 2 ? DANGER_SURFACE : SURFACE;
        final int focusedBackground = tone == 1 ? ACCENT_FOCUS : tone == 2 ? DANGER_FOCUSED : FOCUS_SURFACE;
        final int normalBorder = tone == 1 ? ACCENT : tone == 2 ? DANGER_OUTLINE : OUTLINE;
        final int normalText = tone == 1 ? Color.rgb(5,31,32) : tone == 2 ? DANGER_TEXT : TEXT_PRIMARY;
        final int focusedText = tone == 1 ? Color.rgb(5,31,32) : TEXT_PRIMARY;

        view.setBackground(shape(normalBackground, normalBorder));
        view.setTextColor(normalText);
        view.setOnFocusChangeListener((buttonView, focused) -> {
            view.setBackground(shape(focused ? focusedBackground : normalBackground,
                    focused ? TEXT_PRIMARY : normalBorder, focused ? 2 : 1, 16));
            view.setTextColor(focused ? focusedText : normalText);
        });
        view.setOnClickListener(buttonView -> action.run());
        return view;
    }

    private Button navigationButton(String label, boolean selected, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setTextSize(15);
        view.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setPadding(dp(16), 0, dp(10), 0);
        view.setMinHeight(dp(48));
        view.setFocusable(true);
        view.setFocusableInTouchMode(true);
        view.setStateListAnimator(null);

        view.setBackground(shape(selected ? NAV_SELECTED : Color.TRANSPARENT,
                selected ? ACCENT : Color.TRANSPARENT));
        view.setTextColor(selected ? ACCENT_FOCUS : TEXT_MUTED);
        view.setOnFocusChangeListener((buttonView, focused) -> {
            int background = focused ? NAV_FOCUSED : selected ? NAV_SELECTED : Color.TRANSPARENT;
            int border = focused ? TEXT_PRIMARY : selected ? ACCENT : Color.TRANSPARENT;
            view.setBackground(shape(background, border, focused ? 2 : 1, 14));
            view.setTextColor(focused || selected ? ACCENT_FOCUS : TEXT_MUTED);
        });
        view.setOnClickListener(buttonView -> action.run());
        return view;
    }

    private void addButton(String label, boolean primary, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        content.addView(button(label, primary, action), params);
    }

    private void heading(String title, String description) {
        pageTitle.setText(title);
        pageDescription.setText(description);
    }

    private void addHomeActions() {
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        Button openLampa = button("Открыть Lampa", true, () -> openLampaEmbedded());
        Button startServer = button("Запустить сервер", false,
                () -> startRuntime(LampacRuntimeService.ACTION_START));
        Button stopServer = dangerButton("Остановить сервер", () -> stopRuntime());

        LinearLayout.LayoutParams openParams = new LinearLayout.LayoutParams(0, dp(66), 1.2f);
        openParams.rightMargin = dp(8);
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(0, dp(66), 1f);
        startParams.rightMargin = dp(8);
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(0, dp(66), 1f);

        actions.addView(openLampa, openParams);
        actions.addView(startServer, startParams);
        actions.addView(stopServer, stopParams);
        content.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        gap(content, 18);
    }

    private void showDashboard(int section) {
        web = null;
        selectedSection = section;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        android.graphics.drawable.GradientDrawable backdrop =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{BG, Color.rgb(9,20,35)});
        root.setBackground(backdrop);
        root.setPadding(dp(16), dp(14), dp(16), dp(14));

        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setPadding(dp(12), dp(14), dp(12), dp(12));
        nav.setBackground(shape(PANEL, OUTLINE));

        TextView brand = text("LAMPAC", 22, TEXT_PRIMARY, true);
        brand.setLetterSpacing(0.06f);
        brand.setPadding(dp(10), dp(8), dp(8), dp(2));
        nav.addView(brand, lp(-1, -2));

        TextView edition = text("HAKU  •  MEDIA SERVER", 10, ACCENT, true);
        edition.setLetterSpacing(0.08f);
        edition.setPadding(dp(10), 0, dp(8), dp(16));
        nav.addView(edition, lp(-1, -2));

        View divider = new View(this);
        divider.setBackgroundColor(OUTLINE);
        nav.addView(divider, lp(-1, dp(1)));
        gap(nav, 12);

        ScrollView navScroll = new ScrollView(this);
        navScroll.setFillViewport(false);
        navScroll.setFocusable(false);
        navScroll.setVerticalScrollBarEnabled(false);
        LinearLayout navItems = new LinearLayout(this);
        navItems.setOrientation(LinearLayout.VERTICAL);

        final Button[] sectionButtons = new Button[sections.length];
        for (int i = 0; i < sections.length; i++) {
            final int index = i;
            Button item = navigationButton(sections[i], i == section, () -> showDashboard(index));
            sectionButtons[i] = item;
            LinearLayout.LayoutParams itemParams = lp(-1, dp(48));
            itemParams.bottomMargin = dp(5);
            navItems.addView(item, itemParams);
        }
        navScroll.addView(navItems, new ScrollView.LayoutParams(-1, -2));
        nav.addView(navScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        TextView footer = text("УПРАВЛЕНИЕ  •  HAKU", 10, TEXT_MUTED, true);
        footer.setLetterSpacing(0.06f);
        footer.setPadding(dp(10), dp(12), dp(8), dp(2));
        nav.addView(footer, lp(-1, -2));

        LinearLayout.LayoutParams navParams = new LinearLayout.LayoutParams(dp(204), -1);
        navParams.rightMargin = dp(18);
        root.addView(nav, navParams);

        ScrollView mainScroll = new ScrollView(this);
        mainScroll.setFillViewport(true);
        mainScroll.setFocusable(false);
        mainScroll.setVerticalScrollBarEnabled(false);
        root.addView(mainScroll, new LinearLayout.LayoutParams(0, -1, 1f));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(22), dp(10), dp(10), dp(18));
        mainScroll.addView(right, new ScrollView.LayoutParams(-1, -2));

        pageTitle = text("", 28, TEXT_PRIMARY, true);
        right.addView(pageTitle, lp(-1, -2));

        pageDescription = text("", 15, TEXT_MUTED, false);
        pageDescription.setPadding(0, dp(4), 0, dp(18));
        right.addView(pageDescription, lp(-1, -2));

        LinearLayout stateCard = new LinearLayout(this);
        stateCard.setOrientation(LinearLayout.HORIZONTAL);
        stateCard.setGravity(Gravity.CENTER_VERTICAL);
        stateCard.setPadding(dp(18), dp(14), dp(18), dp(14));
        stateCard.setBackground(shape(SURFACE, OUTLINE));

        View stateAccent = new View(this);
        stateAccent.setBackground(shape(ACCENT, Color.TRANSPARENT, 0, 3));
        stateCard.addView(stateAccent, new LinearLayout.LayoutParams(dp(4), dp(48)));

        LinearLayout stateText = new LinearLayout(this);
        stateText.setOrientation(LinearLayout.VERTICAL);
        stateText.setPadding(dp(14), 0, 0, 0);
        stateText.addView(text("СОСТОЯНИЕ LAMPAC", 11, TEXT_MUTED, true));

        status = text(prefs.getString("runtime_status", "Lampac ещё не установлен"),
                16, ACCENT_FOCUS, true);
        status.setPadding(0, dp(4), 0, dp(2));
        status.setMaxLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        stateText.addView(status, lp(-1, -2));
        stateText.addView(text("Локальный адрес  •  127.0.0.1:9118", 13, TEXT_MUTED, false));
        stateCard.addView(stateText, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout.LayoutParams stateParams = lp(-1, -2);
        stateParams.bottomMargin = dp(18);
        right.addView(stateCard, stateParams);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        right.addView(content, lp(-1, -2));

        renderSection(section);
        setContentView(root);
        handler.removeCallbacks(statusRefresh);
        handler.post(statusRefresh);
        root.post(() -> sectionButtons[section].requestFocus());
    }
    private void renderSection(int section) {
        switch(section) {
            case 0:
                heading("Главная","Медиасервер на проекторе HAKU");
                addHomeActions();

                content.addView(text("ПЕРВАЯ УСТАНОВКА",12,TEXT_MUTED,true));
                gap(content,8);
                addButton("Установить и запустить Lampac",false,
                        () -> startRuntime(LampacRuntimeService.ACTION_INSTALL_START));

                gap(content,8);
                content.addView(text("ПОДКЛЮЧЕНИЕ К ДРУГОМУ СЕРВЕРУ",12,TEXT_MUTED,true));
                gap(content,8);

                address = new EditText(this);
                address.setSingleLine(true);
                address.setTextColor(TEXT_PRIMARY);
                address.setHintTextColor(TEXT_MUTED);
                address.setTextSize(15);
                address.setHint("http://192.168.1.20:9118");
                address.setText(prefs.getString("server",""));
                address.setPadding(dp(14),dp(8),dp(14),dp(8));
                address.setBackground(shape(SURFACE,OUTLINE));
                address.setId(View.generateViewId());
                address.setOnFocusChangeListener((view,focused) ->
                        address.setBackground(shape(
                                focused ? FOCUS_SURFACE : SURFACE,
                                focused ? TEXT_PRIMARY : OUTLINE,
                                focused ? 2 : 1,
                                14)));

                Button connect = button("Подключиться",false,()->{
                    String url = normalize(address.getText().toString().trim());
                    if (url == null) {
                        Toast.makeText(this,"Введите полный адрес http:// или https://",Toast.LENGTH_LONG).show();
                    } else {
                        prefs.edit().putString("server",url).apply();
                        openServer(url);
                    }
                });
                connect.setTextSize(14);
                connect.setId(View.generateViewId());
                address.setNextFocusRightId(connect.getId());
                connect.setNextFocusLeftId(address.getId());

                LinearLayout connectionRow = new LinearLayout(this);
                connectionRow.setOrientation(LinearLayout.HORIZONTAL);
                connectionRow.setGravity(Gravity.CENTER_VERTICAL);
                connectionRow.addView(address,new LinearLayout.LayoutParams(0,dp(58),1f));
                LinearLayout.LayoutParams connectParams = new LinearLayout.LayoutParams(dp(158),dp(58));
                connectParams.leftMargin = dp(10);
                connectionRow.addView(connect,connectParams);
                content.addView(connectionRow,lp(-1,-2));
                break;
            case 1:
                heading("Обновления","Версии приложения и встроенного медиасервера");
                addButton("Проверить обновления приложения",true,()->openServer("https://github.com/Dmitrixx/Lamppp/releases"));
                addButton("Открыть сборки APK",false,()->openServer("https://github.com/Dmitrixx/Lamppp/actions"));
                addButton("Проверить и обновить Lampac",true,()->{stopRuntime();handler.postDelayed(()->startRuntime(LampacRuntimeService.ACTION_FORCE_UPDATE),2500);});
                content.addView(text("При запуске сервера приложение проверяет официальный релиз Lampac NextGen. Если доступна новая версия, она загружается с проверкой SHA-256 и устанавливается с сохранением init.conf. Для ручной проверки сервер будет перезапущен.",13,TEXT_MUTED,false));
                break;
            case 2:
                heading("Источники","Включение и отключение установленных видеопровайдеров Lampac");
                renderConfigEntries(true);
                break;
            case 3:
                renderTorrentSettings();
                break;
            case 4:
                renderTrackerAccounts();
                break;
            case 5:
                heading("Модули","Управление загрузкой установленных модулей Lampac");
                renderConfigEntries(false);
                break;
            case 6:
                heading("Диагностика","Проверка локального HTTP-сервера и состояния приложения");
                addButton("Проверить порт 9118",true,()->probeServer());
                addButton("Проверить модули и маршруты 404",true,()->probeModulesAndRoutes());
                addButton("Открыть локальный адрес",false,()->openServer(LOCAL_SERVER));
                addButton("Остановить сервер",false,()->stopRuntime());
                addButton("Экспортировать журнал Lampac",true,()->exportLampacLog());
                content.addView(text("Журнал хранит вывод сервера, включая ошибки источников. Токены, пароли и Cookie автоматически скрываются. Хранятся текущий журнал и один резервный файл.",13,TEXT_MUTED,false));
                content.addView(text("Если проверка не проходит, проверьте состояние выше и запустите сервер на вкладке «Главная».",13,TEXT_MUTED,false));
                break;
            case 7:
                heading("Настройки","Поведение приложения на Android TV");
                Switch keep=new Switch(this); keep.setText("Не выключать экран при работе"); keep.setTextColor(TEXT_PRIMARY); keep.setTextSize(15);
                keep.setChecked(prefs.getBoolean("keep_screen_on",true)); keep.setOnCheckedChangeListener((v,on)->{prefs.edit().putBoolean("keep_screen_on",on).apply();if(on)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);});
                styleSwitch(keep);

                content.addView(keep); gap(content,14);
                Switch updates=new Switch(this); updates.setText("Автоматически обновлять Lampac при запуске сервера"); updates.setTextColor(TEXT_PRIMARY); updates.setTextSize(15); updates.setChecked(prefs.getBoolean("auto_update",false)); updates.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto_update",on).apply()); styleSwitch(updates);
 content.addView(updates); gap(content,14);
                Switch auto=new Switch(this); auto.setText("Запускать сервер при открытии приложения"); auto.setTextColor(TEXT_PRIMARY); auto.setTextSize(15);
                auto.setChecked(prefs.getBoolean("auto_start",false)); auto.setOnCheckedChangeListener((v,on)->prefs.edit().putBoolean("auto_start",on).apply()); styleSwitch(auto);
 content.addView(auto);
                gap(content,16);
                content.addView(text("РАСШИРЕННАЯ КОНФИГУРАЦИЯ",12,TEXT_MUTED,true));
                addButton("Открыть редактор init.conf (JSON)",false,()->editRawConfig());
                addButton("Восстановить резервную копию init.conf",false,()->restoreConfigBackup());
                content.addView(text("Редактор предназначен для опытной настройки Lampac. Перед каждым сохранением текущий init.conf копируется в init.conf.android-backup. Некорректный JSON не будет сохранён.",13,TEXT_MUTED,false));
                content.addView(text("Изменение параметров сервера и переключателей модулей записывается в init.conf. Для применения потребуется перезапуск Lampac; текущий просмотр при этом остановится.",13,TEXT_MUTED,false));
                break;
        }
    }

    private static final String[] JACRED_TRACKERS = {
            "Rutracker","Kinozal","NNMClub","Toloka","Selezen","Lostfilm","Animelayer",
            "Rutor","TorrentBy","Bitru","Megapeer","BigFanGroup","Anilibria","Anifilm"
    };

    private String trackerLabel(String name) {
        if ("Rutracker".equals(name)) return "RuTracker";
        if ("NNMClub".equals(name)) return "NNM-Club";
        if ("TorrentBy".equals(name)) return "Torrent.by";
        if ("BigFanGroup".equals(name)) return "BigFanGroup";
        if ("Animelayer".equals(name)) return "AnimeLayer";
        return name;
    }

    private String trackerDefaultHost(String name) {
        switch(name) {
            case "Rutor": return "https://rutor.info";
            case "Megapeer": return "https://megapeer.vip";
            case "TorrentBy": return "https://torrent.by";
            case "Kinozal": return "https://kinozal.tv";
            case "NNMClub": return "https://nnmclub.to";
            case "Bitru": return "https://bitru.org";
            case "Toloka": return "https://toloka.to";
            case "Rutracker": return "https://rutracker.org";
            case "BigFanGroup": return "https://bigfangroup.org";
            case "Selezen": return "https://open.selezen.org";
            case "Lostfilm": return "https://www.lostfilm.tv";
            case "Anilibria": return "https://www.anilibria.tv";
            case "Animelayer": return "http://animelayer.ru";
            case "Anifilm": return "https://anifilm.pro";
            default: return "";
        }
    }

    private boolean trackerDefaultEnabled(String name) {
        return !"Megapeer".equals(name);
    }

    private boolean trackerSupportsLogin(String name) {
        return "Rutracker".equals(name) || "Kinozal".equals(name)
                || "NNMClub".equals(name) || "Toloka".equals(name)
                || "Selezen".equals(name) || "Lostfilm".equals(name)
                || "Animelayer".equals(name);
    }

    private boolean trackerSupportsTorrentDownloadPriority(String name) {
        return "Rutor".equals(name) || "TorrentBy".equals(name)
                || "Selezen".equals(name) || "Rutracker".equals(name);
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private String trackerAvailabilityLabel(String tracker) {
        String state=prefs.getString("tracker_check_state_"+tracker,"");
        if(state.isEmpty()) return "Доступность: ещё не проверялась";
        String label;
        switch(state) {
            case "available": label="доступен"; break;
            case "unavailable": label="недоступен"; break;
            case "disabled": label="трекер отключён"; break;
            case "inactive": label="JacRed/Jackett отключён"; break;
            case "busy": label="проверка занята"; break;
            default: label="ошибка проверки"; break;
        }
        long checked=prefs.getLong("tracker_check_time_"+tracker,0L);
        if(checked>0) label += " • "+new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(new java.util.Date(checked));
        String detail=prefs.getString("tracker_check_message_"+tracker,"");
        if(!detail.isEmpty()) label += " • "+detail;
        return "Доступность: "+label;
    }

    private void checkTrackerAvailability(String tracker, TextView label, Button checkButton,
            String accountSummary, Switch enabledSwitch) {
        if(checkButton==null || !checkButton.isEnabled()) return;
        checkButton.setEnabled(false);
        label.setText(accountSummary+"\nДоступность: проверяем…");
        new Thread(() -> {
            HttpURLConnection connection=null;
            String state="error";
            String detail="Проверка не выполнена";
            try {
                String query=java.net.URLEncoder.encode(tracker,"UTF-8");
                URL url=new URL(LOCAL_SERVER+"/api/v1.0/tracker-monitor?tracker="+query);
                connection=(HttpURLConnection)url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(6500);
                connection.setReadTimeout(15000);
                connection.setRequestProperty("Accept","application/json");
                int code=connection.getResponseCode();
                InputStream stream=(code>=200&&code<400)?connection.getInputStream():connection.getErrorStream();
                String body="";
                if(stream!=null) {
                    try(InputStream in=stream;java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream()) {
                        byte[] buffer=new byte[2048];
                        int count;
                        while((count=in.read(buffer))>=0) if(count>0) out.write(buffer,0,count);
                        body=new String(out.toByteArray(),java.nio.charset.StandardCharsets.UTF_8);
                    }
                }
                if(code==429) {
                    state="busy";
                    detail="сервер занят";
                } else if(code>=200&&code<300&&!body.isEmpty()) {
                    org.json.JSONObject response=new org.json.JSONObject(body);
                    state=response.optString("status","error");
                    detail=response.optString("message","");
                } else {
                    state="error";
                    detail="HTTP "+code;
                }
            } catch(Exception error) {
                state="error";
                detail="ошибка соединения";
            } finally {
                if(connection!=null) connection.disconnect();
            }
            final String savedState=state;
            final String savedDetail=detail;
            prefs.edit().putString("tracker_check_state_"+tracker,savedState)
                    .putString("tracker_check_message_"+tracker,savedDetail)
                    .putLong("tracker_check_time_"+tracker,System.currentTimeMillis()).apply();
            runOnUiThread(()->{
                label.setText(accountSummary+"\n"+trackerAvailabilityLabel(tracker));
                checkButton.setEnabled(enabledSwitch.isChecked());
            });
        }).start();
    }

    private String trackerAccountSummary(String name, org.json.JSONObject cfg) {
        if (!trackerSupportsLogin(name)) return "Авторизация адаптером не предусмотрена";
        org.json.JSONObject login = cfg.optJSONObject("login");
        boolean user = login != null && hasText(login.optString("u",""));
        boolean pass = login != null && hasText(login.optString("p",""));
        boolean cookie = hasText(cfg.optString("cookie",""));
        if (cookie) return "Cookie сохранена";
        if (user && pass) return "Логин и пароль сохранены";
        if (user) return "Логин задан • пароль не задан";
        return "Аккаунт не настроен";
    }

    private void renderTrackerAccounts() {
        heading("Аккаунты трекеров","Учётные записи JacRed/Jackett, зеркала сайтов и индивидуальные прокси");
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            if(!store.hasModule("JacRed")) {
                content.addView(text("Модуль JacRed не найден в установленном Lampac. Установите модуль и перезапустите сервер.",14,Color.rgb(255,190,120),false));
                return;
            }
            org.json.JSONObject jacred = store.getJacRedConfig();
            org.json.JSONObject jackett = jacred.optJSONObject("Jackett");
            if (jackett == null) jackett = new org.json.JSONObject();

            String searchMode = jacred.optString("typesearch","webapi");
            boolean jackettEnabled = !jacred.optBoolean("disableJackett",true);
            boolean merge = "jackett".equalsIgnoreCase(jacred.optString("merge",""));
            content.addView(text("ПОИСК ТОРРЕНТОВ",12,TEXT_MUTED,true));
            content.addView(text("Режим: "+searchMode.toUpperCase(java.util.Locale.ROOT)
                    +" • встроенные индексаторы: "+(jackettEnabled?"разрешены":"отключены")
                    +" • объединение: "+(merge?"включено":"выключено"),
                    14,ACCENT_FOCUS,true));
            addButton("Общие настройки JacRed и режим поиска",true,()->editJacRedGlobalSettings());
            content.addView(text("Лёгкий мониторинг: только включённые трекеры • раз в 30 минут • таймаут 5 секунд • максимум 2 запроса одновременно • без повторов. Результаты кэшируются на 10 минут. Ручная проверка использует настройки прокси JacRed.",12,TEXT_MUTED,false));

            int enabled = 0, auth = 0;
            for(String name:JACRED_TRACKERS) {
                org.json.JSONObject cfg=jackett.optJSONObject(name);
                if(cfg==null) cfg=new org.json.JSONObject();
                if(cfg.optBoolean("enable",trackerDefaultEnabled(name))) enabled++;
                org.json.JSONObject login=cfg.optJSONObject("login");
                if((login!=null&&hasText(login.optString("u",""))&&hasText(login.optString("p","")))
                        ||hasText(cfg.optString("cookie",""))) auth++;
            }
            gap(content,6);
            content.addView(text("ИНДЕКСАТОРЫ  •  ВКЛЮЧЕНО "+enabled+"/"+JACRED_TRACKERS.length
                    +"  •  АККАУНТЫ "+auth,12,TEXT_MUTED,true));
            content.addView(text("Пароли и Cookie не отображаются на экране. Пустое поле при редактировании оставляет ранее сохранённый секрет без изменений.",12,TEXT_MUTED,false));
            gap(content,8);

            for(String name:JACRED_TRACKERS) {
                final String tracker=name;
                org.json.JSONObject cfg=jackett.optJSONObject(name);
                if(cfg==null) cfg=new org.json.JSONObject();
                LinearLayout row=new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(14),dp(9),dp(14),dp(9));
                row.setBackground(shape(SURFACE, OUTLINE));
                LinearLayout info=new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView title=text(trackerLabel(name),15,TEXT_PRIMARY,true);
                info.addView(title);
                String accountSummary=trackerAccountSummary(name,cfg);
                TextView subtitle=text(accountSummary+"\n"+trackerAvailabilityLabel(name),13,TEXT_MUTED,false);
                info.addView(subtitle);
                row.addView(info,new LinearLayout.LayoutParams(0,dp(72),1));

                final Button[] checkButtonRef = new Button[1];
                Switch toggle=new Switch(this);
                toggle.setChecked(cfg.optBoolean("enable",trackerDefaultEnabled(name)));
                toggle.setText(toggle.isChecked()?"Вкл.":"Выкл.");
                toggle.setTextColor(TEXT_MUTED);
                toggle.setOnCheckedChangeListener((view,on)->{
                    try {
                        org.json.JSONObject updated=store.getJacRedTrackerConfig(tracker);
                        updated.put("enable",on);
                        if(!hasText(updated.optString("host",""))) updated.put("host",trackerDefaultHost(tracker));
                        store.saveJacRedTrackerConfig(tracker,updated);
                        prefs.edit().putBoolean("config_restart_pending",true).apply();
                        toggle.setText(on?"Вкл.":"Выкл.");
                        if(checkButtonRef[0]!=null)checkButtonRef[0].setEnabled(on);
                        if(status!=null) status.setText("JacRed изменён • нужен перезапуск Lampac");
                    } catch(Exception error) {
                        toggle.setOnCheckedChangeListener(null);
                        toggle.setChecked(!on);
                        Toast.makeText(this,"Не удалось сохранить: "+error.getMessage(),Toast.LENGTH_LONG).show();
                    }
                });
                styleSwitch(toggle);

                row.addView(toggle);
                checkButtonRef[0]=button("Проверить",false,()->checkTrackerAvailability(tracker,subtitle,checkButtonRef[0],accountSummary,toggle));
                checkButtonRef[0].setTextSize(12);
                checkButtonRef[0].setMinHeight(dp(42));
                checkButtonRef[0].setEnabled(toggle.isChecked());
                row.addView(checkButtonRef[0]);
                Button edit=button("Настроить",false,()->editTrackerAccount(tracker));
                edit.setTextSize(12);
                edit.setMinHeight(dp(42));
                row.addView(edit);
                LinearLayout.LayoutParams rp=lp(-1,-2);
                rp.bottomMargin=dp(6);
                content.addView(row,rp);
            }

            gap(content,12);
            addButton("Применить изменения • перезапустить Lampac",true,()->confirmRestartForConfig());
            content.addView(text("Учётные данные хранятся в локальном init.conf внутри Debian. Не отправляйте init.conf и резервные копии третьим лицам: в них могут находиться пароли, Cookie и адреса прокси.",12,Color.rgb(255,190,120),false));
        } catch(Exception error) {
            content.addView(text("Не удалось открыть аккаунты JacRed: "+error.getMessage(),14,Color.rgb(255,170,120),false));
            addButton("Открыть редактор init.conf",false,()->editRawConfig());
        }
    }

    private void editJacRedGlobalSettings() {
        final LampacConfigStore store;
        final org.json.JSONObject config;
        final org.json.JSONObject jackett;
        try {
            store=new LampacConfigStore(this);
            config=store.getJacRedConfig();
            org.json.JSONObject value=config.optJSONObject("Jackett");
            jackett=value==null?new org.json.JSONObject():new org.json.JSONObject(value.toString());
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось прочитать JacRed: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        fields.addView(text("ВНЕШНИЙ JACRED • НЕОБЯЗАТЕЛЬНО",12,ACCENT_FOCUS,true));
        EditText webApiHost=trackerField(fields,"Адрес внешнего JacRed",config.optString("webApiHost",""),"http://server:9118",false,false);
        EditText webApiKey=trackerField(fields,"API-ключ внешнего JacRed",null,
                hasText(config.optString("webApiKey",""))?"Ключ сохранён • пустое поле оставляет его":"Необязательно",true,false);
        Switch clearWebApiKey=trackerSwitch(fields,"Удалить сохранённый API-ключ",false);
        gap(fields,6);
        fields.addView(text("РЕЖИМ ПОИСКА",12,ACCENT_FOCUS,true));
        String[] modes={"webapi • внешний JacRed","jackett • только встроенные трекеры","red • backend JacRed"};
        String[] values={"webapi","jackett","red"};
        android.widget.Spinner mode=new android.widget.Spinner(this);
        styleSpinner(mode);
        android.widget.ArrayAdapter<String> modeAdapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,modes);
        modeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mode.setAdapter(modeAdapter);
        String currentMode=config.optString("typesearch","webapi");
        int selected=0;
        for(int i=0;i<values.length;i++) if(values[i].equals(currentMode)) selected=i;
        mode.setSelection(selected);
        fields.addView(mode);
        fields.addView(text("webapi — внешний API; jackett — только встроенные индексаторы; red — backend JacRed. Для объединения webapi/red со встроенными трекерами включите соответствующий переключатель.",12,TEXT_MUTED,false));
        gap(fields,10);

        Switch useJackett=new Switch(this);
        useJackett.setText("Разрешить встроенные индексаторы Jackett");
        useJackett.setTextColor(TEXT_PRIMARY);
        useJackett.setChecked(!config.optBoolean("disableJackett",true));
        styleSwitch(useJackett);

        fields.addView(useJackett);
        gap(fields,6);
        Switch merge=new Switch(this);
        merge.setText("Объединять внешний поиск со встроенными трекерами");
        merge.setTextColor(TEXT_PRIMARY);
        merge.setChecked("jackett".equalsIgnoreCase(config.optString("merge","")));
        styleSwitch(merge);

        fields.addView(merge);
        merge.setOnCheckedChangeListener((view,on)->{if(on&&!useJackett.isChecked())useJackett.setChecked(true);});
        useJackett.setOnCheckedChangeListener((view,on)->{if(!on&&merge.isChecked())merge.setChecked(false);});
        fields.addView(text("Для режима «jackett» встроенные трекеры уже являются основным поиском, поэтому объединение не требуется. В режимах webapi/red объединение добавляет результаты встроенных индексаторов к внешнему поиску.",12,TEXT_MUTED,false));
        gap(fields,10);

        fields.addView(text("ПОИСК И ТАЙМАУТЫ",12,ACCENT_FOCUS,true));
        EditText cache=torrentNumberField(fields,"Кэш результатов, минут",jackett.optInt("cacheToMinutes",5),"0–120");
        EditText timeout=torrentNumberField(fields,"Таймаут запроса к трекеру, секунд",jackett.optInt("timeoutSeconds",8),"3–60");
        String[] searchLabels={"query • исходная строка","title • название","title_original • оригинальное название"};
        String[] searchValues={"query","title","title_original"};
        android.widget.Spinner searchLang=new android.widget.Spinner(this);
        styleSpinner(searchLang);
        android.widget.ArrayAdapter<String> langAdapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,searchLabels);
        langAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        searchLang.setAdapter(langAdapter);
        String lang=jackett.optString("search_lang","query");
        int langIndex=0;
        for(int i=0;i<searchValues.length;i++)if(searchValues[i].equals(lang))langIndex=i;
        searchLang.setSelection(langIndex);
        fields.addView(text("Поисковый запрос",13,ACCENT_FOCUS,true));
        fields.addView(searchLang);
        gap(fields,10);

        fields.addView(text("ИНТЕГРАЦИЯ С LAMPA",12,ACCENT_FOCUS,true));
        org.json.JSONObject lampa;
        try { lampa=store.getModuleConfig("LampaWeb"); }
        catch(Exception error) { lampa=new org.json.JSONObject(); }
        org.json.JSONObject plugins=lampa.optJSONObject("initPlugins");
        Switch lampaPlugin=new Switch(this);
        lampaPlugin.setText("Включить JacRed в меню источников Lampa");
        lampaPlugin.setTextColor(TEXT_PRIMARY);
        lampaPlugin.setChecked(plugins!=null&&plugins.optBoolean("jacred",false));
        styleSwitch(lampaPlugin);

        fields.addView(lampaPlugin);

        ScrollView scroll=new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Общие настройки JacRed")
                .setView(scroll).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            try {
                int modeIndex=mode.getSelectedItemPosition();
                String selectedMode=values[Math.max(0,Math.min(modeIndex,values.length-1))];
                int cacheMinutes=Integer.parseInt(cache.getText().toString().trim());
                int timeoutSeconds=Integer.parseInt(timeout.getText().toString().trim());
                if(cacheMinutes<0||cacheMinutes>120)throw new IllegalArgumentException("Кэш должен быть от 0 до 120 минут.");
                if(timeoutSeconds<3||timeoutSeconds>60)throw new IllegalArgumentException("Таймаут должен быть от 3 до 60 секунд.");
                config.put("typesearch",selectedMode);
                if("jackett".equals(selectedMode)) {
                    config.remove("merge");
                    config.put("disableJackett",false);
                } else {
                    boolean mergeJackett=merge.isChecked()&&useJackett.isChecked();
                    if(mergeJackett)config.put("merge","jackett");else config.remove("merge");
                    config.put("disableJackett",!useJackett.isChecked());
                }
                String externalHost=webApiHost.getText().toString().trim();
                if(!externalHost.isEmpty()) {
                    java.net.URL externalUrl=new java.net.URL(externalHost);
                    if(!("http".equalsIgnoreCase(externalUrl.getProtocol())||"https".equalsIgnoreCase(externalUrl.getProtocol()))
                            ||!hasText(externalUrl.getHost()))throw new IllegalArgumentException("Адрес внешнего JacRed должен начинаться с http:// или https://.");
                    config.put("webApiHost",externalHost);
                } else config.remove("webApiHost");
                String externalKey=webApiKey.getText().toString();
                if(clearWebApiKey.isChecked())config.remove("webApiKey");
                else if(!externalKey.isEmpty())config.put("webApiKey",externalKey);
                jackett.put("cacheToMinutes",cacheMinutes);
                jackett.put("timeoutSeconds",timeoutSeconds);
                jackett.put("search_lang",searchValues[searchLang.getSelectedItemPosition()]);
                config.put("Jackett",jackett);
                store.saveJacRedConfigAndLampaPlugin(config,lampaPlugin.isChecked());
                prefs.edit().putBoolean("config_restart_pending",true).apply();
                Toast.makeText(this,"Настройки JacRed сохранены. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private EditText trackerField(LinearLayout parent,String label,String value,String hint,boolean secret,boolean multiline) {
        parent.addView(text(label,13,ACCENT_FOCUS,true));
        EditText input=new EditText(this);
        input.setTextColor(TEXT_PRIMARY);
        input.setHintTextColor(TEXT_MUTED);
        input.setTextSize(14);
        input.setSingleLine(!multiline);
        input.setPadding(dp(10),dp(8),dp(10),dp(8));
        input.setBackground(shape(PANEL,OUTLINE));
        if(secret) {
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    |(multiline?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE:0));
            input.setHint(hint);
        } else {
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                    |(multiline?android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS:0));
            if(value!=null)input.setText(value);
            input.setHint(hint);
        }
        if(multiline) {
            input.setMinLines(2);
            input.setGravity(Gravity.TOP|Gravity.START);
            input.setTypeface(android.graphics.Typeface.MONOSPACE);
        }
        styleField(input);
        parent.addView(input,new LinearLayout.LayoutParams(-1,-2));
        gap(parent,7);
        return input;
    }

    private Switch trackerSwitch(LinearLayout parent,String label,boolean checked) {
        Switch toggle=new Switch(this);
        toggle.setText(label);
        toggle.setTextColor(TEXT_PRIMARY);
        toggle.setChecked(checked);
        styleSwitch(toggle);

        parent.addView(toggle);
        gap(parent,5);
        return toggle;
    }

    private void editTrackerAccount(String trackerName) {
        final LampacConfigStore store;
        final org.json.JSONObject current;
        try {
            store=new LampacConfigStore(this);
            current=store.getJacRedTrackerConfig(trackerName);
            if(!hasText(current.optString("host","")))current.put("host",trackerDefaultHost(trackerName));
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось открыть "+trackerLabel(trackerName)+": "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        Switch enabled=trackerSwitch(fields,"Использовать трекер в поиске",current.optBoolean("enable",trackerDefaultEnabled(trackerName)));
        EditText host=trackerField(fields,"Адрес сайта / зеркало",current.optString("host",trackerDefaultHost(trackerName)),"https://tracker.example",false,false);
        Switch monitor=trackerSwitch(fields,"Проверять доступность трекера",current.optBoolean("monitor_showdown",true));

        org.json.JSONObject login=current.optJSONObject("login");
        if(login==null)login=new org.json.JSONObject();
        final org.json.JSONObject loginObject=login;
        boolean loginSupported=trackerSupportsLogin(trackerName);
        EditText username=null,password=null,cookie=null;
        Switch clearPassword=null,clearCookie=null,clearLogin=null;
        if(loginSupported) {
            fields.addView(text("УЧЁТНАЯ ЗАПИСЬ",12,ACCENT_FOCUS,true));
            username=trackerField(fields,"Логин",login.optString("u",""),"Имя пользователя",false,false);
            password=trackerField(fields,"Пароль",null,hasText(login.optString("p",""))?"Сохранён • пустое поле не меняет пароль":"Введите пароль",true,false);
            clearLogin=trackerSwitch(fields,"Удалить логин и пароль",false);
            clearPassword=trackerSwitch(fields,"Удалить только пароль",false);
            cookie=trackerField(fields,"Cookie (вместо автоматического входа)",null,
                    hasText(current.optString("cookie",""))?"Cookie сохранена • вставьте новую или отметьте удаление":"Вставьте полную строку Cookie",true,true);
            clearCookie=trackerSwitch(fields,"Удалить сохранённую Cookie",false);
            fields.addView(text("Автоматический вход через login.u/login.p поддерживается текущим кодом адаптеров RuTracker, Kinozal, NNM-Club, Toloka, Selezen, Lostfilm и AnimeLayer. Cookie имеет приоритет над автоматическим входом.",12,TEXT_MUTED,false));
        } else {
            fields.addView(text("В текущем адаптере этого индексатора автоматический вход по логину/паролю не реализован. Адрес, прокси и параметры поиска доступны.",12,TEXT_MUTED,false));
        }

        Switch useProxy=trackerSwitch(fields,"Использовать прокси для запросов",current.optBoolean("useproxy",false));
        Switch useProxyStream=trackerSwitch(fields,"Использовать прокси для потоковых запросов",current.optBoolean("useproxystream",false));
        EditText globalProxy=trackerField(fields,"Имя глобального прокси (необязательно)",current.optString("globalnameproxy",""),"Например: proxy1",false,false);

        fields.addView(text("ПРИОРИТЕТ СКАЧИВАНИЯ",12,ACCENT_FOCUS,true));
        String[] priorities={"Автоматически / Magnet","Загружать .torrent, если поддерживается"};
        android.widget.Spinner priority=new android.widget.Spinner(this);
        styleSpinner(priority);
        android.widget.ArrayAdapter<String> priorityAdapter=new android.widget.ArrayAdapter<>(this,android.R.layout.simple_spinner_item,priorities);
        priorityAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        priority.setAdapter(priorityAdapter);
        priority.setSelection("torrent".equalsIgnoreCase(current.optString("priority",""))?1:0);
        fields.addView(priority);
        fields.addView(text(trackerSupportsTorrentDownloadPriority(trackerName)
                ?"Для этого трекера адаптер умеет запрашивать .torrent вместо прямой Magnet-ссылки."
                :"Адаптер может игнорировать этот параметр; оставьте автоматический режим.",12,TEXT_MUTED,false));
        gap(fields,7);

        addButtonToLayout(fields,"Настроить отдельный прокси",false,()->editTrackerProxy(current,trackerName));

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(fields);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Аккаунт • "+trackerLabel(trackerName))
                .setView(scroll).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create();
        final EditText fUser=username,fPassword=password,fCookie=cookie,fHost=host,fGlobal=globalProxy;
        final Switch fClearPassword=clearPassword,fClearCookie=clearCookie,fClearLogin=clearLogin;
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            try {
                String hostValue=fHost.getText().toString().trim();
                java.net.URL parsed=new java.net.URL(hostValue);
                if(!("http".equalsIgnoreCase(parsed.getProtocol())||"https".equalsIgnoreCase(parsed.getProtocol()))
                        ||!hasText(parsed.getHost()))throw new IllegalArgumentException("Укажите полный адрес http:// или https://.");
                current.put("host",hostValue);
                current.put("enable",enabled.isChecked());
                current.put("monitor_showdown",monitor.isChecked());
                current.put("useproxy",useProxy.isChecked());
                current.put("useproxystream",useProxyStream.isChecked());
                String proxyName=fGlobal.getText().toString().trim();
                if(proxyName.isEmpty())current.remove("globalnameproxy");else current.put("globalnameproxy",proxyName);

                if(loginSupported) {
                    String userValue=fUser.getText().toString().trim();
                    String passValue=fPassword.getText().toString();
                    if(fClearLogin.isChecked()) {
                        loginObject.remove("u");
                        loginObject.remove("p");
                    } else {
                        if(!userValue.isEmpty())loginObject.put("u",userValue);
                        if(fClearPassword.isChecked())loginObject.remove("p");
                        else if(!passValue.isEmpty())loginObject.put("p",passValue);
                    }
                    if(loginObject.length()==0)current.remove("login");else current.put("login",loginObject);
                    String cookieValue=fCookie.getText().toString().trim();
                    if(fClearCookie.isChecked())current.remove("cookie");
                    else if(!cookieValue.isEmpty())current.put("cookie",cookieValue);
                    boolean hasLogin=hasText(loginObject.optString("u",""));
                    boolean hasPassword=hasText(loginObject.optString("p",""));
                    boolean hasCookie=hasText(current.optString("cookie",""));
                    if(hasLogin!=hasPassword && !hasCookie)
                        throw new IllegalArgumentException("Для автоматического входа заполните и логин, и пароль либо используйте Cookie.");
                }
                if(priority.getSelectedItemPosition()==1&&trackerSupportsTorrentDownloadPriority(trackerName))
                    current.put("priority","torrent");
                else current.remove("priority");

                store.saveJacRedTrackerConfig(trackerName,current);
                prefs.edit().putBoolean("config_restart_pending",true).apply();
                Toast.makeText(this,"Настройки "+trackerLabel(trackerName)+" сохранены. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
                showDashboard(4);
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private void addButtonToLayout(LinearLayout parent,String label,boolean primary,Runnable action) {
        Button value=button(label,primary,action);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(7);
        parent.addView(value,params);
    }

    private String stringArrayLines(org.json.JSONArray values) {
        if(values==null)return "";
        StringBuilder result=new StringBuilder();
        for(int i=0;i<values.length();i++) {
            if(i>0)result.append('\n');
            result.append(values.optString(i,""));
        }
        return result.toString();
    }

    private void editTrackerProxy(org.json.JSONObject tracker,String trackerName) {
        org.json.JSONObject current=tracker.optJSONObject("proxy");
        final org.json.JSONObject proxy;
        try {
            proxy=current==null?new org.json.JSONObject():new org.json.JSONObject(current.toString());
        } catch(org.json.JSONException error) {
            Toast.makeText(this,"Не удалось прочитать настройки прокси: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }
        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        EditText name=trackerField(fields,"Имя прокси",proxy.optString("name",""),"Например: tracker-proxy",false,false);
        EditText url=trackerField(fields,"URL прокси",null,
                hasText(proxy.optString("url",""))?"Сохранён • пустое поле оставляет URL":"http://user:pass@host:port или SOCKS URL",true,false);
        Switch clearProxyUrl=trackerSwitch(fields,"Удалить сохранённый URL прокси",false);
        EditText pattern=trackerField(fields,"Регулярное выражение адресов",proxy.optString("pattern",""),"Необязательно",false,false);
        EditText file=trackerField(fields,"Файл со списком прокси",proxy.optString("file",""),"Абсолютный путь внутри Debian",false,false);
        EditText refresh=trackerField(fields,"URL обновления списка",proxy.optString("refresh_uri",""),"Необязательно",false,false);
        EditText list=trackerField(fields,"Список прокси • один адрес на строку",null,
                proxy.optJSONArray("list")==null?"http://host:port\nsocks5://host:port":"Список сохранён • пустое поле оставляет его",true,true);
        Switch clearProxyList=trackerSwitch(fields,"Удалить сохранённый список прокси",false);
        EditText username=trackerField(fields,"Логин прокси",proxy.optString("username",""),"Необязательно",false,false);
        EditText password=trackerField(fields,"Пароль прокси",null,
                hasText(proxy.optString("password",""))?"Сохранён • пустое поле оставляет пароль":"Введите пароль",true,false);
        Switch clearProxyPassword=trackerSwitch(fields,"Удалить сохранённый пароль прокси",false);
        Switch useAuth=trackerSwitch(fields,"Использовать авторизацию прокси",proxy.optBoolean("useAuth",false));
        Switch bypass=trackerSwitch(fields,"Не использовать прокси для локальных адресов",proxy.optBoolean("BypassOnLocal",false));
        EditText maxErrors=trackerField(fields,"Максимум ошибок запроса",
                String.valueOf(proxy.optInt("maxRequestError",2)),"0–20",false,false);
        EditText attempts=trackerField(fields,"Число попыток обновления прокси",
                String.valueOf(proxy.optInt("actions_attempts",6)),"1–20",false,false);
        EditText patternAuth=trackerField(fields,"Шаблон авторизации прокси",proxy.optString("pattern_auth",""),"Оставьте пустым для стандартного",false,true);
        fields.addView(text("Существующие действия обновления прокси сохраняются без изменения. В них могут находиться приватные URL и токены, поэтому они не выводятся в открытом виде.",12,TEXT_MUTED,false));
        ScrollView scroll=new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Прокси • "+trackerLabel(trackerName))
                .setView(scroll).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            try {
                int errors=Integer.parseInt(maxErrors.getText().toString().trim());
                int retries=Integer.parseInt(attempts.getText().toString().trim());
                if(errors<0||errors>20)throw new IllegalArgumentException("Максимум ошибок: 0–20.");
                if(retries<1||retries>20)throw new IllegalArgumentException("Число попыток: 1–20.");
                putOptional(proxy,"name",name.getText().toString());
                String proxyUrl=url.getText().toString().trim();
                if(clearProxyUrl.isChecked())proxy.remove("url");
                else if(!proxyUrl.isEmpty())proxy.put("url",proxyUrl);
                putOptional(proxy,"pattern",pattern.getText().toString());
                putOptional(proxy,"file",file.getText().toString());
                putOptional(proxy,"refresh_uri",refresh.getText().toString());
                putOptional(proxy,"username",username.getText().toString());
                String pass=password.getText().toString();
                if(clearProxyPassword.isChecked())proxy.remove("password");
                else if(!pass.isEmpty())proxy.put("password",pass);
                if(useAuth.isChecked() && !hasText(proxy.optString("username","")))
                    throw new IllegalArgumentException("Для авторизации прокси укажите логин.");
                if(useAuth.isChecked() && !hasText(proxy.optString("password","")))
                    throw new IllegalArgumentException("Для авторизации прокси задайте пароль.");
                proxy.put("useAuth",useAuth.isChecked());
                proxy.put("BypassOnLocal",bypass.isChecked());
                proxy.put("maxRequestError",errors);
                proxy.put("actions_attempts",retries);
                putOptional(proxy,"pattern_auth",patternAuth.getText().toString());
                String proxyListText=list.getText().toString().trim();
                if(clearProxyList.isChecked())proxy.remove("list");
                else if(!proxyListText.isEmpty()) {
                    org.json.JSONArray items=new org.json.JSONArray();
                    for(String line:proxyListText.replace("\r","").split("\n"))if(!line.trim().isEmpty())items.put(line.trim());
                    if(items.length()==0)proxy.remove("list");else proxy.put("list",items);
                }
                tracker.put("proxy",proxy);
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Параметры прокси не сохранены: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private void putOptional(org.json.JSONObject object,String key,String raw) throws org.json.JSONException {
        String value=raw==null?"":raw.trim();
        if(value.isEmpty())object.remove(key);else object.put(key,value);
    }

    private void renderTorrentSettings() {
        heading("Торренты","Встроенный TorrServer и параметры BitTorrent для просмотра на Android TV");
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            if (!store.hasModule("TorrServer")) {
                content.addView(text("Модуль TorrServer не найден в установленном Lampac. Обновите или переустановите Lampac, затем откройте этот раздел снова.",14,Color.rgb(255,190,120),false));
                return;
            }

            Switch enabled = new Switch(this);
            enabled.setText("Встроенный TorrServer и интеграция с Lampa");
            enabled.setTextColor(TEXT_PRIMARY);
            enabled.setTextSize(16);
            enabled.setChecked(store.isModuleEnabled("TorrServer"));
            enabled.setOnCheckedChangeListener((view,on)->{
                try {
                    store.setEnabled("TorrServer",false,on);
                    prefs.edit().putBoolean("config_restart_pending",true).apply();
                    if(status!=null) status.setText(on
                            ? "TorrServer включён • нужен перезапуск Lampac"
                            : "TorrServer отключён • нужен перезапуск Lampac");
                } catch(Exception error) {
                    enabled.setOnCheckedChangeListener(null);
                    enabled.setChecked(!on);
                    Toast.makeText(this,"Не удалось сохранить: "+error.getMessage(),Toast.LENGTH_LONG).show();
                }
            });
            styleSwitch(enabled);

            content.addView(enabled);
            content.addView(text("Переключатель синхронно управляет модулем TorrServer и плагином torrserver в LampaWeb. После изменения требуется перезапуск Lampac.",12,TEXT_MUTED,false));
            gap(content,14);

            addButton("Порт, версия и проверка TorrServer",true,()->editTorrentModuleSettings());
            addButton("Параметры BitTorrent • кэш и сеть",true,()->editTorrentEngineSettings());
            addButton("Трекеры и ретрекеры",true,()->editTorrentTrackerSettings());
            addButton("Применить настройки • перезапустить Lampac",false,()->confirmRestartForConfig());
            gap(content,8);
            content.addView(text("НАСТРОЙКИ ДВИЖКА",12,TEXT_MUTED,true));
            content.addView(text("Размер кэша задаётся в MiB, лимит соединений — числом одновременных пиров. Можно отдельно отключить DHT, PEX, UPnP, UTP и отдачу. Не увеличивайте кэш без необходимости: он расходует оперативную память проектора.",13,TEXT_MUTED,false));
            gap(content,8);
            content.addView(text("Файл параметров: data/ts/settings.json. Если settings.json уже существует, перед заменой создаётся резервная копия settings.json.android-backup. Новые значения применяются после перезапуска TorrServer/Lampac.",12,TEXT_MUTED,false));
        } catch(Exception error) {
            content.addView(text("Не удалось прочитать настройки TorrServer: "+error.getMessage(),14,Color.rgb(255,170,120),false));
            addButton("Открыть общий редактор init.conf",false,()->editRawConfig());
        }
    }

    private void editTorrentModuleSettings() {
        final LampacConfigStore store;
        final int currentPort;
        final String currentRelease;
        final boolean currentCheckFile;
        try {
            store = new LampacConfigStore(this);
            currentPort = store.getPort("TorrServer","tsport",9085);
            currentRelease = store.getTorrentRelease();
            currentCheckFile = store.getTorrentCheckFile();
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось прочитать параметры TorrServer: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));

        fields.addView(text("ЛОКАЛЬНЫЙ ПОРТ",12,ACCENT_FOCUS,true));
        EditText port = new EditText(this);
        port.setTextColor(TEXT_PRIMARY);
        port.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        port.setSingleLine(true);
        port.setText(String.valueOf(currentPort));
        port.setBackground(shape(PANEL,OUTLINE));
        styleField(port);

        fields.addView(port,new LinearLayout.LayoutParams(-1,-2));
        gap(fields,12);

        fields.addView(text("ВЕРСИЯ TORRSERVER",12,ACCENT_FOCUS,true));
        EditText release = new EditText(this);
        release.setTextColor(TEXT_PRIMARY);
        release.setSingleLine(true);
        release.setText(currentRelease);
        release.setHint("latest или MatriX.152");
        release.setBackground(shape(PANEL,OUTLINE));
        styleField(release);

        fields.addView(release,new LinearLayout.LayoutParams(-1,-2));
        fields.addView(text("Для ARM32 требуется MatriX.141.10 или новее. Рекомендуемое значение для проектора — MatriX.152; latest автоматически выбирает последний релиз.",12,TEXT_MUTED,false));
        gap(fields,10);

        Switch check = new Switch(this);
        check.setText("Сверять размер бинарника после загрузки");
        check.setTextColor(TEXT_PRIMARY);
        check.setChecked(currentCheckFile);
        styleSwitch(check);

        fields.addView(check);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Параметры TorrServer")
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Сохранить",null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int portValue = Integer.parseInt(port.getText().toString().trim());
                String releaseValue = release.getText().toString().trim();
                store.saveTorrentModuleSettings(portValue,releaseValue,check.isChecked());
                prefs.edit().putBoolean("config_restart_pending",true).apply();
                Toast.makeText(this,"Параметры TorrServer сохранены. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private EditText torrentNumberField(LinearLayout parent,String label,int value,String hint) {
        parent.addView(text(label,13,ACCENT_FOCUS,true));
        EditText input = new EditText(this);
        input.setTextColor(TEXT_PRIMARY);
        input.setHintTextColor(TEXT_MUTED);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(value));
        input.setHint(hint);
        input.setBackground(shape(PANEL,OUTLINE));
        styleField(input);

        parent.addView(input,new LinearLayout.LayoutParams(-1,-2));
        gap(parent,8);
        return input;
    }

    private void editTorrentEngineSettings() {
        final LampacConfigStore store;
        final org.json.JSONObject settings;
        final org.json.JSONObject bitTorr;
        try {
            store = new LampacConfigStore(this);
            settings = store.getTorrentEngineSettings();
            bitTorr = settings.getJSONObject("BitTorr");
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось открыть settings.json: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        fields.addView(text("ПРОИЗВОДИТЕЛЬНОСТЬ",12,ACCENT_FOCUS,true));
        fields.addView(text("Для HAKU с ограниченной оперативной памятью начните с 96–256 MiB. Слишком большой кэш может вызвать нехватку RAM и остановку сервера.",12,TEXT_MUTED,false));
        gap(fields,8);

        EditText cache = new EditText(this);
        cache.setTextColor(TEXT_PRIMARY);
        cache.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        cache.setSingleLine(true);
        cache.setText(String.valueOf(Math.max(1L,bitTorr.optLong("CacheSize",100663296L)/(1024L*1024L))));
        cache.setHint("Кэш, MiB (16–1024)");
        cache.setBackground(shape(PANEL,OUTLINE));
        fields.addView(text("Размер кэша, MiB",13,ACCENT_FOCUS,true));
        styleField(cache);

        fields.addView(cache,new LinearLayout.LayoutParams(-1,-2));
        gap(fields,8);

        EditText connections = new EditText(this);
        connections.setTextColor(TEXT_PRIMARY);
        connections.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        connections.setSingleLine(true);
        connections.setText(String.valueOf(bitTorr.optInt("ConnectionsLimit",25)));
        connections.setHint("Одновременные соединения (1–200)");
        connections.setBackground(shape(PANEL,OUTLINE));
        fields.addView(text("Лимит соединений",13,ACCENT_FOCUS,true));
        styleField(connections);

        fields.addView(connections,new LinearLayout.LayoutParams(-1,-2));
        gap(fields,12);

        fields.addView(text("ПАПКА ДИСКОВОГО КЭША",12,ACCENT_FOCUS,true));
        EditText savePath = new EditText(this);
        savePath.setTextColor(TEXT_PRIMARY);
        savePath.setHintTextColor(TEXT_MUTED);
        savePath.setSingleLine(true);
        savePath.setText(bitTorr.optString("TorrentsSavePath",""));
        savePath.setHint("Например: /opt/lampac/data/ts/cache");
        savePath.setBackground(shape(PANEL,OUTLINE));
        styleField(savePath);

        fields.addView(savePath,new LinearLayout.LayoutParams(-1,-2));
        fields.addView(text("Для UseDisk нужна существующая или доступная для создания папка в файловой системе Debian PRoot. Пустой путь отключает дисковый кэш.",12,TEXT_MUTED,false));
        gap(fields,12);

        EditText readAhead = torrentNumberField(fields,"Доля кэша перед головкой чтения, %",bitTorr.optInt("ReaderReadAHead",95),"5–100");
        EditText preload = torrentNumberField(fields,"Предзагрузка кэша, %",bitTorr.optInt("PreloadCache",50),"0–100");
        EditText disconnectTimeout = torrentNumberField(fields,"Тайм-аут отключения торрента, сек",bitTorr.optInt("TorrentDisconnectTimeout",180),"10–3600");
        EditText downloadLimit = torrentNumberField(fields,"Ограничение загрузки, кБ/с (0 — без лимита)",bitTorr.optInt("DownloadRateLimit",0),"0");
        EditText uploadLimit = torrentNumberField(fields,"Ограничение отдачи, кБ/с (0 — без лимита)",bitTorr.optInt("UploadRateLimit",0),"0");
        EditText peersPort = torrentNumberField(fields,"Порт входящих пиров (0 — автоматически)",bitTorr.optInt("PeersListenPort",0),"0–65535");

        String[] keys = {
                "DisableDHT","DisablePEX","DisableTCP","DisableUPNP","DisableUTP",
                "DisableUpload","UseDisk","RemoveCacheOnDrop","ResponsiveMode",
                "EnableIPv6","ForceEncrypt","EnableDLNA","EnableRutorSearch"
        };
        String[] labels = {
                "Отключить DHT","Отключить PEX","Отключить TCP","Отключить UPnP",
                "Отключить UTP","Запретить отдачу другим пользователям",
                "Использовать дисковый кэш","Удалять кэш при удалении раздачи",
                "Режим отзывчивого воспроизведения","Включить IPv6",
                "Требовать шифрование соединений","Включить DLNA",
                "Включить поиск Rutor"
        };
        java.util.LinkedHashMap<String,Switch> toggles = new java.util.LinkedHashMap<>();
        fields.addView(text("СЕТЬ И КЭШ",12,ACCENT_FOCUS,true));
        for(int i=0;i<keys.length;i++) {
            final String key=keys[i];
            Switch toggle=new Switch(this);
            toggle.setText(labels[i]);
            toggle.setTextColor(TEXT_PRIMARY);
            toggle.setTextSize(14);
            toggle.setChecked(bitTorr.optBoolean(key,false));
            toggles.put(key,toggle);
            styleSwitch(toggle);

            fields.addView(toggle);
            gap(fields,4);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Настройки BitTorrent")
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Сохранить",null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                int cacheMiB = Integer.parseInt(cache.getText().toString().trim());
                int connectionLimit = Integer.parseInt(connections.getText().toString().trim());
                int readAheadValue = Integer.parseInt(readAhead.getText().toString().trim());
                int preloadValue = Integer.parseInt(preload.getText().toString().trim());
                int timeoutValue = Integer.parseInt(disconnectTimeout.getText().toString().trim());
                int downloadLimitValue = Integer.parseInt(downloadLimit.getText().toString().trim());
                int uploadLimitValue = Integer.parseInt(uploadLimit.getText().toString().trim());
                int peersPortValue = Integer.parseInt(peersPort.getText().toString().trim());
                String savePathValue = savePath.getText().toString().trim();
                if(cacheMiB<16||cacheMiB>1024) throw new IllegalArgumentException("Кэш должен быть от 16 до 1024 MiB.");
                if(connectionLimit<1||connectionLimit>200) throw new IllegalArgumentException("Лимит соединений должен быть от 1 до 200.");
                if(readAheadValue<5||readAheadValue>100) throw new IllegalArgumentException("Доля кэша должна быть от 5 до 100%.");
                if(preloadValue<0||preloadValue>100) throw new IllegalArgumentException("Предзагрузка должна быть от 0 до 100%.");
                if(timeoutValue<10||timeoutValue>3600) throw new IllegalArgumentException("Тайм-аут должен быть от 10 до 3600 секунд.");
                if(downloadLimitValue<0||downloadLimitValue>999999||uploadLimitValue<0||uploadLimitValue>999999)
                    throw new IllegalArgumentException("Ограничение скорости должно быть от 0 до 999999 кБ/с.");
                if(peersPortValue<0||peersPortValue>65535) throw new IllegalArgumentException("Порт пиров должен быть 0–65535.");
                if(savePathValue.length()>4096) throw new IllegalArgumentException("Путь к дисковому кэшу слишком длинный.");
                if(toggles.get("UseDisk").isChecked() && (savePathValue.isEmpty() || !savePathValue.startsWith("/")))
                    throw new IllegalArgumentException("Для дискового кэша укажите абсолютный путь внутри Debian PRoot.");
                org.json.JSONObject updated = new org.json.JSONObject(settings.toString());
                org.json.JSONObject updatedBitTorr = updated.getJSONObject("BitTorr");
                updatedBitTorr.put("CacheSize",cacheMiB*1024L*1024L);
                updatedBitTorr.put("ConnectionsLimit",connectionLimit);
                updatedBitTorr.put("ReaderReadAHead",readAheadValue);
                updatedBitTorr.put("PreloadCache",preloadValue);
                updatedBitTorr.put("TorrentDisconnectTimeout",timeoutValue);
                updatedBitTorr.put("DownloadRateLimit",downloadLimitValue);
                updatedBitTorr.put("UploadRateLimit",uploadLimitValue);
                updatedBitTorr.put("PeersListenPort",peersPortValue);
                updatedBitTorr.put("TorrentsSavePath",savePathValue);
                for(java.util.Map.Entry<String,Switch> item:toggles.entrySet())
                    updatedBitTorr.put(item.getKey(),item.getValue().isChecked());
                store.saveTorrentEngineSettings(updated);
                // Preserve user-selected TorrServer values instead of applying the automatic first-run 4K profile.
                prefs.edit()
                        .putBoolean("config_restart_pending",true)
                        .putBoolean("torr_4k_profile_applied",true)
                        .apply();
                Toast.makeText(this,"Настройки BitTorrent сохранены. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private void editTorrentTrackerSettings() {
        final LampacConfigStore store;
        final org.json.JSONObject settings;
        final org.json.JSONObject bitTorr;
        try {
            store = new LampacConfigStore(this);
            settings = store.getTorrentEngineSettings();
            bitTorr = settings.getJSONObject("BitTorr");
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось открыть настройки трекеров: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        fields.addView(text("РЕЖИМ РЕТРЕКЕРОВ",12,ACCENT_FOCUS,true));
        String[] modes = {
                "0 • Не добавлять ретрекеры",
                "1 • Добавлять ретрекеры",
                "2 • Удалять ретрекеры",
                "3 • Заменять ретрекеры"
        };
        android.widget.Spinner mode = new android.widget.Spinner(this);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                this,android.R.layout.simple_spinner_item,modes);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mode.setAdapter(adapter);
        int currentMode = bitTorr.optInt("RetrackersMode",1);
        mode.setSelection(currentMode>=0&&currentMode<=3?currentMode:1);
        fields.addView(mode);
        fields.addView(text("Режим 1 обычно подходит для обычного просмотра. Режим 3 заменяет исходные ретрекеры списком TorrServer.",12,TEXT_MUTED,false));
        gap(fields,12);

        fields.addView(text("ВНЕШНИЙ СПИСОК ТРЕКЕРОВ",12,ACCENT_FOCUS,true));
        EditText listUrl = new EditText(this);
        listUrl.setTextColor(TEXT_PRIMARY);
        listUrl.setHintTextColor(TEXT_MUTED);
        listUrl.setSingleLine(true);
        listUrl.setText(bitTorr.optString("TrackersListURL",""));
        listUrl.setHint("https://example.org/trackers.txt");
        listUrl.setBackground(shape(PANEL,OUTLINE));
        styleField(listUrl);

        fields.addView(listUrl,new LinearLayout.LayoutParams(-1,-2));
        fields.addView(text("Пустое поле использует встроенные зеркала TorrServer. Пользовательский URL проверяется первым, затем TorrServer пробует зеркала.",12,TEXT_MUTED,false));
        gap(fields,10);

        fields.addView(text("СВОЙ СПИСОК ANNOUNCE-АДРЕСОВ",12,ACCENT_FOCUS,true));
        EditText trackers = new EditText(this);
        trackers.setTextColor(TEXT_PRIMARY);
        trackers.setHintTextColor(TEXT_MUTED);
        trackers.setTextSize(13);
        trackers.setGravity(Gravity.TOP|Gravity.START);
        trackers.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        trackers.setTypeface(android.graphics.Typeface.MONOSPACE);
        trackers.setMinLines(7);
        trackers.setText(bitTorr.optString("DefaultTrackers",""));
        trackers.setHint("http://tracker.example/announce\nudp://tracker.example:6969/announce");
        trackers.setPadding(dp(10),dp(8),dp(10),dp(8));
        trackers.setBackground(shape(PANEL,OUTLINE));
        styleField(trackers);

        fields.addView(trackers,new LinearLayout.LayoutParams(-1,-2));
        fields.addView(text("Один адрес на строку. Поддерживаются http://, https://, udp://, ws:// и wss://. Пустой список оставляет стандартные значения TorrServer.",12,TEXT_MUTED,false));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Трекеры и ретрекеры")
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Сохранить",null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String url = listUrl.getText().toString().trim();
                String trackerText = trackers.getText().toString().replace("\\r","").trim();
                if(!url.isEmpty()&&!url.matches("(?i)^https?://\\S+$"))
                    throw new IllegalArgumentException("URL списка должен начинаться с http:// или https://.");
                if(trackerText.length()>65536) throw new IllegalArgumentException("Список трекеров слишком большой (максимум 64 КБ).");
                String[] rows = trackerText.isEmpty()?new String[0]:trackerText.split("\\n");
                if(rows.length>300) throw new IllegalArgumentException("Допускается не более 300 announce-адресов.");
                for(String row:rows) {
                    String item=row.trim();
                    if(item.isEmpty()) continue;
                    if(item.length()>2048||!item.matches("(?i)^(https?|udp|wss?)://\\S+$"))
                        throw new IllegalArgumentException("Некорректный announce-адрес: "+item);
                }
                org.json.JSONObject updated = new org.json.JSONObject(settings.toString());
                org.json.JSONObject updatedBitTorr = updated.getJSONObject("BitTorr");
                updatedBitTorr.put("RetrackersMode",mode.getSelectedItemPosition());
                updatedBitTorr.put("TrackersListURL",url);
                updatedBitTorr.put("DefaultTrackers",trackerText);
                store.saveTorrentEngineSettings(updated);
                prefs.edit()
                        .putBoolean("config_restart_pending",true)
                        .putBoolean("torr_4k_profile_applied",true)
                        .apply();
                Toast.makeText(this,"Список трекеров сохранён. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
    }

    private void renderConfigEntries(boolean sources) {
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            java.util.List<LampacConfigStore.Entry> allEntries = store.list(sources);
            if (allEntries.isEmpty()) {
                content.addView(text("Установленные элементы не найдены. Сначала установите и запустите Lampac.",15,TEXT_MUTED,false));
                return;
            }

            int enabledCount = 0;
            java.util.LinkedHashSet<String> categories = new java.util.LinkedHashSet<>();
            for (LampacConfigStore.Entry entry : allEntries) {
                if (entry.enabled) enabledCount++;
                categories.add(entry.category);
            }
            content.addView(text("Включено: "+enabledCount+" из "+allEntries.size()+" • категорий: "+categories.size(),14,ACCENT_FOCUS,true));
            content.addView(text("Переключатели сохраняются в init.conf. Изменения вступят в силу после перезапуска Lampac. Модуль с enable=false в manifest.json нельзя включить из этого меню.",12,TEXT_MUTED,false));
            gap(content,10);

            EditText search = new EditText(this);
            search.setSingleLine(true);
            search.setTextColor(TEXT_PRIMARY);
            search.setHintTextColor(TEXT_MUTED);
            search.setTextSize(15);
            search.setHint(sources ? "Поиск источника по названию" : "Поиск модуля по названию");
            search.setPadding(dp(12),dp(8),dp(12),dp(8));
            search.setBackground(shape(PANEL,OUTLINE));
            styleField(search);
            content.addView(search,new LinearLayout.LayoutParams(-1,dp(54)));
            gap(content,8);

            java.util.List<String> categoryOptions = new java.util.ArrayList<>();
            categoryOptions.add("Все категории");
            categoryOptions.addAll(categories);
            android.widget.Spinner categoryFilter = new android.widget.Spinner(this);
        styleSpinner(categoryFilter);
            android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(
                    this,android.R.layout.simple_spinner_item,categoryOptions);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            categoryFilter.setAdapter(adapter);
            content.addView(categoryFilter,new LinearLayout.LayoutParams(-1,dp(48)));
            gap(content,8);

            TextView visibleSummary = text("",13,TEXT_MUTED,false);
            content.addView(visibleSummary);
            gap(content,6);
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            content.addView(rows,new LinearLayout.LayoutParams(-1,-2));

            Runnable[] rebuild = new Runnable[1];
            rebuild[0] = () -> {
                String query = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                String selectedCategory = String.valueOf(categoryFilter.getSelectedItem());
                java.util.List<LampacConfigStore.Entry> visible = new java.util.ArrayList<>();
                for (LampacConfigStore.Entry entry : allEntries) {
                    if (!"Все категории".equals(selectedCategory) && !entry.category.equals(selectedCategory)) continue;
                    if (!query.isEmpty() && !entry.name.toLowerCase(java.util.Locale.ROOT).contains(query)
                            && !entry.category.toLowerCase(java.util.Locale.ROOT).contains(query)) continue;
                    visible.add(entry);
                }
                int active = 0;
                for (LampacConfigStore.Entry entry : visible) if (entry.enabled) active++;
                visibleSummary.setText("Показано: "+visible.size()+" • включено: "+active);
                rows.removeAllViews();
                if (visible.isEmpty()) {
                    rows.addView(text("По заданному фильтру ничего не найдено.",14,TEXT_MUTED,false));
                    return;
                }

                String previous = "";
                for (LampacConfigStore.Entry entry : visible) {
                    if (!entry.category.equals(previous)) {
                        previous = entry.category;
                        int groupTotal = 0, groupEnabled = 0;
                        for (LampacConfigStore.Entry candidate : allEntries) {
                            if (candidate.category.equals(entry.category)) {
                                groupTotal++;
                                if (candidate.enabled) groupEnabled++;
                            }
                        }
                        gap(rows,12);
                        LinearLayout header = new LinearLayout(this);
                        header.setOrientation(LinearLayout.HORIZONTAL);
                        header.setGravity(Gravity.CENTER_VERTICAL);
                        TextView title = text(categoryTitle(entry.category)+"  "+groupEnabled+"/"+groupTotal,13,ACCENT_FOCUS,true);
                        header.addView(title,new LinearLayout.LayoutParams(0,dp(42),1));
                        rows.addView(header,new LinearLayout.LayoutParams(-1,-2));

                        LinearLayout groupActions = new LinearLayout(this);
                        groupActions.setOrientation(LinearLayout.HORIZONTAL);
                        Button enableGroup = button("Включить группу",false,()->{
                            try {
                                store.setCategoryEnabled(entry.category,true);
                                prefs.edit().putBoolean("config_restart_pending",true).apply();
                                Toast.makeText(this,"Категория включена. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                                showDashboard(selectedSection);
                            } catch(Exception error) {
                                Toast.makeText(this,"Не удалось включить категорию: "+error.getMessage(),Toast.LENGTH_LONG).show();
                            }
                        });
                        enableGroup.setTextSize(12);
                        enableGroup.setMinHeight(dp(40));
                        Button disableGroup = button("Отключить группу",false,()->{
                            AlertDialog groupDialog = new AlertDialog.Builder(this)
                                    .setTitle("Отключить категорию?")
                                    .setMessage("Все элементы категории "+entry.category+" перестанут загружаться после перезапуска Lampac.")
                                    .setNegativeButton("Отмена",null)
                                    .setPositiveButton("Отключить",(dialog,which)->{
                                        try {
                                            store.setCategoryEnabled(entry.category,false);
                                            prefs.edit().putBoolean("config_restart_pending",true).apply();
                                            Toast.makeText(this,"Категория отключена. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                                            showDashboard(selectedSection);
                                        } catch(Exception error) {
                                            Toast.makeText(this,"Не удалось отключить категорию: "+error.getMessage(),Toast.LENGTH_LONG).show();
                                        }
                                    }).create();
                            showStyledDialog(groupDialog);
                        });
                        disableGroup.setTextSize(12);
                        disableGroup.setMinHeight(dp(40));
                        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(0,dp(42),1);
                        actionParams.rightMargin=dp(5);
                        groupActions.addView(enableGroup,actionParams);
                        groupActions.addView(disableGroup,new LinearLayout.LayoutParams(0,dp(42),1));
                        rows.addView(groupActions,new LinearLayout.LayoutParams(-1,-2));
                        gap(rows,5);
                    }

                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(14),dp(7),dp(14),dp(7));
                    row.setBackground(shape(SURFACE, OUTLINE));
                    TextView name = text(entry.name,15,TEXT_PRIMARY,true);
                    row.addView(name,new LinearLayout.LayoutParams(0,dp(54),1));
                    if (!entry.manifestEnabled) {
                        TextView locked = text("В манифесте выкл.",13,Color.rgb(255,190,120),true);
                        row.addView(locked);
                    } else {
                        Switch toggle = new Switch(this);
                        toggle.setText(entry.enabled ? "Вкл." : "Выкл.");
                        toggle.setTextColor(TEXT_MUTED);
                        toggle.setChecked(entry.enabled);
                        toggle.setOnCheckedChangeListener((view,on)->{
                            try {
                                store.setEnabled(entry.name,sources,on);
                                prefs.edit().putBoolean("config_restart_pending",true).apply();
                                toggle.setText(on ? "Вкл." : "Выкл.");
                                if(status!=null) status.setText("Конфигурация изменена • нужен перезапуск Lampac");
                                showDashboard(selectedSection);
                            } catch(Exception error) {
                                toggle.setOnCheckedChangeListener(null);
                                toggle.setChecked(!on);
                                toggle.setOnCheckedChangeListener((v,checked)->{
                                    try {
                                        store.setEnabled(entry.name,sources,checked);
                                        prefs.edit().putBoolean("config_restart_pending",true).apply();
                                        showDashboard(selectedSection);
                                    } catch(Exception failure) {
                                        Toast.makeText(this,"Не удалось сохранить: "+failure.getMessage(),Toast.LENGTH_LONG).show();
                                    }
                                });
                                Toast.makeText(this,"Не удалось изменить "+entry.name+": "+error.getMessage(),Toast.LENGTH_LONG).show();
                            }
                        });
                        styleSwitch(toggle);

                        row.addView(toggle);
                    }
                    Button configure = button("Параметры",false,()->editModuleConfig(entry.name));
                    configure.setTextSize(12);
                    configure.setMinHeight(dp(42));
                    row.addView(configure);
                    LinearLayout.LayoutParams rp=lp(-1,-2);
                    rp.bottomMargin=dp(5);
                    rows.addView(row,rp);
                }
            };

            search.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                @Override public void onTextChanged(CharSequence s,int start,int before,int count) { rebuild[0].run(); }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
            categoryFilter.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(android.widget.AdapterView<?> parent,View view,int position,long id) { rebuild[0].run(); }
                @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
            });
            rebuild[0].run();
            gap(content,14);
            addButton("Применить изменения • перезапустить Lampac",true,()->confirmRestartForConfig());
        } catch(Exception error) {
            content.addView(text("Не удалось прочитать конфигурацию Lampac: "+error.getMessage(),14,Color.rgb(255,170,120),false));
            addButton("Открыть Lampa",false,()->openServer(LOCAL_SERVER));
        }
    }

    private void editModuleConfig(String moduleName) {
        final LampacConfigStore store;
        final org.json.JSONObject current;
        final org.json.JSONObject template;
        try {
            store = new LampacConfigStore(this);
            current = store.getModuleConfig(moduleName);
            template = store.getModuleTemplate(moduleName);
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось открыть настройки: "+error.getMessage(),Toast.LENGTH_LONG).show();
            return;
        }

        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        java.util.Iterator<String> currentKeys = current.keys();
        while(currentKeys.hasNext()) keys.add(currentKeys.next());
        java.util.Iterator<String> templateKeys = template.keys();
        while(templateKeys.hasNext()) keys.add(templateKeys.next());

        if(keys.isEmpty()) {
            Toast.makeText(this,"Для этого модуля нет отдельной схемы параметров. Используйте общий редактор init.conf.",Toast.LENGTH_LONG).show();
            editRawConfig();
            return;
        }

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(12),dp(8),dp(12),dp(8));
        java.util.LinkedHashMap<String,EditText> textFields = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,Switch> boolFields = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String,Object> samples = new java.util.LinkedHashMap<>();
        java.util.HashSet<String> secretFields = new java.util.HashSet<>();

        fields.addView(text("Параметры читаются из init.merge.example.json и текущего init.conf. Пароли и токены не показываются повторно: пустое поле сохраняет прежнее значение.",12,TEXT_MUTED,false));
        gap(fields,10);

        for(String key : keys) {
            Object sample = current.has(key) ? current.opt(key) : template.opt(key);
            if(sample == org.json.JSONObject.NULL) sample = "";
            samples.put(key,sample);
            boolean secret = key.matches("(?i).*(pass(word)?|pwd|token|secret|cookie|authorization|api.?key|private.?key).*");
            if(secret) secretFields.add(key);

            fields.addView(text(key,13,ACCENT_FOCUS,true));
            if(sample instanceof Boolean) {
                Switch toggle = new Switch(this);
                toggle.setText((Boolean)sample ? "Включено" : "Выключено");
                toggle.setTextColor(TEXT_PRIMARY);
                toggle.setChecked((Boolean)sample);
                toggle.setOnCheckedChangeListener((v,on)->toggle.setText(on ? "Включено" : "Выключено"));
                boolFields.put(key,toggle);
                styleSwitch(toggle);

                fields.addView(toggle);
            } else {
                EditText input = new EditText(this);
                input.setTextColor(TEXT_PRIMARY);
                input.setHintTextColor(TEXT_MUTED);
                input.setTextSize(14);
                input.setSingleLine(!(sample instanceof org.json.JSONObject) && !(sample instanceof org.json.JSONArray));
                input.setPadding(dp(10),dp(7),dp(10),dp(7));
                input.setBackground(shape(PANEL,OUTLINE));
                if(sample instanceof org.json.JSONObject || sample instanceof org.json.JSONArray) {
                    input.setMinLines(3);
                    input.setGravity(Gravity.TOP|Gravity.START);
                    input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    input.setTypeface(android.graphics.Typeface.MONOSPACE);
                    input.setText(sample.toString());
                } else if(secret) {
                    input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
                    input.setHint(current.has(key) ? "Сохранено • пустое поле оставит значение" : "Необязательно • введите значение");
                } else {
                    if(sample instanceof Number) input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
                    else input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                    if(sample != null) input.setText(String.valueOf(sample));
                    else input.setHint("Введите значение");
                }
                textFields.put(key,input);
                styleField(input);

                fields.addView(input,new LinearLayout.LayoutParams(-1,-2));
            }
            gap(fields,8);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(fields);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Настройки • "+moduleName)
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Сохранить",null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                org.json.JSONObject updated = new org.json.JSONObject(current.toString());
                for(java.util.Map.Entry<String,Switch> item : boolFields.entrySet())
                    updated.put(item.getKey(),item.getValue().isChecked());
                for(java.util.Map.Entry<String,EditText> item : textFields.entrySet()) {
                    String key=item.getKey();
                    String value=item.getValue().getText().toString().trim();
                    Object sample=samples.get(key);
                    if(secretFields.contains(key) && value.isEmpty()) continue;
                    if(sample instanceof org.json.JSONObject) updated.put(key,new org.json.JSONObject(value));
                    else if(sample instanceof org.json.JSONArray) updated.put(key,new org.json.JSONArray(value));
                    else if(sample instanceof Integer || sample instanceof Long) updated.put(key,Long.parseLong(value));
                    else if(sample instanceof Number) updated.put(key,Double.parseDouble(value));
                    else updated.put(key,value);
                }
                store.saveModuleConfig(moduleName,updated);
                prefs.edit().putBoolean("config_restart_pending",true).apply();
                Toast.makeText(this,"Настройки "+moduleName+" сохранены. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                dialog.dismiss();
            } catch(Exception error) {
                Toast.makeText(this,"Не сохранено: проверьте значения. "+error.getMessage(),Toast.LENGTH_LONG).show();
            }
        }));
        showStyledDialog(dialog);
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
        AlertDialog restartDialog = new AlertDialog.Builder(this)
                .setTitle("Перезапустить Lampac?")
                .setMessage("Текущий просмотр остановится. Сервер перечитает init.conf и запустится с новыми настройками.")
                .setNegativeButton("Отмена",null)
                .setPositiveButton("Перезапустить",(dialog,which)->{
                    prefs.edit().putBoolean("config_restart_pending",false).apply();
                    stopRuntime();
                    handler.postDelayed(()->startRuntime(LampacRuntimeService.ACTION_START),1800);
                    showDashboard(selectedSection);
                }).create();
        showStyledDialog(restartDialog);
    }

    private void editServerPort(String section,String field,int defaultValue) {
        EditText input=new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        try { input.setText(String.valueOf(new LampacConfigStore(this).getPort(section,field,defaultValue))); }
        catch(Exception ignored) { input.setText(String.valueOf(defaultValue)); }
        styleField(input);
        AlertDialog portDialog = new AlertDialog.Builder(this).setTitle("Порт "+(field.equals("port")?"HTTP":"TorrServer"))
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
                }).create();
        showStyledDialog(portDialog);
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
        editor.setTextColor(TEXT_PRIMARY);
        editor.setHintTextColor(TEXT_MUTED);
        editor.setTextSize(13);
        editor.setGravity(Gravity.TOP | Gravity.START);
        editor.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setMinLines(14);
        editor.setPadding(dp(12),dp(10),dp(12),dp(10));
        styleField(editor);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(editor);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Расширенный редактор init.conf")
                .setMessage("Изменяйте только известные параметры Lampac. Ошибки в конфигурации могут помешать запуску сервера.")
                .setView(scroll)
                .setNegativeButton("Отмена",null)
                .setNeutralButton("Проверить JSON",null)
                .setPositiveButton("Сохранить",null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    new org.json.JSONObject(editor.getText().toString());
                    Toast.makeText(this,"JSON корректен.",Toast.LENGTH_SHORT).show();
                } catch(Exception invalid) {
                    Toast.makeText(this,"Ошибка JSON: "+invalid.getMessage(),Toast.LENGTH_LONG).show();
                }
            });
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    store.saveRaw(editor.getText().toString());
                    prefs.edit().putBoolean("config_restart_pending",true).apply();
                    Toast.makeText(this,"Конфигурация сохранена с резервной копией. Перезапустите Lampac для применения.",Toast.LENGTH_LONG).show();
                    dialog.dismiss();
                } catch(Exception error) {
                    Toast.makeText(this,"Не сохранено: "+error.getMessage(),Toast.LENGTH_LONG).show();
                }
            });
        });
        showStyledDialog(dialog);
    }

    private void restoreConfigBackup() {
        try {
            LampacConfigStore store = new LampacConfigStore(this);
            if (!store.hasBackup()) {
                Toast.makeText(this,"Резервная копия ещё не создана.",Toast.LENGTH_LONG).show();
                return;
            }
            AlertDialog backupDialog = new AlertDialog.Builder(this).setTitle("Восстановить init.conf?")
                    .setMessage("Текущая конфигурация будет заменена последней резервной копией. Перед восстановлением текущий файл также будет сохранён.")
                    .setNegativeButton("Отмена",null)
                    .setPositiveButton("Восстановить",(dialog,which)->{
                        try {
                            new LampacConfigStore(this).restoreBackup();
                            prefs.edit().putBoolean("config_restart_pending",true).apply();
                            Toast.makeText(this,"Резервная копия восстановлена. Перезапустите Lampac.",Toast.LENGTH_LONG).show();
                        } catch(Exception error) { Toast.makeText(this,"Ошибка восстановления: "+error.getMessage(),Toast.LENGTH_LONG).show(); }
                    }).create();
            showStyledDialog(backupDialog);
        } catch(Exception error) {
            Toast.makeText(this,"Не удалось проверить резервную копию: "+error.getMessage(),Toast.LENGTH_LONG).show();
        }
    }

    private static final int REQUEST_EXPORT_LAMPAC_LOG = 9119;
    private static final int REQUEST_WRITE_LOG_PERMISSION = 9120;

    private void exportLampacLog() {
        java.io.File log = new java.io.File(getFilesDir(), "lampac.log");
        java.io.File backup = new java.io.File(getFilesDir(), "lampac.log.1");
        if (!log.isFile() && !backup.isFile()) {
            Toast.makeText(this, "Журнал пока пуст. Запустите Lampac и повторите запрос, затем экспортируйте журнал.", Toast.LENGTH_LONG).show();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_WRITE_LOG_PERMISSION);
            return;
        }
        saveLampacLogToDownloads();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_WRITE_LOG_PERMISSION) return;
        if (grantResults.length > 0 && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            saveLampacLogToDownloads();
        } else {
            saveLampacLogToAppFolder();
        }
    }

    private void saveLampacLogToDownloads() {
        java.io.File directory = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            saveLampacLogToAppFolder();
            return;
        }
        java.io.File destination = new java.io.File(directory, "lampac-log.txt");
        try {
            copyLampacLogs(destination);
            Toast.makeText(this, "Журнал сохранён: Download/lampac-log.txt", Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, "Не удалось сохранить в Download: " + error.getMessage(), Toast.LENGTH_LONG).show();
            saveLampacLogToAppFolder();
        }
    }

    private void saveLampacLogToAppFolder() {
        java.io.File directory = getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
        if (directory == null || (!directory.isDirectory() && !directory.mkdirs())) {
            Toast.makeText(this, "Не удалось создать папку для журнала.", Toast.LENGTH_LONG).show();
            return;
        }
        java.io.File destination = new java.io.File(directory, "lampac-log.txt");
        try {
            copyLampacLogs(destination);
            Toast.makeText(this, "Журнал сохранён в Android/data/dev.haku.lampac/files/Download/lampac-log.txt", Toast.LENGTH_LONG).show();
        } catch (Exception error) {
            Toast.makeText(this, "Ошибка сохранения журнала: " + error.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private final Object webViewErrorLogLock = new Object();
    private static final long MAX_WEBVIEW_ERROR_LOG_BYTES = 512L * 1024L;

    private void appendWebViewHttpError(String rawUrl, String method, int status,
                                        String reason, boolean mainFrame) {
        String safeUrl = "<unknown>";
        try {
            android.net.Uri uri = android.net.Uri.parse(rawUrl);
            safeUrl = uri.getScheme() + "://" + uri.getHost()
                    + (uri.getPort() < 0 ? "" : ":" + uri.getPort())
                    + (uri.getPath() == null ? "" : uri.getPath());
        } catch (Exception ignored) { }
        String cleanReason = reason == null ? "" : reason.toString()
                .replaceAll("[\\r\\n\\t]+", " ").replaceAll("(?i)(token|password|cookie|authorization|api[_-]?key)\\s*[:=]\\s*[^\\s,;]+", "$1=[REDACTED]");
        String line = System.currentTimeMillis() + " " + (method == null ? "?" : method)
                + " " + status + " mainFrame=" + mainFrame + " " + safeUrl
                + (cleanReason.isEmpty() ? "" : " [" + cleanReason + "]")
                + System.lineSeparator();
        synchronized (webViewErrorLogLock) {
            try {
                java.io.File log = new java.io.File(getFilesDir(), "webview-http-errors.log");
                byte[] bytes = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                if (log.isFile() && log.length() + bytes.length > MAX_WEBVIEW_ERROR_LOG_BYTES) {
                    java.io.File backup = new java.io.File(getFilesDir(), "webview-http-errors.log.1");
                    if (backup.exists()) backup.delete();
                    if (!log.renameTo(backup)) log.delete();
                }
                try (java.io.FileOutputStream output = new java.io.FileOutputStream(log, true)) {
                    output.write(bytes);
                    output.flush();
                }
            } catch (Exception ignored) { }
        }
    }

    private void copyLampacLogs(java.io.File destination) throws Exception {
        java.io.File backup = new java.io.File(getFilesDir(), "lampac.log.1");
        java.io.File current = new java.io.File(getFilesDir(), "lampac.log");
        try (OutputStream output = new java.io.FileOutputStream(destination, false)) {
            byte[] buffer = new byte[8192];
            if (backup.isFile()) try (InputStream input = new java.io.FileInputStream(backup)) {
                int count;
                while ((count = input.read(buffer)) != -1) if (count > 0) output.write(buffer, 0, count);
            }
            if (current.isFile()) try (InputStream input = new java.io.FileInputStream(current)) {
                int count;
                while ((count = input.read(buffer)) != -1) if (count > 0) output.write(buffer, 0, count);
            }
            for (String name : new String[]{"android-native-http.log.1", "android-native-http.log", "android-module-health.log", "webview-http-errors.log.1", "webview-http-errors.log"}) {
                java.io.File diagnostic = new java.io.File(getFilesDir(), name);
                if (diagnostic.isFile()) {
                    output.write((System.lineSeparator() + "===== " + name + " =====" + System.lineSeparator()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    try (InputStream input = new java.io.FileInputStream(diagnostic)) {
                        int count;
                        while ((count = input.read(buffer)) != -1) if (count > 0) output.write(buffer, 0, count);
                    }
                }
            }
            output.flush();
        }
        if (!destination.isFile() || destination.length() == 0) {
            throw new java.io.IOException("Файл журнала пуст.");
        }
    }

    private int probeLocalHttpStatus(String path) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LOCAL_SERVER + path).openConnection();
            connection.setConnectTimeout(2500);
            connection.setReadTimeout(3500);
            connection.setRequestMethod("GET");
            return connection.getResponseCode();
        } catch (Exception error) {
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private String fetchLocalBuildInfo() throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LOCAL_SERVER + "/version?type=build").openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            if (code != 200) throw new java.io.IOException("/version?type=build вернул HTTP " + code);
            try (InputStream input = connection.getInputStream();
                 java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    if (count == 0) continue;
                    if (output.size() + count > 2 * 1024 * 1024)
                        throw new java.io.IOException("Ответ диагностики превышает 2 МБ.");
                    output.write(buffer, 0, count);
                }
                return output.toString("UTF-8");
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void probeModulesAndRoutes() {
        if (status != null) status.setText("Проверяем модули Lampac и локальные маршруты…");
        new Thread(() -> {
            String report;
            try {
                org.json.JSONObject build = new org.json.JSONObject(fetchLocalBuildInfo());
                org.json.JSONObject assemblies = build.optJSONObject("assemblies");
                org.json.JSONArray modules = assemblies == null ? null : assemblies.optJSONArray("modules");
                java.util.LinkedHashSet<String> loaded = new java.util.LinkedHashSet<>();
                if (modules != null) {
                    for (int i = 0; i < modules.length(); i++) {
                        org.json.JSONObject module = modules.optJSONObject(i);
                        if (module != null) {
                            String name = module.optString("name", "");
                            if (!name.isEmpty()) loaded.add(name);
                        }
                    }
                }

                String[] required = {"Online", "LampaWeb"};
                String[] providers = {"Aladin", "HDVB", "Gencit", "FanCDN"};
                java.util.List<String> states = new java.util.ArrayList<>();
                for (String name : required) states.add(name + "=" + (containsIgnoreCase(loaded, name) ? "LOADED" : "MISSING"));
                for (String name : providers) states.add(name + "=" + (containsIgnoreCase(loaded, name) ? "LOADED" : "MISSING"));

                String[] routes = {"/", "/lampainit.js", "/online.js", "/lite/withsearch", "/externalids", "/lifeevents?memkey=__route_probe__", "/lite/events"};
                java.util.List<String> routeStates = new java.util.ArrayList<>();
                boolean has404 = false;
                for (String route : routes) {
                    int code = probeLocalHttpStatus(route);
                    routeStates.add(route + "=" + (code < 0 ? "NO RESPONSE" : "HTTP " + code));
                    if (code == 404) has404 = true;
                }

                String providerRouteState = probeAllOnlineRoutes();
                if (providerRouteState.contains("missing404=") && !providerRouteState.contains("missing404=0")) has404 = true;

                java.util.List<LampacConfigStore.Entry> configuredSources = new java.util.ArrayList<>();
                String configState;
                try {
                    configuredSources = new LampacConfigStore(this).list(true);
                    int enabled = 0;
                    for (LampacConfigStore.Entry entry : configuredSources) if (entry.enabled) enabled++;
                    configState = "sourcesEnabledByEffectiveConfig=" + enabled + "/" + configuredSources.size();
                } catch (Exception error) {
                    configState = "configReadError=" + error.getClass().getSimpleName() + ": " + safeDiagnostic(error.getMessage());
                }

                report = "time=" + new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                        + "\nLampacVersion=" + build.optString("version", "unknown")
                        + "\nProviderRoutes=" + providerRouteState
                        + "\nLoadedModules=" + String.join(",", loaded)
                        + "\nCoreModules=" + String.join(",", states)
                        + "\nRoutes=" + String.join(",", routeStates)
                        + "\n" + configState
                        + "\nResult=" + (has404 ? "LOCAL_ROUTE_404" : "NO_LOCAL_ROUTE_404");
            } catch (Exception error) {
                report = "Module health check failed: " + error.getClass().getSimpleName()
                        + ": " + safeDiagnostic(error.getMessage());
            }

            final String finalReport = report;
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(
                    new java.io.File(getFilesDir(), "android-module-health.log"), false)) {
                output.write((finalReport + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                output.flush();
                output.getFD().sync();
            } catch (Exception ignored) { }

            runOnUiThread(() -> {
                if (status != null) status.setText(finalReport.replace("\n", " • "));
                Toast.makeText(this, finalReport.contains("LOCAL_ROUTE_404")
                        ? "Обнаружен локальный HTTP 404. Экспортируйте журнал диагностики."
                        : "Проверка завершена. Экспортируйте журнал диагностики.",
                        Toast.LENGTH_LONG).show();
            });
        }, "lampac-module-health").start();
    }

    /**
     * Enumerate actual Online sources without starting any provider search.
     * OPTIONS checks endpoint routing only. A GET-only ASP.NET action returns
     * 405 when its route exists; an absent action returns 404.
     * External override hosts are skipped and never contacted.
     */
    private String probeAllOnlineRoutes() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LOCAL_SERVER + "/lite/events").openConnection();
            connection.setConnectTimeout(3000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("GET");
            int listStatus = connection.getResponseCode();
            if (listStatus != 200)
                return "eventsHTTP=" + listStatus + "; routeProbe=not-run";

            org.json.JSONArray sources;
            try (InputStream input = connection.getInputStream();
                 java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    if (count == 0) continue;
                    if (output.size() + count > 2 * 1024 * 1024)
                        throw new java.io.IOException("Online sources response exceeds 2 MB");
                    output.write(buffer, 0, count);
                }
                sources = new org.json.JSONArray(output.toString("UTF-8"));
            } finally {
                connection.disconnect();
                connection = null;
            }

            java.util.LinkedHashMap<String, String> localRoutes = new java.util.LinkedHashMap<>();
            java.util.LinkedHashSet<String> externalHosts = new java.util.LinkedHashSet<>();
            int externalSkipped = 0;
            for (int i = 0; i < sources.length(); i++) {
                org.json.JSONObject source = sources.optJSONObject(i);
                if (source == null) continue;
                String sourceUrl = source.optString("url", "");
                String sourceName = source.optString("name", source.optString("balanser", "source-" + i));
                try {
                    android.net.Uri uri = android.net.Uri.parse(sourceUrl);
                    String host = uri.getHost();
                    int port = uri.getPort();
                    boolean localHost = "127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host);
                    boolean localPort = port == -1 || port == 9118;
                    String routePath = uri.getPath();
                    if (!localHost || !localPort) {
                        externalSkipped++;
                        String authority = uri.getScheme() + "://" + (host == null ? "<relative>" : host)
                                + (port < 0 ? "" : ":" + port);
                        if (externalHosts.size() < 10) externalHosts.add(authority);
                        continue;
                    }
                    if (routePath == null || !routePath.startsWith("/lite/")) continue;
                    if (!localRoutes.containsKey(routePath)) localRoutes.put(routePath, sourceName);
                } catch (Exception ignored) { }
            }

            int mapped = 0, missing = 0, requestErrors = 0, otherStatus = 0;
            java.util.List<String> missingPaths = new java.util.ArrayList<>();
            java.util.List<String> otherPaths = new java.util.ArrayList<>();
            for (java.util.Map.Entry<String, String> route : localRoutes.entrySet()) {
                // Online/ModInit applies a 10 requests/second WAF limit to /lite/.
                // Keep this diagnostic below that rate instead of causing its own 429s.
                if (mapped + missing + requestErrors + otherStatus > 0) {
                    try { Thread.sleep(120); }
                    catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return "eventsHTTP=200; sources=" + sources.length()
                                + "; routeProbe=interrupted; checked="
                                + (mapped + missing + requestErrors + otherStatus);
                    }
                }
                int code = probeLocalMethodStatus(route.getKey(), "OPTIONS");
                if (code == 404) {
                    missing++;
                    if (missingPaths.size() < 20) missingPaths.add(route.getValue() + ":" + route.getKey());
                } else if (code < 0) {
                    requestErrors++;
                    if (otherPaths.size() < 20) otherPaths.add(route.getValue() + ":" + route.getKey() + "=NO_RESPONSE");
                } else if (code == 405 || (code >= 200 && code < 400)) {
                    mapped++;
                } else {
                    otherStatus++;
                    if (otherPaths.size() < 20) otherPaths.add(route.getValue() + ":" + route.getKey() + "=HTTP_" + code);
                }
            }

            return "eventsHTTP=200; sources=" + sources.length()
                    + "; localRoutes=" + localRoutes.size()
                    + "; mapped=" + mapped
                    + "; missing404=" + missing
                    + "; requestErrors=" + requestErrors
                    + "; otherStatus=" + otherStatus
                    + "; externalSkipped=" + externalSkipped
                    + (externalHosts.isEmpty() ? "" : "; externalHosts=[" + String.join(",", externalHosts) + "]")
                    + (missingPaths.isEmpty() ? "" : "; missing=[" + String.join(",", missingPaths) + "]")
                    + (otherPaths.isEmpty() ? "" : "; other=[" + String.join(",", otherPaths) + "]");
        } catch (Exception error) {
            return "eventsProbeError=" + error.getClass().getSimpleName()
                    + ": " + safeDiagnostic(error.getMessage());
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private int probeLocalMethodStatus(String path, String method) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LOCAL_SERVER + path).openConnection();
            connection.setConnectTimeout(1800);
            connection.setReadTimeout(2500);
            connection.setRequestMethod(method);
            return connection.getResponseCode();
        } catch (Exception error) {
            return -1;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private boolean containsIgnoreCase(java.util.Set<String> values, String expected) {
        for (String value : values) if (expected.equalsIgnoreCase(value)) return true;
        return false;
    }

    private String safeDiagnostic(String value) {
        if (value == null) return "unknown";
        return value.replaceAll("(?i)(token|password|passwd|cookie|authorization|api[_-]?key)\\s*[:=]\\s*[^\\s,;]+", "$1=[REDACTED]")
                .replaceAll("[\\r\\n]+", " ").trim();
    }

    private void startRuntime(String action) {
        Intent i=new Intent(this,LampacRuntimeService.class).setAction(action);
        if(Build.VERSION.SDK_INT>=26)startForegroundService(i);else startService(i);
        if(status!=null)status.setText("Передаём команду встроенному серверу…");
    }
    private void stopRuntime() {
        // STOP is a short control command; it must not start a new foreground-service
        // obligation on Android 8+ just to tear the runtime down.
        Intent i=new Intent(this,LampacRuntimeService.class).setAction(LampacRuntimeService.ACTION_STOP);
        startService(i);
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
    /**
     * Opens the Lampa web client served by LampacWeb inside this application.
     * No separately installed Android Lampa application is required.
     */
    private void openLampaEmbedded() {
        if (web != null) {
            setContentView(web);
            web.requestFocus(View.FOCUS_DOWN);
            return;
        }

        new Thread(() -> {
            boolean ready = isLocalLampacReady();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (ready) {
                    openServer(LOCAL_SERVER);
                    return;
                }

                AlertDialog lampaDialog = new AlertDialog.Builder(this)
                        .setTitle("Встроенная Lampa")
                        .setMessage("Локальный Lampac пока не отвечает. Запустите уже установленный сервер, чтобы открыть Lampa прямо в этом приложении. Для первой установки используйте кнопку «Установить и запустить Lampac».")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Запустить сервер", (dialog, which) -> {
                            startRuntime(LampacRuntimeService.ACTION_START);
                            waitForLampacAndOpen();
                        })
                        .create();
                showStyledDialog(lampaDialog);
            });
        }, "lampa-local-check").start();
    }

    private boolean isLocalLampacReady() {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(LOCAL_SERVER + "/version?type=hash").openConnection();
            connection.setConnectTimeout(1800);
            connection.setReadTimeout(1800);
            connection.setRequestMethod("GET");
            int code = connection.getResponseCode();
            return code >= 200 && code < 300;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private void waitForLampacAndOpen() {
        AlertDialog waiting = new AlertDialog.Builder(this)
                .setTitle("Запуск Lampa")
                .setMessage("Ожидаем запуск локального Lampac…")
                .setCancelable(false)
                .create();
        waiting.show();

        new Thread(() -> {
            boolean ready = false;
            for (int attempt = 0; attempt < 60; attempt++) {
                if (isFinishing()) break;
                if (isLocalLampacReady()) {
                    ready = true;
                    break;
                }
                try {
                    Thread.sleep(800);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            final boolean serverReady = ready;
            runOnUiThread(() -> {
                if (waiting.isShowing()) waiting.dismiss();
                if (isFinishing()) return;
                if (serverReady) {
                    openServer(LOCAL_SERVER);
                } else {
                    Toast.makeText(this,
                            "Lampac не запустился. Проверьте состояние сервера и журнал диагностики.",
                            Toast.LENGTH_LONG).show();
                }
            });
        }, "lampa-wait-server").start();
    }

    private void openServer(String base) {
        handler.removeCallbacks(statusRefresh);

        if (web != null) {
            try { web.stopLoading(); web.destroy(); } catch (Exception ignored) { }
            web = null;
        }
        if (lampaBridge != null) { lampaBridge.detach(); lampaBridge = null; }

        web = new WebView(this);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setBackgroundColor(Color.BLACK);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadsImagesAutomatically(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(false);

        // Only our app-owned loopback Lampac instance gets the privileged AndroidJS bridge.
        // User-supplied remote servers must never be able to invoke Android intents from WebView.
        String normalizedBase = normalize(base);
        if (LOCAL_SERVER.equals(normalizedBase)) {
            String userAgent = settings.getUserAgentString();
            if (userAgent == null) userAgent = "";
            if (!userAgent.toLowerCase(java.util.Locale.ROOT).contains("lampa_client"))
                settings.setUserAgentString(userAgent + " lampa_client");
            lampaBridge = new LampaAndroidBridge(this, web);
            web.addJavascriptInterface(lampaBridge, "AndroidJS");
        }

        android.webkit.CookieManager cookies = android.webkit.CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);

        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.requestFocus(View.FOCUS_DOWN);
            }

            @Override public void onReceivedHttpError(WebView view,
                    android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceResponse response) {
                super.onReceivedHttpError(view, request, response);
                if (response != null && response.getStatusCode() >= 400 && request != null) {
                    appendWebViewHttpError(request.getUrl() == null ? "" : request.getUrl().toString(),
                            request.getMethod(), response.getStatusCode(), response.getReasonPhrase(),
                            request.isForMainFrame());
                }
            }

            @Override public void onReceivedError(WebView view,
                    android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && error != null) {
                    appendWebViewHttpError(request.getUrl() == null ? "" : request.getUrl().toString(),
                            request.getMethod(), error.getErrorCode(), error.getDescription() == null
                                    ? "network-error" : error.getDescription().toString(),
                            request.isForMainFrame());
                }
            }
        });

        setContentView(web);
        web.loadUrl(base.endsWith("/") ? base : base + "/");
        web.requestFocus(View.FOCUS_DOWN);
    }
    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (lampaBridge != null) lampaBridge.onActivityResult(requestCode, resultCode, data);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if(web!=null&&e.getAction()==KeyEvent.ACTION_DOWN&&e.getKeyCode()==KeyEvent.KEYCODE_MENU){
            web.destroy();web=null;
            if(lampaBridge!=null){lampaBridge.detach();lampaBridge=null;}
            showDashboard(selectedSection);return true;
        }
        return super.dispatchKeyEvent(e);
    }
    @Override public void onBackPressed() {
        if(web!=null&&web.canGoBack()){web.goBack();return;}
        if(web!=null){web.destroy();web=null;if(lampaBridge!=null){lampaBridge.detach();lampaBridge=null;}showDashboard(selectedSection);return;}
        if(selectedSection!=0){showDashboard(0);return;} finish();
    }
    @Override protected void onResume(){
        super.onResume();
        if(web!=null){web.onResume();web.resumeTimers();}
        if(status!=null && web==null)handler.post(statusRefresh);
    }
    @Override protected void onPause(){handler.removeCallbacks(statusRefresh);super.onPause();}
    @Override protected void onDestroy(){
        handler.removeCallbacks(statusRefresh);
        if(lampaBridge!=null){lampaBridge.detach();lampaBridge=null;}
        if(web!=null){try{web.stopLoading();web.destroy();}catch(Exception ignored){}web=null;}
        super.onDestroy();
    }
}
