package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import java.util.List;

// Web版と同じ集中モードの1日バンド（0-24時）
public class FocusBandView extends View {
    private List<Object[]> segments;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private static final int[] COLORS = {0xFF5E5CE6, 0xFFBF5AF2, 0xFF64D2FF, 0xFFFF9F0A};

    public FocusBandView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(9 * context.getResources().getDisplayMetrics().density);
    }

    public void setSegments(List<Object[]> values) {
        segments = values;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = (int) (44 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(width, height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float width = getWidth();
        float bandTop = 6 * density;
        float bandHeight = 20 * density;
        paint.setColor(getContext().getColor(android.R.color.system_neutral1_100));
        canvas.drawRoundRect(new RectF(0, bandTop, width, bandTop + bandHeight),
                8 * density, 8 * density, paint);
        java.util.Map<String, Integer> modeColors = new java.util.HashMap<>();
        if (segments != null) {
            for (Object[] segment : segments) {
                if (segment.length <= 4) continue;
                String mode = (String) segment[4];
                if (mode.isEmpty()) continue;
                int colorIndex = modeColors.computeIfAbsent(mode,
                        k -> modeColors.size() % COLORS.length);
                java.util.Calendar cal = java.util.Calendar.getInstance();
                cal.setTimeInMillis((Long) segment[0]);
                float startHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                        + cal.get(java.util.Calendar.MINUTE) / 60f;
                float durationHours = ((Long) segment[1] - (Long) segment[0]) / 3600000f;
                float left = width * startHour / 24f;
                float sliceWidth = Math.max(width * durationHours / 24f, 2 * density);
                paint.setColor(COLORS[colorIndex]);
                canvas.drawRect(new RectF(left, bandTop, left + sliceWidth,
                        bandTop + bandHeight), paint);
            }
        }
        for (int hour = 0; hour <= 24; hour += 6) {
            float x = width * hour / 24f;
            canvas.drawText(hour + "", Math.min(x, width - 14 * density),
                    bandTop + bandHeight + 14 * density, textPaint);
        }
    }
}
