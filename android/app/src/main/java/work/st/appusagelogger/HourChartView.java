package work.st.appusagelogger;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

// 時間帯×カテゴリの積み上げ棒グラフ
public class HourChartView extends View {
    // [hour][category] 分
    private final double[][] minutes = new double[24][6];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    static final int[] CATEGORY_COLORS = {
            0xFFFF375F, // SNS
            0xFFFF9F0A, // 動画
            0xFFBF5AF2, // AI
            0xFF0A84FF, // 仕事・開発
            0xFF30D158, // コミュニケーション
            0xFF8E8E93  // その他
    };

    public HourChartView(Context context) {
        super(context);
        textPaint.setColor(context.getColor(android.R.color.system_neutral1_600));
        textPaint.setTextSize(10 * context.getResources().getDisplayMetrics().density);
    }

    public void setMinutes(double[][] values) {
        for (int h = 0; h < 24; h++) {
            System.arraycopy(values[h], 0, minutes[h], 0, Math.min(6, values[h].length));
        }
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int height = (int) (140 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), height);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        double max = 1;
        for (int h = 0; h < 24; h++) {
            double total = 0;
            for (double v : minutes[h]) total += v;
            max = Math.max(max, total);
        }
        float width = getWidth();
        float height = getHeight();
        float labelHeight = 16 * getResources().getDisplayMetrics().density;
        float density = getResources().getDisplayMetrics().density;
        float axisWidth = 34 * density;
        // 縦軸（分）: 0 / 中間 / 最大
        paint.setColor(0x33000000);
        for (int i = 0; i <= 2; i++) {
            float y = (height - labelHeight) * (1 - i / 2f);
            canvas.drawLine(axisWidth, y, width, y, paint);
            String label = Math.round(max * i / 2) + "分";
            canvas.drawText(label, 0, y + 4 * density, textPaint);
        }
        float slot = (width - axisWidth) / 24f;
        float barWidth = Math.max(slot * 0.62f, 4f);
        for (int hour = 0; hour < 24; hour++) {
            float left = axisWidth + hour * slot + (slot - barWidth) / 2;
            float bottom = height - labelHeight;
            for (int category = 0; category < 6; category++) {
                if (minutes[hour][category] <= 0) continue;
                float barHeight = (float) ((height - labelHeight)
                        * minutes[hour][category] / max);
                paint.setColor(CATEGORY_COLORS[category]);
                canvas.drawRect(new RectF(left, bottom - barHeight,
                        left + barWidth, bottom), paint);
                bottom -= barHeight;
            }
            if (hour % 6 == 0) {
                canvas.drawText(String.valueOf(hour), left, height - 2, textPaint);
            }
        }
    }
}
