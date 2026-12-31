package io.github.artcraftandroid.pdfcraft.scanner;

import io.github.artcraftandroid.pdfcraft.R;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/**
 * Markup's colour sheet (#857): the app's 18 swatches, recent colours, a hue and
 * saturation-brightness picker, and the eyedropper. Built from Views, as the scanner's screens
 * are, over the colours MarkupColours takes from the viewer.
 */
final class MarkupColourSheet {
    interface Picked { void colour(int argb); }

    private MarkupColourSheet() {}

    static void show(Context a, SharedPreferences prefs, int current, Picked picked, Runnable dropper) {
        float density = a.getResources().getDisplayMetrics().density;
        final int[] chosen = {current | 0xff000000};
        LinearLayout panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(20 * density);
        panel.setPadding(pad, pad / 2, pad, 0);

        View preview = new View(a);
        GradientDrawable previewShape = new GradientDrawable();
        previewShape.setCornerRadius(8 * density);
        preview.setBackground(previewShape);
        panel.addView(preview, new LinearLayout.LayoutParams(-1, Math.round(28 * density)));

        HsvPicker hsv = new HsvPicker(a);
        Runnable[] refresh = new Runnable[1];
        GridLayout grid = new GridLayout(a);
        grid.setColumnCount(6);
        LinearLayout recent = new LinearLayout(a);
        refresh[0] = () -> {
            previewShape.setColor(chosen[0]);
            previewShape.setStroke(Math.round(density), 0x55888888);
            preview.setContentDescription(MarkupColours.nameOf(a, chosen[0]));
            ring(grid, chosen[0], density);
            ring(recent, chosen[0], density);
        };
        hsv.listener = argb -> { chosen[0] = argb; refresh[0].run(); };
        int[] swatches = MarkupColours.swatches(), names = MarkupColours.swatchNames();
        int side = Math.round(36 * density), gap = Math.round(5 * density);
        for (int i = 0; i < swatches.length; i++) {
            View swatch = swatch(a, swatches[i], a.getString(names[i]), density);
            final int value = swatches[i];
            swatch.setOnClickListener(v -> { chosen[0] = value; hsv.set(value); refresh[0].run(); });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = side; lp.height = side; lp.setMargins(gap, gap, gap, gap);
            grid.addView(swatch, lp);
        }
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(-2, -2);
        gridLp.gravity = Gravity.CENTER_HORIZONTAL; gridLp.topMargin = gap;
        panel.addView(grid, gridLp);

        int[] recents = MarkupColours.recent(prefs);
        if (recents.length > 0) {
            TextView label = new TextView(a);
            label.setText(R.string.ink_recent_colors);
            label.setPadding(0, gap * 2, 0, 0);
            panel.addView(label);
            for (int value : recents) {
                View swatch = swatch(a, value, MarkupColours.nameOf(a, value), density);
                swatch.setOnClickListener(v -> { chosen[0] = value; hsv.set(value); refresh[0].run(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(side, side);
                lp.setMargins(gap, gap, gap, gap);
                recent.addView(swatch, lp);
            }
            HorizontalScrollView scroll = new HorizontalScrollView(a);
            scroll.addView(recent);
            panel.addView(scroll);
        }

        hsv.set(chosen[0]);
        LinearLayout.LayoutParams hsvLp = new LinearLayout.LayoutParams(-1, Math.round(190 * density));
        hsvLp.topMargin = gap * 2;
        panel.addView(hsv, hsvLp);
        refresh[0].run();

        ScrollView scroll = new ScrollView(a);
        scroll.addView(panel);
        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(a.getString(R.string.scan_markup_more_colours))
                .setView(scroll)
                .setNegativeButton(a.getString(R.string.scan_caption_cancel), null)
                .setPositiveButton(a.getString(R.string.scan_caption_apply), (d, w) -> {
                    MarkupColours.remember(prefs, chosen[0]);
                    picked.colour(chosen[0]);
                });
        if (dropper != null) builder.setNeutralButton(a.getString(R.string.scan_markup_dropper), (d, w) -> dropper.run());
        builder.show();
    }

    static String hex(int argb) { return String.format(java.util.Locale.ROOT, "#%06X", argb & 0xffffff); }

    private static View swatch(Context a, int colour, String name, float density) {
        View v = new View(a);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(colour);
        shape.setStroke(Math.round(density), 0x55888888);
        v.setBackground(shape);
        v.setTag(colour);
        v.setContentDescription(name);
        v.setTooltipText(name);
        return v;
    }

    /** Ring the swatch of [colour] in [group] and no other. */
    private static void ring(ViewGroup group, int colour, float density) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View v = group.getChildAt(i);
            if (!(v.getTag() instanceof Integer) || !(v.getBackground() instanceof GradientDrawable)) continue;
            boolean on = ((Integer) v.getTag() | 0xff000000) == (colour | 0xff000000);
            ((GradientDrawable) v.getBackground()).setStroke(Math.round((on ? 3 : 1) * density), on ? 0xff00b796 : 0x55888888);
            v.setSelected(on);
        }
    }

    /** A saturation-brightness square for the hue, and a hue bar under it. */
    static final class HsvPicker extends View {
        Picked listener;
        final float[] hsv = {0, 0, 0};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF square = new RectF(), bar = new RectF();
        private Shader hueBar, valueGradient, squareGradient;
        private int squareColour;
        private boolean onBar;

        HsvPicker(Context c) { super(c); }

        void set(int argb) {
            float[] v = MarkupColours.toHsv(argb);
            hsv[0] = v[0]; hsv[1] = v[1]; hsv[2] = v[2];
            updateHue();
            describe();
            invalidate();
        }

        private void describe() {
            setContentDescription(getContext().getString(R.string.ink_hsv_square, Math.round(hsv[1] * 100), Math.round(hsv[2] * 100))
                    + ", " + getContext().getString(R.string.ink_hsv_hue) + " " + Math.round(hsv[0]));
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            float d = getResources().getDisplayMetrics().density;
            square.set(0, 0, w, h - 40 * d);
            bar.set(0, h - 26 * d, w, h - 4 * d);
            int[] hues = new int[7];
            for (int i = 0; i < hues.length; i++) hues[i] = MarkupColours.fromHsv(i * 60f, 1, 1);
            hueBar = new LinearGradient(bar.left, 0, bar.right, 0, hues, null, Shader.TileMode.CLAMP);
            valueGradient = new LinearGradient(0, square.top, 0, square.bottom, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP);
            squareGradient = null;
            updateHue();
        }

        // Changing saturation or brightness moves the marker over the same gradient.
        private void updateHue() {
            if (valueGradient == null) return; // a swatch can be set before layout
            int pure = MarkupColours.fromHsv(hsv[0], 1, 1);
            if (squareGradient != null && squareColour == pure) return;
            squareColour = pure;
            squareGradient = new ComposeShader(
                    new LinearGradient(square.left, 0, square.right, 0, Color.WHITE, pure, Shader.TileMode.CLAMP),
                    valueGradient, PorterDuff.Mode.MULTIPLY);
        }

        @Override protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(squareGradient);
            c.drawRoundRect(square, 6 * d, 6 * d, paint);
            paint.setShader(hueBar);
            c.drawRoundRect(bar, bar.height() / 2, bar.height() / 2, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f * d);
            float sx = square.left + hsv[1] * square.width(), sy = square.top + (1 - hsv[2]) * square.height();
            paint.setColor(hsv[2] > .5f && hsv[1] < .5f ? Color.BLACK : Color.WHITE);
            c.drawCircle(sx, sy, 8 * d, paint);
            float hx = bar.left + hsv[0] / 360f * bar.width();
            paint.setColor(Color.WHITE);
            c.drawCircle(hx, bar.centerY(), bar.height() / 2 + 2 * d, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                onBar = e.getY() > square.bottom;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float fx = Math.max(0, Math.min(1, (e.getX() - square.left) / Math.max(1, square.width())));
            if (onBar) {
                hsv[0] = Math.min(359.9f, fx * 360f);
                updateHue();
            } else {
                hsv[1] = fx;
                hsv[2] = 1 - Math.max(0, Math.min(1, (e.getY() - square.top) / Math.max(1, square.height())));
            }
            describe();
            invalidate();
            if (listener != null) listener.colour(MarkupColours.fromHsv(hsv[0], hsv[1], hsv[2]));
            if (e.getActionMasked() == MotionEvent.ACTION_UP) performClick();
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
