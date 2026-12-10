package io.github.artcraftandroid.pdfcraft.scanner;

import android.annotation.TargetApi;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import io.github.artcraftandroid.pdfcraft.R;
import java.util.function.IntConsumer;

/** A floating set of switches. Each visible glass button is smaller than their touch targets. */
final class PageOptionStrip extends LinearLayout implements ViewTreeObserver.OnPreDrawListener {
    private static final ColorStateList COLORS = new ColorStateList(
            new int[][]{new int[]{android.R.attr.state_checked}, new int[0]},
            new int[]{0xffa1ffe4, 0xfff3f4f5});
    private final ScanActivity activity;
    private final IntConsumer changed;
    private final GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xb53a434a, 0xc221272c});
    private final Path clip = new Path();
    private final RectF buttonBounds = new RectF();
    private final RectF imageBounds = new RectF();
    private final RectF mapped = new RectF();
    private final Frost frost;
    private ImageView image;
    private Drawable backdrop;
    private int options;

    PageOptionStrip(ScanActivity activity, int filter, int options, IntConsumer changed) {
        super(activity);
        this.activity = activity;
        this.options = options;
        this.changed = changed;
        frost = Build.VERSION.SDK_INT >= 31 ? new Frost(activity.dp(4)) : null;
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

    void attachTo(FrameLayout stage, ImageView preview) {
        image = preview;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.setMargins(activity.dp(4), 0, activity.dp(4), 0);
        stage.addView(this, lp);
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

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (image != null) getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override protected void onDetachedFromWindow() {
        if (image != null) getViewTreeObserver().removeOnPreDrawListener(this);
        if (frost != null) frost.release();
        super.onDetachedFromWindow();
    }

    @Override public boolean onPreDraw() {
        Drawable d = image.getDrawable();
        if (d == null) {
            if (backdrop != null) { backdrop = null; setTranslationY(0); invalidate(); }
            return true;
        }
        mapped.set(d.getBounds());
        image.getImageMatrix().mapRect(mapped);
        mapped.offset(image.getLeft() + image.getPaddingLeft(), image.getTop() + image.getPaddingTop());
        // Float just inside the sheet edge, even when the preview is letterboxed.
        float top = Math.max(0, Math.min(getTop(), mapped.bottom - getHeight() + activity.dp(3)));
        setTranslationY(top - getTop());
        mapped.offset(-getLeft(), -top);
        if (backdrop != d || !imageBounds.equals(mapped)) {
            backdrop = d;
            imageBounds.set(mapped);
            invalidate();
        }
        return true;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        clip.reset();
        for (int i = 0; i < getChildCount(); i++) {
            setButtonBounds(getChildAt(i));
            float radius = buttonBounds.height() / 2;
            clip.addRoundRect(buttonBounds, radius, radius, Path.Direction.CW);
        }
    }

    private void setButtonBounds(View button) {
        int inset = activity.dp(9);
        buttonBounds.set(button.getLeft(), button.getTop() + inset, button.getRight(), button.getBottom() - inset);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (frost != null && canvas.isHardwareAccelerated() && backdrop instanceof BitmapDrawable) {
            canvas.save();
            canvas.clipPath(clip);
            frost.draw(canvas, getWidth(), getHeight(), (BitmapDrawable) backdrop, imageBounds);
            canvas.restore();
        }
        for (int i = 0; i < getChildCount(); i++) {
            setButtonBounds(getChildAt(i));
            glass.setBounds((int)buttonBounds.left, (int)buttonBounds.top, (int)buttonBounds.right, (int)buttonBounds.bottom);
            glass.draw(canvas);
        }
    }

    @TargetApi(31)
    private static final class Frost {
        private final RenderNode node = new RenderNode("Page tool backdrop");
        private final Paint sampling = new Paint(Paint.FILTER_BITMAP_FLAG);

        Frost(int radius) {
            node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }

        void draw(Canvas target, int width, int height, BitmapDrawable page, RectF dest) {
            if (page.getBitmap().isRecycled()) return;
            node.setPosition(0, 0, width, height);
            Canvas background = node.beginRecording();
            background.drawBitmap(page.getBitmap(), null, dest, sampling);
            node.endRecording();
            target.drawRenderNode(node);
        }

        void release() { node.discardDisplayList(); }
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
