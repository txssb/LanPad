package android.view;

/** Host-only subset of MotionEvent. Each point contains an id, x and y. */
public class MotionEvent {
    public static final int ACTION_DOWN = 0, ACTION_UP = 1, ACTION_MOVE = 2,
            ACTION_CANCEL = 3, ACTION_OUTSIDE = 4, ACTION_POINTER_DOWN = 5, ACTION_POINTER_UP = 6;
    private final long t;
    private final int action, index;
    private final float[][] points;
    private final MotionEvent history;

    public MotionEvent(long t, int action, int index, float[][] points, MotionEvent history) {
        this.t = t;
        this.action = action;
        this.index = index;
        this.points = points;
        this.history = history;
    }

    public int getActionMasked() { return action; }
    public int getActionIndex() { return index; }
    public long getEventTime() { return t; }
    public int getPointerCount() { return points.length; }
    public int getPointerId(int i) { return (int) points[i][0]; }
    public int findPointerIndex(int id) {
        for (int i = 0; i < points.length; i++) if (getPointerId(i) == id) return i;
        return -1;
    }
    public float getX(int i) { return points[i][1]; }
    public float getY(int i) { return points[i][2]; }
    public int getHistorySize() { return history == null ? 0 : 1; }
    public long getHistoricalEventTime(int h) { return history.t; }
    public float getHistoricalX(int i, int h) { return history.getX(i); }
    public float getHistoricalY(int i, int h) { return history.getY(i); }
}
