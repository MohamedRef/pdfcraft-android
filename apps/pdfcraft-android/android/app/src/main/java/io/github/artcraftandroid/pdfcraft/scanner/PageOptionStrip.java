package io.github.artcraftandroid.pdfcraft.scanner;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import io.github.artcraftandroid.pdfcraft.R;
import java.util.function.IntConsumer;

/** The switches below a page. Each visible glass button is smaller than its touch target. */
final class PageOptionStrip extends LinearLayout {
    private static final ColorStateList COLORS = new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
            new int[]{0xffa1ffe4, 0xfff3f4f5});
    private final ScanActivity activity;
    private final IntConsumer changed;
    private final GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xb53a434a, 0xc221272c});
    private int options;
    private int maxWidth = Integer.MAX_VALUE;

    PageOptionStrip(ScanActivity activity, int filter, int options, IntConsumer changed) {
        super(activity);
        this.activity = activity;
        this.options = options;
        this.changed = changed;
        setWillNotDraw(false);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER);
        setPadding(activity.dp(4), 0, activity.dp(4), 0);
        glass.setCornerRadius(activity.dp(40));
        glass.setStroke(Math.max(1, activity.dp(.65f)), 0x80e7f1f3);
        option(R.string.scan_caption_flatten_page, R.drawable.scan_option_flatten, ProScanOptions.FLATTEN);
        option(R.string.scan_caption_fill_margins, R.drawable.scan_option_fill, ProScanOptions.FILL);
        option(R.string.scan_caption_remove_fingers, R.drawable.scan_option_finger, ProScanOptions.fingerBit(filter));
    }

    /** Along the bottom of [stage], whose page must leave room for it (Markup). */
    void attachTo(FrameLayout stage) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(activity.dp(4), 0, activity.dp(4), 0);
        stage.addView(this, lp);
    }

    /** In a row of its own, under what [column] already holds, so no part of the page is covered. */
    void attachBelow(LinearLayout column) {
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.setMargins(activity.dp(4), 0, activity.dp(4), 0);
        column.addView(this, lp);
    }

    /** After what [row] already holds, at most [width] wide: a phone on its side has little height to give. */
    void attachBeside(LinearLayout row, int width) {
        maxWidth = width;
        LayoutParams lp = new LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_VERTICAL;
        lp.setMarginEnd(activity.dp(4));
        row.addView(this, lp);
    }

    private void option(int title, int icon, int bit) {
        Toggle toggle = new Toggle(activity);
        toggle.setText(title);
        Drawable drawable = activity.getDrawable(icon).mutate();
        int side = activity.dp(14);
        drawable.setBounds(0, 0, side, side);
        drawable.setTintList(COLORS);
        toggle.setCompoundDrawablesRelative(drawable, null, null, null);
        toggle.setChecked(ProScanOptions.has(options, bit));
        toggle.setOnCheckedChangeListener((view, checked) -> {
            options = ProScanOptions.set(options, bit, checked);
            changed.accept(options);
        });
        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.setMargins(activity.dp(2), 0, activity.dp(2), 0);
        addView(toggle, lp);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && MeasureSpec.getSize(widthSpec) > maxWidth)
            widthSpec = MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.getMode(widthSpec));
        // Share the available width only when larger accessibility fonts need the labels to wrap.
        int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight() - activity.dp(2) * 2 * getChildCount();
        int preferredWidth = 0;
        for (int i = 0; i < getChildCount(); i++) {
            Toggle t = (Toggle) getChildAt(i);
            preferredWidth += Math.max(activity.dp(48),
                    (int)Math.ceil(t.getPaint().measureText(t.getText().toString())) + t.getCompoundPaddingLeft() + t.getCompoundPaddingRight());
        }
        boolean wrap = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && preferredWidth > width;
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).getLayoutParams().width = wrap ? Math.max(1, width / getChildCount()) : LayoutParams.WRAP_CONTENT;
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int inset = activity.dp(9);
        for (int i = 0; i < getChildCount(); i++) {
            View button = getChildAt(i);
            glass.setBounds(button.getLeft(), button.getTop() + inset, button.getRight(), button.getBottom() - inset);
            glass.draw(canvas);
        }
    }

    private static final class Toggle extends CheckBox {
        private final Paint indicator = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float halfWidth, thickness, bottom;

        Toggle(ScanActivity activity) {
            super(activity);
            setButtonDrawable((Drawable) null);
            setGravity(Gravity.CENTER);
            setTextColor(COLORS);
            setTextSize(11);
            setIncludeFontPadding(false);
            setAllCaps(false);
            setMinWidth(activity.dp(48));
            setMinHeight(activity.dp(48));
            setCompoundDrawablePadding(activity.dp(3));
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(0xffffffff);
            mask.setCornerRadius(activity.dp(24));
            setBackground(new android.graphics.drawable.InsetDrawable(new RippleDrawable(
                    ColorStateList.valueOf(0x60c9fff1), null, mask), 0, activity.dp(9), 0, activity.dp(9)));
            setPadding(activity.dp(6), activity.dp(12), activity.dp(6), activity.dp(12));
            indicator.setColor(0xffa1ffe4);
            halfWidth = activity.dp(3);
            thickness = Math.max(1, activity.dp(1.5f));
            bottom = activity.dp(12);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (isChecked()) {
                float x = getWidth() * .5f, y = getHeight() - bottom;
                canvas.drawRoundRect(x - halfWidth, y - thickness, x + halfWidth, y, thickness, thickness, indicator);
            }
        }
    }
}
