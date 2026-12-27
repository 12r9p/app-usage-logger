package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.List;

// バッテリー残量の折れ線グラフ（0-100%）
public class BatteryChartView extends View {
    private List<float[]> points; // [時刻割合0-1, 残量%]
    private java.util.Map<String, List<float[]>> series;
    static final int[] DEVICE_COLORS = {0xFF30D158, 0xFF0A84FF, 0xFFFF9F0A, 0xFFFF375F};
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

    public BatteryChartView(Context context) {
        super(context);
        linePaint.setColor(0xFF30D158);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.5f * context.getResources().getDisplayMetrics().density);
        gridPaint.setColor(context.getColor(android.R.color.system_neutral1_200));
        gridPaint.setStrokeWidth(1f);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setPoints(List<float[]> values) {
        points = values;
        invalidate();
    }

    public void setSeries(java.util.Map<String, List<float[]>> values) {
        series = values;
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = (int) (120 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        float leftPad = 4 * getResources().getDisplayMetrics().density;
        for (int pct : new int[]{0, 50, 100}) {
            float y = height - (height * pct / 100f);
            canvas.drawLine(leftPad, y, width, y, gridPaint);
            canvas.drawText(pct + "%", leftPad + 4, Math.max(y - 4, 12), textPaint);
        }
        if (series != null && !series.isEmpty()) {
            int index = 0;
            for (List<float[]> line : series.values()) {
                if (line.size() >= 2) {
                    linePaint.setColor(DEVICE_COLORS[index % DEVICE_COLORS.length]);
                    Path path = new Path();
                    for (int i = 0; i < line.size(); i++) {
                        float x = leftPad + (width - leftPad) * line.get(i)[0];
                        float y = height - (height * line.get(i)[1] / 100f);
                        if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    canvas.drawPath(path, linePaint);
                }
                index++;
            }
            return;
        }
        if (points == null || points.size() < 2) {
            canvas.drawText("バッテリー記録なし", leftPad + 8, height / 2, textPaint);
            return;
        }
        Path path = new Path();
        for (int i = 0; i < points.size(); i++) {
            float x = leftPad + (width - leftPad) * points.get(i)[0];
            float y = height - (height * points.get(i)[1] / 100f);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        canvas.drawPath(path, linePaint);
    }
}
