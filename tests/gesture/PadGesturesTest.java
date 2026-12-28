import android.view.MotionEvent;
import android.view.View;
import cn.lanpad.touch.PadGestures;
import static android.view.MotionEvent.*;

public class PadGesturesTest implements PadGestures.Sink {
    static final float DENSITY = 3.25f;
    final View view = new View();
    final PadGestures pad = new PadGestures(DENSITY, this);
    String buttons = "";
    int x, y, v, h, feedback, moves;
    static int checks;

    public void move(int dx, int dy) { x += dx; y += dy; moves++; }
    public void buttons(int mask) { buttons += mask; }
    public void scroll(int vertical, int horizontal) { v += vertical; h += horizontal; }
    public void feedback() { feedback++; }
    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }
    static float[] p(int id, float x, float y) {
        return new float[]{ id, x * DENSITY, y * DENSITY };
    }
    final float[] a = p(2, 120, 130), b = p(7, 200, 280), c = p(9, 270, 150);
    void event(long t, int action, int index, float[]... points) {
        view.advance(t);
        pad.onTouch(view, new MotionEvent(t, action, index, points, null));
    }
    void down(long t) { event(t, ACTION_DOWN, 0, a); }
    void up(long t) { event(t, ACTION_UP, 0, a); }

    void taps() {
        down(0);
        event(45, ACTION_MOVE, 0, p(2, 119, 131));
        up(70);
        check(buttons.equals("10") && feedback == 1 && moves == 0, "tap jitter");
        down(180);
        up(250);
        view.advance(900);
        check(buttons.equals("1010") && feedback == 2 && moves == 0, "double tap");
        down(950);
        up(1280);
        check(buttons.equals("1010"), "late up must not click");
    }

    void drag() {
        down(0);
        view.advance(419);
        check(buttons.isEmpty(), "no premature hold");
        view.advance(420);
        check(buttons.equals("1") && feedback == 1, "stationary long press");
        event(460, ACTION_MOVE, 0, p(2, 160, 120));
        event(480, ACTION_UP, 0, p(2, 160, 120));
        check(buttons.equals("10") && x > 0 && y < 0 && feedback == 1, "drag ends on up");
        down(600);
        up(640);
        down(770);
        event(790, ACTION_MOVE, 0, p(2, 135, 130));
        check(buttons.equals("10101") && feedback == 3, "tap then slide");
        event(820, ACTION_CANCEL, 0, a);
        pad.cancel();
        check(buttons.equals("101010"), "cancel releases once");
        down(1000);
        up(1060);
        down(1190);
        view.advance(1370);
        check(buttons.equals("101010101"), "tap then short hold");
        event(1400, ACTION_POINTER_DOWN, 1, a, b);
        event(1420, ACTION_POINTER_UP, 1, a, b);
        up(1440);
        check(buttons.equals("1010101010"), "second finger releases drag without right click");
        down(1700);
        pad.cancel();
        view.advance(2500);
        up(2550);
        check(feedback == 5, "no stale long press after losing connection");
    }

    void multiTaps() {
        down(0);
        event(25, ACTION_POINTER_DOWN, 0, b, a);
        event(40, ACTION_MOVE, 0, a, b);
        event(60, ACTION_POINTER_UP, 0, a, b);
        event(75, ACTION_UP, 0, b);
        check(buttons.equals("20") && feedback == 1 && moves == 0, "right click, reordered ids");
        down(300);
        event(325, ACTION_POINTER_DOWN, 1, a, b);
        event(360, ACTION_POINTER_DOWN, 1, b, c, a);
        event(405, ACTION_POINTER_UP, 2, c, b, a);
        event(420, ACTION_POINTER_UP, 0, c, b);
        event(430, ACTION_UP, 0, b);
        check(buttons.equals("2040") && feedback == 2 && moves == 0, "middle click");
        down(500);
        event(540, ACTION_POINTER_DOWN, 1, a, b);
        event(570, ACTION_MOVE, 0, p(2, 110, 130), p(7, 210, 280));
        event(590, ACTION_POINTER_UP, 1, a, b);
        up(610);
        check(feedback == 2 && moves == 0 && h == 0 && v == 0, "no pinch click");
        down(700);
        event(740, ACTION_POINTER_DOWN, 1, a, b);
        event(770, ACTION_POINTER_UP, 1, a, b);
        event(800, ACTION_UP, 0, p(2, 160, 180));
        check(feedback == 2 && moves == 0, "no jump or tap from trailing finger");
    }

    void wheel() {
        down(0);
        event(35, ACTION_POINTER_DOWN, 1, a, b);
        event(60, ACTION_MOVE, 0, p(2, 125, 140), p(7, 205, 290));
        check(v == 1 && h == 0, "natural first vertical tick");
        float[] aa = p(2, 150, 174), bb = p(7, 230, 324);
        event(85, ACTION_POINTER_UP, 1, aa, bb);
        event(95, ACTION_UP, 0, aa);
        check(v == 3 && h == 0 && moves == 0 && feedback == 0, "axis lock and final motion");
        pad.setNaturalScroll(false);
        down(400);
        event(435, ACTION_POINTER_DOWN, 1, a, b);
        event(480, ACTION_MOVE, 0, p(2, 92, 130), p(7, 172, 280));
        check(h == -2 && v == 3 && feedback == 0, "horizontal reverse preference");
    }

    int stroke(int stepMs, float gain) {
        pad.setSensitivity(gain);
        down(0);
        for (int n = 1; n <= 20; n++) event(n * stepMs, ACTION_MOVE, 0, p(2, 120 + n * 4, 130));
        event(21 * stepMs, ACTION_UP, 0, p(2, 200, 130));
        check(buttons.isEmpty() && y == 0 && x > 0, "straight swipe, no tap");
        return x;
    }

    void batchedMotion() {
        down(0);
        MotionEvent history = new MotionEvent(20, ACTION_MOVE, 0, new float[][]{ p(2, 180, 130) }, null);
        pad.onTouch(view, new MotionEvent(40, ACTION_MOVE, 0, new float[][]{ a }, history));
        up(60);
        check(moves == 2 && buttons.isEmpty(), "out and back in one batch");
    }

    static void directions() {
        // Unit vectors ordered clockwise: right, down, left, up.
        int[] ux = {1, 0, -1, 0}, uy = {0, 1, 0, -1};
        for (int turn = 0; turn < 4; turn++) {
            for (int flip = 0; flip < 4; flip++) {
                boolean rx = (flip & 1) != 0, ry = (flip & 2) != 0;
                for (int swipe = 0; swipe < 4; swipe++) {
                    int dx = ux[swipe] * 27, dy = uy[swipe] * 27;
                    int target = (swipe + turn) % 4;
                    int wantX = rx ? -ux[target] : ux[target];
                    int wantY = ry ? -uy[target] : uy[target];
                    String label = "turn=" + turn + " flip=" + flip + " swipe=" + swipe;
                    PadGesturesTest t = new PadGesturesTest();
                    t.pad.setDirection(turn, rx, ry);
                    t.down(0);
                    float[] aa = p(2, 120 + dx, 130 + dy), bb = p(7, 200 + dx, 280 + dy);
                    t.event(20, ACTION_MOVE, 0, aa);
                    t.event(40, ACTION_UP, 0, aa);
                    check(Integer.signum(t.x) == wantX && Integer.signum(t.y) == wantY
                            && t.buttons.isEmpty(), "pointer " + label);
                    for (int polarity : new int[]{1, -1}) {
                        t.pad.setNaturalScroll(polarity > 0);
                        t.h = t.v = 0;
                        long start = polarity > 0 ? 100 : 200;
                        t.down(start);
                        t.event(start + 15, ACTION_POINTER_DOWN, 1, t.a, t.b);
                        t.event(start + 35, ACTION_MOVE, 0, aa, bb);
                        t.event(start + 50, ACTION_POINTER_UP, 1, aa, bb);
                        t.event(start + 65, ACTION_UP, 0, aa);
                        check(t.v == 2 * polarity * wantY && t.h == -2 * polarity * wantX
                                && t.buttons.isEmpty(), "wheel polarity=" + polarity + " " + label);
                    }
                }
            }
        }
    }

    void changeDirection() {
        pad.setDirection(-1, true, false);
        down(0);
        pad.setDirection(3, true, false);
        view.advance(420);
        pad.setDirection(7, true, false);
        event(450, ACTION_MOVE, 0, p(2, 140, 140));
        check(buttons.equals("1") && x < 0 && y < x, "equivalent turns preserve rotated drag");
        pad.setDirection(3, true, true);
        check(buttons.equals("10"), "flipping one axis immediately releases drag");
        event(470, ACTION_MOVE, 0, p(2, 160, 170));
        up(490);
        check(buttons.equals("10") && moves == 1, "ignore remainder after direction change");
        down(600);
        pad.setDirection(0, true, true);
        view.advance(1100);
        up(1120);
        check(feedback == 1, "turn cancels pending long press");
        down(1200);
        event(1230, ACTION_POINTER_DOWN, 1, a, b);
        event(1260, ACTION_MOVE, 0, p(2, 120, 139), p(7, 200, 289));
        pad.setDirection(Integer.MIN_VALUE, true, true);
        event(1280, ACTION_MOVE, 0, p(2, 120, 140), p(7, 200, 290));
        check(v == -1 && h == 0, "whole turns preserve pending wheel fraction");
        pad.setDirection(1, false, false);
        event(1310, ACTION_POINTER_UP, 1, a, b);
        up(1340);
        check(v == -1 && h == 0 && buttons.equals("10"), "rotation cancels scrolling");
        down(1500);
        view.advance(1920);
        pad.setDirection(2, false, false);
        check(buttons.equals("1010"), "rotation releases a held button");
    }

    public static void main(String[] args) {
        new PadGesturesTest().taps();
        new PadGesturesTest().drag();
        new PadGesturesTest().multiTaps();
        new PadGesturesTest().wheel();
        new PadGesturesTest().batchedMotion();
        directions();
        new PadGesturesTest().changeDirection();
        int fast = new PadGesturesTest().stroke(4, 1f);
        int slow = new PadGesturesTest().stroke(30, 1f);
        int half = new PadGesturesTest().stroke(4, .5f);
        check(fast > slow * 1.5f, "velocity gain");
        check(Math.abs(fast - half * 2) <= 1, "sensitivity and fractional rounding");
        System.out.println("PadGestures: " + checks + " checks passed");
    }
}
