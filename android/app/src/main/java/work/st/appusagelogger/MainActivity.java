package work.st.appusagelogger;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

// Material 3 Expressive風の全面再構築UI。既存UI資産は使わない。
public class MainActivity extends Activity {
    private EditText clientId, clientSecret, refreshToken, calendarId, deviceName;
    private LinearLayout pageToday, pageTimeline, pageSettings;
    private TextView[] navLabels;
    private float density;
    private java.util.List<Object[]> calendarSegments;
    private String selectedDevice = "all";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(android.R.color.system_neutral1_50));
        FrameLayout pages = new FrameLayout(this);
        pages.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        pageToday = page();
        pageTimeline = page();
        pageSettings = page();
        pages.addView(scrollOf(pageToday));
        pages.addView(scrollOf(pageTimeline));
        pages.addView(scrollOf(pageSettings));
        root.addView(pages);
        root.addView(bottomNav());
        setContentView(root);
        buildToday();
        buildTimeline();
        buildSettings();
        showPage(0);
        new Thread(() -> {
            java.util.List<Object[]> fetched = Store.calendarTodaySegments(this);
            if (true) {
                calendarSegments = fetched;
                runOnUiThread(() -> {
                    pageToday.removeAllViews();
                    pageTimeline.removeAllViews();
                    buildToday();
                    buildTimeline();
                });
            }
        }).start();
    }

    private int color(int id) { return getColor(id); }
    private int dp(float value) { return (int) (value * density); }

    private LinearLayout page() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(24), dp(20), dp(24));
        return layout;
    }

    private ScrollView scrollOf(LinearLayout page) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        return scroll;
    }

    private LinearLayout bottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(color(android.R.color.system_neutral1_100));
        nav.setPadding(dp(12), dp(10), dp(12), dp(14));
        String[] labels = {"今日", "タイムライン", "設定"};
        navLabels = new TextView[3];
        for (int i = 0; i < 3; i++) {
            TextView label = new TextView(this);
            label.setText(labels[i]);
            label.setTextSize(14);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(10), 0, dp(10));
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            final int index = i;
            label.setOnClickListener(v -> showPage(index));
            navLabels[i] = label;
            nav.addView(label);
        }
        return nav;
    }

    private void showPage(int index) {
        LinearLayout[] pages = {pageToday, pageTimeline, pageSettings};
        for (int i = 0; i < 3; i++) {
            ((View) pages[i].getParent()).setVisibility(i == index ? View.VISIBLE : View.GONE);
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(24));
            pill.setColor(i == index
                    ? color(android.R.color.system_accent1_100) : Color.TRANSPARENT);
            navLabels[i].setBackground(pill);
            navLabels[i].setTextColor(color(i == index
                    ? android.R.color.system_accent1_900
                    : android.R.color.system_neutral1_600));
            navLabels[i].setTypeface(Typeface.DEFAULT,
                    i == index ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private TextView text(String value, float size, int colorId, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color(colorId));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout card(int colorId) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(22), dp(22), dp(22), dp(22));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(32));
        bg.setColor(color(colorId));
        layout.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(16);
        layout.setLayoutParams(params);
        return layout;
    }

    private void buildToday() {
        pageToday.addView(text("スクリーンタイム", 28,
                android.R.color.system_neutral1_900, true));
        pageToday.addView(deviceChips());
        java.util.List<Object[]> segments = currentSegments();
        double[][] hourly = new double[24][5];
        java.util.Map<String, Long> byApp = new java.util.HashMap<>();
        long totalMs = 0;
        for (Object[] segment : segments) {
            long start = (Long) segment[0];
            long end = (Long) segment[1];
            totalMs += end - start;
            byApp.merge((String) segment[2], end - start, Long::sum);
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(start);
            hourly[cal.get(java.util.Calendar.HOUR_OF_DAY)]
                    [categoryOf((String) segment[2])] += (end - start) / 60000.0;
        }
        LinearLayout hero = card(android.R.color.system_accent1_100);
        hero.addView(text("今日の合計", 14, android.R.color.system_accent1_900, false));
        hero.addView(text(formatDuration(totalMs), 44,
                android.R.color.system_accent1_900, true));
        HourChartView chart = new HourChartView(this);
        chart.setMinutes(hourly);
        chart.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(140)));
        hero.addView(chart);
        pageToday.addView(hero);

        LinearLayout rankingCard = card(android.R.color.system_neutral1_100);
        rankingCard.addView(text("よく使ったアプリ", 18,
                android.R.color.system_neutral1_900, true));
        java.util.List<java.util.Map.Entry<String, Long>> ranking =
                new java.util.ArrayList<>(byApp.entrySet());
        ranking.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        long max = ranking.isEmpty() ? 1 : ranking.get(0).getValue();
        for (int i = 0; i < Math.min(8, ranking.size()); i++) {
            rankingCard.addView(appRow(ranking.get(i).getKey(),
                    ranking.get(i).getValue(), max));
        }
        if (ranking.isEmpty()) {
            rankingCard.addView(text("まだ記録がありません", 15,
                    android.R.color.system_neutral1_600, false));
        }
        pageToday.addView(rankingCard);
        pageToday.addView(statusCard());
    }

    private java.util.List<Object[]> currentSegments() {
        java.util.List<Object[]> source = calendarSegments != null
                ? calendarSegments : Store.todaySegments(this);
        if ("all".equals(selectedDevice)) return source;
        java.util.List<Object[]> filtered = new java.util.ArrayList<>();
        for (Object[] segment : source) {
            String device = segment.length > 3 ? (String) segment[3] : "android";
            if (selectedDevice.equals(device)) filtered.add(segment);
        }
        return filtered;
    }

    private LinearLayout deviceChips() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        java.util.Set<String> devices = new java.util.TreeSet<>();
        if (calendarSegments != null) {
            for (Object[] segment : calendarSegments) {
                if (segment.length > 3) devices.add((String) segment[3]);
            }
        }
        java.util.List<String> options = new java.util.ArrayList<>();
        options.add("all");
        options.addAll(devices);
        for (String option : options) {
            TextView chip = new TextView(this);
            chip.setText("all".equals(option) ? "すべて" : option);
            chip.setTextSize(13);
            chip.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            boolean active = option.equals(selectedDevice);
            bg.setColor(color(active ? android.R.color.system_accent1_600
                    : android.R.color.system_neutral1_100));
            chip.setBackground(bg);
            chip.setTextColor(active ? Color.WHITE
                    : color(android.R.color.system_neutral1_900));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.rightMargin = dp(8);
            chip.setLayoutParams(params);
            chip.setOnClickListener(v -> {
                selectedDevice = option;
                pageToday.removeAllViews();
                pageTimeline.removeAllViews();
                buildToday();
                buildTimeline();
            });
            row.addView(chip);
        }
        return row;
    }

    private LinearLayout appRow(String app, long ms, long max) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView icon = new TextView(this);
        icon.setText(app.isEmpty() ? "?" : app.substring(0, 1));
        icon.setTextColor(Color.WHITE);
        icon.setTextSize(16);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(HourChartView.CATEGORY_COLORS[categoryOf(app)]);
        icon.setBackground(circle);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        head.addView(icon);
        TextView name = text(app, 16, android.R.color.system_neutral1_900, false);
        name.setPadding(dp(12), 0, 0, 0);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        head.addView(name);
        head.addView(text(formatDuration(ms), 15,
                android.R.color.system_neutral1_600, false));
        row.addView(head);
        FrameLayout barTrack = new FrameLayout(this);
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(dp(4));
        track.setColor(color(android.R.color.system_neutral1_200));
        barTrack.setBackground(track);
        LinearLayout.LayoutParams trackParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        trackParams.topMargin = dp(8);
        trackParams.leftMargin = dp(52);
        barTrack.setLayoutParams(trackParams);
        View barFill = new View(this);
        GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(4));
        fill.setColor(HourChartView.CATEGORY_COLORS[categoryOf(app)]);
        barFill.setBackground(fill);
        barTrack.post(() -> {
            int width = (int) (barTrack.getWidth() * ((double) ms / max));
            barFill.setLayoutParams(new FrameLayout.LayoutParams(
                    Math.max(width, dp(6)), dp(6)));
        });
        barTrack.addView(barFill);
        row.addView(barTrack);
        return row;
    }

    private LinearLayout statusCard() {
        SharedPreferences prefs = Store.prefs(this);
        long lastMs = prefs.getLong("last_event_ms", 0);
        String last = lastMs == 0 ? "なし"
                : prefs.getString("last_event_package", "") + " / "
                + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.JAPAN)
                        .format(new java.util.Date(lastMs));
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        cardLayout.addView(text("記録の状態", 18,
                android.R.color.system_neutral1_900, true));
        cardLayout.addView(text("未送信キュー  " + Store.queueCount(this) + " 件", 15,
                android.R.color.system_neutral1_900, false));
        cardLayout.addView(text("最終イベント  " + last, 15,
                android.R.color.system_neutral1_900, false));
        cardLayout.addView(text("カレンダー  "
                + prefs.getString("calendar_read_result", "未取得"), 15,
                android.R.color.system_neutral1_900, false));
        cardLayout.addView(text("送信結果  " + Store.lastFlushResult(this), 15,
                android.R.color.system_neutral1_900, false));
        Button flush = pillButton("今すぐ送信", true);
        flush.setOnClickListener(v -> {
            flush.setEnabled(false);
            flush.setText("送信中…");
            new Thread(() -> {
                Store.flush(this);
                runOnUiThread(() -> {
                    flush.setEnabled(true);
                    flush.setText("今すぐ送信");
                    Toast.makeText(this, Store.lastFlushResult(this),
                            Toast.LENGTH_LONG).show();
                    recreate();
                });
            }).start();
        });
        cardLayout.addView(flush);
        return cardLayout;
    }

    private void buildTimeline() {
        pageTimeline.addView(text("タイムライン", 28,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> segments = currentSegments();
        java.text.SimpleDateFormat timeFormat =
                new java.text.SimpleDateFormat("HH:mm", java.util.Locale.JAPAN);
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        if (segments.isEmpty()) {
            cardLayout.addView(text("まだ記録がありません", 15,
                    android.R.color.system_neutral1_600, false));
        }
        for (int i = segments.size() - 1; i >= 0 && i >= segments.size() - 50; i--) {
            Object[] segment = segments.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(HourChartView.CATEGORY_COLORS[categoryOf((String) segment[2])]);
            dot.setBackground(circle);
            dot.setLayoutParams(new LinearLayout.LayoutParams(dp(10), dp(10)));
            row.addView(dot);
            TextView label = text(
                    timeFormat.format(new java.util.Date((Long) segment[0])) + "–"
                            + timeFormat.format(new java.util.Date((Long) segment[1]))
                            + "  " + segment[2],
                    15, android.R.color.system_neutral1_900, false);
            label.setPadding(dp(14), 0, 0, 0);
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(label);
            row.addView(text(formatDuration((Long) segment[1] - (Long) segment[0]),
                    14, android.R.color.system_neutral1_600, false));
            cardLayout.addView(row);
        }
        pageTimeline.addView(cardLayout);
    }

    private Button pillButton(String label, boolean filled) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(28));
        bg.setColor(filled ? color(android.R.color.system_accent1_600)
                : color(android.R.color.system_accent1_100));
        button.setBackground(bg);
        button.setTextColor(filled ? Color.WHITE
                : color(android.R.color.system_accent1_900));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
        params.topMargin = dp(12);
        button.setLayoutParams(params);
        return button;
    }

    private EditText field(LinearLayout layout, String label, String value) {
        TextView caption = text(label, 13, android.R.color.system_neutral1_600, false);
        caption.setPadding(0, dp(14), 0, dp(4));
        layout.addView(caption);
        EditText edit = new EditText(this);
        edit.setText(value);
        edit.setSingleLine(true);
        edit.setTextSize(15);
        edit.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(color(android.R.color.system_neutral1_50));
        edit.setBackground(bg);
        layout.addView(edit);
        return edit;
    }

    private void buildSettings() {
        pageSettings.addView(text("設定", 28,
                android.R.color.system_neutral1_900, true));
        SharedPreferences prefs = Store.prefs(this);
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        clientId = field(cardLayout, "client_id", prefs.getString("client_id", ""));
        clientSecret = field(cardLayout, "client_secret",
                prefs.getString("client_secret", ""));
        refreshToken = field(cardLayout, "refresh_token",
                prefs.getString("refresh_token", ""));
        calendarId = field(cardLayout, "calendar_id", prefs.getString("calendar_id",
                "a6f09596919c74216ef51e777142b956d21d316f706c3e7d48356eacb13aeff9@group.calendar.google.com"));
        deviceName = field(cardLayout, "device_name",
                prefs.getString("device_name", "android"));
        Button save = pillButton("設定を保存", true);
        save.setOnClickListener(v -> {
            prefs.edit()
                    .putString("client_id", clientId.getText().toString().trim())
                    .putString("client_secret", clientSecret.getText().toString().trim())
                    .putString("refresh_token", refreshToken.getText().toString().trim())
                    .putString("calendar_id", calendarId.getText().toString().trim())
                    .putString("device_name", deviceName.getText().toString().trim())
                    .remove("access_token").remove("expires_at")
                    .apply();
            Toast.makeText(this, "保存しました", Toast.LENGTH_SHORT).show();
        });
        cardLayout.addView(save);
        Button login = pillButton("Googleでログイン", false);
        login.setOnClickListener(v -> googleLogin());
        cardLayout.addView(login);
        Button accessibility = pillButton("ユーザー補助設定を開く", false);
        accessibility.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        cardLayout.addView(accessibility);
        Button dashboard = pillButton("ダッシュボードを開く", false);
        dashboard.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://now-dashboard.sato-t-5970.workers.dev/usage"))));
        cardLayout.addView(dashboard);
        pageSettings.addView(cardLayout);
    }

    static int categoryOf(String app) {
        String a = app.toLowerCase();
        if (a.contains("instagram") || a.contains("x.com") || a.equals("x")
                || a.contains("twitter") || a.contains("threads")) return 0;
        if (a.contains("youtube") || a.contains("netflix") || a.contains("twitch")) return 1;
        if (a.contains("ghostty") || a.contains("code") || a.contains("github")
                || a.contains("Muse") || a.contains("chatgpt") || a.contains("calendar")
                || a.contains("カレンダー") || a.contains("docs") || a.contains("設定")) return 2;
        if (a.contains("line") || a.contains("discord") || a.contains("slack")
                || a.contains("メッセージ") || a.contains("mail")) return 3;
        return 4;
    }

    private String formatDuration(long ms) {
        long minutes = ms / 60000;
        if (minutes < 60) return minutes + "分";
        return (minutes / 60) + "時間" + (minutes % 60) + "分";
    }

    private void googleLogin() {
        // 設定欄のclient_id/secretを先に保存してから使う
        Store.prefs(this).edit()
                .putString("client_id", clientId.getText().toString().trim())
                .putString("client_secret", clientSecret.getText().toString().trim())
                .apply();
        String redirect = "http://127.0.0.1:8765/";
        new Thread(() -> {
            try (java.net.ServerSocket server = new java.net.ServerSocket(8765)) {
                server.setSoTimeout(180000);
                String authUrl = "https://accounts.google.com/o/oauth2/v2/auth"
                        + "?client_id=" + java.net.URLEncoder.encode(
                                Store.prefs(this).getString("client_id", ""), "UTF-8")
                        + "&redirect_uri=" + java.net.URLEncoder.encode(redirect, "UTF-8")
                        + "&response_type=code"
                        + "&scope=" + java.net.URLEncoder.encode(
                                "https://www.googleapis.com/auth/calendar.events", "UTF-8")
                        + "&access_type=offline&prompt=consent";
                runOnUiThread(() -> startActivity(
                        new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))));
                try (java.net.Socket socket = server.accept();
                     java.io.BufferedReader reader = new java.io.BufferedReader(
                             new java.io.InputStreamReader(socket.getInputStream()))) {
                    String requestLine = reader.readLine();
                    String code = null;
                    if (requestLine != null) {
                        Uri uri = Uri.parse("http://127.0.0.1" + requestLine.split(" ")[1]);
                        code = uri.getQueryParameter("code");
                    }
                    String html = "<html><body>ログイン完了。アプリへ戻ってください。</body></html>";
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n\r\n" + html)
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    String message = code == null ? "認可コードを受け取れませんでした"
                            : Store.exchangeCode(this, code, redirect);
                    runOnUiThread(() -> {
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                        refreshToken.setText(Store.prefs(this).getString("refresh_token", ""));
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "ログイン失敗: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

}
