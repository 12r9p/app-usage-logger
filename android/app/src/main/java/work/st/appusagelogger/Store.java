package work.st.appusagelogger;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

final class Store {
    static final String SOURCE = "app-usage-logger-android";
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
        } catch (Exception ignored) {}
    }

    static synchronized int queueCount(Context context) {
        File file = queueFile(context);
        if (!file.exists()) { lastFlushResult = "キューなし"; return 0; }
        int count = 0;
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            while (reader.readLine() != null) count++;
        } catch (Exception ignored) {}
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

    private static String http(String url, String method, String body, String contentType,
                               String bearer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
        if (bearer != null) conn.setRequestProperty("Authorization", "Bearer " + bearer);
        if (body != null) {
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = conn.getResponseCode();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                status >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        return status + "\n" + sb;
    }

    private static String accessToken(Context context) {
        SharedPreferences prefs = prefs(context);
        long expires = prefs.getLong("expires_at", 0);
        String cached = prefs.getString("access_token", "");
        if (!cached.isEmpty() && expires > System.currentTimeMillis() / 1000 + 60) return cached;
        try {
            String body = "client_id=" + URLEncoder.encode(prefs.getString("client_id", ""), "UTF-8")
                    + "&client_secret=" + URLEncoder.encode(prefs.getString("client_secret", ""), "UTF-8")
                    + "&refresh_token=" + URLEncoder.encode(prefs.getString("refresh_token", ""), "UTF-8")
                    + "&grant_type=refresh_token";
            String response = http("https://oauth2.googleapis.com/token", "POST", body,
                    "application/x-www-form-urlencoded", null);
            if (!response.startsWith("200\n")) return null;
            JSONObject json = new JSONObject(response.substring(4));
            String token = json.getString("access_token");
            prefs.edit()
                    .putString("access_token", token)
                    .putLong("expires_at", System.currentTimeMillis() / 1000 + json.optLong("expires_in", 3600))
                    .apply();
            return token;
        } catch (Exception e) {
            return null;
        }
    }

    static String lastFlushResult = "";

    static synchronized int flush(Context context) {
        int result = flushInner(context);
        return result;
    }

    private static synchronized int flushInner(Context context) {
        File file = queueFile(context);
        if (!file.exists()) { lastFlushResult = "キューなし"; return 0; }
        String calendarId = prefs(context).getString("calendar_id", "");
        String token = accessToken(context);
        if (calendarId.isEmpty()) { lastFlushResult = "calendar_id未設定"; return 0; }
        if (token == null) { lastFlushResult = "トークン取得失敗（認証情報を確認）"; return 0; }
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) if (!line.isEmpty()) lines.add(line);
        } catch (Exception e) {
            lastFlushResult = "キュー読み取り失敗: " + e.getMessage();
            return 0;
        }
        List<String> remaining = new ArrayList<>();
        try {
            String encoded = URLEncoder.encode(calendarId, "UTF-8");
            for (String line : lines) {
                String response = http(
                        "https://www.googleapis.com/calendar/v3/calendars/" + encoded + "/events",
                        "POST", line, "application/json", token);
                if (!response.startsWith("200\n") && !response.startsWith("409\n")) {
                    remaining.add(line);
                    lastFlushResult = "カレンダーAPIエラー: " + response.substring(0, Math.min(200, response.length()));
                }
            }
        } catch (Exception e) {
            lastFlushResult = "送信失敗: " + e.getMessage();
            return 0;
        }
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            for (String line : remaining) out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
        lastFlushResult = "送信 " + (lines.size() - remaining.size()) + " 件 / 残り " + remaining.size() + " 件";
        return lines.size() - remaining.size();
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
            return null;
        }
    }
}
