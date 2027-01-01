package com.kryon.cw2phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.Resources;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * 主要按钮的轻量弹性触摸反馈（可同时用于玻璃按钮、圆形 FAB 与普通 TextView 按钮）：
 *   - 按下轻微缩放，松手回到原始大小；
 *   - 横向/纵向拖动时按钮跟手平移，但两个方向都限幅；
 *   - 松手或被父容器取消时，用 OvershootInterpolator 把 translation 弹回 0、scale 弹回 1；
 *   - 未拖动时照常 performClick() 触发原有 OnClickListener，拖动后松手不会误触；
 *   - 不调用 requestDisallowInterceptTouchEvent：在 ScrollView 内父容器仍可正常拦截垂直滚动，
 *     按钮会收到 ACTION_CANCEL 并回弹，不会破坏页面滚动。
 */
final class ElasticTouch implements View.OnTouchListener {
    private static final long PRESS_MS = 110L;
    private static final long REBOUND_MS = 420L;
    private static final float OVERSHOOT_TENSION = 1.8f;

    private final float pressScale;
    private final float maxDragX;
    private final float maxDragY;
    private final int touchSlop;

    private float downRawX;
    private float downRawY;
    private boolean active;
    private boolean dragging;
    private ValueAnimator animator;

    private ElasticTouch(View view, float pressScale, float maxDragXDp, float maxDragYDp) {
        Resources res = view.getResources();
        float density = res.getDisplayMetrics().density;
        this.pressScale = Math.max(0.5f, Math.min(1f, pressScale));
        this.maxDragX = Math.max(1f, maxDragXDp * density);
        this.maxDragY = Math.max(1f, maxDragYDp * density);
        this.touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    }

    /** 默认：按下缩到 96%，横向最多 18dp、纵向最多 12dp，松手 Overshoot 回弹。 */
    static void attach(View view) { attach(view, 0.96f, 18f, 12f); }

    static void attach(View view, float pressScale, float maxDragXDp, float maxDragYDp) {
        if (view == null) return;
        view.setOnTouchListener(new ElasticTouch(view, pressScale, maxDragXDp, maxDragYDp));
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        if (!v.isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAnimator();
                active = true;
                dragging = false;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                press(v);
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (!active) return false;
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                    dragging = true;
                    cancelAnimator();
                    v.setScaleX(pressScale);
                    v.setScaleY(pressScale);
                }
                if (dragging) {
                    v.setTranslationX(clamp(dx, maxDragX));
                    v.setTranslationY(clamp(dy, maxDragY));
                }
                return true;
            }

            case MotionEvent.ACTION_UP: {
                if (!active) return false;
                active = false;
                boolean wasDragging = dragging;
                dragging = false;
                cancelAnimator();
                // 只有未发生拖动的普通点击才触发原操作；拖动后松手只回弹，不误触。
                if (!wasDragging) v.performClick();
                rebound(v);
                return true;
            }

            case MotionEvent.ACTION_CANCEL: {
                if (!active) return false;
                active = false;
                dragging = false;
                cancelAnimator();
                // 被父容器（如 ScrollView 接管垂直滚动）取消：只回弹，不触发点击。
                rebound(v);
                return true;
            }

            default:
                return active;
        }
    }

    private static float clamp(float value, float limit) {
        if (value > limit) return limit;
        if (value < -limit) return -limit;
        return value;
    }

    /** 按下：从当前状态（可能正处于上一次回弹中途）平滑缩放到 pressScale，并回到原位。 */
    private void press(final View v) {
        final float fromScaleX = v.getScaleX();
        final float fromScaleY = v.getScaleY();
        final float fromTx = v.getTranslationX();
        final float fromTy = v.getTranslationY();
        if (fromScaleX == pressScale && fromScaleY == pressScale && fromTx == 0f && fromTy == 0f) return;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(PRESS_MS);
        a.setInterpolator(new DecelerateInterpolator(1.8f));
        a.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            v.setScaleX(fromScaleX + (pressScale - fromScaleX) * f);
            v.setScaleY(fromScaleY + (pressScale - fromScaleY) * f);
            v.setTranslationX(fromTx * (1f - f));
            v.setTranslationY(fromTy * (1f - f));
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == animation) animator = null;
            }
        });
        animator = a;
        a.start();
    }

    /** 松手/取消：OvershootInterpolator 弹性回弹，translation 回 0，scale 回 1。 */
    private void rebound(final View v) {
        final float fromScaleX = v.getScaleX();
        final float fromScaleY = v.getScaleY();
        final float fromTx = v.getTranslationX();
        final float fromTy = v.getTranslationY();
        if (fromScaleX == 1f && fromScaleY == 1f && fromTx == 0f && fromTy == 0f) return;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(REBOUND_MS);
        a.setInterpolator(new OvershootInterpolator(OVERSHOOT_TENSION));
        a.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            v.setScaleX(fromScaleX + (1f - fromScaleX) * f);
            v.setScaleY(fromScaleY + (1f - fromScaleY) * f);
            v.setTranslationX(fromTx * (1f - f));
            v.setTranslationY(fromTy * (1f - f));
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == animation) {
                    animator = null;
                    // 回弹结束（含 Overshoot 过冲后）严格落回原位与原始大小。
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    v.setTranslationX(0f);
                    v.setTranslationY(0f);
                }
            }
        });
        animator = a;
        a.start();
    }

    private void cancelAnimator() {
        ValueAnimator a = animator;
        animator = null;
        if (a != null) a.cancel();
    }
}
