package work.st.appusagelogger;

final class Categories {
static final java.util.Map<String, String> APP_NAMES = new java.util.HashMap<>();
static {
    String[][] pairs = {
        {"com.apple.MobileSMS", "メッセージ"}, {"com.apple.mobilecal", "カレンダー"},
        {"com.apple.Preferences", "設定"}, {"com.google.ios.youtube", "YouTube"},
        {"com.apple.mobiletimer", "時計"}, {"com.facebook.hatch", "Muse"},
        {"com.apple.DocumentsApp", "ファイル"}, {"com.apple.Preview", "プレビュー"},
        {"com.goodnotesapp.x", "GoodNotes"}, {"com.apple.mobilemail", "メール"},
        {"com.apple.weather", "天気"}, {"com.apple.shortcuts", "ショートカット"},
        {"com.apple.AppStore", "App Store"}, {"com.apple.reminders", "リマインダー"},
        {"com.google.Authenticator", "Google Authenticator"},
        {"com.apple.Passwords", "パスワード"}, {"com.apple.mobilenotes", "メモ"},
        {"com.apple.findmy", "探す"}, {"com.apple.mobileslideshow", "写真"},
        {"org.whispersystems.signal", "Signal"}, {"com.automattic.beeper", "Beeper"},
        {"com.google.gemini", "Gemini"}, {"com.hammerandchisel.discord", "Discord"},
        {"com.google.Drive", "Google Drive"}, {"com.apple.mobilesafari", "Safari"},
        {"com.google.Dynamite", "Google Chat"}, {"com.apple.TestFlight", "TestFlight"},
        {"com.apple.Translate", "翻訳"}, {"com.apple.MobileAddressBook", "連絡先"},
        {"com.google.photos", "Google Photos"}, {"net.whatsapp.WhatsApp", "WhatsApp"},
        {"com.amazon.aiv.AIVApp", "Prime Video"}, {"com.apple.mobilephone", "電話"},
        {"com.apple.facetime", "FaceTime"}, {"com.apple.Health", "ヘルスケア"},
        {"md.obsidian", "Obsidian"}, {"com.spotify.client", "Spotify"},
        {"jp.naver.line", "LINE"}, {"com.newchat.hai", "setlog"},
        {"com.atebits.Tweetie2", "X"}, {"com.burbn.instagram", "Instagram"},
        {"com.apple.camera", "カメラ"}, {"com.apple.NanoCalendar", "カレンダー"},
        {"com.apple.NanoSleep.watchkitapp", "睡眠"}, {"com.apple.NanoAlarm", "アラーム"},
        {"com.apple.weather.watchapp", "天気"}, {"com.starbucks.jp", "スターバックス"},
        {"jp.pay2.app.ios", "PayPay"}, {"so.oooo.hanmo", "hanmo"},
    };
    for (String[] pair : pairs) APP_NAMES.put(pair[0], pair[1]);
}
static String displayName(String app) {
    String name = APP_NAMES.get(app);
    if (name != null) return name;
    if (app.contains(".") && !app.endsWith(".com") && !app.endsWith(".dev")
            && !app.endsWith(".io") && !app.endsWith(".jp")) {
        return app.substring(app.lastIndexOf('.') + 1);
    }
    return app;
}


static int categoryOf(String app) {
    String a = app.toLowerCase();
    // SNS
    if (a.contains("instagram") || a.contains("x.com") || a.equals("x")
            || a.contains("twitter") || a.contains("threads")
            || a.contains("note.com") || a.contains("tweetie")
            || a.contains("newchat") || a.contains("burbn")) return 0;
    // 動画
    if (a.contains("youtube") || a.contains("netflix") || a.contains("twitch")
            || a.contains("morphe") || a.contains("amazon.aiv")) return 1;
    // AI
    if (a.contains("muse") || a.contains("chatgpt") || a.contains("gemini")
            || a.contains("claude") || a.contains("copilot")
            || a.contains("facebook.hatch")) return 2;
    // 仕事・開発
    if (a.contains("ghostty") || a.contains("code") || a.contains("github")
            || a.contains("calendar") || a.contains("カレンダー")
            || a.contains("now-dashboard") || a.contains("console.cloud")
            || a.contains("m3.material") || a.contains("coteditor")
            || a.contains("docs.") || a.contains("accounts.google")
            || a.contains("goodnotes") || a.contains("preview")
            || a.contains("obsidian") || a.contains("documentsapp")
            || a.contains("mobilenotes") || a.contains("mobilecal")
            || a.contains("reminders") || a.contains("google.drive")) return 3;
    // コミュニケーション
    if (a.contains("line") || a.contains("discord") || a.contains("slack")
            || a.contains("beeper") || a.contains("messages")
            || a.contains("メッセージ") || a.contains("mail")
            || a.contains("mobilesms") || a.contains("signal")
            || a.contains("whatsapp") || a.contains("dynamite")) return 4;
    return 5;
}

}
