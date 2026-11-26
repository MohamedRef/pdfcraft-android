package org.folioscan.mobile;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import io.github.artcraftandroid.pdfcraft.R;
import java.util.function.IntConsumer;

/** Compact shared page controls. Each item remains a checkable, full-width touch target. */
final class PageOptionStrip extends LinearLayout {
    private static final ColorStateList COLORS = new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
            new int[]{0xff8af0d4, 0xffcbcacf});
    private final ScanActivity activity;
    private final IntConsumer changed;
    private int options;

    PageOptionStrip(ScanActivity activity, int filter, int options, IntConsumer changed) {
        super(activity);
        this.activity = activity;
        this.options = options;
        this.changed = changed;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundColor(0xff29292c);
        setPadding(activity.dp(4), 0, activity.dp(4), 0);
        option(R.string.scan_caption_flatten_page, R.drawable.scan_option_flatten, MagicProOptions.FLATTEN);
        option(R.string.scan_caption_fill_margins, R.drawable.scan_option_fill, MagicProOptions.FILL);
        option(R.string.scan_caption_remove_fingers, R.drawable.scan_option_finger, MagicProOptions.fingerBit(filter));
    }

    private void option(int title, int icon, int bit) {
        Toggle toggle = new Toggle(activity);
        toggle.setText(title);
        Drawable drawable = activity.getDrawable(icon).mutate();
        drawable.setTintList(COLORS);
        toggle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, drawable, null, null);
        toggle.setChecked(MagicProOptions.has(options, bit));
        toggle.setOnCheckedChangeListener((view, checked) -> {
            options = MagicProOptions.set(options, bit, checked);
            changed.accept(options);
        });
        addView(toggle, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
    }

    private static final class Toggle extends CheckBox {
        private final Paint underline = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float halfWidth;
        private final float thickness;

        Toggle(ScanActivity activity) {
            super(activity);
            setButtonDrawable((Drawable) null);
            setGravity(Gravity.CENTER);
            setTextColor(COLORS);
            setTextSize(12);
            setIncludeFontPadding(false);
            setAllCaps(false);
            setMinWidth(0);
            setMinHeight(activity.dp(48));
            setPadding(activity.dp(2), activity.dp(5), activity.dp(2), activity.dp(7));
            setCompoundDrawablePadding(activity.dp(2));
            TypedValue ripple = new TypedValue();
            if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                    && ripple.resourceId != 0) setBackgroundResource(ripple.resourceId);
            underline.setColor(0xff58dabb);
            halfWidth = activity.dp(7);
            thickness = activity.dp(2);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (isChecked()) {
                float x = getWidth() * .5f;
                float y = getHeight() - thickness * 2;
                canvas.drawRoundRect(x - halfWidth, y - thickness, x + halfWidth, y,
                        thickness, thickness, underline);
            }
        }
    }
}
