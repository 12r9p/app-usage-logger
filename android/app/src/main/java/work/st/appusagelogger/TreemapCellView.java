package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

// 1日の枠をカテゴリ面積（ツリーマップ）で表すセル
public class TreemapCellView extends View {
    private double[] categoryMinutes = new double[6];
    private String label = "";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public TreemapCellView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_900));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setData(String dayLabel, double[] minutes) {
        label = dayLabel;
        categoryMinutes = minutes;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int size = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(size, (int) (size * 1.15f));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float density = getResources().getDisplayMetrics().density;
        float width = getWidth() - 4 * density;
        float height = getHeight() - 4 * density;
        float left = 2 * density;
        float top = 2 * density;
        double total = 0;
        for (double v : categoryMinutes) total += v;
        // 背景
        paint.setColor(getContext().getColor(android.R.color.system_neutral1_100));
        canvas.drawRoundRect(new RectF(left, top, left + width, top + height),
                8 * density, 8 * density, paint);
        if (total > 0) {
            // スライス＆ダイス: 横方向に面積比例で分割
            float x = left;
            for (int category = 0; category < 6; category++) {
                if (categoryMinutes[category] <= 0) continue;
                float sliceWidth = (float) (width * categoryMinutes[category] / total);
                paint.setColor(HourChartView.CATEGORY_COLORS[category]);
                paint.setAlpha(200);
                canvas.drawRect(new RectF(x, top, x + sliceWidth, top + height), paint);
                x += sliceWidth;
            }
            paint.setAlpha(255);
        }
        canvas.drawText(label, left + 4 * density, top + 13 * density, textPaint);
        if (total > 0) {
            canvas.drawText(Math.round(total) + "分", left + 4 * density,
                    top + height - 5 * density, textPaint);
        }
    }
}
