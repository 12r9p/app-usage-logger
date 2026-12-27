package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.List;

// Googleカレンダー風の時間グリッド。ピンチで時間軸ズーム、縦スクロール対応。
public class CalendarGridView extends View {
    private List<Object[]> segments;
    private long rangeStartMs;
    private int days = 1;
    private float hourHeightDp = 56f;
    private float scrollY = 0f;
    private float lastTouchY;
    private final ScaleGestureDetector scaleDetector;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CalendarGridView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * density);
        gridPaint.setColor(context.getColor(android.R.color.system_neutral1_200));
        gridPaint.setStrokeWidth(1f);
        scaleDetector = new ScaleGestureDetector(context,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(ScaleGestureDetector detector) {
                        hourHeightDp = Math.max(24f, Math.min(160f,
                                hourHeightDp * detector.getScaleFactor()));
                        invalidate();
                        return true;
                    }
                });
    }

    public void setData(List<Object[]> values, long startMs, int dayCount) {
        segments = values;
        rangeStartMs = startMs;
        days = dayCount;
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        float density = getResources().getDisplayMetrics().density;
        float contentHeight = 24 * hourHeightDp * density;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouchY = event.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress()) {
                    scrollY -= event.getY() - lastTouchY;
                    scrollY = Math.max(0, Math.min(scrollY,
                            Math.max(0, contentHeight - getHeight())));
                    invalidate();
                }
                lastTouchY = event.getY();
                break;
            default:
                break;
        }
        return true;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float hourHeight = hourHeightDp * density;
        float labelWidth = 36 * density;
        float columnWidth = (getWidth() - labelWidth) / days;
        // 時間グリッド
        for (int hour = 0; hour <= 24; hour++) {
            float y = hour * hourHeight - scrollY;
            if (y < -hourHeight || y > getHeight()) continue;
            canvas.drawLine(labelWidth, y, getWidth(), y, gridPaint);
            canvas.drawText(hour + ":00", 2, y + 4 * density, textPaint);
        }
        for (int day = 0; day <= days; day++) {
            float x = labelWidth + day * columnWidth;
            canvas.drawLine(x, 0, x, getHeight(), gridPaint);
        }
        if (segments == null) return;
        for (Object[] segment : segments) {
            long start = (Long) segment[0];
            long end = (Long) segment[1];
            int dayIndex = (int) ((start - rangeStartMs) / 86400000L);
            if (dayIndex < 0 || dayIndex >= days) continue;
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTimeInMillis(start);
            float startHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                    + cal.get(java.util.Calendar.MINUTE) / 60f;
            float durationHours = (end - start) / 3600000f;
            float left = labelWidth + dayIndex * columnWidth + 2;
            float top = startHour * hourHeight - scrollY;
            float height = Math.max(durationHours * hourHeight, 3 * density);
            if (top + height < 0 || top > getHeight()) continue;
            paint.setColor(HourChartView.CATEGORY_COLORS[
                    MainActivity.categoryOf((String) segment[2])]);
            paint.setAlpha(210);
            canvas.drawRoundRect(new RectF(left, top,
                    left + columnWidth - 4, top + height),
                    6 * density, 6 * density, paint);
            if (height > 18 * density && columnWidth > 60 * density) {
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(255);
                String label = (String) segment[2];
                if (label.length() > 12) label = label.substring(0, 12);
                canvas.drawText(label, left + 4 * density,
                        top + 13 * density, textPaintWhite(density));
            }
        }
    }

    private Paint textPaintWhite(float density) {
        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setColor(0xFFFFFFFF);
        white.setTextSize(10 * density);
        return white;
    }
}
