package work.st.appusagelogger;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class Store {
    static final String SOURCE = "app-usage-logger-android";
    private static final String TAG = "AppUsageLogger";
    private Store() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    static File queueFile(Context context) {
        return new File(context.getFilesDir(), "queue.jsonl");
    }

    static synchronized void append(Context context, JSONObject event) {
        try (FileOutputStream out = new FileOutputStream(queueFile(context), true)) {
            out.write((event.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "キュー書き込み失敗", e);
        }
    }

    static synchronized int queueCount(Context context) {
        File file = queueFile(context);
        if (!file.exists()) return 0;
        int count = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            while (reader.readLine() != null) count++;
        } catch (IOException e) {
            Log.e(TAG, "キュー読み取り失敗", e);
        }
        return count;
    }

    static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return text;
        }
    }

    static String eventId(String segmentId) {
        String hex = sha256(segmentId);
        String alphabet = "0123456789abcdefghijklmnopqrstuv";
        StringBuilder result = new StringBuilder();
        int buffer = 0, bits = 0;
        for (int i = 0; i < Math.min(52, hex.length()); i++) {
            int value = Character.digit(hex.charAt(i), 16);
            if (value < 0) continue;
            buffer = (buffer << 4) | value;
            bits += 4;
            while (bits >= 5) {
                bits -= 5;
                result.append(alphabet.charAt((buffer >> bits) & 31));
            }
        }
        return result.toString();
    }

    // --- HTTPとエラー分類 ---

    private static final class HttpResult {
        final int status;
        final String body;
        HttpResult(int status, String body) { this.status = status; this.body = body; }
    }

    private static final class FlushException extends Exception {
        FlushException(String message) { super(message); }
    }

    private static HttpResult httpGet(String url, String bearer) throws FlushException {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            if (bearer != null) conn.setRequestProperty("Authorization", "Bearer " + bearer);
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                }
            }
            return new HttpResult(status, sb.toString());
        } catch (IOException e) {
            throw new FlushException("通信エラー: " + e.getMessage());
        }
    }

    private static HttpResult http(String url, String body, String contentType, String bearer)
            throws FlushException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Content-Type", contentType);
            if (bearer != null) conn.setRequestProperty("Authorization", "Bearer " + bearer);
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                }
            }
            return new HttpResult(status, sb.toString());
        } catch (UnknownHostException e) {
            throw new FlushException("ネットワークに接続できません（DNS失敗）。接続を確認してください");
        } catch (SocketTimeoutException e) {
            throw new FlushException("通信がタイムアウトしました。次回自動で再送します");
        } catch (IOException e) {
            throw new FlushException("通信エラー: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String describeError(String prefix, HttpResult result) {
        String detail = "";
        try {
            JSONObject json = new JSONObject(result.body);
            if (json.has("error")) {
                Object error = json.get("error");
                if (error instanceof JSONObject) {
                    JSONObject inner = (JSONObject) error;
                    detail = inner.optString("status", "") + " " + inner.optString("message", "");
                } else {
                    detail = error.toString() + " " + json.optString("error_description", "");
                }
            }
        } catch (Exception ignored) {
            detail = result.body.substring(0, Math.min(160, result.body.length()));
        }
        return prefix + "（HTTP " + result.status + "）: " + detail.trim();
    }

    private static String accessToken(Context context) throws FlushException {
        SharedPreferences prefs = prefs(context);
        String clientId = prefs.getString("client_id", "");
        String clientSecret = prefs.getString("client_secret", "");
        String refreshToken = prefs.getString("refresh_token", "");
        if (clientId.isEmpty() || clientSecret.isEmpty() || refreshToken.isEmpty()) {
            throw new FlushException("認証情報が未設定です。client_id、client_secret、refresh_tokenを入力して保存してください");
        }
        long expires = prefs.getLong("expires_at", 0);
        String cached = prefs.getString("access_token", "");
        if (!cached.isEmpty() && expires > System.currentTimeMillis() / 1000 + 60) return cached;
        String body;
        try {
            body = "client_id=" + URLEncoder.encode(clientId, "UTF-8")
                    + "&client_secret=" + URLEncoder.encode(clientSecret, "UTF-8")
                    + "&refresh_token=" + URLEncoder.encode(refreshToken, "UTF-8")
                    + "&grant_type=refresh_token";
        } catch (Exception e) {
            throw new FlushException("認証情報のエンコードに失敗しました");
        }
        HttpResult result = http("https://oauth2.googleapis.com/token", body,
                "application/x-www-form-urlencoded", null);
        if (result.status != 200) {
            String message = describeError("トークン取得失敗", result);
            if (result.body.contains("invalid_grant")) {
                message += "。refresh_tokenが無効か、値が途中で切れている可能性があります";
            } else if (result.body.contains("invalid_client")) {
                message += "。client_idかclient_secretが違います";
            }
            throw new FlushException(message);
        }
        try {
            JSONObject json = new JSONObject(result.body);
            String token = json.getString("access_token");
            prefs.edit()
                    .putString("access_token", token)
                    .putLong("expires_at",
                            System.currentTimeMillis() / 1000 + json.optLong("expires_in", 3600))
                    .apply();
            return token;
        } catch (Exception e) {
            throw new FlushException("トークン応答の解析に失敗しました");
        }
    }

    // --- 送信 ---

    static synchronized int flush(Context context) {
        String result;
        int sent = 0;
        try {
            sent = flushInner(context);
            result = sent == 0 && queueCount(context) == 0
                    ? "送信対象なし（キューは空です）"
                    : "送信 " + sent + " 件 / 残り " + queueCount(context) + " 件";
        } catch (FlushException e) {
            result = e.getMessage();
            Log.w(TAG, result);
        } catch (Exception e) {
            result = "予期しないエラー: " + e.getMessage();
            Log.e(TAG, result, e);
        }
        if (result.contains("トークン取得失敗") || result.contains("認証情報が未設定")) {
            notifyAuthFailure(context, result);
            prefs(context).edit().putBoolean("auth_expired", true).apply();
        } else if (result.startsWith("送信完了")) {
            prefs(context).edit().putBoolean("auth_expired", false).apply();
        }
        prefs(context).edit()
                .putString("last_flush_result", result)
                .putLong("last_flush_ms", System.currentTimeMillis())
                .apply();
        return sent;
    }

    private static void notifyAuthFailure(Context context, String message) {
        try {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                manager.createNotificationChannel(new android.app.NotificationChannel(
                        "auth", "認証", android.app.NotificationManager.IMPORTANCE_DEFAULT));
            }
            android.app.Notification notification = new android.app.Notification.Builder(context, "auth")
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("App Usage Logger: 再ログインが必要です")
                    .setContentText(message)
                    .setAutoCancel(true)
                    .build();
            manager.notify(1, notification);
        } catch (Exception ignored) {}
    }

    // 今日の区間（履歴＋未送信キュー）: [開始ms, 終了ms, アプリ名]
    static java.util.List<Object[]> todaySegments(Context context) {
        java.util.List<Object[]> result = new java.util.ArrayList<>();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long dayStart = cal.getTimeInMillis();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String name : new String[]{"history.jsonl", "queue.jsonl"}) {
            File file = new File(context.getFilesDir(), name);
            if (!file.exists()) continue;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    try {
                        JSONObject event = new JSONObject(line);
                        String id = event.optString("segment_id");
                        if (!seen.add(id)) continue;
                        long start = Instant.parse(event.getJSONObject("start")
                                .getString("dateTime")).toEpochMilli();
                        long end = Instant.parse(event.getJSONObject("end")
                                .getString("dateTime")).toEpochMilli();
                        if (end <= dayStart || start == 0) continue;
                        result.add(new Object[]{Math.max(start, dayStart), end,
                                event.optString("summary", "?")});
                    } catch (Exception ignored) {}
                }
            } catch (IOException ignored) {}
        }
        result.sort((a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        return result;
    }

    // カレンダーから今日の区間を読む: [開始ms, 終了ms, アプリ名, デバイス]
    static java.util.List<Object[]> calendarTodaySegments(Context context) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        return calendarSegments(context, cal.getTimeInMillis(),
                cal.getTimeInMillis() + 86400000L);
    }

    static java.util.List<Object[]> calendarSegments(Context context, long fromMs, long toMs) {
        java.util.List<Object[]> result = new java.util.ArrayList<>();
        try {
            String token = accessToken(context);
            String calendarId = prefs(context).getString("calendar_id", "");
            String timeMin = Instant.ofEpochMilli(fromMs).toString();
            String timeMax = Instant.ofEpochMilli(toMs).toString();
            String pageToken = null;
            do {
                String url = "https://www.googleapis.com/calendar/v3/calendars/"
                        + URLEncoder.encode(calendarId, "UTF-8") + "/events"
                        + "?singleEvents=true&orderBy=startTime&maxResults=2500"
                        + "&timeMin=" + URLEncoder.encode(timeMin, "UTF-8")
                        + "&timeMax=" + URLEncoder.encode(timeMax, "UTF-8")
                        + (pageToken == null ? ""
                                : "&pageToken=" + URLEncoder.encode(pageToken, "UTF-8"));
                HttpResult response = httpGet(url, token);
                if (response.status != 200) {
                    prefs(context).edit().putString("calendar_read_result",
                            "読み取り失敗 HTTP " + response.status)
                            .putBoolean("auth_expired",
                                    response.status == 401 || response.status == 403)
                            .apply();
                    break;
                }
                JSONObject json = new JSONObject(response.body);
                org.json.JSONArray items = json.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject event = items.getJSONObject(i);
                        String description = event.optString("description", "");
                        java.util.Map<String, String> fields = new java.util.HashMap<>();
                        for (String line : description.split("\n")) {
                            int eq = line.indexOf('=');
                            if (eq > 0) fields.put(line.substring(0, eq), line.substring(eq + 1));
                        }
                        if ("com.android.systemui".equals(fields.get("app_id"))) continue;
                        if ("loginwindow".equals(event.optString("summary"))) continue;
                        String appId = fields.getOrDefault("app_id", "");
                        if (appId.contains("carousel") || appId.contains("springboard")
                                || appId.contains("control-center")
                                || appId.contains("ScreenshotServices")
                                || appId.contains("LocalAuthentication")
                                || appId.contains("PosterBoard")
                                || appId.contains("SharingViewService")
                                || appId.contains("AuthenticationServicesUI")
                                || appId.contains("ServicesPaymentAngel")) continue;
                        long start = Instant.parse(event.getJSONObject("start")
                                .getString("dateTime")).toEpochMilli();
                        long end = Instant.parse(event.getJSONObject("end")
                                .getString("dateTime")).toEpochMilli();
                        result.add(new Object[]{start, end,
                                event.optString("summary", "?"),
                                fields.getOrDefault("device", "不明"),
                                fields.getOrDefault("focus_mode", ""),
                                fields.getOrDefault("battery", ""),
                                fields.getOrDefault("app_id", ""),
                                fields.getOrDefault("domain", ""),
                                fields.getOrDefault("path", ""),
                                fields.getOrDefault("idle_sec", "0")});
                    }
                }
                pageToken = json.optString("nextPageToken", null);
            } while (pageToken != null);
        } catch (Exception e) {
            Log.e(TAG, "カレンダー読み取り失敗", e);
        }
        result.sort((a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        prefs(context).edit().putString("calendar_read_result",
                "カレンダーから " + result.size() + " 件取得").apply();
        return result;
    }

    static java.util.Set<String> queuedSegmentIds(Context context) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        File file = queueFile(context);
        if (!file.exists()) return ids;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                try {
                    JSONObject event = new JSONObject(line);
                    String description = event.optString("description", "");
                    for (String part : description.split("\n")) {
                        if (part.startsWith("segment_id=")) {
                            ids.add(part.substring("segment_id=".length()));
                        }
                    }
                } catch (Exception ignored) {}
            }
        } catch (IOException ignored) {}
        return ids;
    }

    // 未送信キューの区間: [開始ms, 終了ms, アプリ名]
    static java.util.List<Object[]> queuedSegments(Context context) {
        java.util.List<Object[]> result = new java.util.ArrayList<>();
        File file = queueFile(context);
        if (!file.exists()) return result;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                try {
                    JSONObject event = new JSONObject(line);
                    long start = Instant.parse(event.getJSONObject("start")
                            .getString("dateTime")).toEpochMilli();
                    long end = Instant.parse(event.getJSONObject("end")
                            .getString("dateTime")).toEpochMilli();
                    result.add(new Object[]{start, end,
                            event.optString("summary", "?")});
                } catch (Exception ignored) {}
            }
        } catch (IOException ignored) {}
        result.sort((a, b) -> Long.compare((Long) b[0], (Long) a[0]));
        return result;
    }

    static String lastFlushResult(Context context) {
        return prefs(context).getString("last_flush_result", "未送信");
    }

    private static int flushInner(Context context) throws FlushException {
        File file = queueFile(context);
        if (!file.exists() || queueCount(context) == 0) return 0;
        String calendarId = prefs(context).getString("calendar_id", "");
        if (calendarId.isEmpty()) throw new FlushException("calendar_idが未設定です");
        String token = accessToken(context);

        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.isEmpty()) lines.add(line);
        } catch (IOException e) {
            throw new FlushException("キュー読み取り失敗: " + e.getMessage());
        }

        String encoded;
        try {
            encoded = URLEncoder.encode(calendarId, "UTF-8");
        } catch (Exception e) {
            throw new FlushException("calendar_idのエンコードに失敗しました");
        }
        String url = "https://www.googleapis.com/calendar/v3/calendars/" + encoded + "/events";
        List<String> remaining = new ArrayList<>();
        FlushException firstError = null;
        int sent = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            try {
                HttpResult result = http(url, line, "application/json", token);
                if (result.status == 200 || result.status == 409) { sent++; continue; }
                remaining.add(line);
                if (firstError == null) {
                    String message = describeError("カレンダー書き込み失敗", result);
                    if (result.status == 401) {
                        prefs(context).edit().remove("access_token").remove("expires_at").apply();
                        message += "。次回トークンを取り直します";
                    } else if (result.status == 403) {
                        message += "。カレンダーへの書き込み権限を確認してください";
                    } else if (result.status == 404) {
                        message += "。calendar_idが違う可能性があります";
                    }
                    firstError = new FlushException(message);
                }
                if (result.status >= 500 || result.status == 403 || result.status == 429) {
                    remaining.addAll(lines.subList(i + 1, lines.size()));
                    break;
                }
            } catch (FlushException e) {
                remaining.add(line);
                remaining.addAll(lines.subList(i + 1, lines.size()));
                if (firstError == null) firstError = e;
                break;
            }
        }
        List<String> keep = remaining;
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            for (String line : keep) out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new FlushException("キュー更新失敗: " + e.getMessage());
        }
        if (firstError != null) throw firstError;
        return sent;
    }

    /** ループバックリダイレクトで受け取った認可コードをトークンへ交換して保存する。 */
    static String exchangeCode(Context context, String code, String redirectUri) {
        SharedPreferences prefs = prefs(context);
        try {
            String body = "client_id=" + URLEncoder.encode(prefs.getString("client_id", ""), "UTF-8")
                    + "&client_secret=" + URLEncoder.encode(prefs.getString("client_secret", ""), "UTF-8")
                    + "&code=" + URLEncoder.encode(code, "UTF-8")
                    + "&grant_type=authorization_code"
                    + "&redirect_uri=" + URLEncoder.encode(redirectUri, "UTF-8");
            HttpResult result = http("https://oauth2.googleapis.com/token", body,
                    "application/x-www-form-urlencoded", null);
            if (result.status != 200) return describeError("ログイン失敗", result);
            JSONObject json = new JSONObject(result.body);
            SharedPreferences.Editor editor = prefs.edit()
                    .putString("access_token", json.getString("access_token"))
                    .putLong("expires_at",
                            System.currentTimeMillis() / 1000 + json.optLong("expires_in", 3600));
            if (json.has("refresh_token")) {
                editor.putString("refresh_token", json.getString("refresh_token"));
            }
            editor.apply();
            return json.has("refresh_token")
                    ? "ログイン成功。refresh_tokenを保存しました"
                    : "ログイン成功。ただしrefresh_tokenが返りませんでした";
        } catch (FlushException e) {
            return e.getMessage();
        } catch (Exception e) {
            return "ログイン失敗: " + e.getMessage();
        }
    }

    static JSONObject segmentEvent(Context context, long startMs, long endMs, String app,
                                   String appId, String domain, String path, String url,
                                   String title, int titleChanges, String battery,
                                   String power, String lockState) {
        try {
            String device = prefs(context).getString("device_name", "android");
            String start = Instant.ofEpochMilli(startMs).toString();
            String end = Instant.ofEpochMilli(endMs).toString();
            String segmentId = sha256(start + "\0" + app + "\0" + appId + "\0" + domain);
            String[][] details = {
                    {"device", device}, {"app", app}, {"app_id", appId},
                    {"domain", domain}, {"path", path}, {"url", url},
                    {"window_title", title}, {"title_changes", String.valueOf(titleChanges)},
                    {"idle_sec", "0"}, {"lock_state", lockState},
                    {"source", SOURCE}, {"segment_id", segmentId},
                    {"focus_mode", ""}, {"power_source", power}, {"battery", battery},
                    {"tz_offset_min", String.valueOf(java.util.TimeZone.getDefault().getOffset(startMs) / 60000)},
            };
            StringBuilder description = new StringBuilder();
            for (String[] pair : details) {
                description.append(pair[0]).append("=").append(pair[1]).append("\n");
            }
            JSONObject priv = new JSONObject()
                    .put("device", device).put("app_id", appId).put("domain", domain)
                    .put("path", path).put("source", SOURCE).put("segment_id", segmentId)
                    .put("focus_mode", "").put("battery", battery).put("idle_sec", "0");
            return new JSONObject()
                    .put("id", eventId(segmentId))
                    .put("summary", domain.isEmpty() ? app : domain)
                    .put("description", description.toString().trim())
                    .put("start", new JSONObject().put("dateTime", start))
                    .put("end", new JSONObject().put("dateTime", end))
                    .put("extendedProperties", new JSONObject().put("private", priv));
        } catch (Exception e) {
            Log.e(TAG, "イベント生成失敗", e);
            return null;
        }
    }
}
