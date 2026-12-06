package app.logostudio;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.Locale;

/** A colour dialog: saturation/brightness square, hue strip, hex field and ready-made swatches. */
public final class ColorPicker {

    public interface OnColor {
        /** Called with an opaque ARGB colour, or 0 when the user chose "no colour". */
        void onColor(int argb);
    }

    private static final int[] PRESETS = {
            0xFF000000, 0xFF434343, 0xFF7F7F7F, 0xFFB7B7B7, 0xFFD9D9D9, 0xFFFFFFFF, 0xFF1B1F3B, 0xFF3E2723,
            0xFFF44336, 0xFFFF9800, 0xFFFFEB3B, 0xFF4CAF50, 0xFF00BCD4, 0xFF2196F3, 0xFF673AB7, 0xFFE91E63,
            0xFFB71C1C, 0xFFE65100, 0xFFF9A825, 0xFF1B5E20, 0xFF006064, 0xFF0D47A1, 0xFF311B92, 0xFF880E4F,
            0xFFFFCDD2, 0xFFFFE0B2, 0xFFFFF9C4, 0xFFC8E6C9, 0xFFB2EBF2, 0xFFBBDEFB, 0xFFD1C4E9, 0xFFF8BBD0};

    private final float[] hsv = new float[3];
    private final float density;
    private View preview;
    private EditText hex;
    private SatValView satVal;
    private HueView hue;
    private boolean updating;

    private ColorPicker(Context ctx) {
        density = ctx.getResources().getDisplayMetrics().density;
    }

    /**
     * @param noneLabel caption of the "no colour" button, or null when a colour is mandatory
     */
    public static void show(Context ctx, String title, int initial, String noneLabel, final OnColor callback) {
        final ColorPicker p = new ColorPicker(ctx);
        Color.colorToHSV(initial == 0 ? 0xFF2F6BFF : (initial | 0xFF000000), p.hsv);
        AlertDialog.Builder b = new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(p.build(ctx))
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Готово", (d, w) -> callback.onColor(p.color()));
        if (noneLabel != null) b.setNeutralButton(noneLabel, (d, w) -> callback.onColor(0));
        b.show();
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    private int color() {
        return Color.HSVToColor(hsv);
    }

    private View build(Context ctx) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));

        LinearLayout top = new LinearLayout(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        preview = new View(ctx);
        top.addView(preview, new LinearLayout.LayoutParams(dp(40), dp(40)));
        hex = new EditText(ctx);
        hex.setSingleLine(true);
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        hex.setHint("#RRGGBB");
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hp.leftMargin = dp(16);
        top.addView(hex, hp);
        box.addView(top);

        satVal = new SatValView(ctx);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(160));
        sp.topMargin = dp(10);
        box.addView(satVal, sp);

        hue = new HueView(ctx);
        LinearLayout.LayoutParams hup = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(30));
        hup.topMargin = dp(12);
        box.addView(hue, hup);

        final int columns = 8;
        for (int row = 0; row < PRESETS.length / columns; row++) {
            LinearLayout line = new LinearLayout(ctx);
            for (int col = 0; col < columns; col++) {
                final int c = PRESETS[row * columns + col];
                View swatch = new View(ctx);
                GradientDrawable g = new GradientDrawable();
                g.setShape(GradientDrawable.OVAL);
                g.setColor(c);
                g.setStroke(dp(1), 0x55FFFFFF);
                swatch.setBackground(g);
                swatch.setOnClickListener(v -> {
                    Color.colorToHSV(c, hsv);
                    refresh(true);
                });
                LinearLayout cell = new LinearLayout(ctx);
                cell.setGravity(Gravity.CENTER);
                cell.addView(swatch, new LinearLayout.LayoutParams(dp(28), dp(28)));
                line.addView(cell, new LinearLayout.LayoutParams(0, dp(38), 1f));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            if (row == 0) lp.topMargin = dp(10);
            box.addView(line, lp);
        }

        hex.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (updating) return;
                String t = s.toString().trim();
                if (t.startsWith("#")) t = t.substring(1);
                if (t.length() != 6) return;
                try {
                    Color.colorToHSV(0xFF000000 | Integer.parseInt(t, 16), hsv);
                    refresh(false);
                } catch (NumberFormatException ignored) {
                    // not a colour yet, keep typing
                }
            }
        });
        refresh(true);

        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(box);
        return scroll;
    }

    private void refresh(boolean updateHex) {
        int c = color();
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(c);
        g.setStroke(dp(1), 0x55FFFFFF);
        preview.setBackground(g);
        if (updateHex) {
            updating = true;
            hex.setText(String.format(Locale.US, "#%06X", c & 0xFFFFFF));
            updating = false;
        }
        satVal.invalidate();
        hue.invalidate();
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    /** Saturation left to right, brightness bottom to top. */
    private final class SatValView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        SatValView(Context ctx) {
            super(ctx);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = dp(6);
            rect.set(0, 0, w, h);
            int pure = Color.HSVToColor(new float[]{hsv[0], 1f, 1f});
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w, 0, 0xFFFFFFFF, pure, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            float x = hsv[1] * w, y = (1f - hsv[2]) * h;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(3));
            paint.setColor(0xFF000000);
            c.drawCircle(x, y, dp(9), paint);
            paint.setStrokeWidth(dp(2));
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(x, y, dp(9), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            if (getWidth() == 0 || getHeight() == 0) return true;
            hsv[1] = clamp01(e.getX() / getWidth());
            hsv[2] = clamp01(1f - e.getY() / getHeight());
            refresh(true);
            return true;
        }
    }

    private final class HueView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final int[] colors = new int[7];

        HueView(Context ctx) {
            super(ctx);
            for (int i = 0; i < colors.length; i++) {
                colors[i] = Color.HSVToColor(new float[]{i * 60f % 360f, 1f, 1f});
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = dp(6);
            rect.set(0, dp(4), w, h - dp(4));
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, w, 0, colors, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
            float x = Math.max(dp(4), Math.min(w - dp(4), hsv[0] / 360f * w));
            rect.set(x - dp(4), 0, x + dp(4), h);
            paint.setColor(0xFFFFFFFF);
            c.drawRoundRect(rect, dp(3), dp(3), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(0xFF000000);
            c.drawRoundRect(rect, dp(3), dp(3), paint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            if (getWidth() == 0) return true;
            hsv[0] = clamp01(e.getX() / getWidth()) * 359.9f;
            refresh(true);
            return true;
        }
    }
}
