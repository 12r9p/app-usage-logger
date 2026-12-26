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

        Button accessibility = new Button(this);
        accessibility.setText("ユーザー補助設定を開く");
        accessibility.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        styleButton(accessibility, accent);
        layout.addView(accessibility);

        Button flush = new Button(this);
        flush.setText("今すぐ送信");
        flush.setOnClickListener(v -> new Thread(() -> {
            int sent = Store.flush(this);
            runOnUiThread(() -> {
                Toast.makeText(this, Store.lastFlushResult(this), Toast.LENGTH_LONG).show();
                refreshStatus();
            });
        }).start());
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
