package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import java.util.List;

// 横棒グラフ（ラベル・値・色）
public class BarChartView extends View {
    private List<Object[]> rows; // [label, minutes(Double), color(Integer)]
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private float rowHeight;

    public BarChartView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_900));
        textPaint.setTextSize(12 * context.getResources().getDisplayMetrics().density);
        rowHeight = 34 * context.getResources().getDisplayMetrics().density;
    }

    public void setRows(List<Object[]> values) {
        rows = values;
        requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int count = rows == null ? 1 : Math.max(rows.size(), 1);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (int) (count * rowHeight));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (rows == null || rows.isEmpty()) {
            canvas.drawText("データなし", 0, rowHeight / 2, textPaint);
            return;
        }
        double max = 1;
        for (Object[] row : rows) max = Math.max(max, Math.abs(((Number) row[1]).doubleValue()));
        float density = getResources().getDisplayMetrics().density;
        float labelWidth = getWidth() * 0.30f;
        for (int i = 0; i < rows.size(); i++) {
            Object[] row = rows.get(i);
            float top = i * rowHeight;
            String label = (String) row[0];
            while (label.length() > 1
                    && textPaint.measureText(label) > labelWidth - 4 * density) {
                label = label.substring(0, label.length() - 1);
            }
            canvas.drawText(label, 0, top + rowHeight * 0.62f, textPaint);
            float barMax = getWidth() - labelWidth - 52 * density;
            float barWidth = (float) (barMax * Math.abs(((Number) row[1]).doubleValue()) / max);
            paint.setColor(row.length > 2 && row[2] instanceof Integer ? (Integer) row[2] : 0xFF0A84FF);
            canvas.drawRoundRect(new RectF(labelWidth, top + 6 * density,
                    labelWidth + Math.max(barWidth, 6 * density),
                    top + rowHeight - 8 * density), 8 * density, 8 * density, paint);
            canvas.drawText((row.length > 3 ? (String) row[3] : Math.round(((Number) row[1]).doubleValue()) + "分"),
                    labelWidth + barMax + 6 * density, top + rowHeight * 0.62f, textPaint);
        }
    }
}
