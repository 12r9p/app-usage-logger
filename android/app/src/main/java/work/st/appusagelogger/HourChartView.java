package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

// 時間帯ごとの使用分を棒グラフで描く
public class HourChartView extends View {
    private final double[] minutes = new double[24];
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public HourChartView(Context context) {
        super(context);
        barPaint.setColor(context.getColor(android.R.color.system_accent1_500));
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setMinutes(double[] values) {
        System.arraycopy(values, 0, minutes, 0, 24);
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        double max = 1;
        for (double value : minutes) max = Math.max(max, value);
        float width = getWidth();
        float height = getHeight();
        float labelHeight = 16 * getResources().getDisplayMetrics().density;
        float slot = width / 24f;
        float barWidth = slot * 0.62f;
        for (int hour = 0; hour < 24; hour++) {
            float barHeight = (float) ((height - labelHeight) * minutes[hour] / max);
            float left = hour * slot + (slot - barWidth) / 2;
            RectF rect = new RectF(left, height - labelHeight - barHeight,
                    left + barWidth, height - labelHeight);
            canvas.drawRoundRect(rect, barWidth / 2, barWidth / 2, barPaint);
            if (hour % 6 == 0) {
                canvas.drawText(String.valueOf(hour), left, height - 2, textPaint);
            }
        }
    }
}
