package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

// 曜日×時間帯ヒートマップ [7][24] 分
public class HeatmapView extends View {
    private final double[][] values = new double[7][24];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private static final String[] DAYS = {"日", "月", "火", "水", "木", "金", "土"};

    public HeatmapView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setValues(double[][] input) {
        for (int d = 0; d < 7; d++) System.arraycopy(input[d], 0, values[d], 0, 24);
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = (int) (180 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        double max = 1;
        for (double[] row : values) for (double v : row) max = Math.max(max, v);
        float density = getResources().getDisplayMetrics().density;
        float labelWidth = 20 * density;
        float cellW = (getWidth() - labelWidth) / 24f;
        float cellH = (getHeight() - 16 * density) / 7f;
        for (int d = 0; d < 7; d++) {
            canvas.drawText(DAYS[d], 0, d * cellH + cellH * 0.7f, textPaint);
            for (int h = 0; h < 24; h++) {
                double ratio = values[d][h] / max;
                int alpha = (int) (24 + 231 * ratio);
                paint.setColor((alpha << 24) | 0x000A84FF);
                canvas.drawRoundRect(new RectF(
                        labelWidth + h * cellW + 1, d * cellH + 1,
                        labelWidth + (h + 1) * cellW - 1, (d + 1) * cellH - 1),
                        3 * density, 3 * density, paint);
            }
        }
        for (int h = 0; h < 24; h += 6) {
            canvas.drawText(String.valueOf(h), labelWidth + h * cellW,
                    getHeight() - 2, textPaint);
        }
    }
}
