package android.view;

/** Host-only test double. The test advances time explicitly. */
public class View {
    public interface OnTouchListener {
        boolean onTouch(View view, MotionEvent e);
    }
    private Runnable callback;
    private long deadline;
    private long now;

    public boolean postDelayed(Runnable r, long delay) {
        if (callback != null) throw new AssertionError("uncancelled timer");
        callback = r;
        deadline = now + delay;
        return true;
    }
    public boolean removeCallbacks(Runnable r) {
        if (callback == r) callback = null;
        return true;
    }
    public void advance(long t) {
        now = t;
        if (callback != null && now >= deadline) {
            Runnable r = callback;
            callback = null;
            r.run();
        }
    }
}
