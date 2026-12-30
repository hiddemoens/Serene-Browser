package org.serene.android;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

enum GestureTutorial {
    SPACES("Switch Spaces", "Swipe sideways over your tabs. Swipe left past the last Space for Private browsing.",
            174, 76, 115, 76),
    HIDE_PILL("Hide the address pill", "Flick the address pill toward the nearest screen edge. Scrolling keeps it visible.",
            150, 118, 150, 140),
    PILL("Bring back the address pill", "Swipe vertically more than two-thirds of the page height within one second. Up and down both count if you keep your finger on the screen.",
            150, 100, 150, 45),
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

    boolean available(boolean tablet) {
        return tablet ? this != PILL && this != HIDE_PILL : !isTabletOnly();
    }

    private boolean isTabletOnly() {
        return switch (this) {
            case FLOAT, DOCK, HIDE, REVEAL, SIDEBAR_WIDTH -> true;
            default -> false;
        };
    }

    static final class Playback {
        static final int MOTION_MS = 2200;
        private final ValueAnimator clock = ValueAnimator.ofFloat(0, 1);
        private final java.util.ArrayList<Sketch> cards = new java.util.ArrayList<>();
        private final Rect visible = new Rect();

        Playback() {
            clock.setDuration(MOTION_MS + 800);
            clock.setRepeatCount(ValueAnimator.INFINITE);
            clock.setInterpolator(new android.view.animation.LinearInterpolator());
            clock.addUpdateListener(frame -> {
                float time = Math.min(1f, frame.getAnimatedFraction() * frame.getDuration() / MOTION_MS);
                for (int i = 0; i < cards.size(); i++) {
                    Sketch card = cards.get(i);
                    if (card.time != time && card.getLocalVisibleRect(visible)) {
                        card.time = time;
                        card.invalidate();
                    }
                }
            });
        }

        void setVisible(Sketch card, boolean visible) {
            if (visible && ValueAnimator.areAnimatorsEnabled()) {
                if (!cards.contains(card)) cards.add(card);
                if (!clock.isStarted()) clock.start();
            } else if (cards.remove(card) && cards.isEmpty()) {
                clock.cancel();
            }
        }
    }

    static final class Sketch extends View {
        private final Playback playback;
        private final GestureTutorial lesson;
        private final boolean tablet;
        private final boolean topBar;
        private final PageToolbar.RevealFrame pill = new PageToolbar.RevealFrame();
        private final RectF sidebarFrame = new RectF();
        private final RectF pillFrame = new RectF();
        private final float startX, startY, endX, endY;
        private final int ink;
        private final int accent;
        private final int panel;
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Path hand;
        private final Path filled = new Path();
        private final PathMeasure measure = new PathMeasure();
        private float time;

        Sketch(Context context, Playback playback, GestureTutorial lesson, boolean tablet, boolean topBar, int ink, int accent, int panel) {
            super(context);
            this.playback = playback;
            this.lesson = lesson;
            this.tablet = tablet;
            this.topBar = topBar;
            float offset = tablet ? switch (lesson) {
                case SPACES, TABS, EDIT_TAB, ADD_ESSENTIAL -> -79;
                case REFRESH -> 38;
                default -> 0;
            } : 0;
            startX = tablet && lesson == RESIZE ? 189 : lesson.startX + offset;
            startY = lesson == HIDE_PILL && topBar ? 28 : lesson.startY;
            endX = tablet && lesson == RESIZE ? 220 : lesson.endX + offset;
            endY = switch (lesson) {
                case HIDE_PILL -> topBar ? 6 : lesson.endY;
                case EDIT_TAB -> this.topBar ? 27 : lesson.endY;
                case RESIZE -> tablet ? startY : lesson.endY;
                default -> lesson.endY;
            };
            this.ink = ink;
            this.accent = accent;
            this.panel = panel;
            hand = handOutline(isSidebar());
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeJoin(Paint.Join.ROUND);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            playback.setVisible(this, visible);
        }

        @Override protected void onDetachedFromWindow() {
            playback.setVisible(this, false);
            super.onDetachedFromWindow();
        }

        private boolean needsHold() {
            return lesson == TABS || lesson == EDIT_TAB || lesson == ADD_ESSENTIAL;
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

            boolean hold = needsHold();
            float begin = hold ? .31f : .16f;
            float progress = Jelly.smooth((time - begin) / (.74f - begin));
            boolean returning = lesson == PILL && time >= .34f;
            if (lesson == HIDE_PILL) {
                progress = Jelly.smooth((time - .22f) / .20f);
            } else if (lesson == PILL) {
                // Both strokes count as one touch. Two 440 ms legs fit the one-second window.
                progress = Jelly.smooth((time - (returning ? .34f : .14f)) / .20f);
            }
            float x = mix(startX, endX, progress);
            float y = mix(startY, endY, returning ? 1 - progress : progress);
            outline(canvas, tablet ? 31 : 101, 12, tablet ? 267 : 199, 134, 11, ink);
            if (lesson.isTabletOnly()) drawSidebar(canvas, progress);
            else drawContent(canvas, progress, x, y);

            // Leave the destination unobstructed when the hand lifts.
            float liftAt = switch (lesson) {
                case PILL -> .54f;
                case HIDE_PILL -> .42f;
                default -> .75f;
            };
            if (time < liftAt) {
                float angle = (float) Math.atan2(endY - startY, endX - startX);
                canvas.save();
                canvas.translate(startX, returning ? endY : startY);
                canvas.rotate((float) Math.toDegrees(angle) + (returning ? 180 : 0));
                float distance = (float) Math.hypot(endX - startX, endY - startY);
                pen.setColor(accent);
                pen.setAlpha(Math.round(210 * (1 - Jelly.smooth((progress - .68f) / .32f))));
                pen.setStrokeWidth(1.7f);
                for (float mark = 9; mark < distance - 7; mark += 8) {
                    if (mark > distance * progress + 6) canvas.drawLine(mark, 0, mark + 2.5f, 0, pen);
                }
                canvas.drawLine(distance - 6, -5, distance, 0, pen);
                canvas.drawLine(distance - 6, 5, distance, 0, pen);
                canvas.restore();
            }

            if (time < liftAt + .11f) {
                float press = Jelly.smooth(time / .12f);
                float release = Jelly.smooth((time - liftAt) / .11f);
                canvas.save();
                canvas.translate(x, y - 5 * release);
                float size = 1.12f - .12f * press + .1f * release;
                canvas.scale(size, size);
                // Approach More from the side so the hand clears the bottom controls.
                if (lesson == EDIT_TAB && !topBar) canvas.rotate(-70 * progress);
                if (lesson == PILL) canvas.rotate(-48);
                if (lesson == HIDE_PILL) canvas.rotate(topBar ? -40 : -112);
                // Keep the hand readable over moving rows and the direction guide.
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(panel);
                pen.setAlpha(Math.round(205 * (1 - release)));
                canvas.save();
                canvas.scale(1, .84f);
                canvas.drawPath(hand, pen);
                canvas.restore();
                pen.setStyle(Paint.Style.STROKE);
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

        private void drawPill(Canvas canvas, float fingerY) {
            canvas.save();
            canvas.clipRect(102, 13, 198, 133);
            float shift = lesson == HIDE_PILL ? 0 : fingerY - startY;
            for (int i = 0; i < 5; i++) {
                float top = 36 + i * 44 + shift;
                outline(canvas, 110, top, 190, top + 20, 4, ink);
                outline(canvas, 110, top + 25, 167, top + 31, 3, ink);
            }
            // Halfway back, travel reaches 82.5 units, just over two-thirds of the 122-unit page.
            float phase = lesson == HIDE_PILL ? 1 - (time - .31f) * Playback.MOTION_MS / 440
                    : (time - .44f) * Playback.MOTION_MS / 470;
            float t = Math.max(0, Math.min(1, phase));
            pill.update(t, topBar ? -1 : 1);
            float center = topBar ? mix(5, 28, pill.lift) : mix(141, 118, pill.lift);
            float radius = 7 * pill.height;
            float half = mix(radius, 38, pill.width);
            pillFrame.set(150 - half, center - radius, 150 + half, center + radius);
            path.rewind();
            if (pill.neck != 0) PageToolbar.traceEdgePull(path, pillFrame, topBar ? 12 : 134, pill.neck);
            if (path.isEmpty()) path.addRoundRect(pillFrame, radius, radius, Path.Direction.CW);
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(panel);
            canvas.drawPath(path, pen);
            pen.setStyle(Paint.Style.STROKE);
            pen.setColor(accent);
            canvas.drawPath(path, pen);
            pen.setAlpha(Math.round(255 * pill.alpha));
            canvas.drawCircle(121, center - 1, 2.2f, pen);
            canvas.drawLine(123, center + 1, 125, center + 3, pen);
            canvas.drawLine(131, center, 158, center, pen);
            for (int dot = 0; dot < 3; dot++) canvas.drawCircle(172 + 4 * dot, center, .65f, pen);
            canvas.restore();
        }

        private void drawContent(Canvas canvas, float progress, float x, float y) {
            float tabsLeft = tablet ? 37 : 116;
            float pageLeft = tablet ? 120 : 109;
            float pageRight = tablet ? 257 : 191;
            if (tablet) {
                pen.setColor(ink);
                canvas.drawLine(113, 13, 113, 133, pen);
                if (lesson != ADD_ESSENTIAL && lesson != REFRESH && lesson != EDIT_TAB) {
                    drawSidebarBar(canvas, 40, 104, 12, 134, ink);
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
                case HIDE_PILL, PILL -> drawPill(canvas, y);
                case SPACES -> {
                    canvas.save();
                    canvas.clipRect(tabsLeft - 3, 34, tabsLeft + 76, 113);
                    drawRows(canvas, tabsLeft - 84 * progress, 39, 68, ink);
                    drawRows(canvas, tabsLeft + 84 - 84 * progress, 39, 68, accent);
                    canvas.restore();
                    canvas.save();
                    if (tablet && !topBar) canvas.translate(0, -14);
                    float firstDot = tabsLeft + 25;
                    pen.setColor(ink);
                    canvas.drawCircle(firstDot, 121, 2, pen);
                    canvas.drawCircle(firstDot + 18, 121, 2, pen);
                    pen.setColor(accent);
                    float stretch = (float) Math.sin(progress * Math.PI);
                    float center = mix(firstDot, firstDot + 18, progress);
                    canvas.drawOval(center - 3 - 4 * stretch, 118 + stretch, center + 3 + 4 * stretch, 124 - stretch, pen);
                    canvas.restore();
                }
                case REFRESH -> {
                    float offset = (topBar && !tablet ? 9 : 0) + 13 * progress * (1 - Jelly.settle(Jelly.smooth((time - .75f) / .22f)));
                    outline(canvas, pageLeft + 5, 29 + offset, pageRight - 13, 52 + offset, 4, ink);
                    outline(canvas, pageLeft + 5, 59 + offset, pageRight - 23, 70 + offset, 3, ink);
                    if (tablet) drawSidebarBar(canvas, 40, 104, 12, 134, ink);
                    else if (topBar) outline(canvas, 112, 17, 188, 31, 7, ink);
                    else outline(canvas, 112, 110, 188, 124, 7, ink);
                    measure.setPath(path, true);
                    filled.rewind();
                    float fill = Math.min(1, progress / .89f);
                    measure.getSegment(0, measure.getLength() * fill, filled, true);
                    pen.setColor(accent);
                    pen.setAlpha(Math.round(255 * (1 - Jelly.smooth((time - .86f) / .13f))));
                    pen.setStrokeWidth(2 + .9f * Jelly.smooth((progress - .89f) / .11f));
                    canvas.drawPath(filled, pen);
                }
                case TABS -> {
                    float right = tabsLeft + 68;
                    float first = 65 - 22 * Jelly.smooth((progress - .08f) / .34f);
                    float second = 87 - 22 * Jelly.smooth((progress - .54f) / .34f);
                    outline(canvas, tabsLeft, first, right, first + 15, 4, ink);
                    outline(canvas, tabsLeft, second, right, second + 15, 4, ink);
                    float lift = Jelly.smooth((time - .22f) / .09f)
                            * (1 - Jelly.settle(Jelly.smooth((time - .75f) / .2f)));
                    float top = y - 11 + 2 * progress - lift * 3;
                    pen.setStyle(Paint.Style.FILL);
                    pen.setColor(panel);
                    canvas.drawRoundRect(tabsLeft - lift, top, right + lift, top + 15, 4, 4, pen);
                    pen.setStyle(Paint.Style.STROKE);
                    outline(canvas, tabsLeft - lift, top, right + lift, top + 15, 4, accent);
                    canvas.drawCircle(tabsLeft + 8, top + 7.5f, 2, pen);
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
            float morph = Jelly.settle(Jelly.smooth((time - .78f) / .21f));
            // Space heading is the drop target, not the empty grid underneath it.
            pen.setColor(y <= 54 ? accent : ink);
            pen.setStrokeWidth(2);
            canvas.drawCircle(left + 5, 43, 3, pen);
            canvas.drawLine(left + 12, 43, left + 36, 43, pen);
            float centerX = mix(x, left + 13, morph);
            float centerY = mix(y, 65, morph);
            float halfWidth = mix(34, 10, morph);
            float halfHeight = mix(7, 10, morph);
            float searchTop = topBar ? 20 : 113;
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
            if (progress == 0 || time >= .8f) outline(canvas, left, 47, left + 68, 61, 4, progress == 0 ? accent : ink);
            outline(canvas, left, 68, left + 68, 82, 4, ink);

            if (time >= .8f) {
                if (tablet) drawSidebarBar(canvas, 40, 104, 12, 134, ink);
                float menuLeft = tablet ? 129 : left - 3;
                float menuRight = tablet ? 247 : left + 71;
                float open = Jelly.settle((time - .8f) / .2f);
                canvas.save();
                canvas.scale(open, open, (menuLeft + menuRight) / 2, 127);
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(panel);
                canvas.drawRoundRect(menuLeft, 59, menuRight, 127, 6, 6, pen);
                pen.setStyle(Paint.Style.STROKE);
                outline(canvas, menuLeft, 59, menuRight, 127, 6, accent);
                drawRows(canvas, menuLeft + 7, 67, menuRight - menuLeft - 14, accent);
                canvas.restore();
                return;
            }

            float split = Jelly.smooth((time - .30f) / .17f);
            canvas.save();
            if (topBar) canvas.translate(0, -89);
            if (split == 0) {
                outline(canvas, left, 109, left + 68, 123, 7, ink);
            } else if (split < .8f) {
                // Pinch the two seams before the buttons spring apart.
                float pinch = 6.8f * split / .8f;
                path.rewind();
                path.moveTo(left + 7, 109);
                for (int side = 1; side >= -1; side -= 2) {
                    float edge = 116 - side * 7;
                    for (int i = 0; i < 2; i++) {
                        float seam = left + 34 + side * (i == 0 ? -11 : 11);
                        path.lineTo(seam - side * 7, edge);
                        path.cubicTo(seam - side * 3, edge, seam - side * 2, edge + side * pinch,
                                seam, edge + side * pinch);
                        path.cubicTo(seam + side * 2, edge + side * pinch, seam + side * 3, edge,
                                seam + side * 7, edge);
                    }
                    float cap = left + 34 + side * 27;
                    path.arcTo(cap - 7, 109, cap + 7, 123, -side * 90, 180, false);
                }
                path.close();
                pen.setColor(ink);
                canvas.drawPath(path, pen);
            } else {
                float bounce = Jelly.settle(Math.min(1, (time - .425f) / .18f));
                float radius = 7 + 4 * (bounce - 1);
                for (int action = 0; action < 3; action++) {
                    float center = left + 34 + (action - 1) * (22 + bounce);
                    float half = 11.5f - split;
                    outline(canvas, center - half, 116 - radius, center + half, 116 + radius,
                            2 + 5 * split, action == 2 ? accent : ink);
                }
                pen.setColor(accent);
                for (int dot = 0; dot < 3; dot++) canvas.drawCircle(left + 52 + dot * 4, 116, .8f, pen);
            }
            canvas.restore();
            if (progress > 0) {
                float width = mix(33, 10, Jelly.smooth(progress));
                outline(canvas, x - width, y - 7, x + width, y + 7, 4, accent);
            }
        }

        private void drawSidebarBar(Canvas canvas, float left, float right, float top, float bottom, int color) {
            float y = topBar ? top + 8 : bottom - 20;
            outline(canvas, left, y, right, y + 12, 6, color);
        }

        private void drawSidebar(Canvas canvas, float progress) {
            if (lesson == SIDEBAR_WIDTH) {
                float edge = mix(startX, endX, progress);
                drawSidebarBar(canvas, 40, edge - 9, 12, 134, ink);
                drawRows(canvas, 40, 42, edge - 49, ink);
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
            float left = mix(39, 31, docked);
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
            if (lesson == HIDE || lesson == REVEAL) {
                // Commit the last part of the swipe as the fingers lift.
                float release = Jelly.settle(Jelly.smooth((time - .74f) / .26f));
                float motion = .82f * progress + .18f * release;
                drawLiquidSidebar(canvas, lesson == HIDE ? 1 - motion : motion);
            } else {
                pen.setStyle(Paint.Style.FILL);
                pen.setColor(panel);
                float radius = mix(8, 2, docked);
                canvas.drawRoundRect(left, top, right, bottom, radius, radius, pen);
                pen.setStyle(Paint.Style.STROKE);
                outline(canvas, left, top, right, bottom, radius, accent);
                drawSidebarBar(canvas, left + 9, right - 9, top, bottom, accent);
                drawRows(canvas, left + 9, top + (topBar ? 28 : 12), 62, accent);
            }
            canvas.restore();
        }

        private void drawLiquidSidebar(Canvas canvas, float visible) {
            if (visible <= 0) return;
            float t = Math.min(1, visible);
            float diameter = 16;
            float left = 39 + Jelly.sidebarOffset(t, 8, diameter);
            canvas.translate(left, 28);
            canvas.scale(1 + .35f * (visible - t), 1);
            float center = startY - 28;
            float radius = Jelly.sidebarBounds(sidebarFrame, 80, 98, center, t, diameter, 8);
            Jelly.traceSidebar(path, sidebarFrame, radius, center, diameter, 30 - left, t);
            // Merge the overlapping contours before stroking the tutorial silhouette.
            path.op(path, Path.Op.UNION);
            pen.setStyle(Paint.Style.FILL);
            pen.setColor(panel);
            canvas.drawPath(path, pen);
            pen.setStyle(Paint.Style.STROKE);
            pen.setColor(accent);
            canvas.drawPath(path, pen);
            int alpha = Math.round(255 * Jelly.sidebarContentAlpha(t));
            if (alpha == 0) return;
            canvas.clipPath(path);
            int color = Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent));
            drawSidebarBar(canvas, 9, 71, 0, 98, color);
            drawRows(canvas, 9, topBar ? 28 : 12, 62, color);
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
