package com.zenith.vaultplayer.player;

import android.content.Context;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Fullscreen touch overlay routing precision horizontal gesture scrubbing and media controls:
 * <ul>
 *   <li>Horizontal swipe anywhere/center: exact timeline scrub</li>
 *   <li>Vertical swipe left half: window brightness</li>
 *   <li>Vertical swipe right half: media stream volume</li>
 *   <li>Double-tap left/right: -10s / +10s seek; center: play/pause</li>
 *   <li>Single-tap: toggle auto-hiding player controls</li>
 * </ul>
 */
public class PlayerGestureOverlayView extends View {

    public interface GestureListener {
        void onSingleTap();
        void onDoubleTapLeft();
        void onDoubleTapCenter();
        void onDoubleTapRight();
        void onHorizontalScrubStart();
        void onHorizontalScrubUpdate(float deltaXPx, float viewWidthPx);
        void onHorizontalScrubEnd(float deltaXPx, float viewWidthPx);
        void onVerticalBrightnessStart();
        void onVerticalBrightnessDelta(float deltaNormalized);
        void onVerticalVolumeStart();
        void onVerticalVolumeDelta(float deltaNormalized);
        void onVerticalGestureEnd();
    }

    private static final int MODE_NONE = 0;
    private static final int MODE_HORIZONTAL_SCRUB = 1;
    private static final int MODE_LEFT_BRIGHTNESS = 2;
    private static final int MODE_RIGHT_VOLUME = 3;

    private final float touchSlop;
    private final float edgeExclusionPx;
    private final GestureDetector gestureDetector;

    private GestureListener listener;
    private int activeMode = MODE_NONE;
    private boolean edgeIgnored = false;
    private float downX;
    private float downY;
    private float lastY;

    public PlayerGestureOverlayView(@NonNull Context context) {
        this(context, null);
    }

    public PlayerGestureOverlayView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public PlayerGestureOverlayView(
            @NonNull Context context,
            @Nullable AttributeSet attrs,
            int defStyleAttr
    ) {
        super(context, attrs, defStyleAttr);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.edgeExclusionPx = 24f * getResources().getDisplayMetrics().density;
        this.gestureDetector = new GestureDetector(context, new TapGestureListener());
    }

    public void setGestureListener(@Nullable GestureListener listener) {
        this.listener = listener;
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        gestureDetector.onTouchEvent(event);

        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                lastY = downY;
                activeMode = MODE_NONE;
                edgeIgnored = downY < edgeExclusionPx || downY > (getHeight() - edgeExclusionPx);
                return true;

            case MotionEvent.ACTION_MOVE:
                if (edgeIgnored || event.getPointerCount() > 1 || listener == null) {
                    return true;
                }
                float dx = event.getX() - downX;
                float dy = event.getY() - downY;

                if (activeMode == MODE_NONE) {
                    if (Math.hypot(dx, dy) > touchSlop) {
                        if (Math.abs(dx) >= Math.abs(dy) * 1.1f) {
                            activeMode = MODE_HORIZONTAL_SCRUB;
                            listener.onHorizontalScrubStart();
                        } else if (Math.abs(dy) > Math.abs(dx)) {
                            lastY = event.getY();
                            if (downX < getWidth() * 0.5f) {
                                activeMode = MODE_LEFT_BRIGHTNESS;
                                listener.onVerticalBrightnessStart();
                            } else {
                                activeMode = MODE_RIGHT_VOLUME;
                                listener.onVerticalVolumeStart();
                            }
                        }
                    }
                }

                if (activeMode == MODE_HORIZONTAL_SCRUB) {
                    listener.onHorizontalScrubUpdate(dx, Math.max(1f, getWidth()));
                } else if (activeMode == MODE_LEFT_BRIGHTNESS) {
                    float step = (lastY - event.getY()) / Math.max(1f, getHeight() * 0.65f);
                    lastY = event.getY();
                    listener.onVerticalBrightnessDelta(step);
                } else if (activeMode == MODE_RIGHT_VOLUME) {
                    float step = (lastY - event.getY()) / Math.max(1f, getHeight() * 0.65f);
                    lastY = event.getY();
                    listener.onVerticalVolumeDelta(step);
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (listener != null) {
                    if (activeMode == MODE_HORIZONTAL_SCRUB) {
                        listener.onHorizontalScrubEnd(
                                event.getX() - downX, Math.max(1f, getWidth()));
                    } else if (activeMode == MODE_LEFT_BRIGHTNESS || activeMode == MODE_RIGHT_VOLUME) {
                        listener.onVerticalGestureEnd();
                    }
                }
                activeMode = MODE_NONE;
                edgeIgnored = false;
                return true;

            default:
                return super.onTouchEvent(event);
        }
    }

    private final class TapGestureListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(@NonNull MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapConfirmed(@NonNull MotionEvent e) {
            if (listener != null && activeMode == MODE_NONE) {
                listener.onSingleTap();
                return true;
            }
            return false;
        }

        @Override
        public boolean onDoubleTap(@NonNull MotionEvent e) {
            if (listener == null) {
                return false;
            }
            float width = Math.max(1f, getWidth());
            float x = e.getX();
            if (x < width * 0.40f) {
                listener.onDoubleTapLeft();
            } else if (x > width * 0.60f) {
                listener.onDoubleTapRight();
            } else {
                listener.onDoubleTapCenter();
            }
            return true;
        }
    }
}
