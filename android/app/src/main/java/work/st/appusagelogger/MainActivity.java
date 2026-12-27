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
    private LinearLayout pageToday, pageTimeline, pageSettings, pageStats, pageCalendar;
    private LinearLayout drawer;
    private TextView[] navLabels;
    private float density;
    private java.util.List<Object[]> calendarSegments;
    private final java.util.Map<String, java.util.List<Object[]>> calendarCache =
            new java.util.HashMap<>();
    private String selectedDevice = "all";
    private int dayOffset = 0;
    private int currentPage = 0;
    private android.view.View detailOverlay;
    private float swipeStartX;
    private float swipeStartY;
    private boolean weekMode = false;
    private boolean monthMode = false;
    private int lastDataHash = 0;
    private java.util.List<Object[]> statsSegments;
    private String statsFilter = "all";
    private int statsDays = 30;
    private long statsCacheAt = 0;
    private int statsCacheDays = 0;
    private String statsDevice = "all";
    private long statsFromMs = 0;
    private long statsToMs = 0;
    private PullRefreshScrollView todayScroll;
    private PullRefreshScrollView timelineScroll;
    private android.widget.ProgressBar progressBar;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                java.io.StringWriter writer = new java.io.StringWriter();
                error.printStackTrace(new java.io.PrintWriter(writer));
                Store.prefs(this).edit()
                        .putString("last_crash", writer.toString()).apply();
            } catch (Exception ignored) {}
            android.os.Process.killProcess(android.os.Process.myPid());
        });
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
        pageStats = page();
        pageCalendar = page();
        todayScroll = pullScrollOf(pageToday, () -> {
            lastDataHash = 0;
            fetchCalendar();
            todayScroll.postDelayed(() -> todayScroll.setRefreshing(false), 1200);
        });
        timelineScroll = pullScrollOf(pageTimeline, () -> {
            new Thread(() -> {
                Store.flush(this);
                lastDataHash = 0;
                fetchCalendar();
                runOnUiThread(() ->
                        timelineScroll.postDelayed(
                                () -> timelineScroll.setRefreshing(false), 600));
            }).start();
        });
        pages.addView(todayScroll);
        pages.addView(timelineScroll);
        pages.addView(scrollOf(pageSettings));
        pages.addView(scrollOf(pageStats));
        pages.addView(scrollOf(pageCalendar));
        progressBar = new android.widget.ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        progressBar.setIndeterminate(true);
        root.addView(progressBar);
        root.addView(pages);
        root.addView(bottomNav());
        FrameLayout container = new FrameLayout(this);
        container.addView(root);
        drawer = buildDrawer();
        drawer.setVisibility(View.GONE);
        container.addView(drawer);
        container.setOnTouchListener((v, event) -> {
            if (drawer.getVisibility() == View.VISIBLE
                    && event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && event.getX() > dp(280)) {
                closeDrawer();
                return true;
            }
            return false;
        });
        setContentView(container);
        String crash = Store.prefs(this).getString("last_crash", "");
        if (!crash.isEmpty()) {
            TextView crashView = new TextView(this);
            crashView.setText("前回のクラッシュ:\n" + crash);
            crashView.setTextSize(9.3f);
            pageToday.addView(crashView);
            Store.prefs(this).edit().remove("last_crash").apply();
        }
        try { buildToday(); } catch (Exception e) {
            pageToday.addView(text("表示エラー: " + e.getMessage(), 14,
                    android.R.color.system_neutral1_900, false));
        }
        try { buildTimeline(); } catch (Exception ignored) { }
        buildSettings();
        buildStats();
        buildCalendar();
        showPage(0);
        root.postDelayed(this::fetchCalendar, 600);
        root.postDelayed(() -> {
            if (Store.prefs(this).getBoolean("auth_expired", false)) {
                new android.app.AlertDialog.Builder(this)
                        .setTitle("Googleサインインの有効期限が切れています")
                        .setPositiveButton("再ログイン", (dialog, which) -> {
                            Store.prefs(this).edit()
                                    .putBoolean("auth_expired", false).apply();
                            showPage(2);
                            googleLogin();
                        })
                        .setNegativeButton("閉じる", null)
                        .show();
            }
        }, 1500);
    }

    private int color(int id) { return getColor(id); }
    private void ripple(View view) {
        android.content.res.ColorStateList rippleColor =
                android.content.res.ColorStateList.valueOf(
                        color(android.R.color.system_accent1_200));
        view.setForeground(new android.graphics.drawable.RippleDrawable(
                rippleColor, null, null));
        view.setClickable(true);
    }

    private int dp(float value) { return (int) (value * density * 0.75f); }

    private LinearLayout page() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(14), dp(12), dp(14), dp(12));
        layout.setBackgroundColor(color(android.R.color.system_neutral1_50));
        return layout;
    }

    private ScrollView scrollOf(LinearLayout page) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        return scroll;
    }

    private void fetchCalendar() {
        if (progressBar != null) {
            runOnUiThread(() -> progressBar.setVisibility(View.VISIBLE));
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.DAY_OF_MONTH, dayOffset - (monthMode ? 29 : weekMode ? 6 : 0));
        long from = cal.getTimeInMillis();
        long to = from + (monthMode ? 30 : weekMode ? 7 : 1) * 86400000L;
        String cacheKey = from + "-" + to;
        java.util.List<Object[]> cached = calendarCache.get(cacheKey);
        if (cached != null) {
            calendarSegments = cached;
            runOnUiThread(() -> {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                rebuildPages();
            });
        }
        new Thread(() -> {
            java.util.List<Object[]> fetched = Store.calendarSegments(this, from, to);
            calendarCache.put(cacheKey, fetched);
            // 前後1日分を事前読み込み
            long span = to - from;
            for (long shift : new long[]{-span, span}) {
                String key = (from + shift) + "-" + (to + shift);
                if (!calendarCache.containsKey(key)) {
                    calendarCache.put(key, Store.calendarSegments(
                            this, from + shift, to + shift));
                }
            }
            int hash = fetched.size();
            for (Object[] segment : fetched) hash = hash * 31 + Long.hashCode((Long) segment[1]);
            if (hash == lastDataHash && calendarSegments != null) return;
            lastDataHash = hash;
            calendarSegments = fetched;
            runOnUiThread(() -> {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                rebuildPages();
            });
        }).start();
    }

    @Override public void onBackPressed() {
        if (detailOverlay != null) {
            android.view.View overlay = detailOverlay;
            detailOverlay = null;
            overlay.animate().translationX(overlay.getWidth()).setDuration(220)
                    .withEndAction(() -> {
                        if (overlay.getParent() != null) {
                            ((android.view.ViewGroup) overlay.getParent())
                                    .removeView(overlay);
                        }
                    }).start();
            return;
        }
        if (drawer != null && drawer.getVisibility() == View.VISIBLE) {
            closeDrawer();
            return;
        }
        if (currentPage != 0) {
            showPage(0);
            return;
        }
        super.onBackPressed();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (currentPage == 0) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                swipeStartX = event.getX();
                swipeStartY = event.getY();
            } else if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                float dx = event.getX() - swipeStartX;
                float dy = event.getY() - swipeStartY;
                if (Math.abs(dx) > dp(70) && Math.abs(dx) > Math.abs(dy) * 1.6) {
                    int step = dx < 0 ? 1 : -1;
                    if (dayOffset + step <= 0) {
                        dayOffset += step;
                        pageToday.setTranslationX(dx * 0.25f);
                        pageToday.animate().translationX(0).setDuration(220).start();
                        fetchCalendar(); rebuildPages();
                    }
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private void rebuildPages() {
        pageToday.removeAllViews();
        pageTimeline.removeAllViews();
        String crash = Store.prefs(this).getString("last_crash", "");
        if (!crash.isEmpty()) {
            TextView crashView = new TextView(this);
            crashView.setText("前回のクラッシュ:\n" + crash);
            crashView.setTextSize(9.3f);
            pageToday.addView(crashView);
            Store.prefs(this).edit().remove("last_crash").apply();
        }
        try { buildToday(); } catch (Exception e) {
            pageToday.addView(text("表示エラー: " + e.getMessage(), 14,
                    android.R.color.system_neutral1_900, false));
        }
        try { buildTimeline(); } catch (Exception ignored) { }
        pageToday.setTranslationX(dp(24));
        pageToday.animate().translationX(0).setDuration(250)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    private PullRefreshScrollView pullScrollOf(LinearLayout page,
            PullRefreshScrollView.OnRefreshListener listener) {
        PullRefreshScrollView scroll = new PullRefreshScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOnRefreshListener(listener);
        scroll.addView(page);
        return scroll;
    }

    private LinearLayout bottomNav() {
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(color(android.R.color.system_neutral1_100));
        nav.setPadding(dp(12), dp(10), dp(12), dp(14));
        String[] labels = {"◷\n今日", "▦\nカレンダー", "⚙\n設定"};
        navLabels = new TextView[3];
        for (int i = 0; i < 3; i++) {
            TextView label = new TextView(this);
            label.setText(labels[i]);
            label.setTextSize(11.9f);
            label.setGravity(Gravity.CENTER);
            label.setPadding(0, dp(10), 0, dp(10));
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            final int index = i == 2 ? 2 : i == 1 ? 4 : i;
            label.setOnClickListener(v -> {
                if (index == 4) fetchCalendarPage();
                showPage(index);
            });
            navLabels[i] = label;
            nav.addView(label);
        }
        return nav;
    }

    private void showPage(int index) {
        currentPage = index;
        LinearLayout[] pages = {pageToday, pageTimeline, pageSettings, pageStats, pageCalendar};
        for (int i = 0; i < 5; i++) {
            View pageView = (View) pages[i].getParent();
            pageView.setVisibility(i == index ? View.VISIBLE : View.GONE);
            if (i == index) {
                pageView.setAlpha(0f);
                pageView.setTranslationY(dp(16));
                pageView.animate().alpha(1f).translationY(0).setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            }
        }
        {
            int navIndex = index == 2 ? 2 : index == 4 ? 1 : index == 0 ? 0 : -1;
            for (int i = 0; i < 3; i++) {
            GradientDrawable pill = new GradientDrawable();
            pill.setCornerRadius(dp(24));
            pill.setColor(i == navIndex
                    ? color(android.R.color.system_accent1_100) : Color.TRANSPARENT);
            navLabels[i].setBackground(pill);
            navLabels[i].setTextColor(color(i == navIndex
                    ? android.R.color.system_accent1_900
                    : android.R.color.system_neutral1_600));
            navLabels[i].setTypeface(Typeface.DEFAULT,
                    i == navIndex ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
    }

    private TextView text(String value, float size, int colorId, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size * 0.75f);
        view.setTextColor(color(colorId));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private LinearLayout card(int colorId) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(color(colorId));
        layout.setBackground(bg);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        layout.setLayoutParams(params);
        return layout;
    }

    private void buildToday() {
        pageToday.addView(headerRow("スクリーンタイム"));
        pageToday.addView(periodControls());
        pageToday.addView(deviceChips());
        java.util.List<Object[]> segments = currentSegments();
        double[][] hourly = new double[24][6];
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
        hero.addView(text(monthMode ? "30日間の合計" : weekMode ? "7日間の合計" : "今日の合計", 14, android.R.color.system_accent1_900, false));
        hero.addView(text(formatDuration(totalMs), 36,
                android.R.color.system_accent1_900, true));
        if (weekMode || monthMode) {
            int days = monthMode ? 30 : 7;
            double[][] daily = new double[days][6];
            String[] labels = new String[days];
            java.util.Calendar base = java.util.Calendar.getInstance();
            base.set(java.util.Calendar.HOUR_OF_DAY, 0);
            base.set(java.util.Calendar.MINUTE, 0);
            base.set(java.util.Calendar.SECOND, 0);
            base.set(java.util.Calendar.MILLISECOND, 0);
            base.add(java.util.Calendar.DAY_OF_MONTH, dayOffset - (days - 1));
            java.text.SimpleDateFormat labelFormat =
                    new java.text.SimpleDateFormat("M/d", java.util.Locale.JAPAN);
            for (int i = 0; i < days; i++) {
                java.util.Calendar day = (java.util.Calendar) base.clone();
                day.add(java.util.Calendar.DAY_OF_MONTH, i);
                labels[i] = labelFormat.format(day.getTime());
            }
            for (Object[] segment : segments) {
                int index = (int) (((Long) segment[0] - base.getTimeInMillis()) / 86400000L);
                if (index >= 0 && index < days) {
                    daily[index][categoryOf((String) segment[2])] +=
                            ((Long) segment[1] - (Long) segment[0]) / 60000.0;
                }
            }
            DailyChartView dailyChart = new DailyChartView(this);
            dailyChart.setData(daily, labels);
            hero.addView(dailyChart);
        } else {
            HourChartView chart = new HourChartView(this);
            chart.setMinutes(hourly);
            chart.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(140)));
            hero.addView(chart);
            chart.setScaleY(0f);
            chart.setPivotY(dp(140));
            chart.animate().scaleY(1f).setDuration(500).start();
        }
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
            rankingCard.addView(text("0分", 15,
                    android.R.color.system_neutral1_600, false));
        }
        pageToday.addView(rankingCard);
        pageToday.addView(categoryCard(segments));
        pageToday.addView(focusBatteryCard(segments));
    }

    private LinearLayout headerRow(String title) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView burger = new TextView(this);
        burger.setText("☰");
        burger.setTextSize(18.7f);
        burger.setGravity(Gravity.CENTER);
        burger.setTextColor(color(android.R.color.system_neutral1_900));
        burger.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        burger.setOnClickListener(v -> {
            drawer.setVisibility(View.VISIBLE);
            drawer.setTranslationX(-dp(280));
            drawer.animate().translationX(0).setDuration(240)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        });
        row.addView(burger);
        TextView heading = text(title, 24, android.R.color.system_neutral1_900, true);
        heading.setPadding(dp(8), 0, 0, 0);
        row.addView(heading);
        return row;
    }

    private LinearLayout buildDrawer() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(color(android.R.color.system_neutral1_50));
        panel.setPadding(dp(20), dp(28), dp(20), dp(20));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                dp(280), FrameLayout.LayoutParams.MATCH_PARENT);
        panel.setLayoutParams(params);
        panel.addView(text("メニュー", 22, android.R.color.system_neutral1_900, true));
        String[] items = {"今日", "タイムライン", "カレンダー", "統計・分析", "設定"};
        int[] targets = {0, 1, 4, 3, 2};
        for (int i = 0; i < items.length; i++) {
            TextView item = text(items[i], 17,
                    android.R.color.system_neutral1_900, false);
            item.setPadding(dp(12), dp(16), dp(12), dp(16));
            final int target = targets[i];
            item.setOnClickListener(v -> {
                closeDrawer();
                if (target == 3) { fetchStats(); showPage(target); }
                else if (target == 4) { fetchCalendarPage(); showPage(target); }
                else if (target == 5) showExportDialog();
                else showPage(target);
            });
            panel.addView(item);
        }
        TextView close = text("閉じる", 15, android.R.color.system_neutral1_600, false);
        close.setPadding(dp(12), dp(16), dp(12), dp(16));
        close.setOnClickListener(v -> closeDrawer());
        panel.addView(close);
        return panel;
    }

    private void closeDrawer() {
        drawer.animate().translationX(-dp(280)).setDuration(200)
                .withEndAction(() -> drawer.setVisibility(View.GONE)).start();
    }

    private void fetchStats() {
        if (statsSegments != null && statsCacheDays == statsDays
                && System.currentTimeMillis() - statsCacheAt < 600000) {
            pageStats.removeAllViews();
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
            cal.set(java.util.Calendar.MINUTE, 0);
            cal.set(java.util.Calendar.SECOND, 0);
            cal.set(java.util.Calendar.MILLISECOND, 0);
            buildStatsWith(statsSegments, cal.getTimeInMillis());
            return;
        }
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long today = cal.getTimeInMillis();
        new Thread(() -> {
            java.util.List<Object[]> fetched = Store.calendarSegments(
                    this, statsFromMs > 0 ? statsFromMs : today - (statsDays - 1) * 86400000L,
                    statsToMs > 0 ? statsToMs : today + 86400000L);
            statsSegments = fetched;
            statsCacheAt = System.currentTimeMillis();
            statsCacheDays = statsDays;
            runOnUiThread(() -> {
                pageStats.removeAllViews();
                buildStatsWith(fetched, today);
            });
        }).start();
    }

    private void buildStats() {
        pageStats.addView(headerRow("統計・分析"));
        pageStats.addView(text("読み込み中…", 15,
                android.R.color.system_neutral1_600, false));
    }

    private void buildStatsWith(java.util.List<Object[]> allSegments, long today) {
        java.util.List<Object[]> segments = new java.util.ArrayList<>();
        String[] categoryNames = {"SNS", "動画", "AI", "仕事・開発", "コミュニケーション", "その他"};
        for (Object[] segment : allSegments) {
            boolean filterOk = "all".equals(statsFilter)
                    || statsFilter.equals(segment[2])
                    || statsFilter.equals(categoryNames[categoryOf((String) segment[2])]);
            boolean deviceOk = "all".equals(statsDevice)
                    || statsDevice.equals(segment.length > 3 ? segment[3] : "android");
            if (filterOk && deviceOk) {
                segments.add(segment);
            }
        }
        pageStats.addView(headerRow("統計・分析"));
        LinearLayout periodRow = new LinearLayout(this);
        periodRow.setOrientation(LinearLayout.HORIZONTAL);
        periodRow.setPadding(0, dp(10), 0, 0);
        for (int days : new int[]{7, 30, 90, 180, 365}) {
            TextView chip = new TextView(this);
            chip.setText(days + "日");
            chip.setTextSize(11.0f);
            chip.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            boolean active = statsDays == days;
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
            ripple(chip);
        chip.setOnClickListener(v -> {
                statsDays = days;
                statsFromMs = 0;
                statsToMs = 0;
                statsCacheDays = 0;
                fetchStats();
            });
            periodRow.addView(chip);
        }
        TextView filterLabel = text("all".equals(statsFilter) ? "すべて" : statsFilter,
                14, android.R.color.system_neutral1_600, false);
        filterLabel.setPadding(dp(6), dp(7), 0, 0);
        periodRow.addView(filterLabel);
        TextView filterButton = new TextView(this);
        filterButton.setText("対象 ▾");
        filterButton.setTextSize(11.0f);
        filterButton.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable filterBg = new GradientDrawable();
        filterBg.setCornerRadius(dp(18));
        filterBg.setColor(color(android.R.color.system_neutral1_100));
        filterButton.setBackground(filterBg);
        filterButton.setTextColor(color(android.R.color.system_neutral1_900));
        ripple(filterButton);
        filterButton.setOnClickListener(v -> showSearchDialog());
        periodRow.addView(filterButton);
        TextView exportButton = new TextView(this);
        exportButton.setText("⇪");
        exportButton.setTextSize(13.6f);
        exportButton.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable exportBg = new GradientDrawable();
        exportBg.setCornerRadius(dp(18));
        exportBg.setColor(color(android.R.color.system_neutral1_100));
        exportButton.setBackground(exportBg);
        exportButton.setTextColor(color(android.R.color.system_neutral1_900));
        ripple(exportButton);
        exportButton.setOnClickListener(v -> showExportDialog());
        LinearLayout.LayoutParams exportParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        exportParams.leftMargin = dp(8);
        exportButton.setLayoutParams(exportParams);
        periodRow.addView(exportButton);
        TextView deviceButton = new TextView(this);
        deviceButton.setText("デバイス ▾");
        deviceButton.setTextSize(11.0f);
        deviceButton.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable deviceBg = new GradientDrawable();
        deviceBg.setCornerRadius(dp(18));
        deviceBg.setColor(color(android.R.color.system_neutral1_100));
        deviceButton.setBackground(deviceBg);
        deviceButton.setTextColor(color(android.R.color.system_neutral1_900));
        ripple(deviceButton);
        deviceButton.setOnClickListener(v -> showDeviceSheet());
        LinearLayout.LayoutParams deviceParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        deviceParams.leftMargin = dp(8);
        deviceButton.setLayoutParams(deviceParams);
        periodRow.addView(deviceButton);
        TextView rangeButton = new TextView(this);
        rangeButton.setText("期間 ▾");
        rangeButton.setTextSize(11.0f);
        rangeButton.setPadding(dp(12), dp(7), dp(12), dp(7));
        GradientDrawable rangeBg = new GradientDrawable();
        rangeBg.setCornerRadius(dp(18));
        rangeBg.setColor(color(android.R.color.system_neutral1_100));
        rangeButton.setBackground(rangeBg);
        rangeButton.setTextColor(color(android.R.color.system_neutral1_900));
        ripple(rangeButton);
        rangeButton.setOnClickListener(v -> showRangeSheet());
        LinearLayout.LayoutParams rangeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rangeParams.leftMargin = dp(8);
        rangeButton.setLayoutParams(rangeParams);
        periodRow.addView(rangeButton);
        android.widget.HorizontalScrollView periodScroll =
                new android.widget.HorizontalScrollView(this);
        periodScroll.setHorizontalScrollBarEnabled(false);
        periodScroll.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        periodScroll.addView(periodRow);
        pageStats.addView(periodScroll);
        long thisWeek = 0;
        long lastWeek = 0;
        java.util.Map<String, Long> thisApps = new java.util.HashMap<>();
        java.util.Map<String, Long> lastApps = new java.util.HashMap<>();
        long[] thisCat = new long[6];
        long[] lastCat = new long[6];
        for (Object[] segment : segments) {
            long duration = (Long) segment[1] - (Long) segment[0];
            boolean current = (Long) segment[0] >= today - 6 * 86400000L;
            if (current) {
                thisWeek += duration;
                thisApps.merge((String) segment[2], duration, Long::sum);
                thisCat[categoryOf((String) segment[2])] += duration;
            } else {
                lastWeek += duration;
                lastApps.merge((String) segment[2], duration, Long::sum);
                lastCat[categoryOf((String) segment[2])] += duration;
            }
        }
        LinearLayout cardLayout = card(android.R.color.system_accent1_100);
        cardLayout.addView(text("7日", 14,
                android.R.color.system_accent1_900, false));
        cardLayout.addView(text(formatDuration(thisWeek), 36,
                android.R.color.system_accent1_900, true));
        long diff = thisWeek - lastWeek;
        String diffText = lastWeek == 0 ? "−"
                : (diff >= 0 ? "▲ +" : "▼ −") + formatDuration(Math.abs(diff))
                        + "  " + String.format(java.util.Locale.JAPAN, "%+.0f%%",
                                diff * 100.0 / lastWeek);
        cardLayout.addView(text(diffText, 16,
                android.R.color.system_accent1_900, false));
        cardLayout.addView(text("÷7  " + formatDuration(thisWeek / 7), 15,
                android.R.color.system_accent1_900, false));
        pageStats.addView(cardLayout);
        String[] names = {"SNS", "動画", "AI", "仕事・開発", "コミュニケーション", "その他"};
        LinearLayout catCard = card(android.R.color.system_neutral1_100);
        catCard.addView(text("カテゴリ ▲▼", 16,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> catDiffRows = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            long d = thisCat[i] - lastCat[i];
            catDiffRows.add(new Object[]{names[i], d / 60000.0,
                    HourChartView.CATEGORY_COLORS[i],
                    (d >= 0 ? "+" : "−") + Math.abs(d / 60000) + "分"});
        }
        BarChartView catDiffBars = new BarChartView(this);
        catDiffBars.setRows(catDiffRows);
        catCard.addView(catDiffBars);
        pageStats.addView(catCard);
        LinearLayout appCard = card(android.R.color.system_neutral1_100);
        appCard.addView(text("アプリ ▲▼", 16,
                android.R.color.system_neutral1_900, true));
        java.util.Set<String> apps = new java.util.HashSet<>();
        apps.addAll(thisApps.keySet());
        apps.addAll(lastApps.keySet());
        java.util.List<String> sorted = new java.util.ArrayList<>(apps);
        sorted.sort((a, b) -> Long.compare(
                Math.abs(thisApps.getOrDefault(b, 0L) - lastApps.getOrDefault(b, 0L)),
                Math.abs(thisApps.getOrDefault(a, 0L) - lastApps.getOrDefault(a, 0L))));
        java.util.List<Object[]> appDiffRows = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(8, sorted.size()); i++) {
            String app = sorted.get(i);
            long d = thisApps.getOrDefault(app, 0L) - lastApps.getOrDefault(app, 0L);
            appDiffRows.add(new Object[]{app, d / 60000.0,
                    d >= 0 ? 0xFFFF375F : 0xFF30D158,
                    (d >= 0 ? "+" : "−") + Math.abs(d / 60000) + "分"});
        }
        BarChartView appDiffBars = new BarChartView(this);
        appDiffBars.setRows(appDiffRows);
        appCard.addView(appDiffBars);
        pageStats.addView(appCard);
        // カテゴリ横棒グラフ
        LinearLayout catGraph = card(android.R.color.system_neutral1_100);
        catGraph.addView(text("カテゴリ別グラフ（直近7日）", 18,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> catRows = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            catRows.add(new Object[]{names[i], thisCat[i] / 60000.0,
                    HourChartView.CATEGORY_COLORS[i]});
        }
        BarChartView catBars = new BarChartView(this);
        catBars.setRows(catRows);
        catGraph.addView(catBars);
        pageStats.addView(catGraph);
        // 月間推移（30日）
        LinearLayout monthCard = card(android.R.color.system_neutral1_100);
        monthCard.addView(text("月間推移（30日）", 18,
                android.R.color.system_neutral1_900, true));
        double[] daily = new double[30];
        double[][] heat = new double[7][24];
        java.util.Map<String, Long> focusApps = new java.util.HashMap<>();
        for (Object[] segment : segments) {
            long duration = (Long) segment[1] - (Long) segment[0];
            int dayIndex = (int) (((Long) segment[0] - (today - 29 * 86400000L)) / 86400000L);
            if (dayIndex >= 0 && dayIndex < 30) daily[dayIndex] += duration / 60000.0;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis((Long) segment[0]);
            heat[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]
                    [cal.get(java.util.Calendar.HOUR_OF_DAY)] += duration / 60000.0;
            if (segment.length > 4 && !((String) segment[4]).isEmpty()) {
                focusApps.merge((String) segment[2], duration, Long::sum);
            }
        }
        java.util.List<Object[]> dayRows = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i += 3) {
            double sum = daily[i] + (i + 1 < 30 ? daily[i + 1] : 0)
                    + (i + 2 < 30 ? daily[i + 2] : 0);
            dayRows.add(new Object[]{(29 - i) + "日前〜", sum, 0xFF0A84FF});
        }
        BarChartView monthBars = new BarChartView(this);
        monthBars.setRows(dayRows);
        monthCard.addView(monthBars);
        pageStats.addView(monthCard);
        // ヒートマップ
        LinearLayout heatCard = card(android.R.color.system_neutral1_100);
        heatCard.addView(text("曜日×時間帯", 18,
                android.R.color.system_neutral1_900, true));
        HeatmapView heatmap = new HeatmapView(this);
        heatmap.setValues(heat);
        heatCard.addView(heatmap);
        pageStats.addView(heatCard);
        // 集中モード中の内訳
        LinearLayout focusCard = card(android.R.color.system_neutral1_100);
        focusCard.addView(text("集中モード中の使用内訳", 18,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> focusRows = new java.util.ArrayList<>();
        focusApps.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(6)
                .forEach(e -> focusRows.add(new Object[]{e.getKey(),
                        e.getValue() / 60000.0,
                        HourChartView.CATEGORY_COLORS[categoryOf(e.getKey())]}));
        BarChartView focusBars = new BarChartView(this);
        focusBars.setRows(focusRows);
        focusCard.addView(focusBars);
        pageStats.addView(focusCard);
        // デバイス同時使用・乗り換え
        pageStats.addView(deviceAnalysisCard(segments));
        java.util.Map<String, Long> byDevice = new java.util.HashMap<>();
        java.util.Map<String, Long> byFocus = new java.util.HashMap<>();
        for (Object[] segment : segments) {
            long duration = (Long) segment[1] - (Long) segment[0];
            byDevice.merge(segment.length > 3 ? (String) segment[3] : "android",
                    duration, Long::sum);
            if (segment.length > 4 && !((String) segment[4]).isEmpty()) {
                byFocus.merge((String) segment[4], duration, Long::sum);
            }
        }
        LinearLayout deviceCard = card(android.R.color.system_neutral1_100);
        deviceCard.addView(text("デバイス", 18,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> deviceRows = new java.util.ArrayList<>();
        int deviceColorIndex = 0;
        for (java.util.Map.Entry<String, Long> entry : byDevice.entrySet()) {
            deviceRows.add(new Object[]{entry.getKey(), entry.getValue() / 60000.0,
                    BatteryChartView.DEVICE_COLORS[deviceColorIndex++ % 4]});
        }
        BarChartView deviceBars = new BarChartView(this);
        deviceBars.setRows(deviceRows);
        deviceCard.addView(deviceBars);
        pageStats.addView(deviceCard);
        LinearLayout focusModeCard = card(android.R.color.system_neutral1_100);
        focusModeCard.addView(text("集中モード", 18,
                android.R.color.system_neutral1_900, true));
        java.util.List<Object[]> focusModeRows = new java.util.ArrayList<>();
        for (java.util.Map.Entry<String, Long> entry : byFocus.entrySet()) {
            focusModeRows.add(new Object[]{entry.getKey(),
                    entry.getValue() / 60000.0, 0xFFBF5AF2});
        }
        BarChartView focusModeBars = new BarChartView(this);
        focusModeBars.setRows(focusModeRows);
        focusModeCard.addView(focusModeBars);
        pageStats.addView(focusModeCard);
    }

    private LinearLayout deviceAnalysisCard(java.util.List<Object[]> segments) {
        java.util.List<Object[]> sorted = new java.util.ArrayList<>(segments);
        sorted.sort((a, b) -> Long.compare((Long) a[0], (Long) b[0]));
        long overlapMs = 0;
        int switches = 0;
        String previousDevice = null;
        long previousEnd = 0;
        for (Object[] segment : sorted) {
            String device = segment.length > 3 ? (String) segment[3] : "android";
            if (previousDevice != null && !device.equals(previousDevice)) {
                switches++;
                if ((Long) segment[0] < previousEnd) {
                    overlapMs += Math.min(previousEnd, (Long) segment[1])
                            - (Long) segment[0];
                }
            }
            previousDevice = device;
            previousEnd = Math.max(previousEnd, (Long) segment[1]);
        }
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        cardLayout.addView(text("デバイス間の同時使用・乗り換え", 18,
                android.R.color.system_neutral1_900, true));
        cardLayout.addView(text("乗り換え回数  " + switches + " 回", 15,
                android.R.color.system_neutral1_900, false));
        cardLayout.addView(text("同時使用時間  " + formatDuration(overlapMs), 15,
                android.R.color.system_neutral1_900, false));
        return cardLayout;
    }

    // Material 3 モーダルボトムシート風の選択UI
    private void showBottomSheet(String title, java.util.List<String> options,
            String selected, java.util.function.Consumer<String> onSelect) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(12), dp(20), dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadii(new float[]{dp(28), dp(28), dp(28), dp(28), 0, 0, 0, 0});
        bg.setColor(color(android.R.color.system_neutral1_50));
        sheet.setBackground(bg);
        View handle = new View(this);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setCornerRadius(dp(2));
        handleBg.setColor(color(android.R.color.system_neutral1_300));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(14);
        handle.setLayoutParams(handleParams);
        sheet.addView(handle);
        sheet.addView(text(title, 18, android.R.color.system_neutral1_900, true));
        ScrollView optionScroll = new ScrollView(this);
        LinearLayout optionList = new LinearLayout(this);
        optionList.setOrientation(LinearLayout.VERTICAL);
        for (String option : options) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(13), dp(12), dp(13));
            if (option.equals(selected)) {
                GradientDrawable rowBg = new GradientDrawable();
                rowBg.setCornerRadius(dp(16));
                rowBg.setColor(color(android.R.color.system_accent1_100));
                row.setBackground(rowBg);
            }
            TextView label = text(option, 15,
                    android.R.color.system_neutral1_900, option.equals(selected));
            label.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(label);
            if (option.equals(selected)) {
                row.addView(text("✓", 16, android.R.color.system_accent1_900, true));
            }
            row.setOnClickListener(v -> {
                dialog.dismiss();
                onSelect.accept(option);
            });
            optionList.addView(row);
        }
        optionScroll.addView(optionList);
        optionScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(420)));
        sheet.addView(optionScroll);
        dialog.setContentView(sheet);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        dialog.show();
        sheet.setTranslationY(dp(300));
        sheet.animate().translationY(0).setDuration(260)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
    }

    // チェックボックス付きモーダルボトムシート
    private void showCheckboxSheet(String title, java.util.List<String> options,
            java.util.Set<String> selected,
            java.util.function.Consumer<java.util.Set<String>> onDone) {
        android.app.Dialog dialog = new android.app.Dialog(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(12), dp(20), dp(24));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadii(new float[]{dp(28), dp(28), dp(28), dp(28), 0, 0, 0, 0});
        bg.setColor(color(android.R.color.system_neutral1_50));
        sheet.setBackground(bg);
        sheet.addView(text(title, 18, android.R.color.system_neutral1_900, true));
        java.util.Set<String> working = new java.util.HashSet<>(selected);
        for (String option : options) {
            android.widget.CheckBox check = new android.widget.CheckBox(this);
            check.setText(option);
            check.setTextSize(14.0f);
            check.setTextColor(color(android.R.color.system_neutral1_900));
            check.setChecked(working.isEmpty() || working.contains(option));
            check.setPadding(dp(8), dp(10), dp(8), dp(10));
            check.setOnCheckedChangeListener((button, checked) -> {
                if (working.isEmpty()) working.addAll(options);
                if (checked) working.add(option); else working.remove(option);
            });
            sheet.addView(check);
        }
        TextView done = new TextView(this);
        done.setText("完了");
        done.setGravity(Gravity.CENTER);
        done.setTextSize(14.0f);
        done.setPadding(0, dp(12), 0, dp(12));
        GradientDrawable doneBg = new GradientDrawable();
        doneBg.setCornerRadius(dp(24));
        doneBg.setColor(color(android.R.color.system_accent1_600));
        done.setBackground(doneBg);
        done.setTextColor(Color.WHITE);
        done.setOnClickListener(v -> {
            dialog.dismiss();
            onDone.accept(working);
        });
        sheet.addView(done);
        dialog.setContentView(sheet);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        dialog.show();
    }

    private void showDeviceSheet() {
        java.util.Set<String> devices = new java.util.TreeSet<>();
        if (statsSegments != null) {
            for (Object[] segment : statsSegments) {
                if (segment.length > 3) devices.add((String) segment[3]);
            }
        }
        java.util.List<String> options = new java.util.ArrayList<>();
        options.add("すべて");
        options.addAll(devices);
        showBottomSheet("デバイス", options,
                "all".equals(statsDevice) ? "すべて" : statsDevice, selected -> {
                    statsDevice = "すべて".equals(selected) ? "all" : selected;
                    pageStats.removeAllViews();
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
                    cal.set(java.util.Calendar.MINUTE, 0);
                    cal.set(java.util.Calendar.SECOND, 0);
                    cal.set(java.util.Calendar.MILLISECOND, 0);
                    if (statsSegments != null) {
                        buildStatsWith(statsSegments, cal.getTimeInMillis());
                    }
                });
    }

    private void showRangeSheet() {
        java.util.List<String> options = java.util.Arrays.asList(
                "7日", "30日", "90日", "半年", "1年", "日付を指定");
        showBottomSheet("期間", options, statsDays + "日", selected -> {
            if ("日付を指定".equals(selected)) {
                pickDateRange();
                return;
            }
            statsDays = "半年".equals(selected) ? 180
                    : "1年".equals(selected) ? 365
                    : Integer.parseInt(selected.replace("日", ""));
            statsFromMs = 0;
            statsToMs = 0;
            statsCacheDays = 0;
            fetchStats();
        });
    }

    private void pickDateRange() {
        java.util.Calendar now = java.util.Calendar.getInstance();
        new android.app.DatePickerDialog(this, (view, year, month, day) -> {
            java.util.Calendar from = java.util.Calendar.getInstance();
            from.set(year, month, day, 0, 0, 0);
            from.set(java.util.Calendar.MILLISECOND, 0);
            new android.app.DatePickerDialog(this, (view2, year2, month2, day2) -> {
                java.util.Calendar to = java.util.Calendar.getInstance();
                to.set(year2, month2, day2, 0, 0, 0);
                to.set(java.util.Calendar.MILLISECOND, 0);
                statsFromMs = from.getTimeInMillis();
                statsToMs = to.getTimeInMillis() + 86400000L;
                statsCacheDays = 0;
                fetchStats();
            }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH),
                    now.get(java.util.Calendar.DAY_OF_MONTH)).show();
        }, now.get(java.util.Calendar.YEAR), now.get(java.util.Calendar.MONTH),
                now.get(java.util.Calendar.DAY_OF_MONTH)).show();
    }

    private void showSearchDialog() {
        java.util.Set<String> apps = new java.util.TreeSet<>();
        if (statsSegments != null) {
            for (Object[] segment : statsSegments) apps.add((String) segment[2]);
        }
        java.util.List<String> options = new java.util.ArrayList<>();
        options.add("すべて");
        options.addAll(java.util.Arrays.asList(
                "SNS", "動画", "AI", "仕事・開発", "コミュニケーション", "その他"));
        options.addAll(apps);
        showBottomSheet("統計の対象", options,
                "all".equals(statsFilter) ? "すべて" : statsFilter, selected -> {
                    statsFilter = "すべて".equals(selected) ? "all" : selected;
                    pageStats.removeAllViews();
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
                    cal.set(java.util.Calendar.MINUTE, 0);
                    cal.set(java.util.Calendar.SECOND, 0);
                    cal.set(java.util.Calendar.MILLISECOND, 0);
                    if (statsSegments != null) {
                        buildStatsWith(statsSegments, cal.getTimeInMillis());
                    } else {
                        fetchStats();
                    }
                    showPage(3);
                });
    }

    private void showExportDialog() {
        String[] formats = {"CSV", "JSON"};
        new android.app.AlertDialog.Builder(this)
                .setTitle("エクスポート")
                .setItems(formats, (dialog, which) -> exportData(which == 0))
                .show();
    }

    private void exportData(boolean csv) {
        java.util.List<Object[]> segments = currentSegments();
        StringBuilder builder = new StringBuilder();
        if (csv) {
            builder.append("start,end,app,device,focus,battery,domain,path\n");
            for (Object[] segment : segments) {
                builder.append(new java.util.Date((Long) segment[0])).append(",")
                        .append(new java.util.Date((Long) segment[1])).append(",")
                        .append(segment[2]).append(",")
                        .append(segment.length > 3 ? segment[3] : "").append(",")
                        .append(segment.length > 4 ? segment[4] : "").append(",")
                        .append(segment.length > 5 ? segment[5] : "").append(",")
                        .append(segment.length > 7 ? segment[7] : "").append(",")
                        .append(segment.length > 8 ? segment[8] : "").append("\n");
            }
        } else {
            builder.append("[");
            for (int i = 0; i < segments.size(); i++) {
                Object[] segment = segments.get(i);
                if (i > 0) builder.append(",");
                builder.append("{\"start\":").append(segment[0])
                        .append(",\"end\":").append(segment[1])
                        .append(",\"app\":\"").append(segment[2]).append("\"")
                        .append(",\"device\":\"")
                        .append(segment.length > 3 ? segment[3] : "").append("\"}");
            }
            builder.append("]");
        }
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(csv ? "text/csv" : "application/json");
        intent.putExtra(Intent.EXTRA_TEXT, builder.toString());
        startActivity(Intent.createChooser(intent, "エクスポート"));
    }

    private void showAppDetail(String app) {
        try { showAppDetailInner(app); }
        catch (Exception e) {
            android.widget.Toast.makeText(this,
                    "詳細を表示できませんでした: " + e.getMessage(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void showAppDetailInner(String app) {
        java.util.List<Object[]> source = statsSegments != null
                ? statsSegments : currentSegments();
        long total = 0;
        long longest = 0;
        int sessions = 0;
        double[][] hourly = new double[24][6];
        java.util.Map<String, Long> paths = new java.util.HashMap<>();
        java.util.Map<String, Long> devices = new java.util.HashMap<>();
        double[] weekday = new double[7];
        int category = categoryOf(app);
        for (Object[] segment : source) {
            if (!app.equals(segment[2])) continue;
            long duration = (Long) segment[1] - (Long) segment[0];
            total += duration;
            longest = Math.max(longest, duration);
            sessions++;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis((Long) segment[0]);
            hourly[cal.get(java.util.Calendar.HOUR_OF_DAY)][category]
                    += duration / 60000.0;
            weekday[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]
                    += duration / 60000.0;
            String device = segment.length > 3 ? (String) segment[3] : "android";
            devices.merge(device, duration, Long::sum);
            String path = segment.length > 8 && !((String) segment[8]).isEmpty()
                    ? (String) segment[8]
                    : segment.length > 7 ? (String) segment[7] : "";
            if (!path.isEmpty()) paths.merge(path, duration, Long::sum);
        }
        int peakHour = 0;
        for (int h = 1; h < 24; h++) {
            if (hourly[h][category] > hourly[peakHour][category]) peakHour = h;
        }
        // 全画面の詳細画面
        android.widget.FrameLayout overlay = new android.widget.FrameLayout(this);
        overlay.setBackgroundColor(color(android.R.color.system_neutral1_50));
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(24), dp(20), dp(40));
        scroll.addView(panel);
        overlay.addView(scroll, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        TextView close = text("←", 22,
                android.R.color.system_neutral1_900, true);
        close.setGravity(Gravity.CENTER);
        close.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setShape(GradientDrawable.OVAL);
        closeBg.setColor(color(android.R.color.system_neutral1_100));
        close.setBackground(closeBg);
        close.setContentDescription("戻る");
        close.setOnClickListener(v -> {
            overlay.animate().translationX(overlay.getWidth()).setDuration(220)
                    .withEndAction(() -> {
                        if (overlay.getParent() != null) {
                            ((android.view.ViewGroup) overlay.getParent())
                                    .removeView(overlay);
                        }
                        if (detailOverlay == overlay) detailOverlay = null;
                    }).start();
        });
        panel.addView(close);
        panel.addView(text(app, 26, android.R.color.system_neutral1_900, true));
        panel.addView(text("合計 " + formatDuration(total), 20,
                android.R.color.system_neutral1_900, true));
        // 合計グラフと同じ形の時間帯グラフ
        HourChartView hourChart = new HourChartView(this);
        hourChart.setMinutes(hourly);
        panel.addView(hourChart);
        // 違う視点のデータ
        LinearLayout statsCard = card(android.R.color.system_neutral1_100);
        statsCard.addView(text("詳細", 16,
                android.R.color.system_neutral1_900, true));
        statsCard.addView(text("よく使う時間帯　" + peakHour + "時台", 14,
                android.R.color.system_neutral1_900, false));
        statsCard.addView(text("セッション数　" + sessions + "回", 14,
                android.R.color.system_neutral1_900, false));
        statsCard.addView(text("平均　"
                + formatDuration(sessions > 0 ? total / sessions : 0), 14,
                android.R.color.system_neutral1_900, false));
        statsCard.addView(text("最長　" + formatDuration(longest), 14,
                android.R.color.system_neutral1_900, false));
        panel.addView(statsCard);
        if (!devices.isEmpty()) {
            LinearLayout deviceCard = card(android.R.color.system_neutral1_100);
            deviceCard.addView(text("デバイス別", 16,
                    android.R.color.system_neutral1_900, true));
            java.util.List<Object[]> rows = new java.util.ArrayList<>();
            devices.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .forEach(e -> rows.add(new Object[]{e.getKey(),
                            e.getValue() / 60000.0,
                            HourChartView.CATEGORY_COLORS[category],
                            formatDuration(e.getValue())}));
            BarChartView bars = new BarChartView(this);
            bars.setRows(rows);
            deviceCard.addView(bars);
            panel.addView(deviceCard);
        }
        LinearLayout weekdayCard = card(android.R.color.system_neutral1_100);
        weekdayCard.addView(text("曜日別", 16,
                android.R.color.system_neutral1_900, true));
        String[] weekdayNames = {"日", "月", "火", "水", "木", "金", "土"};
        java.util.List<Object[]> weekdayRows = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            weekdayRows.add(new Object[]{weekdayNames[i], weekday[i],
                    HourChartView.CATEGORY_COLORS[category]});
        }
        BarChartView weekdayBars = new BarChartView(this);
        weekdayBars.setRows(weekdayRows);
        weekdayCard.addView(weekdayBars);
        panel.addView(weekdayCard);
        if (!paths.isEmpty()) {
            LinearLayout pathCard = card(android.R.color.system_neutral1_100);
            pathCard.addView(text("ドメイン・パス別", 16,
                    android.R.color.system_neutral1_900, true));
            java.util.List<Object[]> rows = new java.util.ArrayList<>();
            paths.entrySet().stream()
                    .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                    .limit(8)
                    .forEach(e -> rows.add(new Object[]{e.getKey(),
                            e.getValue() / 60000.0,
                            HourChartView.CATEGORY_COLORS[category],
                            formatDuration(e.getValue())}));
            BarChartView bars = new BarChartView(this);
            bars.setRows(rows);
            pathCard.addView(bars);
            panel.addView(pathCard);
        }
        android.view.ViewGroup rootLayout =
                (android.view.ViewGroup) getWindow().getDecorView();
        detailOverlay = overlay;
        rootLayout.addView(overlay);
        overlay.post(() -> {
            overlay.setTranslationX(overlay.getWidth());
            overlay.animate().translationX(0).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        });
    }

    private int calendarDays = 1;
    private int calendarOffsetDays = 0;
    private final java.util.Set<String> calendarDevices = new java.util.HashSet<>();
    private java.util.List<Object[]> calendarPageSegments;
    private long calendarCacheAt;
    private int calendarCacheDays;

    private void buildCalendar() {
        pageCalendar.addView(headerRow("カレンダー"));
        {
            java.util.Calendar labelCal = java.util.Calendar.getInstance();
            labelCal.add(java.util.Calendar.DAY_OF_MONTH, calendarOffsetDays);
            String label = (labelCal.get(java.util.Calendar.MONTH) + 1) + "月"
                    + labelCal.get(java.util.Calendar.DAY_OF_MONTH) + "日";
            if (calendarDays == 3) label += " 〜 3日間";
            else if (calendarDays == 7) label += " 〜 7日間";
            else if (calendarDays == 30) {
                label = (labelCal.get(java.util.Calendar.MONTH) + 1) + "月";
            }
            {
                LinearLayout dateHeader = new LinearLayout(this);
                dateHeader.setOrientation(LinearLayout.HORIZONTAL);
                dateHeader.setPadding(dp(36), dp(4), 0, dp(4));
                String[] weekdays = {"日", "月", "火", "水", "木", "金", "土"};
                int headerDays = 61;
                for (int i = -30; i <= 30; i++) {
                    java.util.Calendar dayCal = java.util.Calendar.getInstance();
                    dayCal.add(java.util.Calendar.DAY_OF_MONTH,
                            calendarOffsetDays + i);
                    LinearLayout cell = new LinearLayout(this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER);
                    TextView weekday = text(weekdays[dayCal.get(
                            java.util.Calendar.DAY_OF_WEEK) - 1], 11,
                            android.R.color.system_neutral1_600, false);
                    weekday.setGravity(Gravity.CENTER);
                    cell.addView(weekday);
                    TextView date = text(String.valueOf(
                            dayCal.get(java.util.Calendar.DAY_OF_MONTH)), 16,
                            android.R.color.system_neutral1_900, true);
                    date.setGravity(Gravity.CENTER);
                    if (calendarOffsetDays + i == 0) {
                        GradientDrawable circle = new GradientDrawable();
                        circle.setShape(GradientDrawable.OVAL);
                        circle.setColor(color(android.R.color.system_accent1_700));
                        date.setBackground(circle);
                        date.setTextColor(Color.WHITE);
                        LinearLayout.LayoutParams dateParams =
                                new LinearLayout.LayoutParams(dp(36), dp(36));
                        dateParams.gravity = Gravity.CENTER_HORIZONTAL;
                        date.setLayoutParams(dateParams);
                        date.setGravity(Gravity.CENTER);
                    }
                    cell.addView(date);
                    cell.setLayoutParams(new LinearLayout.LayoutParams(dp(52),
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                    final int cellOffset = calendarOffsetDays + i;
                    cell.setOnClickListener(v -> {
                        calendarOffsetDays = cellOffset;
                        calendarDays = 1;
                        calendarCacheDays = 0;
                        fetchCalendarPage();
                    });
                    dateHeader.addView(cell);
                }
                android.widget.HorizontalScrollView dateScroll =
                        new android.widget.HorizontalScrollView(this);
                dateScroll.setHorizontalScrollBarEnabled(false);
                dateScroll.setOnTouchListener((v, event) -> {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return false;
                });
                dateScroll.addView(dateHeader);
                pageCalendar.addView(dateScroll);
                dateScroll.post(() -> dateScroll.scrollTo(dp(52) * 27, 0));
            }
            pageCalendar.addView(text(label, 18,
                    android.R.color.system_neutral1_900, true));
        }
        {
            LinearLayout controls = new LinearLayout(this);
            controls.setOrientation(LinearLayout.HORIZONTAL);
            TextView todayButton = new TextView(this);
            todayButton.setText("今日");
            todayButton.setTextSize(11.0f);
            todayButton.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable todayBg = new GradientDrawable();
            todayBg.setCornerRadius(dp(18));
            todayBg.setColor(color(android.R.color.system_accent1_100));
            todayButton.setBackground(todayBg);
            todayButton.setTextColor(color(android.R.color.system_accent1_900));
            ripple(todayButton);
            todayButton.setOnClickListener(v -> {
                calendarOffsetDays = 0;
                calendarCacheDays = 0;
                fetchCalendarPage();
            });
            controls.addView(todayButton);
            TextView deviceDropdown = new TextView(this);
            deviceDropdown.setText("デバイス ▼");
            deviceDropdown.setTextSize(11.0f);
            deviceDropdown.setPadding(dp(14), dp(7), dp(14), dp(7));
            GradientDrawable deviceBg = new GradientDrawable();
            deviceBg.setCornerRadius(dp(18));
            deviceBg.setColor(color(android.R.color.system_neutral1_100));
            deviceDropdown.setBackground(deviceBg);
            deviceDropdown.setTextColor(color(android.R.color.system_neutral1_900));
            LinearLayout.LayoutParams deviceParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            deviceParams.leftMargin = dp(8);
            deviceDropdown.setLayoutParams(deviceParams);
            ripple(deviceDropdown);
            deviceDropdown.setOnClickListener(v -> {
                java.util.Set<String> devices = new java.util.TreeSet<>();
                if (calendarPageSegments != null) {
                    for (Object[] segment : calendarPageSegments) {
                        if (segment.length > 3) devices.add((String) segment[3]);
                    }
                }
                showCheckboxSheet("デバイス",
                        new java.util.ArrayList<>(devices), calendarDevices, selected -> {
                            calendarDevices.clear();
                            calendarDevices.addAll(selected);
                            pageCalendar.removeAllViews();
                            buildCalendar();
                        });
            });
            controls.addView(deviceDropdown);
            pageCalendar.addView(controls);
        }
        LinearLayout segmented = new LinearLayout(this);
        segmented.setOrientation(LinearLayout.HORIZONTAL);
        segmented.setPadding(0, dp(12), 0, dp(8));
        String[] modes = {"1日", "3日", "週", "月"};
        int[] values = {1, 3, 7, 30};
        for (int i = 0; i < modes.length; i++) {
            TextView label = new TextView(this);
            label.setText(modes[i]);
            label.setGravity(Gravity.CENTER);
            label.setTextSize(12.0f);
            label.setPadding(0, dp(8), 0, dp(8));
            boolean active = calendarDays == values[i];
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(20));
            bg.setColor(color(active ? android.R.color.system_accent1_600
                    : android.R.color.system_neutral1_100));
            label.setBackground(bg);
            label.setTextColor(active ? Color.WHITE
                    : color(android.R.color.system_neutral1_900));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            params.rightMargin = dp(8);
            label.setLayoutParams(params);
            final int target = values[i];
            label.setOnClickListener(v -> {
                calendarDays = target;
                fetchCalendarPage();
            });
            segmented.addView(label);
        }
        pageCalendar.addView(segmented);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.DAY_OF_MONTH, calendarOffsetDays);
        if (calendarDays == 7) {
            int dow = (cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
            cal.add(java.util.Calendar.DAY_OF_MONTH, -dow);
        } else if (calendarDays == 30) {
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        long rangeStart = cal.getTimeInMillis();
        if (calendarDays == 30) {
            // 月表示: 日ごとの合計を7列グリッド
            double[][] daily = new double[31][6];
            if (calendarPageSegments != null) {
                for (Object[] segment : calendarPageSegments) {
                    int index = (int) (((Long) segment[0] - rangeStart) / 86400000L);
                    if (index >= 0 && index < 31) {
                        daily[index][categoryOf((String) segment[2])] +=
                                ((Long) segment[1] - (Long) segment[0]) / 60000.0;
                    }
                }
            }
            LinearLayout grid = new LinearLayout(this);
            grid.setOrientation(LinearLayout.VERTICAL);
            for (int week = 0; week < 5; week++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int dow = 0; dow < 7; dow++) {
                    int day = week * 7 + dow;
                    TreemapCellView cell = new TreemapCellView(this);
                    if (day < 31) {
                        cell.setData(String.valueOf(day + 1), daily[day]);
                    }
                    cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                    row.addView(cell);
                }
                grid.addView(row);
            }
            pageCalendar.addView(grid);
        } else {
            {
                java.util.Set<String> legendDevices = new java.util.TreeSet<>();
                if (calendarPageSegments != null) {
                    for (Object[] segment : calendarPageSegments) {
                        String device = segment.length > 3
                                ? (String) segment[3] : "android";
                        if (calendarDevices.isEmpty()
                                || calendarDevices.contains(device)) {
                            legendDevices.add(device);
                        }
                    }
                }
                LinearLayout legend = new LinearLayout(this);
                legend.setOrientation(LinearLayout.HORIZONTAL);
                legend.setPadding(dp(36), 0, 0, dp(4));
                for (String device : legendDevices) {
                    TextView label = text(device, 10,
                            android.R.color.system_neutral1_900, true);
                    label.setGravity(Gravity.CENTER);
                    label.setLayoutParams(new LinearLayout.LayoutParams(0,
                            LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                    legend.addView(label);
                }
                pageCalendar.addView(legend);
            }
            CalendarGridView gridView = new CalendarGridView(this);
            java.util.List<Object[]> filtered = new java.util.ArrayList<>();
            if (calendarPageSegments != null) {
                for (Object[] segment : calendarPageSegments) {
                    String device = segment.length > 3 ? (String) segment[3] : "android";
                    if (calendarDevices.isEmpty() || calendarDevices.contains(device)) {
                        filtered.add(segment);
                    }
                }
            }
            gridView.setData(filtered, rangeStart, calendarDays);
            gridView.onSwipeDays = direction -> {
                calendarOffsetDays += direction * calendarDays;
                calendarCacheDays = 0;
                fetchCalendarPage();
            };
            gridView.onSegmentTap = segment -> {
                java.text.SimpleDateFormat format =
                        new java.text.SimpleDateFormat("M/d HH:mm", java.util.Locale.JAPAN);
                long minutes = ((Long) segment[1] - (Long) segment[0]) / 60000;
                new android.app.AlertDialog.Builder(this)
                        .setTitle((String) segment[2])
                        .setMessage(format.format(new java.util.Date((Long) segment[0]))
                                + " 〜 " + format.format(new java.util.Date((Long) segment[1]))
                                + "\n" + minutes + "分"
                                + (segment.length > 3 ? "\n" + segment[3] : ""))
                        .setPositiveButton("閉じる", null)
                        .show();
            };
            gridView.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(640)));
            pageCalendar.addView(gridView);
            gridView.postDelayed(() -> {
                gridView.invalidate();
                pageCalendar.invalidate();
            }, 100);
            gridView.postDelayed(gridView::invalidate, 500);
        }
    }

    private void fetchCalendarPage() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.DAY_OF_MONTH, calendarOffsetDays);
        if (calendarDays == 7) {
            int dow = (cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7;
            cal.add(java.util.Calendar.DAY_OF_MONTH, -dow);
        } else if (calendarDays == 30) {
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        long from = cal.getTimeInMillis();
        long to = from + (long) calendarDays * 86400000L;
        if (calendarPageSegments != null && calendarCacheDays == calendarDays
                && System.currentTimeMillis() - calendarCacheAt < 300000) {
            pageCalendar.removeAllViews();
            buildCalendar();
            return;
        }
        if (progressBar != null) progressBar.setVisibility(View.VISIBLE);
        String cacheKey = from + "-" + to;
        java.util.List<Object[]> cached = calendarCache.get(cacheKey);
        if (cached != null) {
            calendarSegments = cached;
            runOnUiThread(() -> {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                rebuildPages();
            });
        }
        new Thread(() -> {
            java.util.List<Object[]> fetched = Store.calendarSegments(this, from, to);
            calendarCache.put(cacheKey, fetched);
            // 前後1日分を事前読み込み
            long span = to - from;
            for (long shift : new long[]{-span, span}) {
                String key = (from + shift) + "-" + (to + shift);
                if (!calendarCache.containsKey(key)) {
                    calendarCache.put(key, Store.calendarSegments(
                            this, from + shift, to + shift));
                }
            }
            calendarPageSegments = fetched;
            calendarCacheAt = System.currentTimeMillis();
            calendarCacheDays = calendarDays;
            runOnUiThread(() -> {
                if (progressBar != null) progressBar.setVisibility(View.GONE);
                pageCalendar.removeAllViews();
                buildCalendar();
            });
        }).start();
    }

    private LinearLayout periodControls() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        LinearLayout segmented = new LinearLayout(this);
        segmented.setOrientation(LinearLayout.HORIZONTAL);
        segmented.setPadding(0, dp(14), 0, 0);
        String[] modes = {"日", "週", "月"};
        for (int i = 0; i < 3; i++) {
            TextView label = new TextView(this);
            label.setText(modes[i]);
            label.setGravity(Gravity.CENTER);
            label.setTextSize(11.9f);
            label.setPadding(0, dp(8), 0, dp(8));
            boolean active = i == 2 ? monthMode : i == 1 ? weekMode && !monthMode : !weekMode && !monthMode;
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(20));
            bg.setColor(color(active ? android.R.color.system_accent1_600
                    : android.R.color.system_neutral1_100));
            label.setBackground(bg);
            label.setTextColor(active ? Color.WHITE
                    : color(android.R.color.system_neutral1_900));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            params.rightMargin = dp(8);
            label.setLayoutParams(params);
            final int target = i;
            label.setOnClickListener(v -> {
                weekMode = target == 1;
                monthMode = target == 2;
                lastDataHash = 0;
                fetchCalendar();
            });
            segmented.addView(label);
        }
        layout.addView(segmented);
        LinearLayout dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        dateRow.setGravity(Gravity.CENTER_VERTICAL);
        dateRow.setPadding(0, dp(10), 0, 0);
        TextView prev = navArrow("‹");
        prev.setOnClickListener(v -> { dayOffset--; fetchCalendar(); rebuildPages(); });
        dateRow.addView(prev);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.add(java.util.Calendar.DAY_OF_MONTH, dayOffset);
        String dateLabel = new java.text.SimpleDateFormat("M月d日（E）",
                java.util.Locale.JAPAN).format(cal.getTime())
                + (dayOffset == 0 ? "  今日" : "");
        TextView date = text(weekMode ? dateLabel + "までの7日間" : dateLabel, 16,
                android.R.color.system_neutral1_900, true);
        date.setGravity(Gravity.CENTER);
        date.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        date.setOnClickListener(v -> {
            java.util.Calendar target = java.util.Calendar.getInstance();
            target.add(java.util.Calendar.DAY_OF_MONTH, dayOffset);
            new android.app.DatePickerDialog(this, (view, year, month, day) -> {
                java.util.Calendar picked = java.util.Calendar.getInstance();
                picked.set(year, month, day, 0, 0, 0);
                picked.set(java.util.Calendar.MILLISECOND, 0);
                java.util.Calendar today = java.util.Calendar.getInstance();
                today.set(java.util.Calendar.HOUR_OF_DAY, 0);
                today.set(java.util.Calendar.MINUTE, 0);
                today.set(java.util.Calendar.SECOND, 0);
                today.set(java.util.Calendar.MILLISECOND, 0);
                dayOffset = (int) ((picked.getTimeInMillis()
                        - today.getTimeInMillis()) / 86400000L);
                fetchCalendar(); rebuildPages();
            }, target.get(java.util.Calendar.YEAR),
                    target.get(java.util.Calendar.MONTH),
                    target.get(java.util.Calendar.DAY_OF_MONTH)).show();
        });
        dateRow.addView(date);
        TextView next = navArrow("›");
        next.setOnClickListener(v -> {
            if (dayOffset < 0) { dayOffset++; fetchCalendar(); rebuildPages(); }
        });
        dateRow.addView(next);
        layout.addView(dateRow);
        return layout;
    }

    private TextView navArrow(String glyph) {
        TextView arrow = new TextView(this);
        arrow.setText(glyph);
        arrow.setTextSize(20.4f);
        arrow.setGravity(Gravity.CENTER);
        arrow.setTextColor(color(android.R.color.system_accent1_900));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color(android.R.color.system_neutral1_100));
        arrow.setBackground(bg);
        arrow.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return arrow;
    }

    private java.util.List<Object[]> currentSegments() {
        java.util.List<Object[]> source = calendarSegments != null
                ? calendarSegments : Store.todaySegments(this);
        java.util.List<Object[]> filtered = new java.util.ArrayList<>();
        for (Object[] segment : source) {
            String appName = ((String) segment[2]).toLowerCase();
            if (appName.contains("gboard") || appName.contains("asus launcher")
                    || appName.equals("設定") || appName.contains("system settings")
                    || appName.equals("finder") || appName.contains("switchbar")
                    || appName.contains("パッケージ")
                    || appName.contains("ユーザー補助")
                    || appName.contains("アクセス権限")) continue;
            String device = segment.length > 3 ? (String) segment[3] : "android";
            if ("all".equals(selectedDevice) || selectedDevice.equals(device)) {
                filtered.add(segment);
            }
        }
        return filtered;
    }

    private android.widget.HorizontalScrollView deviceChips() {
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
            chip.setTextSize(11.0f);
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
            ripple(chip);
        chip.setOnClickListener(v -> {
                selectedDevice = option;
                rebuildPages();
            });
            row.addView(chip);
        }
        android.widget.HorizontalScrollView scroll =
                new android.widget.HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        scroll.addView(row);
        return scroll;
    }

    private LinearLayout appRow(String app, long ms, long max) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(12), 0, 0);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout iconBox = new FrameLayout(this);
        iconBox.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView icon = new TextView(this);
        String shown = displayName(app);
        icon.setText(shown.isEmpty() ? "?" : shown.substring(0, 1));
        icon.setTextColor(Color.WHITE);
        icon.setTextSize(13.6f);
        icon.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(HourChartView.CATEGORY_COLORS[categoryOf(app)]);
        icon.setBackground(circle);
        iconBox.addView(icon, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        android.widget.ImageView iconImage = new android.widget.ImageView(this);
        iconImage.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        iconBox.addView(iconImage, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        loadIcon(iconImage, app);
        head.addView(iconBox);
        TextView name = text(displayName(app), 16, android.R.color.system_neutral1_900, false);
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
        row.setOnClickListener(v -> showAppDetail(app));
        return row;
    }

    private LinearLayout categoryCard(java.util.List<Object[]> segments) {
        String[] names = {"SNS", "動画", "AI", "仕事・開発", "コミュニケーション", "その他"};
        long[] totals = new long[6];
        for (Object[] segment : segments) {
            totals[categoryOf((String) segment[2])] +=
                    (Long) segment[1] - (Long) segment[0];
        }
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        cardLayout.addView(text("カテゴリ", 18,
                android.R.color.system_neutral1_900, true));
        for (int i = 0; i < 6; i++) {
            if (totals[i] == 0) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, 0);
            View dot = new View(this);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(HourChartView.CATEGORY_COLORS[i]);
            dot.setBackground(circle);
            dot.setLayoutParams(new LinearLayout.LayoutParams(dp(12), dp(12)));
            row.addView(dot);
            TextView name = text(names[i], 15,
                    android.R.color.system_neutral1_900, false);
            name.setPadding(dp(10), 0, 0, 0);
            name.setLayoutParams(new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            row.addView(name);
            row.addView(text(formatDuration(totals[i]), 15,
                    android.R.color.system_neutral1_600, false));
            cardLayout.addView(row);
        }
        return cardLayout;
    }

    private LinearLayout focusBatteryCard(java.util.List<Object[]> segments) {
        java.util.Map<String, Long> focus = new java.util.HashMap<>();
        String lastBattery = "";
        long lastBatteryTime = 0;
        for (Object[] segment : segments) {
            if (segment.length > 4 && !((String) segment[4]).isEmpty()) {
                focus.merge((String) segment[4],
                        (Long) segment[1] - (Long) segment[0], Long::sum);
            }
            if (segment.length > 5 && !((String) segment[5]).isEmpty()
                    && (Long) segment[1] > lastBatteryTime) {
                lastBatteryTime = (Long) segment[1];
                lastBattery = (String) segment[5];
            }
        }
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        cardLayout.addView(text("集中モードとバッテリー", 18,
                android.R.color.system_neutral1_900, true));
        FocusBandView band = new FocusBandView(this);
        band.setSegments(segments);
        cardLayout.addView(band);
        if (focus.isEmpty()) {
            cardLayout.addView(text("集中モードの記録なし", 15,
                    android.R.color.system_neutral1_600, false));
        }
        for (java.util.Map.Entry<String, Long> entry : focus.entrySet()) {
            cardLayout.addView(text(entry.getKey() + "  "
                    + formatDuration(entry.getValue()), 15,
                    android.R.color.system_neutral1_900, false));
        }
        cardLayout.addView(text("直近のバッテリー  "
                + (lastBattery.isEmpty() ? "記録なし" : lastBattery), 15,
                android.R.color.system_neutral1_900, false));
        java.util.List<float[]> points = new java.util.ArrayList<>();
        java.util.Calendar rangeCal = java.util.Calendar.getInstance();
        rangeCal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        rangeCal.set(java.util.Calendar.MINUTE, 0);
        rangeCal.set(java.util.Calendar.SECOND, 0);
        rangeCal.set(java.util.Calendar.MILLISECOND, 0);
        rangeCal.add(java.util.Calendar.DAY_OF_MONTH,
                dayOffset - (monthMode ? 29 : weekMode ? 6 : 0));
        long rangeStart = rangeCal.getTimeInMillis();
        long rangeEnd = rangeStart + (monthMode ? 30 : weekMode ? 7 : 1) * 86400000L;
        for (Object[] segment : segments) {
            if (segment.length > 5 && !((String) segment[5]).isEmpty()) {
                try {
                    float pct = Float.parseFloat(
                            ((String) segment[5]).replace("%", "").trim());
                    float ratio = rangeEnd > rangeStart
                            ? (float) ((Long) segment[1] - rangeStart)
                                    / (rangeEnd - rangeStart) : 0f;
                    points.add(new float[]{ratio, pct});
                } catch (NumberFormatException ignored) {}
            }
        }
        java.util.Map<String, java.util.List<float[]>> byDevice =
                new java.util.TreeMap<>();
        for (Object[] segment : segments) {
            if (segment.length > 5 && !((String) segment[5]).isEmpty()) {
                try {
                    float pct = Float.parseFloat(
                            ((String) segment[5]).replace("%", "").trim());
                    float ratio = rangeEnd > rangeStart
                            ? (float) ((Long) segment[1] - rangeStart)
                                    / (rangeEnd - rangeStart) : 0f;
                    String device = segment.length > 3 ? (String) segment[3] : "android";
                    byDevice.computeIfAbsent(device,
                            k -> new java.util.ArrayList<>())
                            .add(new float[]{ratio, pct});
                } catch (NumberFormatException ignored) {}
            }
        }
        BatteryChartView batteryChart = new BatteryChartView(this);
        batteryChart.setSeries(byDevice);
        cardLayout.addView(batteryChart);
        int deviceIndex = 0;
        for (String device : byDevice.keySet()) {
            TextView legend = text("● " + device, 13,
                    android.R.color.system_neutral1_900, false);
            legend.setTextColor(BatteryChartView.DEVICE_COLORS[
                    deviceIndex % BatteryChartView.DEVICE_COLORS.length]);
            cardLayout.addView(legend);
            deviceIndex++;
        }
        return cardLayout;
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
        return cardLayout;
    }

    private void buildTimeline() {
        pageTimeline.addView(headerRow("タイムライン"));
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
        pageTimeline.addView(flush);

        java.util.List<Object[]> segments = currentSegments();
        java.text.SimpleDateFormat timeFormat =
                new java.text.SimpleDateFormat("HH:mm", java.util.Locale.JAPAN);
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        if (segments.isEmpty()) {
            cardLayout.addView(text("0分", 15,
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
                    13, android.R.color.system_neutral1_600, false));
            cardLayout.addView(row);
        }
        java.util.List<Object[]> queued = Store.queuedSegments(this);
        if (!queued.isEmpty()) {
            int insertAt = 0;
            for (Object[] segment : queued) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));
                View dot = new View(this);
                GradientDrawable circle = new GradientDrawable();
                circle.setShape(GradientDrawable.OVAL);
                circle.setColor(0xFFFF9F0A);
                dot.setBackground(circle);
                dot.setLayoutParams(new LinearLayout.LayoutParams(dp(10), dp(10)));
                row.addView(dot);
                TextView label = text(
                        timeFormat.format(new java.util.Date((Long) segment[0])) + "–"
                                + timeFormat.format(new java.util.Date((Long) segment[1]))
                                + "  " + segment[2],
                        14, android.R.color.system_neutral1_900, false);
                label.setPadding(dp(14), 0, 0, 0);
                label.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                row.addView(label);
                row.addView(text(formatDuration((Long) segment[1] - (Long) segment[0]),
                        13, android.R.color.system_neutral1_600, false));
                cardLayout.addView(row, insertAt++);
            }
            View boundary = new View(this);
            boundary.setBackgroundColor(0xFFFF9F0A);
            LinearLayout.LayoutParams boundaryParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(3));
            boundaryParams.topMargin = dp(8);
            boundaryParams.bottomMargin = dp(8);
            boundary.setLayoutParams(boundaryParams);
            cardLayout.addView(boundary, insertAt);
        }
        pageTimeline.addView(cardLayout);
    }

    private Button pillButton(String label, boolean filled) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(12.8f);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(28));
        bg.setColor(filled ? color(android.R.color.system_accent1_600)
                : color(android.R.color.system_accent1_100));
        button.setBackground(bg);
        button.setTextColor(filled ? Color.WHITE
                : color(android.R.color.system_accent1_900));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44));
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
        edit.setTextSize(12.8f);
        edit.setTextColor(color(android.R.color.system_neutral1_900));
        edit.setHintTextColor(color(android.R.color.system_neutral1_600));
        edit.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(color(android.R.color.system_neutral1_50));
        edit.setBackground(bg);
        layout.addView(edit);
        return edit;
    }

    private void buildSettings() {
        pageSettings.addView(headerRow("設定"));
        try {
            String version = getPackageManager()
                    .getPackageInfo(getPackageName(), 0).versionName;
            pageSettings.addView(text("バージョン " + version, 12,
                    android.R.color.system_neutral1_600, false));
        } catch (Exception ignored) { } pageSettings.addView(text("", 1,
                android.R.color.system_neutral1_900, true));
        SharedPreferences prefs = Store.prefs(this);
        LinearLayout cardLayout = card(android.R.color.system_neutral1_100);
        clientId = field(cardLayout, "client_id", prefs.getString("client_id", ""));
        clientSecret = field(cardLayout, "client_secret",
                prefs.getString("client_secret", ""));
        refreshToken = field(cardLayout, "refresh_token",
                prefs.getString("refresh_token", ""));
        clientSecret.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        refreshToken.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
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
        pageSettings.addView(statusCard());
    }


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


    static final java.util.Map<String, android.graphics.Bitmap> ICON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<String, String> ICON_URLS = new java.util.HashMap<>();
    static {
        String[][] pairs = {
            {"Muse", "anthropic"}, {"Ghostty", "ghostty"}, {"ghostty", "ghostty"},
            {"Discord", "discord"}, {"Instagram", "instagram"}, {"X", "x"},
            {"LINE", "line"}, {"Finder", "finder"}, {"Safari", "safari"},
            {"Chrome", "googlechrome"}, {"Vivaldi", "vivaldi"},
            {"Calendar", "googlecalendar"}, {"Mail", "gmail"},
            {"Messages", "imessage"}, {"Google", "google"}, {"Beeper", "beeper"},
            {"PayPay", "paypay"}, {"YouTube Morphe", "youtube"},
            {"ASUS Launcher", "asus"},
        };
        for (String[] pair : pairs) {
            ICON_URLS.put(pair[0], "https://cdn.simpleicons.org/" + pair[1]);
        }
    }

    private void loadIcon(android.widget.ImageView view, String app) {
        android.graphics.Bitmap cached = ICON_CACHE.get(app);
        if (cached != null) { view.setImageBitmap(cached); return; }
        new Thread(() -> {
            try {
                String url = ICON_URLS.get(app);
                if (url == null && app.contains(".")
                        && (app.endsWith(".com") || app.endsWith(".dev")
                        || app.endsWith(".io") || app.endsWith(".jp"))) {
                    url = "https://www.google.com/s2/favicons?domain=" + app + "&sz=64";
                }
                if (url == null && app.contains(".")) {
                    java.net.URL lookup = new java.net.URL(
                            "https://itunes.apple.com/lookup?bundleId="
                            + java.net.URLEncoder.encode(app, "UTF-8") + "&country=JP");
                    java.io.InputStream in = lookup.openStream();
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    org.json.JSONObject json =
                            new org.json.JSONObject(out.toString("UTF-8"));
                    org.json.JSONArray results = json.optJSONArray("results");
                    if (results != null && results.length() > 0) {
                        url = results.getJSONObject(0).optString("artworkUrl100", "");
                    }
                }
                if (url == null || url.isEmpty()) return;
                java.io.InputStream in = new java.net.URL(url).openStream();
                android.graphics.Bitmap bitmap =
                        android.graphics.BitmapFactory.decodeStream(in);
                if (bitmap != null) {
                    ICON_CACHE.put(app, bitmap);
                    runOnUiThread(() -> view.setImageBitmap(bitmap));
                }
            } catch (Exception ignored) {}
        }).start();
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
