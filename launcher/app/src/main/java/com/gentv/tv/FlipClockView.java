package com.gentv.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.text.format.DateFormat;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A flip clock in one of the FlipClockStyle designs. When a value changes, the upper half of its card falls over the
 * lower half and uncovers the new one; cards whose value stays do not move.
 *
 * FlipClockScene draws the design and its card faces ahead of time on a worker, the next minute's included, so a
 * frame only places bitmaps. Between flips the view redraws once a second at most.
 */
final class FlipClockView extends View {
    /** On entry the clock shows the minute before, holds it this long, and flips to the present one. */
    private static final long OPENING_HOLD_MS = 220, OPENING_MS = 980;

    interface Listener {
        void onClockReady();
        /** Not enough memory for the pictures. */
        void onClockFailed();
    }

    private final class Card {
        FlipClockScene.Face current, target;
        long start;
        double angle = Double.NaN;
        boolean active() { return target != null; }
        String value() { return current == null ? null : active() ? target.value : current.value; }
        void settle(FlipClockScene.Face face) { current = face; target = null; angle = Double.NaN; }
    }

    private final FlipClockStyle style;
    private final int dim;
    private final boolean chinese;
    private final Locale locale;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Card[] cards;
    private final double[] angles;
    private FlipClockScene scene;
    /** Faces of the minute to come, so that a flip starts on time. */
    private FlipClockScene.Face[] upcoming;
    private long upcomingMinute = -1;
    private long shownSecond = Long.MIN_VALUE;
    private int second;
    private String day = "";
    /** The present moment when the opening began; 0 once it is over. */
    private long openingTime, openingStart;
    private boolean running;

    private final Runnable frame = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                advance();
            } catch (OutOfMemoryError error) {
                // A card or the date could not be drawn on a TV short of memory: back to Home rather than crash.
                stop();
                listener.onClockFailed();
            }
        }

        private void advance() {
            long now = System.currentTimeMillis();
            boolean moving;
            long elapsed = android.os.SystemClock.uptimeMillis() - openingStart;
            if (openingTime != 0 && elapsed < OPENING_MS) {
                if (elapsed >= OPENING_HOLD_MS) render(openingTime / 1000 * 1000 + elapsed - OPENING_HOLD_MS, true);
                moving = true;
            } else {
                openingTime = 0;
                moving = render(now, CompatApi.animatorsEnabled());
            }
            if (moving) postOnAnimation(this);
            else {
                prepare(now / 60_000 + 1);
                postDelayed(this, 1004 - System.currentTimeMillis() % 1000);
            }
        }
    };

    FlipClockView(Context context, FlipClockStyle style, int brightness, Listener listener) {
        super(context);
        this.style = style;
        this.listener = listener;
        dim = Color.argb(Math.round(255 * FlipClockStyle.dim(brightness)), 0, 0, 0);
        locale = CompatApi.locale(getResources().getConfiguration());
        chinese = "zh".equals(locale.getLanguage());
        cards = new Card[style.cards];
        for (int i = 0; i < cards.length; i++) cards[i] = new Card();
        angles = new double[cards.length];
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    /** Runs the clock. With an opening it first flips from the minute before. */
    void start() {
        if (running || scene == null) return;
        running = true;
        if (openingTime != 0) openingStart = android.os.SystemClock.uptimeMillis();
        frame.run();
    }

    /** Holds the clock as it is; a flip in progress stays where it is while the screensaver fades out. */
    void stop() {
        running = false;
        removeCallbacks(frame);
    }

    /** Shows one moment and stays there, for comparison with the design. A flip is shown by also giving its start. */
    void freeze(long before, long time) {
        render(before, false);
        if (time > before) render(time, true);
    }

    void release() {
        stop();
        worker.shutdownNow();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0 || worker.isShutdown()) return;
        boolean opening = CompatApi.animatorsEnabled();
        long now = System.currentTimeMillis();
        worker.execute(() -> {
            try {
                FlipClockScene made = new FlipClockScene(getContext(), style, w, h);
                FlipClockScene.Face[] present = faces(made, now), before = opening ? faces(made, now - 60_000) : present;
                post(() -> ready(made, before, present, now, opening));
            } catch (OutOfMemoryError error) {
                post(() -> { if (!worker.isShutdown()) listener.onClockFailed(); });
            }
        });
    }

    private void ready(FlipClockScene made, FlipClockScene.Face[] before, FlipClockScene.Face[] present, long now, boolean opening) {
        if (made.width != getWidth() || made.height != getHeight() || worker.isShutdown()) return;
        boolean first = scene == null;
        scene = made;
        day = "";
        shownSecond = Long.MIN_VALUE;
        for (int i = 0; i < cards.length; i++) cards[i].settle(before[i]);
        upcoming = present;
        upcomingMinute = now / 60_000;
        openingTime = first && opening ? now : 0;
        try {
            render(openingTime != 0 ? now - 60_000 : now, false);
        } catch (OutOfMemoryError error) {
            worker.shutdownNow();
            listener.onClockFailed();
            return;
        }
        if (first) listener.onClockReady();
    }

    private FlipClockScene.Face[] faces(FlipClockScene from, long time) {
        String[] values = FlipClockMotion.values(calendar(time), style.cards);
        FlipClockScene.Face[] faces = new FlipClockScene.Face[values.length];
        for (int i = 0; i < values.length; i++) faces[i] = from.face(i, values[i]);
        return faces;
    }

    private static Calendar calendar(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        return calendar;
    }

    /** Draws the cards that change at a coming minute while nothing moves. */
    private void prepare(long minute) {
        if (minute == upcomingMinute || worker.isShutdown()) return;
        upcomingMinute = minute;
        upcoming = null;
        FlipClockScene from = scene;
        String[] values = FlipClockMotion.values(calendar(minute * 60_000), style.cards);
        String[] shown = new String[cards.length];
        for (int i = 0; i < shown.length; i++) shown[i] = cards[i].value();
        worker.execute(() -> {
            FlipClockScene.Face[] faces = new FlipClockScene.Face[values.length];
            try {
                for (int i = 0; i < faces.length; i++) if (!values[i].equals(shown[i])) faces[i] = from.face(i, values[i]);
            } catch (OutOfMemoryError error) {
                return;
            }
            post(() -> { if (scene == from && upcomingMinute == minute) upcoming = faces; });
        });
    }

    private FlipClockScene.Face face(int card, String value) {
        if (cards[card].current != null && cards[card].current.value.equals(value)) return cards[card].current;
        if (upcoming != null && upcoming[card] != null && upcoming[card].value.equals(value)) return upcoming[card];
        return scene.face(card, value);
    }

    /** Brings the clock to a moment. Returns whether a leaf is still falling. */
    private boolean render(long time, boolean motion) {
        long now = time / 1000;
        if (now != shownSecond) {
            Calendar calendar = calendar(time);
            second = calendar.get(Calendar.SECOND);
            describe(calendar);
            String[] values = FlipClockMotion.values(calendar, cards.length);
            boolean jump = !motion || shownSecond == Long.MIN_VALUE || Math.abs(now - shownSecond) > 65;
            for (int i = 0; i < cards.length; i++) {
                Card card = cards[i];
                if (jump) card.settle(face(i, values[i]));
                else if (!values[i].equals(card.value())) {
                    if (card.active()) card.settle(card.target);
                    card.target = face(i, values[i]);
                    card.start = now * 1000 + FlipClockMotion.delay(i, cards.length);
                }
            }
            shownSecond = now;
            invalidate();
        }
        boolean moving = false;
        for (Card card : cards) {
            if (!card.active()) continue;
            double progress = FlipClockMotion.progress(time, card.start);
            if (progress >= 1) card.settle(card.target);
            else { card.angle = FlipClockMotion.angle(progress); moving = true; }
            invalidate();
        }
        return moving;
    }

    private void describe(Calendar now) {
        String today = now.get(Calendar.YEAR) + "/" + now.get(Calendar.DAY_OF_YEAR);
        Date time = now.getTime();
        if (!today.equals(day)) {
            day = today;
            scene.setDate(date(now), weekday(now));
        }
        if (now.get(Calendar.SECOND) == 0 || getContentDescription() == null) {
            setContentDescription(DateFormat.getTimeFormat(getContext()).format(time) + "\n" + date(now) + " " + weekday(now));
        }
    }

    private String date(Calendar now) {
        if (chinese) return (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日";
        return new SimpleDateFormat("d MMM", locale).format(now.getTime());
    }

    private String weekday(Calendar now) {
        if (chinese) return "星期" + "日一二三四五六".charAt(now.get(Calendar.DAY_OF_WEEK) - 1);
        return new SimpleDateFormat("EEEE", locale).format(now.getTime());
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (scene == null) return;
        scene.drawStill(canvas);
        for (int i = 0; i < cards.length; i++) {
            Card card = cards[i];
            angles[i] = card.active() ? card.angle : Double.NaN;
            if (card.active()) scene.drawFlip(canvas, i, card.current, card.target, card.angle);
            else scene.drawCard(canvas, i, card.current);
        }
        scene.drawFront(canvas, second, angles);
        if (dim != 0) canvas.drawColor(dim);
    }
}
