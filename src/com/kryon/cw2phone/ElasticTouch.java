package com.kryon.cw2phone;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.res.Resources;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

/**
 * 按钮按压反馈（玻璃按钮、圆形 FAB、普通按钮通用）：
 * - 按下时轻微缩小，松手/取消后平滑回到 1；
 * - 不再给按钮本身加可拖动位移。按钮不是独立浮层，跟手平移后弹回会显得像“按钮飞出去又弹回来”；
 *   拖动只属于底栏的玻璃滴指示器（由 LiquidGlassTabBar 自己处理跟手与吸附）；
 * - 不拦截 ScrollView 的纵向滚动：父容器接管后收到 ACTION_CANCEL 会平滑回弹；
 * - 未移动的普通点击才调用 performClick()，避免滑过按钮误触。
 */
final class ElasticTouch implements View.OnTouchListener {
    private static final long PRESS_MS = 90L;
    private static final long RELEASE_MS = 230L;

    private final float pressScale;
    private final int touchSlop;
    private float downRawX;
    private float downRawY;
    private boolean active;
    private boolean moved;
    private ValueAnimator animator;

    private ElasticTouch(View view, float pressScale) {
        Resources res = view.getResources();
        float density = res.getDisplayMetrics().density;
        this.pressScale = Math.max(0.5f, Math.min(1f, pressScale));
        this.touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    }

    static void attach(View view) { attach(view, 0.96f, 0f, 0f); }

    /** 保留旧签名兼容各页面调用；拖动参数不再使用（按钮只做按压反馈）。 */
    static void attach(View view, float pressScale, float ignoredMaxDragXDp, float ignoredMaxDragYDp) {
        if (view == null) return;
        view.setOnTouchListener(new ElasticTouch(view, pressScale));
    }

    @Override
    public boolean onTouch(View v, MotionEvent event) {
        if (!v.isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelAnimator();
                active = true;
                moved = false;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                animateScale(v, pressScale, PRESS_MS);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!active) return false;
                if (Math.hypot(event.getRawX() - downRawX, event.getRawY() - downRawY) > touchSlop) moved = true;
                return true;

            case MotionEvent.ACTION_UP:
                if (!active) return false;
                active = false;
                boolean click = !moved;
                animateScale(v, 1f, RELEASE_MS);
                if (click) v.performClick();
                return true;

            case MotionEvent.ACTION_CANCEL:
                if (!active) return false;
                active = false;
                animateScale(v, 1f, RELEASE_MS);
                return true;

            default:
                return active;
        }
    }

    /** 平滑缩放：按下用减速，松手用无过冲的减速回弹，避免按钮放大弹跳和跟手漂移。 */
    private void animateScale(final View v, final float target, long duration) {
        final float from = v.getScaleX();
        if (Math.abs(from - target) < 0.0005f && v.getTranslationX() == 0f && v.getTranslationY() == 0f) return;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(duration);
        a.setInterpolator(new DecelerateInterpolator(1.6f));
        a.addUpdateListener(anim -> {
            float f = (float) anim.getAnimatedValue();
            float scale = from + (target - from) * f;
            v.setScaleX(scale);
            v.setScaleY(scale);
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (animator == animation) {
                    animator = null;
                    if (target == 1f) {
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                        v.setTranslationX(0f);
                        v.setTranslationY(0f);
                    }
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
