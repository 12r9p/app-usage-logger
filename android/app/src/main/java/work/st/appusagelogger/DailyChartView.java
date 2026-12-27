package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

// 日別×カテゴリ積み上げ棒グラフ。ラベルは日付（M/d）
public class DailyChartView extends View {
    private double[][] values; // [day][category] 分
    private String[] labels;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

    public DailyChartView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setData(double[][] input, String[] inputLabels) {
        values = input;
        labels = inputLabels;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = (int) (150 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (values == null || values.length == 0) return;
        double max = 1;
        for (double[] day : values) {
            double total = 0;
            for (double v : day) total += v;
            max = Math.max(max, total);
        }
        float density = getResources().getDisplayMetrics().density;
        float labelHeight = 16 * density;
        float axisWidth = 40 * density;
        paint.setColor(0x33000000);
        for (int i = 0; i <= 2; i++) {
            float y = (getHeight() - labelHeight) * (1 - i / 2f);
            canvas.drawLine(axisWidth, y, getWidth(), y, paint);
            canvas.drawText(Math.round(max * i / 2) + "分", 0, y + 4 * density, textPaint);
        }
        float slot = (getWidth() - axisWidth) / (float) values.length;
        float barWidth = Math.max(slot * 0.62f, 3f);
        int labelStep = values.length > 14 ? 5 : values.length > 7 ? 2 : 1;
        for (int i = 0; i < values.length; i++) {
            float left = axisWidth + i * slot + (slot - barWidth) / 2;
            float bottom = getHeight() - labelHeight;
            for (int category = 0; category < Math.min(6, values[i].length); category++) {
                if (values[i][category] <= 0) continue;
                float barHeight = (float) ((getHeight() - labelHeight)
                        * values[i][category] / max);
                paint.setColor(HourChartView.CATEGORY_COLORS[category]);
                canvas.drawRect(new RectF(left, bottom - barHeight,
                        left + barWidth, bottom), paint);
                bottom -= barHeight;
            }
            if (i % labelStep == 0 && labels != null && i < labels.length) {
                canvas.drawText(labels[i], left, getHeight() - 2, textPaint);
            }
        }
    }
}
