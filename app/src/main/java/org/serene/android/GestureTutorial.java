package org.serene.android;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

enum GestureTutorial {
    SPACES("Switch Spaces", "Swipe sideways over your tabs. Swipe left past the last Space for Private browsing.",
            174, 76, 115, 76),
    REFRESH("Refresh a webpage", "At the top of a webpage, pull down until the address outline fills, then release.",
            151, 44, 151, 94),
    TABS("Move a tab", "Touch and hold a tab until it lifts, then drag it to its new spot.",
            147, 54, 147, 96),
    EDIT_TAB("Edit a tab", "Touch and hold a tab or Essential, then drop it on More to edit it.",
            147, 54, 174, 116),
    ADD_ESSENTIAL("Add an Essential", "Touch and hold a tab, then drop it on the Space name above your tabs.",
            147, 97, 147, 43),
    FLOAT("Float the sidebar", "Swipe down with two fingers inside the docked sidebar.",
            81, 46, 81, 93),
    DOCK("Dock the sidebar", "Swipe up with two fingers inside the floating sidebar.",
            86, 93, 86, 46),
    HIDE("Hide the sidebar", "Swipe left with two fingers inside the floating sidebar.",
            100, 79, 45, 79),
    REVEAL("Reveal the sidebar", "Start both fingers near the left edge of the page and swipe right.",
            53, 79, 111, 79),
    SIDEBAR_WIDTH("Resize the sidebar", "Drag the edge facing the page with one finger, docked or floating.",
            111, 73, 143, 73),
    RESIZE("Resize Split View", "Drag the divider handle between the two pages.",
            150, 73, 150, 96);

    final String title;
    final String instruction;
    private final float startX, startY, endX, endY;

    GestureTutorial(String title, String instruction, float startX, float startY, float endX, float endY) {
        this.title = title;
        this.instruction = instruction;
        this.startX = startX;
        this.startY = startY;
        this.endX = endX;
        this.endY = endY;
    }

    boolean isTabletOnly() {
        return switch (this) {
            case FLOAT, DOCK, HIDE, REVEAL, SIDEBAR_WIDTH -> true;
            default -> false;
        };
    }

    static final class Sketch extends View {
        private final GestureTutorial lesson;
        private final boolean tablet;
        private final float startX, startY, endX, endY;
        private final int ink;
        private final int accent;
        private final int panel;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path hand;
        private ValueAnimator animator;
        private float time;

        Sketch(Context context, GestureTutorial lesson, boolean tablet, int ink, int accent, int panel) {
            super(context);
            this.lesson = lesson;
            this.tablet = tablet;
            float offset = tablet ? switch (lesson) {
                case SPACES, TABS, EDIT_TAB, ADD_ESSENTIAL -> -79;
                case REFRESH -> 38;
                default -> 0;
            } : 0;
            startX = tablet && lesson == RESIZE ? 189 : lesson.startX + offset;
            startY = lesson.startY;
            endX = tablet && lesson == RESIZE ? 220 : lesson.endX + offset;
            endY = tablet && lesson == RESIZE ? startY : lesson.endY;
            this.ink = ink;
            this.accent = accent;
            this.panel = panel;
            hand = handOutline(isSidebar());
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void replay(Runnable finished) {
            if (animator != null) animator.cancel();
            if (!ValueAnimator.areAnimatorsEnabled()) {
                time = 1;
                invalidate();
                finished.run();
                return;
            }
            animator = ValueAnimator.ofFloat(0, 1);
            animator.setDuration(2200);
            animator.setInterpolator(new android.view.animation.LinearInterpolator());
            animator.addUpdateListener(value -> {
                time = (float) value.getAnimatedValue();
                invalidate();
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator animation) {
                    animator = null;
                    finished.run();
                }
            });
            animator.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            super.onDetachedFromWindow();
        }

        private boolean isSidebar() {
            return switch (lesson) {
                case FLOAT, DOCK, HIDE, REVEAL -> true;
                default -> false;
            };
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float scale = Math.min(getWidth() / 300f, getHeight() / 154f);
            canvas.save();
            canvas.translate((getWidth() - 300 * scale) / 2, (getHeight() - 154 * scale) / 2);
            canvas.scale(scale, scale);

            boolean hold = lesson == TABS || lesson == EDIT_TAB || lesson == ADD_ESSENTIAL;
            float begin = hold ? .31f : .16f;
            float progress = Jelly.smooth((time - begin) / (.74f - begin));
            float x = mix(startX, endX, progress);
            float y = mix(startY, endY, progress);
            outline(canvas, tablet ? 31 : 101, 12, tablet ? 267 : 199, 134, 11, ink);
            if (lesson.isTabletOnly()) drawSidebar(canvas, progress);
            else drawContent(canvas, progress, x, y);

            if (time < .8f) {
                float angle = (float) Math.atan2(endY - startY, endX - startX);
                canvas.save();
                canvas.translate(startX, startY);
                canvas.rotate((float) Math.toDegrees(angle));
                float distance = (float) Math.hypot(endX - startX, endY - startY);
                pen.setColor(accent);
                pen.setAlpha(Math.round(210 * (1 - Jelly.smooth((time - .65f) / .15f))));
                pen.setStrokeWidth(1.7f);
                for (float mark = 9; mark < distance - 7; mark += 8) {
                    canvas.drawLine(mark, 0, mark + 2.5f, 0, pen);
                }
                canvas.drawLine(distance - 6, -5, distance, 0, pen);
                canvas.drawLine(distance - 6, 5, distance, 0, pen);
                canvas.restore();
            }

            if (time < .86f) {
                float press = Jelly.smooth(time / .12f);
                float release = Jelly.smooth((time - .75f) / .11f);
                canvas.save();
                canvas.translate(x, y - 5 * release);
                float size = 1.12f - .12f * press + .1f * release;
                canvas.scale(size, size);
                pen.setColor(accent);
                pen.setAlpha(Math.round(255 * (1 - release)));
                if (hold && time < begin) {
                    pen.setStrokeWidth(1.5f);
                    canvas.drawArc(-9, -9, 9, 9, -90, 360 * time / begin, false, pen);
                }
                pen.setStrokeWidth(2);
                canvas.drawCircle(0, 0, 5, pen);
                if (isSidebar()) canvas.drawCircle(12, 3, 5, pen);
                canvas.scale(1, .84f);
                canvas.drawPath(hand, pen);
                canvas.restore();
            }
            canvas.restore();
        }

        private void drawContent(Canvas canvas, float progress, float x, float y) {
            float tabsLeft = tablet ? 37 : 116;
            float pageLeft = tablet ? 120 : 109;
            float pageRight = tablet ? 257 : 191;
            if (tablet) {
                pen.setColor(ink);
                canvas.drawLine(113, 13, 113, 133, pen);
                if (lesson != ADD_ESSENTIAL) {
                    outline(canvas, 40, 20, 104, 32, 6, lesson == REFRESH && progress > .7f ? accent : ink);
                }
                if (lesson == REFRESH || lesson == RESIZE) drawRows(canvas, 40, 46, 64, ink);
                if (lesson != RESIZE) outline(canvas, pageLeft, 21, pageRight, 123, 5, ink);
            }
            if (tablet && switch (lesson) {
                case SPACES, TABS, EDIT_TAB, ADD_ESSENTIAL -> true;
                default -> false;
            }) {
                outline(canvas, 131, 41, 246, 64, 4, ink);
                outline(canvas, 131, 73, 216, 84, 3, ink);
            }
            switch (lesson) {
                case SPACES -> {
                    canvas.save();
                    canvas.clipRect(tabsLeft - 3, 34, tabsLeft + 76, 113);
                    drawRows(canvas, tabsLeft - 84 * progress, 39, 68, ink);
                    drawRows(canvas, tabsLeft + 84 - 84 * progress, 39, 68, accent);
                    canvas.restore();
                    float firstDot = tabsLeft + 25;
                    pen.setColor(ink);
                    canvas.drawCircle(firstDot + 18, 121, 2, pen);
                    pen.setColor(accent);
                    canvas.drawCircle(mix(firstDot, firstDot + 18, progress), 121, 3, pen);
                }
                case REFRESH -> {
                    float offset = 13 * progress * (1 - Jelly.settle(Jelly.smooth((time - .75f) / .22f)));
                    outline(canvas, pageLeft + 5, 29 + offset, pageRight - 13, 52 + offset, 4, ink);
                    outline(canvas, pageLeft + 5, 59 + offset, pageRight - 23, 70 + offset, 3, ink);
                    if (!tablet) outline(canvas, 112, 110, 188, 124, 7, progress > .7f ? accent : ink);
                }
                case TABS -> {
                    float right = tabsLeft + 68;
                    outline(canvas, tabsLeft, 65 - 22 * progress, right, 80 - 22 * progress, 4, ink);
                    outline(canvas, tabsLeft, 87 - 22 * progress, right, 102 - 22 * progress, 4, ink);
                    outline(canvas, tabsLeft, y - 11, right, y + 4, 4, accent);
                }
                case EDIT_TAB -> drawEditGesture(canvas, tabsLeft, x, y, progress);
                case ADD_ESSENTIAL -> drawAddEssential(canvas, tabsLeft, x, y);
                case RESIZE -> {
                    if (tablet) {
                        outline(canvas, pageLeft, 23, x - 5, 123, 5, ink);
                        outline(canvas, x + 5, 23, pageRight, 123, 5, ink);
                        outline(canvas, x - 2, 62, x + 2, 87, 2, accent);
                    } else {
                        outline(canvas, pageLeft, 22, pageRight, y - 5, 5, ink);
                        outline(canvas, pageLeft, y + 5, pageRight, 124, 5, ink);
                        outline(canvas, 138, y - 2, 162, y + 2, 2, accent);
                    }
                }
            }
        }

        private void drawAddEssential(Canvas canvas, float left, float x, float y) {
            float morph = Jelly.smooth((time - .8f) / .16f);
            float centerX = mix(x, left + 13, morph);
            float centerY = mix(y, 65, morph);
            float halfWidth = mix(34, 10, morph);
            float halfHeight = mix(7, 10, morph);
            float searchTop = tablet ? 20 : 113;
            float searchLeft = left + 3;
            outline(canvas, searchLeft, searchTop, left + 67, searchTop + 12, 6, ink);
            canvas.drawCircle(searchLeft + 7, searchTop + 5.5f, 2, pen);
            canvas.drawLine(searchLeft + 8.5f, searchTop + 7, searchLeft + 10, searchTop + 8.5f, pen);

            outline(canvas, centerX - halfWidth, centerY - halfHeight,
                    centerX + halfWidth, centerY + halfHeight, mix(4, 5, morph), accent);
            float iconX = mix(x - 24, left + 13, morph);
            canvas.drawCircle(iconX, centerY, 2.7f, pen);
            if (morph < 1) {
                pen.setAlpha((int) (255 * (1 - morph)));
                canvas.drawLine(iconX + 7, centerY, centerX + halfWidth - 8, centerY, pen);
                pen.setColor(accent);
            }
        }

        private void drawEditGesture(Canvas canvas, float left, float x, float y, float progress) {
            outline(canvas, left, 47, left + 68, 61, 4, progress == 0 ? accent : ink);
            outline(canvas, left, 68, left + 68, 82, 4, ink);

            if (time >= .86f) {
                float menuLeft = tablet ? 129 : left - 3;
                float menuRight = tablet ? 247 : left + 71;
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(panel);
                canvas.drawRoundRect(menuLeft, 59, menuRight, 127, 6, 6, pen);
                pen.setStyle(Paint.Style.STROKE);
                outline(canvas, menuLeft, 59, menuRight, 127, 6, accent);
                drawRows(canvas, menuLeft + 7, 67, menuRight - menuLeft - 14, accent);
                return;
            }

            canvas.save();
            float rise = Jelly.smooth((time - .19f) / .15f);
            canvas.scale(tablet ? rise : 1, rise, left + 34, 125);
            float split = Jelly.smooth((time - .31f) / .14f);
            canvas.clipRect(left, 105, left + 68, 127);
            for (int action = 0; action < 3; action++) {
                float start = left + 23 + (action - 1) * 23 * split;
                outline(canvas, start, 107, start + 21, 125, 4, action == 2 ? accent : ink);
            }
            pen.setColor(accent);
            for (int dot = 0; dot < 3; dot++) canvas.drawCircle(left + 29 + 23 * split + dot * 4, 116, .8f, pen);
            canvas.restore();
            if (progress > 0) {
                outline(canvas, x - 23, y - 8, x + 23, y + 8, 4, accent);
            }
        }

        private void drawSidebar(Canvas canvas, float progress) {
            if (lesson == SIDEBAR_WIDTH) {
                float edge = mix(startX, endX, progress);
                drawRows(canvas, 40, 26, edge - 49, ink);
                outline(canvas, edge + 4, 15, 264, 131, 6, ink);
                drawRows(canvas, edge + 14, 30, 238 - edge, ink);
                pen.setColor(accent);
                canvas.drawLine(edge, 14, edge, 132, pen);
                return;
            }
            float docked = switch (lesson) {
                case FLOAT -> 1 - progress;
                case DOCK -> progress;
                default -> 0;
            };
            float visible = switch (lesson) {
                case HIDE -> 1 - progress;
                case REVEAL -> progress;
                default -> 1;
            };
            float left = mix(-49, mix(39, 31, docked), visible);
            float top = mix(28, 12, docked);
            float bottom = mix(126, 134, docked);
            float right = left + 80;
            // Live gestures transform the sidebar. The page reflows after the swipe settles.
            float reflow = Jelly.smooth((time - .74f) / .19f);
            float pageLeft = switch (lesson) {
                case FLOAT -> mix(119, 42, reflow);
                case DOCK -> mix(42, 119, reflow);
                default -> 42;
            };
            outline(canvas, pageLeft, 23, 255, 123, 5, ink);
            outline(canvas, Math.max(129, pageLeft + 11), 37, 241, 61, 4, ink);
            outline(canvas, Math.max(129, pageLeft + 11), 70, 223, 81, 3, ink);

            canvas.save();
            canvas.clipRect(31, 12, 266, 134);
            if (visible > 0) {
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(panel);
                float radius = mix(8, 2, docked);
                canvas.drawRoundRect(left, top, right, bottom, radius, radius, pen);
                pen.setStyle(Paint.Style.STROKE);
                outline(canvas, left, top, right, bottom, radius, accent);
                drawRows(canvas, left + 9, top + 14, 62, accent);
            }
            canvas.restore();
        }

        private void drawRows(Canvas canvas, float left, float top, float width, int color) {
            for (int row = 0; row < 3; row++) {
                float y = top + row * 19;
                outline(canvas, left + (row == 1 ? 1 : 0), y, left + width - row * 3, y + 13, 4, color);
            }
        }

        private void outline(Canvas canvas, float left, float top, float right, float bottom,
                             float radius, int color) {
            pen.setColor(color);
            pen.setStrokeWidth(1.6f);
            path.rewind();
            path.moveTo(left + radius, top + .8f);
            path.quadTo(left, top - 1, left, top + radius);
            path.lineTo(left + .6f, bottom - radius);
            path.quadTo(left, bottom, left + radius, bottom);
            path.lineTo(right - radius, bottom - .5f);
            path.quadTo(right, bottom + 1, right, bottom - radius);
            path.lineTo(right - .6f, top + radius);
            path.quadTo(right, top, right - radius, top);
            path.close();
            canvas.drawPath(path, pen);
        }

        private static Path handOutline(boolean twoFingers) {
            Path hand = new Path();
            hand.moveTo(6, 64);
            hand.cubicTo(5, 54, -5, 47, -12, 35);
            hand.cubicTo(-17, 26, -11, 23, -6, 28);
            hand.lineTo(-1, 34);
            hand.lineTo(-4, 9);
            hand.quadTo(-4, 3, 0, 3);
            hand.quadTo(4, 3, 5, 10);
            hand.lineTo(9, 29);
            if (twoFingers) {
                hand.lineTo(8, 11);
                hand.quadTo(8, 6, 12, 6);
                hand.quadTo(16, 5, 17, 12);
            }
            hand.lineTo(19, 30);
            hand.quadTo(24, 25, 28, 33);
            hand.quadTo(35, 29, 38, 40);
            hand.cubicTo(41, 50, 37, 55, 37, 64);
            return hand;
        }

        private static float mix(float from, float to, float progress) {
            return from + (to - from) * progress;
        }
    }
}
