package work.st.appusagelogger;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;

public class MainActivity extends Activity {
    private EditText clientId, clientSecret, refreshToken, calendarId, deviceName;
    private TextView status;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = Store.prefs(this);
        // Material You (Android 12) のダイナミックカラーを使う
        int accent = getColor(android.R.color.system_accent1_600);
        int surface = getColor(android.R.color.system_neutral1_50);
        int onSurface = getColor(android.R.color.system_neutral1_900);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(surface);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("App Usage Logger");
        title.setTextSize(26);
        title.setTextColor(onSurface);
        title.setGravity(Gravity.START);
        layout.addView(title);

        status = new TextView(this);
        status.setTextColor(onSurface);
        status.setPadding(pad, pad, pad, pad);
        GradientDrawable card = new GradientDrawable();
        card.setCornerRadius(24 * getResources().getDisplayMetrics().density);
        card.setColor(getColor(android.R.color.system_accent1_50));
        status.setBackground(card);
        layout.addView(status);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        layout.addView(summaryCard(accent, onSurface));
        clientId = field(layout, "client_id", prefs.getString("client_id", ""));
        clientSecret = field(layout, "client_secret", prefs.getString("client_secret", ""));
        refreshToken = field(layout, "refresh_token", prefs.getString("refresh_token", ""));
        calendarId = field(layout, "calendar_id", prefs.getString("calendar_id",
                "a6f09596919c74216ef51e777142b956d21d316f706c3e7d48356eacb13aeff9@group.calendar.google.com"));
        deviceName = field(layout, "device_name", prefs.getString("device_name", "android"));

        Button save = new Button(this);
        save.setText("設定を保存");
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
            refreshStatus();
        });
        styleButton(save, accent);
        layout.addView(save);

        Button login = new Button(this);
        login.setText("Googleでログイン");
        login.setOnClickListener(v -> googleLogin());
        styleButton(login, accent);
        layout.addView(login);

        Button accessibility = new Button(this);
        accessibility.setText("ユーザー補助設定を開く");
        accessibility.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        styleButton(accessibility, accent);
        layout.addView(accessibility);

        Button flush = new Button(this);
        flush.setText("今すぐ送信");
        flush.setOnClickListener(v -> {
            flush.setEnabled(false);
            flush.setText("送信中…");
            new Thread(() -> {
                Store.flush(this);
                runOnUiThread(() -> {
                    flush.setEnabled(true);
                    flush.setText("今すぐ送信");
                    Toast.makeText(this, Store.lastFlushResult(this), Toast.LENGTH_LONG).show();
                    refreshStatus();
                });
            }).start();
        });
        styleButton(flush, accent);
        layout.addView(flush);

        Button dashboard = new Button(this);
        dashboard.setText("ダッシュボードを開く");
        dashboard.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://now-dashboard.sato-t-5970.workers.dev/usage"))));
        styleButton(dashboard, accent);
        layout.addView(dashboard);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        refreshStatus();
    }

    private LinearLayout summaryCard(int accent, int onSurface) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout cardLayout = new LinearLayout(this);
        cardLayout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * density);
        cardLayout.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(28 * density);
        bg.setColor(getColor(android.R.color.system_neutral1_100));
        cardLayout.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = (int) (12 * density);
        cardLayout.setLayoutParams(params);

        java.util.List<Object[]> segments = Store.todaySegments(this);
        double[] hourly = new double[24];
        java.util.Map<String, Long> byApp = new java.util.HashMap<>();
        long totalMs = 0;
        for (Object[] segment : segments) {
            long start = (Long) segment[0];
            long end = (Long) segment[1];
            totalMs += end - start;
            byApp.merge((String) segment[2], end - start, Long::sum);
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(start);
            hourly[cal.get(java.util.Calendar.HOUR_OF_DAY)] += (end - start) / 60000.0;
        }
        TextView heading = new TextView(this);
        heading.setText("今日の使用時間");
        heading.setTextSize(14);
        heading.setTextColor(getColor(android.R.color.system_neutral1_600));
        cardLayout.addView(heading);
        TextView total = new TextView(this);
        total.setText(formatDuration(totalMs));
        total.setTextSize(34);
        total.setTextColor(onSurface);
        cardLayout.addView(total);
        HourChartView chart = new HourChartView(this);
        chart.setMinutes(hourly);
        chart.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (120 * density)));
        cardLayout.addView(chart);
        java.util.List<java.util.Map.Entry<String, Long>> ranking =
                new java.util.ArrayList<>(byApp.entrySet());
        ranking.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        StringBuilder rankingText = new StringBuilder();
        for (int i = 0; i < Math.min(5, ranking.size()); i++) {
            rankingText.append(ranking.get(i).getKey()).append("  ")
                    .append(formatDuration(ranking.get(i).getValue())).append("\n");
        }
        TextView rankingView = new TextView(this);
        rankingView.setText(rankingText.toString().trim());
        rankingView.setTextSize(15);
        rankingView.setTextColor(onSurface);
        cardLayout.addView(rankingView);
        TextView timelineHeading = new TextView(this);
        timelineHeading.setText("タイムライン");
        timelineHeading.setTextSize(14);
        timelineHeading.setTextColor(getColor(android.R.color.system_neutral1_600));
        timelineHeading.setPadding(0, (int) (16 * density), 0, (int) (8 * density));
        cardLayout.addView(timelineHeading);
        java.text.SimpleDateFormat timeFormat =
                new java.text.SimpleDateFormat("HH:mm", java.util.Locale.JAPAN);
        StringBuilder timeline = new StringBuilder();
        for (int i = segments.size() - 1; i >= 0 && i >= segments.size() - 30; i--) {
            Object[] segment = segments.get(i);
            timeline.append(timeFormat.format(new java.util.Date((Long) segment[0])))
                    .append("–")
                    .append(timeFormat.format(new java.util.Date((Long) segment[1])))
                    .append("  ").append(segment[2])
                    .append("  ").append(formatDuration((Long) segment[1] - (Long) segment[0]))
                    .append("\n");
        }
        TextView timelineView = new TextView(this);
        timelineView.setText(segments.isEmpty()
                ? "まだ記録がありません" : timeline.toString().trim());
        timelineView.setTextSize(14);
        timelineView.setTextColor(onSurface);
        cardLayout.addView(timelineView);
        return cardLayout;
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
                        refreshStatus();
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "ログイン失敗: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void styleButton(Button button, int accent) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(28 * getResources().getDisplayMetrics().density);
        bg.setColor(accent);
        button.setBackground(bg);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (56 * getResources().getDisplayMetrics().density));
        params.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        button.setLayoutParams(params);
    }

    private EditText field(LinearLayout layout, String label, String value) {
        TextView text = new TextView(this);
        text.setText(label);
        layout.addView(text);
        EditText edit = new EditText(this);
        edit.setText(value);
        edit.setSingleLine(true);
        layout.addView(edit);
        return edit;
    }

    private void refreshStatus() {
        android.content.SharedPreferences prefs = Store.prefs(this);
        long lastMs = prefs.getLong("last_event_ms", 0);
        String last = lastMs == 0 ? "なし（ユーザー補助が動いていない可能性）"
                : prefs.getString("last_event_package", "") + " / "
                + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.JAPAN)
                        .format(new java.util.Date(lastMs));
        status.setText("未送信キュー: " + Store.queueCount(this) + " 件\n"
                + "最終イベント: " + last + "\n"
                + "認証情報: client_id=" + present(prefs, "client_id")
                + " secret=" + present(prefs, "client_secret")
                + " refresh=" + present(prefs, "refresh_token") + "\n"
                + "直近の送信結果: " + Store.lastFlushResult(this));
    }

    private String present(android.content.SharedPreferences prefs, String key) {
        String value = prefs.getString(key, "");
        return value.isEmpty() ? "未設定" : "設定済み(" + value.length() + "文字)";
    }
}
