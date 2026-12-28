package cn.lanpad.touch;

import android.view.MotionEvent;
import android.view.View;

/** Relative trackpad gestures. All methods, including cancel(), run on the UI thread. */
public final class PadGestures implements View.OnTouchListener {
    public interface Sink {
        void move(int dx, int dy);
        /** Signed wheel detents. Positive values scroll up or right. */
        void scroll(int vertical, int horizontal);
        /** Complete button state: left = 1, right = 2, middle = 4. */
        void buttons(int mask);
        void feedback();
    }

    private enum Phase { IDLE, STILL, MOVING, DRAGGING, MULTI, LIFTING, IGNORE }

    // Coordinates and thresholds are in dp. A K90 Max reports about 3.25 px/dp.
    private static final float MOVE_SLOP = 3f, MULTI_SLOP = 5f;
    private static final float DOUBLE_RADIUS = 32f, WHEEL_STEP = 17f;
    private static final long TAP_MS = 270, DOUBLE_MS = 280, HOLD_MS = 420;

    private final float density;
    private final Sink sink;
    private final int[] ids = new int[3];
    private final float[] startX = new float[3], startY = new float[3];
    private Phase phase = Phase.IDLE;
    private float sensitivity = 1f;
    private boolean natural = true;
    private int turns;
    private boolean reverseX, reverseY;
    private View timerOwner;
    private final Runnable hold = () -> {
        timerOwner = null;
        if (phase == Phase.STILL) startDrag();
    };

    private long downTime, lastTime, tapTime = -1;
    private float tapX, tapY, lastX, lastY, speed, remX, remY;
    private int fingers;
    private boolean secondTap, canTap;
    private int scrollAxis; // 0 undecided, 1 horizontal, 2 vertical
    private float wheel;

    public PadGestures(float density, Sink sink) {
        this.density = density > 0 ? density : 1f;
        this.sink = sink;
    }

    public void setSensitivity(float factor) {
        if (Float.isFinite(factor) && factor > 0f) sensitivity = factor;
    }

    public void setNaturalScroll(boolean natural) {
        this.natural = natural;
    }

    /** Rotate relative to the current screen, then flip axes in desktop coordinates. */
    public void setDirection(int clockwiseQuarterTurns, boolean reverseX, boolean reverseY) {
        int normalized = Math.floorMod(clockwiseQuarterTurns, 4);
        if (turns == normalized && this.reverseX == reverseX && this.reverseY == reverseY) return;
        cancel();
        turns = normalized;
        this.reverseX = reverseX;
        this.reverseY = reverseY;
    }

    /** Also call on pause or connection loss so a held mouse button is always released. */
    public void cancel() {
        stopTimer();
        if (phase == Phase.DRAGGING) sink.buttons(0);
        phase = Phase.IDLE;
        tapTime = -1;
    }

    private void stopTimer() {
        if (timerOwner != null) {
            timerOwner.removeCallbacks(hold);
            timerOwner = null;
        }
    }

    @Override public boolean onTouch(View view, MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (phase != Phase.IDLE) cancel();
            phase = Phase.STILL;
            downTime = lastTime = e.getEventTime();
            fingers = 1;
            rememberFinger(e, 0);
            lastX = startX[0];
            lastY = startY[0];
            secondTap = tapTime >= 0 && downTime - tapTime <= DOUBLE_MS
                    && Math.hypot(lastX - tapX, lastY - tapY) <= DOUBLE_RADIUS;
            tapTime = -1;
            speed = remX = remY = wheel = 0f;
            scrollAxis = 0;
            canTap = true;
            timerOwner = view;
            view.postDelayed(hold, secondTap ? 180 : HOLD_MS);
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_OUTSIDE) {
            cancel();
        } else if (phase != Phase.IDLE && phase != Phase.IGNORE) {
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                addFinger(e);
            } else if (action == MotionEvent.ACTION_MOVE) {
                // Process batched coordinates too. A quick out-and-back stroke isn't a tap.
                for (int h = 0; h < e.getHistorySize(); h++) {
                    sample(e, h, e.getHistoricalEventTime(h));
                }
                sample(e, -1, e.getEventTime());
            } else if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
                sample(e, -1, e.getEventTime());
                if (action == MotionEvent.ACTION_UP) {
                    finish(e.getEventTime());
                } else if (phase == Phase.MULTI) {
                    // Ignore residual motion after a finger lifts. It may only disqualify a tap.
                    phase = Phase.LIFTING;
                }
            }
        }
        return true;
    }

    private void rememberFinger(MotionEvent e, int slot) {
        int i = e.getActionIndex();
        ids[slot] = e.getPointerId(i);
        startX[slot] = e.getX(i) / density;
        startY[slot] = e.getY(i) / density;
    }

    private void addFinger(MotionEvent e) {
        stopTimer();
        int count = e.getPointerCount();
        if (phase == Phase.DRAGGING || phase == Phase.LIFTING
                || count != fingers + 1 || count > ids.length) {
            cancel();
            phase = Phase.IGNORE;
            return;
        }
        canTap &= phase != Phase.MOVING && scrollAxis == 0;
        rememberFinger(e, fingers++);
        phase = Phase.MULTI;
        checkStill(e, -1);
        if (count == 2) {
            // Rebase at the new centroid. A distant second finger must not cause a jump.
            lastX = (e.getX(0) + e.getX(1)) * .5f / density;
            lastY = (e.getY(0) + e.getY(1)) * .5f / density;
        }
    }

    private static float x(MotionEvent e, int i, int h) {
        return h < 0 ? e.getX(i) : e.getHistoricalX(i, h);
    }

    private static float y(MotionEvent e, int i, int h) {
        return h < 0 ? e.getY(i) : e.getHistoricalY(i, h);
    }

    private void checkStill(MotionEvent e, int h) {
        // Check each finger independently to reject pinch/rotation even with a still centroid.
        for (int slot = 0; canTap && slot < fingers; slot++) {
            int i = e.findPointerIndex(ids[slot]);
            if (i >= 0 && Math.hypot(x(e, i, h) / density - startX[slot],
                    y(e, i, h) / density - startY[slot]) > MULTI_SLOP) canTap = false;
        }
    }

    private void sample(MotionEvent e, int h, long time) {
        if (phase == Phase.MULTI || phase == Phase.LIFTING) {
            checkStill(e, h);
            if (phase == Phase.MULTI && fingers == 2 && e.getPointerCount() == 2) {
                scroll((x(e, 0, h) + x(e, 1, h)) * .5f / density,
                        (y(e, 0, h) + y(e, 1, h)) * .5f / density);
            }
            return;
        }
        if (e.getPointerCount() != 1 || e.getPointerId(0) != ids[0]) {
            cancel();
            return;
        }
        float px = x(e, 0, h) / density, py = y(e, 0, h) / density;
        float dx = px - lastX, dy = py - lastY;
        float dt = Math.max(1, time - lastTime);
        lastX = px;
        lastY = py;
        lastTime = time;
        if (phase == Phase.STILL) {
            dx = px - startX[0];
            dy = py - startY[0];
            float d = (float) Math.hypot(dx, dy);
            if (d <= MOVE_SLOP) return;
            stopTimer();
            if (secondTap) startDrag();
            else phase = Phase.MOVING;
            // Consume the dead zone once, without a sudden jump at the threshold.
            dx *= 1f - MOVE_SLOP / d;
            dy *= 1f - MOVE_SLOP / d;
        }
        // Time-weighted velocity in dp/ms, with fractional pixels carried to the next sample.
        float instant = (float) Math.hypot(dx, dy) / dt;
        speed += (instant - speed) * dt / (dt + 16f);
        float gain = sensitivity * (1.25f + 3.5f * Math.min(1f, speed / 1.15f));
        remX += dx * gain;
        remY += dy * gain;
        int mx = Math.round(remX), my = Math.round(remY);
        remX -= mx;
        remY -= my;
        if (mx != 0 || my != 0) emit(mx, my, false);
    }

    private void scroll(float px, float py) {
        float dx = px - lastX, dy = py - lastY;
        if (scrollAxis == 0) {
            if (Math.max(Math.abs(dx), Math.abs(dy)) <= MULTI_SLOP) return;
            scrollAxis = Math.abs(dx) > Math.abs(dy) ? 1 : 2;
            canTap = false;
            // First step after 10 dp, then normal spacing. Lock axis to avoid diagonal drift.
            wheel = Math.copySign(WHEEL_STEP - 10f, scrollAxis == 1 ? dx : dy);
        }
        lastX = px;
        lastY = py;
        wheel += scrollAxis == 1 ? dx : dy;
        int steps = (int) (wheel / WHEEL_STEP);
        if (steps == 0) return;
        wheel -= steps * WHEEL_STEP;
        if (scrollAxis == 1) emit(steps, 0, true);
        else emit(0, steps, true);
    }

    // Both inputs are finger deltas (right/down positive). Rotate before wheel conversion.
    private void emit(int dx, int dy, boolean scrolling) {
        int x, y;
        switch (turns) {
            case 1: x = -dy; y = dx; break;
            case 2: x = -dx; y = -dy; break;
            case 3: x = dy; y = -dx; break;
            default: x = dx; y = dy;
        }
        if (reverseX) x = -x;
        if (reverseY) y = -y;
        if (scrolling) sink.scroll(natural ? y : -y, natural ? -x : x);
        else sink.move(x, y);
    }

    private void startDrag() {
        phase = Phase.DRAGGING;
        sink.buttons(1);
        sink.feedback();
    }

    private void finish(long time) {
        stopTimer();
        if (phase == Phase.DRAGGING) {
            sink.buttons(0);
        } else if ((phase == Phase.STILL || phase == Phase.LIFTING)
                && canTap && time - downTime <= TAP_MS) {
            if (fingers == 1) {
                tapTime = time;
                tapX = lastX;
                tapY = lastY;
            }
            sink.buttons(1 << (fingers - 1));
            sink.buttons(0);
            sink.feedback();
        }
        phase = Phase.IDLE;
    }
}
