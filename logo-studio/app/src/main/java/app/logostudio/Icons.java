package app.logostudio;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Line icons drawn in code on a 24 x 24 grid, so the app needs no image resources. */
public final class Icons extends Drawable {
    public static final int SELECT = 0, BRUSH = 1, LINE = 2, RECT = 3, ELLIPSE = 4, TRIANGLE = 5,
            POLYGON = 6, STAR = 7, TEXT = 8, UNDO = 9, REDO = 10, LAYERS = 11, MENU = 12, EXPORT = 13,
            DELETE = 14, DUPLICATE = 15, UP = 16, DOWN = 17, FLIP_H = 18, FLIP_V = 19, SLIDERS = 20,
            EYE = 21, EYE_OFF = 22, FIT = 23;

    private final int icon;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int alpha = 255;

    public Icons(int icon, int color) {
        this.icon = icon;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setColor(int color) {
        paint.setColor(color);
        paint.setAlpha(alpha * (color >>> 24) / 255);
        invalidateSelf();
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float size = Math.min(b.width(), b.height());
        if (size <= 0) return;
        c.save();
        c.translate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f);
        c.scale(size / 24f, size / 24f);
        if (icon == REDO) c.scale(-1f, 1f, 12f, 12f);
        if (icon == FLIP_V) c.rotate(90f, 12f, 12f);
        if (icon == DOWN) c.rotate(180f, 12f, 12f);
        Path p = path;
        p.rewind();
        switch (icon) {
            case SELECT:
                poly(p, true, 6, 3, 6, 19, 10.4f, 15, 13.2f, 21, 15.8f, 19.8f, 13, 14, 19, 14);
                break;
            case BRUSH:
                poly(p, true, 4, 20, 5, 15.5f, 15.5f, 5, 19, 8.5f, 8.5f, 19);
                poly(p, false, 13, 7.5f, 16.5f, 11);
                break;
            case LINE:
                poly(p, false, 6.5f, 17.5f, 17.5f, 6.5f);
                p.addCircle(5, 19, 2, Path.Direction.CW);
                p.addCircle(19, 5, 2, Path.Direction.CW);
                break;
            case RECT:
                p.addRoundRect(new RectF(4, 5, 20, 19), 1.5f, 1.5f, Path.Direction.CW);
                break;
            case ELLIPSE:
                p.addCircle(12, 12, 8, Path.Direction.CW);
                break;
            case TRIANGLE:
                poly(p, true, 12, 4.5f, 20.5f, 19.5f, 3.5f, 19.5f);
                break;
            case POLYGON:
                regular(p, 6, 8.8f, 1f);
                break;
            case STAR:
                regular(p, 10, 9.5f, 0.45f);
                break;
            case TEXT:
                poly(p, false, 5, 8, 5, 5, 19, 5, 19, 8);
                poly(p, false, 12, 5, 12, 19.5f);
                poly(p, false, 9, 19.5f, 15, 19.5f);
                break;
            case UNDO:
            case REDO:
                poly(p, false, 9, 5, 5, 9, 9, 13);
                p.moveTo(5, 9);
                p.lineTo(14, 9);
                p.arcTo(new RectF(9, 9, 19, 19), -90f, 180f);
                p.lineTo(10, 19);
                break;
            case LAYERS:
                poly(p, true, 12, 4, 21, 9, 12, 14, 3, 9);
                poly(p, false, 3, 13, 12, 18, 21, 13);
                poly(p, false, 3, 17, 12, 22, 21, 17);
                break;
            case MENU:
                poly(p, false, 4, 6.5f, 20, 6.5f);
                poly(p, false, 4, 12, 20, 12);
                poly(p, false, 4, 17.5f, 20, 17.5f);
                break;
            case EXPORT:
                poly(p, false, 12, 4, 12, 15);
                poly(p, false, 7, 10.5f, 12, 15.5f, 17, 10.5f);
                poly(p, false, 5, 19.5f, 19, 19.5f);
                break;
            case DELETE:
                poly(p, false, 5, 7, 19, 7);
                poly(p, false, 9, 7, 9, 4.5f, 15, 4.5f, 15, 7);
                poly(p, false, 7, 7, 8, 20, 16, 20, 17, 7);
                poly(p, false, 10.5f, 10.5f, 10.5f, 16.5f);
                poly(p, false, 13.5f, 10.5f, 13.5f, 16.5f);
                break;
            case DUPLICATE:
                p.addRoundRect(new RectF(8.5f, 8.5f, 20, 20), 1.5f, 1.5f, Path.Direction.CW);
                poly(p, false, 15.5f, 5.5f, 15.5f, 4, 4, 4, 4, 15.5f, 5.5f, 15.5f);
                break;
            case UP:
            case DOWN:
                poly(p, false, 12, 20, 12, 8);
                poly(p, false, 6.5f, 12.5f, 12, 7, 17.5f, 12.5f);
                poly(p, false, 6, 3.5f, 18, 3.5f);
                break;
            case FLIP_H:
            case FLIP_V:
                poly(p, false, 12, 3, 12, 21);
                poly(p, true, 9, 7, 9, 17, 3, 17);
                poly(p, true, 15, 7, 15, 17, 21, 17);
                break;
            case SLIDERS:
                poly(p, false, 4, 7, 20, 7);
                poly(p, false, 4, 17, 20, 17);
                p.addCircle(9, 7, 2.4f, Path.Direction.CW);
                p.addCircle(15, 17, 2.4f, Path.Direction.CW);
                break;
            case EYE:
            case EYE_OFF:
                p.moveTo(2.5f, 12);
                p.cubicTo(6, 5.5f, 18, 5.5f, 21.5f, 12);
                p.cubicTo(18, 18.5f, 6, 18.5f, 2.5f, 12);
                p.close();
                p.addCircle(12, 12, 3, Path.Direction.CW);
                if (icon == EYE_OFF) poly(p, false, 4, 20, 20, 4);
                break;
            case FIT:
                poly(p, false, 4, 9, 4, 4, 9, 4);
                poly(p, false, 15, 4, 20, 4, 20, 9);
                poly(p, false, 20, 15, 20, 20, 15, 20);
                poly(p, false, 9, 20, 4, 20, 4, 15);
                break;
            default:
                break;
        }
        c.drawPath(p, paint);
        c.restore();
    }

    private static void poly(Path p, boolean close, float... xy) {
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        if (close) p.close();
    }

    /** A regular polygon around the icon centre; inner < 1 turns every other corner inwards. */
    private static void regular(Path p, int count, float radius, float inner) {
        for (int i = 0; i < count; i++) {
            double a = -Math.PI / 2 + i * 2 * Math.PI / count;
            float r = (i & 1) == 1 ? radius * inner : radius;
            float x = 12f + (float) Math.cos(a) * r, y = 12.5f + (float) Math.sin(a) * r;
            if (i == 0) p.moveTo(x, y);
            else p.lineTo(x, y);
        }
        p.close();
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = alpha;
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        paint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
        return -1;
    }

    @Override
    public int getIntrinsicHeight() {
        return -1;
    }
}
