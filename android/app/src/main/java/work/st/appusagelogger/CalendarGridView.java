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
    private float downX;
    private float downY;
    public java.util.function.Consumer<Object[]> onSegmentTap;
    public java.util.function.IntConsumer onSwipeDays;
    private boolean pinching;
    private boolean suppressScrollUntilUp;
    private float pinchStartDistance;
    private float pinchStartHourHeight;
    private float pinchStartScrollY;
    private float pinchFocalY;
    private android.view.VelocityTracker velocityTracker;
    private float flingVelocity;
    private final Runnable flingRunnable = new Runnable() {
        @Override public void run() {
            if (Math.abs(flingVelocity) < 1f) return;
            scrollY -= flingVelocity;
            flingVelocity *= 0.92f;
            invalidate();
            postOnAnimation(this);
        }
    };
    private java.util.List<String> deviceOrder = new java.util.ArrayList<>();
    private final ScaleGestureDetector scaleDetector;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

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
                        float density = getResources().getDisplayMetrics().density;
                        float focalY = detector.getFocusY();
                        float hourAtFocal = (scrollY + focalY) / (hourHeightDp * density);
                        hourHeightDp = Math.max(6f, Math.min(11520f,
                                hourHeightDp * (float) Math.pow(detector.getScaleFactor(), 1.6)));
                        scrollY = hourAtFocal * hourHeightDp * density - focalY;
                        float contentHeight = 24 * hourHeightDp * density;
                        scrollY = Math.max(0, Math.min(scrollY,
                                Math.max(0, contentHeight - getHeight())));
                        invalidate();
                        return true;
                    }
                });
    }

    public void setData(List<Object[]> values, long startMs, int dayCount) {
        segments = values;
        rangeStartMs = startMs;
        days = dayCount;
        deviceOrder = new java.util.ArrayList<>();
        if (values != null) {
            for (Object[] segment : values) {
                String device = segment.length > 3 ? (String) segment[3] : "android";
                if (!deviceOrder.contains(device)) deviceOrder.add(device);
            }
        }
        java.util.Collections.sort(deviceOrder);
        requestLayout();
        invalidate();
        postInvalidateOnAnimation();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (velocityTracker == null) {
            velocityTracker = android.view.VelocityTracker.obtain();
        }
        velocityTracker.addMovement(event);
        scaleDetector.onTouchEvent(event);
        float density = getResources().getDisplayMetrics().density;
        float contentHeight = 24 * hourHeightDp * density;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(flingRunnable);
                flingVelocity = 0;
                lastTouchY = event.getY();
                downX = event.getX();
                downY = event.getY();
                break;
            case MotionEvent.ACTION_UP:
                if (onSwipeDays != null
                        && Math.abs(event.getX() - downX) > 120
                        && Math.abs(event.getX() - downX)
                                > Math.abs(event.getY() - downY) * 1.5) {
                    onSwipeDays.accept(event.getX() < downX ? 1 : -1);
                }
                suppressScrollUntilUp = false;
                pinching = false;
                setTranslationX(0);
                if (velocityTracker != null) {
                    velocityTracker.computeCurrentVelocity(16);
                    flingVelocity = velocityTracker.getYVelocity();
                    velocityTracker.recycle();
                    velocityTracker = null;
                    postOnAnimation(flingRunnable);
                }
                if (Math.abs(event.getX() - downX) < 12
                        && Math.abs(event.getY() - downY) < 12
                        && onSegmentTap != null && segments != null) {
                    float density2 = getResources().getDisplayMetrics().density;
                    float hourHeight2 = hourHeightDp * density2;
                    float labelWidth2 = 36 * density2;
                    float columnWidth2 = (getWidth() - labelWidth2) / days;
                    for (Object[] segment : segments) {
                        long start = (Long) segment[0];
                        long end = (Long) segment[1];
                        int dayIndex = (int) ((start - rangeStartMs) / 86400000L);
                        if (dayIndex < 0 || dayIndex >= days) continue;
                        java.util.Calendar cal = java.util.Calendar.getInstance();
                        cal.setTimeInMillis(start);
                        float startHour = cal.get(java.util.Calendar.HOUR_OF_DAY)
                                + cal.get(java.util.Calendar.MINUTE) / 60f;
                        float left = labelWidth2 + dayIndex * columnWidth2;
                        float top = startHour * hourHeight2 - scrollY;
                        float height = Math.max((end - start) / 3600000f * hourHeight2,
                                8 * density2);
                        if (event.getX() >= left && event.getX() <= left + columnWidth2
                                && event.getY() >= top && event.getY() <= top + height) {
                            onSegmentTap.accept(segment);
                            break;
                        }
                    }
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                pinching = true;
                suppressScrollUntilUp = true;
                if (event.getPointerCount() >= 2) {
                    pinchStartDistance = Math.abs(event.getY(0) - event.getY(1));
                    pinchStartHourHeight = hourHeightDp;
                    pinchStartScrollY = scrollY;
                    pinchFocalY = (event.getY(0) + event.getY(1)) / 2f;
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                pinching = false;
                lastTouchY = event.getY(0);
                break;
            case MotionEvent.ACTION_MOVE:
                if (pinching && event.getPointerCount() >= 2
                        && pinchStartDistance > 0) {
                    float density3 = getResources().getDisplayMetrics().density;
                    float distance = Math.abs(event.getY(0) - event.getY(1));
                    float focalY = (event.getY(0) + event.getY(1)) / 2f;
                    float hourAtFocal = (pinchStartScrollY + pinchFocalY)
                            / (pinchStartHourHeight * density3);
                    hourHeightDp = Math.max(6f, Math.min(11520f,
                            pinchStartHourHeight * distance / pinchStartDistance));
                    scrollY = hourAtFocal * hourHeightDp * density3 - focalY;
                    float pinchContentHeight = 24 * hourHeightDp * density3;
                    scrollY = Math.max(-12 * hourHeightDp * density3,
                            Math.min(scrollY, pinchContentHeight - getHeight()
                                    + 12 * hourHeightDp * density3));
                    invalidate();
                }
                if (!scaleDetector.isInProgress() && !pinching
                        && !suppressScrollUntilUp
                        && event.getPointerCount() == 1) {
                    scrollY -= event.getY() - lastTouchY;
                    scrollY = Math.max(0, Math.min(scrollY,
                            Math.max(0, contentHeight - getHeight())));
                    invalidate();
                }
                if (Math.abs(event.getX() - downX) > 40
                        && Math.abs(event.getX() - downX)
                                > Math.abs(event.getY() - downY)) {
                    setTranslationX((event.getX() - downX) * 0.6f);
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
        // 時間帯の帯
        paint.setColor(0xFFFFFFFF);
        paint.setAlpha(160);
        for (int hour = 0; hour < 24; hour++) {
            float y = hour * hourHeight - scrollY;
            if (y + hourHeight < 0 || y > getHeight()) continue;
            canvas.drawRoundRect(new RectF(labelWidth, y + 2,
                    getWidth() - 4, y + hourHeight - 2),
                    10 * density, 10 * density, paint);
        }
        paint.setAlpha(255);
        // 時間グリッド
        for (int hour = 0; hour <= 24; hour++) {
            float y = hour * hourHeight - scrollY;
            if (y < -hourHeight || y > getHeight()) continue;
            canvas.drawLine(labelWidth, y, getWidth(), y, gridPaint);
            canvas.drawText(hour + ":00", 2, y + 4 * density, textPaint);
        }
        // ズームに応じた分単位グリッド
        int stepMin = hourHeightDp >= 3600 ? 1
                : hourHeightDp >= 720 ? 5
                : hourHeightDp >= 180 ? 15 : 0;
        if (stepMin > 0) {
            paint.setColor(0xFFB0B0B8);
            paint.setAlpha(90);
            paint.setStrokeWidth(density * 0.5f);
            for (int min = 0; min <= 24 * 60; min += stepMin) {
                if (min % 60 == 0) continue;
                float y = min / 60f * hourHeight - scrollY;
                if (y < 0 || y > getHeight()) continue;
                canvas.drawLine(labelWidth, y, getWidth(), y, paint);
                if (stepMin == 1 && min % 5 == 0) {
                    canvas.drawText(String.format("%d:%02d", min / 60, min % 60),
                            2, y + 4 * density, textPaint);
                }
            }
            paint.setAlpha(255);
        }
        for (int day = 0; day <= days; day++) {
            float x = labelWidth + day * columnWidth;
            canvas.drawLine(x, 0, x, getHeight(), gridPaint);
        }
        // 現在時刻の赤いバー
        {
            java.util.Calendar now = java.util.Calendar.getInstance();
            long todayStart = rangeStartMs;
            int nowDay = (int) ((now.getTimeInMillis() - todayStart) / 86400000L);
            if (nowDay >= 0 && nowDay < days) {
                float nowHour = now.get(java.util.Calendar.HOUR_OF_DAY)
                        + now.get(java.util.Calendar.MINUTE) / 60f;
                float y = nowHour * hourHeight - scrollY;
                paint.setColor(0xFF202124);
                paint.setAlpha(255);
                float x0 = labelWidth + nowDay * columnWidth;
                canvas.drawRect(new RectF(x0, y - density, x0 + columnWidth, y + density), paint);
                canvas.drawCircle(x0, y, 4 * density, paint);
            }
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
            String deviceName = segment.length > 3 ? (String) segment[3] : "android";
            int lane = Math.max(0, deviceOrder.indexOf(deviceName));
            int lanes = Math.max(1, deviceOrder.size());
            float laneWidth = columnWidth / lanes;
            float left = labelWidth + dayIndex * columnWidth + lane * laneWidth;
            float top = startHour * hourHeight - scrollY;
            float height = Math.max(durationHours * hourHeight, 1 * density);
            if (top + height < 0 || top > getHeight()) continue;
            paint.setColor(HourChartView.CATEGORY_COLORS[
                    Categories.categoryOf((String) segment[2])]);
            paint.setAlpha(255);
            boolean contPrev = false, contNext = false;
            for (Object[] other : segments) {
                if (other == segment) continue;
                if (!java.util.Objects.equals(other[2], segment[2])) continue;
                String otherDevice = other.length > 3 ? (String) other[3] : "android";
                if (!otherDevice.equals(deviceName)) continue;
                if (Math.abs((Long) other[1] - start) < 120000) contPrev = true;
                if (Math.abs((Long) other[0] - end) < 120000) contNext = true;
            }
            float r = Math.min(6 * density, Math.min(height / 2, (laneWidth - 4) / 2));
            android.graphics.Path path = new android.graphics.Path();
            float right = left + laneWidth;
            float bottom = top + height;
            path.moveTo(left + (contPrev ? 0 : r), top);
            path.lineTo(right - (contPrev ? 0 : r), top);
            if (!contPrev) path.quadTo(right, top, right, top + r);
            else path.lineTo(right, top);
            path.lineTo(right, bottom - (contNext ? 0 : r));
            if (!contNext) path.quadTo(right, bottom, right - r, bottom);
            else path.lineTo(right, bottom);
            path.lineTo(left + (contNext ? 0 : r), bottom);
            if (!contNext) path.quadTo(left, bottom, left, bottom - r);
            else path.lineTo(left, bottom);
            path.lineTo(left, top + (contPrev ? 0 : r));
            if (!contPrev) path.quadTo(left, top, left + r, top);
            path.close();
            canvas.drawPath(path, paint);
            if (height > 12 * density && laneWidth > 36 * density) {
                paint.setColor(0xFFFFFFFF);
                paint.setAlpha(255);
                String label = Categories.displayName((String) segment[2]);
                if (label.length() > 12) label = label.substring(0, 12);
                canvas.drawText(label, left + 4 * density,
                        top + 13 * density, textPaintWhite(density));
            }
        }
    }

    private final Paint whitePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.LINEAR_TEXT_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private Paint textPaintWhite(float density) {
        whitePaint.setColor(0xFFFFFFFF);
        whitePaint.setTextSize(10 * density);
        return whitePaint;
    }
}
