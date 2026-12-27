package work.st.appusagelogger;

import android.content.Context;
import android.view.MotionEvent;
import android.widget.ScrollView;

// 上から引っ張って更新するScrollView（AndroidXなし）
public class PullRefreshScrollView extends ScrollView {
    public interface OnRefreshListener { void onRefresh(); }

    private OnRefreshListener listener;
    private float downY;
    private boolean pulling;
    private boolean refreshing;

    public PullRefreshScrollView(Context context) {
        super(context);
    }

    public void setOnRefreshListener(OnRefreshListener value) {
        listener = value;
    }

    public void setRefreshing(boolean value) {
        refreshing = value;
        if (!value) {
            animate().translationY(0).setDuration(200).start();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float threshold = 110 * getResources().getDisplayMetrics().density;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = event.getY();
                pulling = getScrollY() == 0;
                break;
            case MotionEvent.ACTION_MOVE:
                if (pulling && getScrollY() == 0 && !refreshing) {
                    float delta = event.getY() - downY;
                    if (delta > 0) {
                        setTranslationY(Math.min(delta * 0.45f, threshold));
                        if (delta > threshold) {
                            refreshing = true;
                            if (listener != null) listener.onRefresh();
                        }
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!refreshing) {
                    animate().translationY(0).setDuration(200).start();
                }
                pulling = false;
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }
}
