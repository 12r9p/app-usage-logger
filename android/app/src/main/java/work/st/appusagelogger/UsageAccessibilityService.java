package work.st.appusagelogger;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class UsageAccessibilityService extends AccessibilityService {
    private static final Set<String> BROWSERS = new HashSet<>(Arrays.asList(
            "com.android.chrome", "com.chrome.beta", "com.brave.browser",
            "org.mozilla.firefox", "com.microsoft.emmx", "com.opera.browser",
            "jp.co.yahoo.android.ybrowser", "com.kiwibrowser.browser"));
    // 画面オフ・ロック画面・キーボード等の割り込みはアプリ使用として記録しない
    private static final Set<String> IGNORED = new HashSet<>(Arrays.asList(
            "com.android.systemui", "android",
            "com.google.android.inputmethod.latin",
            "com.google.android.permissioncontroller",
            "com.google.android.packageinstaller",
            "com.google.android.gms"));
    private static final String[] URL_VIEW_IDS = {
            "com.android.chrome:id/url_bar", "com.brave.browser:id/url_bar",
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "com.microsoft.emmx:id/url_bar"};

    private String currentKey = "";
    private String app = "", appId = "", domain = "", path = "", url = "", title = "";
    private long startMs = 0;
    private int titleChanges = 0;
    private long lastContentCheck = 0;
    private long lastPrefsWrite = 0;
    private ScheduledExecutorService scheduler;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                closeSegment(System.currentTimeMillis(), "locked");
                currentKey = "";
            }
        }
    };

    private void showOngoingNotification(String text) {
        try {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new android.app.NotificationChannel(
                        "ongoing", "記録中", android.app.NotificationManager.IMPORTANCE_LOW));
            }
            android.app.PendingIntent intent = android.app.PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class),
                    android.app.PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification notification =
                    new android.app.Notification.Builder(this, "ongoing")
                            .setSmallIcon(android.R.drawable.presence_online)
                            .setContentTitle("App Usage Logger 記録中")
                            .setContentText(text)
                            .setOngoing(true)
                            .setContentIntent(intent)
                            .build();
            manager.notify(2, notification);
        } catch (Exception ignored) {}
    }

    @Override protected void onServiceConnected() {
        showOngoingNotification("前面アプリを記録しています");
        registerReceiver(screenReceiver, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleWithFixedDelay(() -> {
            synchronized (this) {
                if (startMs != 0 && System.currentTimeMillis() - startMs >= 300000) {
                    String key = currentKey;
                    closeSegment(System.currentTimeMillis(), "unlocked");
                    currentKey = "";
                    // 次のイベントで同じアプリの区間が再開する
                }
            }
            Store.prefs(this).edit()
                    .putLong("heartbeat_ms", System.currentTimeMillis()).apply();
            Store.flush(this);
        }, 60, 300, TimeUnit.SECONDS);
    }

    @Override public void onDestroy() {
        closeSegment(System.currentTimeMillis(), "unknown");
        try { unregisterReceiver(screenReceiver); } catch (Exception ignored) {}
        if (scheduler != null) scheduler.shutdownNow();
        super.onDestroy();
    }

    @Override public void onInterrupt() {}

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String packageName = pkg.toString();
        if (packageName.equals(getPackageName())) return;
        if (IGNORED.contains(packageName)) return;
        android.os.PowerManager powerManager =
                (android.os.PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null && !powerManager.isInteractive()) return;
        long nowMs = System.currentTimeMillis();
        if (nowMs - lastPrefsWrite > 30000) {
            lastPrefsWrite = nowMs;
            Store.prefs(this).edit()
                    .putString("last_event_package", packageName)
                    .putLong("last_event_ms", nowMs)
                    .apply();
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String newTitle = event.getText().isEmpty() ? "" : event.getText().get(0).toString();
            update(packageName, newTitle);
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && BROWSERS.contains(packageName)) {
            long now = System.currentTimeMillis();
            if (now - lastContentCheck < 2000) return;
            lastContentCheck = now;
            update(packageName, title);
        }
    }

    private synchronized void update(String packageName, String newTitle) {
        if (newTitle.contains("シークレット") || newTitle.contains("Incognito")
                || newTitle.contains("プライベート")) {
            closeSegment(System.currentTimeMillis(), "private");
            currentKey = "";
            return;
        }
        String newDomain = "", newPath = "", newUrl = "";
        if (BROWSERS.contains(packageName)) {
            String found = findUrl();
            if (found != null) {
                Uri uri = Uri.parse(found.contains("://") ? found : "https://" + found);
                if (uri.getHost() != null) {
                    newDomain = uri.getHost().toLowerCase().replaceFirst("^www\\.", "");
                    List<String> parts = uri.getPathSegments();
                    newPath = parts.isEmpty() ? "" : parts.get(0);
                    newUrl = redact(uri);
                }
            }
        }
        String key = packageName + "\0" + newDomain + "\0" + newPath;
        long now = System.currentTimeMillis();
        if (!key.equals(currentKey)) {
            closeSegment(now, "unlocked");
            currentKey = key;
            app = appLabel(packageName);
            appId = packageName;
            domain = newDomain;
            path = newPath;
            url = newUrl;
            title = newTitle;
            titleChanges = 0;
            startMs = now;
        } else {
            if (!newTitle.isEmpty() && !newTitle.equals(title)) {
                if (!title.isEmpty()) titleChanges++;
                title = newTitle;
            }
            if (!newUrl.isEmpty()) url = newUrl;
        }
    }

    private synchronized void closeSegment(long endMs, String lockState) {
        if (startMs == 0 || endMs - startMs < 1000) { startMs = 0; return; }
        Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        String percent = "";
        String power = "";
        if (battery != null) {
            int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            if (level >= 0) percent = (level * 100 / scale) + "%";
            int plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
            power = plugged == 0 ? "battery" : "ac";
        }
        JSONObject event = Store.segmentEvent(this, startMs, endMs, app, appId, domain, path,
                url, title, titleChanges, percent, power, lockState);
        if (event != null) Store.append(this, event);
        startMs = 0;
        if (Store.queueCount(this) >= 50 && scheduler != null) {
            scheduler.execute(() -> Store.flush(this));
        }
    }

    private String appLabel(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
            return pm.getApplicationLabel(info).toString();
        } catch (Exception e) {
            return packageName;
        }
    }

    private String findUrl() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        for (String id : URL_VIEW_IDS) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
            if (nodes != null) {
                for (AccessibilityNodeInfo node : nodes) {
                    CharSequence text = node.getText();
                    if (text != null && text.toString().contains(".")) return text.toString();
                }
            }
        }
        return null;
    }

    private String redact(Uri uri) {
        Set<String> sensitive = new HashSet<>(Arrays.asList(
                "token", "access_token", "refresh_token", "api_key", "apikey", "key",
                "secret", "password", "code", "auth", "session"));
        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (String name : uri.getQueryParameterNames()) {
            builder.appendQueryParameter(name,
                    sensitive.contains(name.toLowerCase()) ? "REDACTED" : uri.getQueryParameter(name));
        }
        return builder.build().toString();
    }
}
