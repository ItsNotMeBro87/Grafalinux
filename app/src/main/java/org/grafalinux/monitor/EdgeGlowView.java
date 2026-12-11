package org.grafalinux.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;
import android.widget.EdgeEffect;

/**
 * A transparent overlay that draws the system's soft "end of page" glow on any of the four screen edges.
 * It never takes touches. The dashboard screen pulls it when you swipe or scroll past the last page.
 */
final class EdgeGlowView extends View {
    static final int LEFT = 0, RIGHT = 1, TOP = 2, BOTTOM = 3;
    private final EdgeEffect[] fx = new EdgeEffect[4];

    EdgeGlowView(Context c) {
        super(c);
        setClickable(false);
        setFocusable(false);
        for (int i = 0; i < 4; i++) {
            fx[i] = new EdgeEffect(c);
            fx[i].setColor(0xFFFFFFFF);
        }
    }

    /** delta is the share of the screen the finger just moved (0..1). */
    void pull(int side, float delta) {
        fx[side].onPull(Math.max(0f, Math.min(1f, delta)));
        postInvalidateOnAnimation();
    }

    void release() {
        for (EdgeEffect e : fx) e.onRelease();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        boolean again = false;
        if (!fx[LEFT].isFinished()) {
            int s = canvas.save();
            canvas.rotate(270);
            canvas.translate(-h, 0);
            fx[LEFT].setSize(h, w);
            again |= fx[LEFT].draw(canvas);
            canvas.restoreToCount(s);
        }
        if (!fx[RIGHT].isFinished()) {
            int s = canvas.save();
            canvas.rotate(90);
            canvas.translate(0, -w);
            fx[RIGHT].setSize(h, w);
            again |= fx[RIGHT].draw(canvas);
            canvas.restoreToCount(s);
        }
        if (!fx[TOP].isFinished()) {
            fx[TOP].setSize(w, h);
            again |= fx[TOP].draw(canvas);
        }
        if (!fx[BOTTOM].isFinished()) {
            int s = canvas.save();
            canvas.rotate(180);
            canvas.translate(-w, -h);
            fx[BOTTOM].setSize(w, h);
            again |= fx[BOTTOM].draw(canvas);
            canvas.restoreToCount(s);
        }
        if (again) postInvalidateOnAnimation();
    }
}
