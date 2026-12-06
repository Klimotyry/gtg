package app.logostudio;

import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One vector object of a logo. Every shape lives in a rotated box: centre (cx, cy), size (w, h)
 * and rotation in degrees. Its geometry is generated in local coordinates centred on the origin,
 * so moving, scaling and rotating never touch the geometry itself.
 */
public final class Shape {
    public static final int RECT = 0, ELLIPSE = 1, POLYGON = 2, STAR = 3, LINE = 4, PATH = 5, TEXT = 6;

    public static final String[] FONT_NAMES = {
            "Sans", "Sans Light", "Sans Black", "Condensed", "Serif", "Mono", "Cursive", "Casual"};
    private static final String[] FONT_FAMILIES = {
            "sans-serif", "sans-serif-light", "sans-serif-black", "sans-serif-condensed",
            "serif", "monospace", "cursive", "casual"};

    /** Receives the outline of a shape; implemented for android.graphics.Path and for SVG. */
    public interface Sink {
        void moveTo(float x, float y);

        void lineTo(float x, float y);

        void quadTo(float x1, float y1, float x, float y);

        void cubicTo(float x1, float y1, float x2, float y2, float x, float y);

        void close();
    }

    public int type;
    public float cx, cy, w, h, rotation;
    public boolean flipX, flipY;
    /** ARGB colours, 0 means "none". */
    public int fill, stroke;
    public float strokeWidth;
    public float opacity = 1f;
    public boolean visible = true;

    /** RECT: corner rounding, 0..1 of half the shorter side. */
    public float corner;
    /** POLYGON: number of corners. STAR: number of rays. */
    public int sides = 5;
    /** STAR: inner radius, 0..1 of the outer one. */
    public float inner = 0.45f;
    /** PATH: points as x,y pairs, normalised to the box (-0.5..0.5). */
    public float[] pts = new float[0];
    public boolean closed;
    public boolean smooth = true;
    /** TEXT. */
    public String text = "";
    public int font;
    public boolean bold, italic;

    public Shape(int type) {
        this.type = type;
    }

    public Shape copy() {
        try {
            return fromJson(toJson());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ geometry

    public Matrix matrix() {
        Matrix m = new Matrix();
        m.setScale(flipX ? -1f : 1f, flipY ? -1f : 1f);
        m.postRotate(rotation);
        m.postTranslate(cx, cy);
        return m;
    }

    /** Emits the outline in local (unrotated, centred) coordinates. */
    public void emit(Sink s) {
        float hw = w / 2f, hh = h / 2f;
        switch (type) {
            case RECT: {
                float r = Math.max(0f, Math.min(1f, corner)) * Math.min(hw, hh);
                if (r < 0.01f) {
                    s.moveTo(-hw, -hh);
                    s.lineTo(hw, -hh);
                    s.lineTo(hw, hh);
                    s.lineTo(-hw, hh);
                } else {
                    float k = r * 0.44772f; // distance from the corner to the control point
                    s.moveTo(-hw + r, -hh);
                    s.lineTo(hw - r, -hh);
                    s.cubicTo(hw - k, -hh, hw, -hh + k, hw, -hh + r);
                    s.lineTo(hw, hh - r);
                    s.cubicTo(hw, hh - k, hw - k, hh, hw - r, hh);
                    s.lineTo(-hw + r, hh);
                    s.cubicTo(-hw + k, hh, -hw, hh - k, -hw, hh - r);
                    s.lineTo(-hw, -hh + r);
                    s.cubicTo(-hw, -hh + k, -hw + k, -hh, -hw + r, -hh);
                }
                s.close();
                break;
            }
            case ELLIPSE: {
                float kx = hw * 0.55228f, ky = hh * 0.55228f;
                s.moveTo(hw, 0);
                s.cubicTo(hw, ky, kx, hh, 0, hh);
                s.cubicTo(-kx, hh, -hw, ky, -hw, 0);
                s.cubicTo(-hw, -ky, -kx, -hh, 0, -hh);
                s.cubicTo(kx, -hh, hw, -ky, hw, 0);
                s.close();
                break;
            }
            case POLYGON:
            case STAR:
                emitPolygon(s);
                break;
            case LINE:
                s.moveTo(-hw, 0);
                s.lineTo(hw, 0);
                break;
            case PATH:
                emitFreehand(s);
                break;
            case TEXT:
                emitText(s);
                break;
            default:
                break;
        }
    }

    private void emitPolygon(Sink s) {
        boolean star = type == STAR;
        int n = Math.max(3, sides);
        int count = star ? n * 2 : n;
        float[] xs = new float[count], ys = new float[count];
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            double a = -Math.PI / 2 + i * 2 * Math.PI / count;
            float r = (star && (i & 1) == 1) ? Math.max(0.05f, Math.min(0.95f, inner)) : 1f;
            xs[i] = (float) Math.cos(a) * r;
            ys[i] = (float) Math.sin(a) * r;
            minX = Math.min(minX, xs[i]);
            maxX = Math.max(maxX, xs[i]);
            minY = Math.min(minY, ys[i]);
            maxY = Math.max(maxY, ys[i]);
        }
        // Stretch the regular figure so that it fills its box exactly.
        float sx = w / (maxX - minX), sy = h / (maxY - minY);
        float mx = (minX + maxX) / 2f, my = (minY + maxY) / 2f;
        for (int i = 0; i < count; i++) {
            float x = (xs[i] - mx) * sx, y = (ys[i] - my) * sy;
            if (i == 0) s.moveTo(x, y);
            else s.lineTo(x, y);
        }
        s.close();
    }

    private float px(int i) {
        return pts[i * 2] * w;
    }

    private float py(int i) {
        return pts[i * 2 + 1] * h;
    }

    private void emitFreehand(Sink s) {
        int n = pts.length / 2;
        if (n == 0) return;
        if (n == 1) {
            s.moveTo(px(0), py(0));
            s.lineTo(px(0), py(0));
            return;
        }
        if (!smooth || n < 3) {
            s.moveTo(px(0), py(0));
            for (int i = 1; i < n; i++) s.lineTo(px(i), py(i));
            if (closed) s.close();
            return;
        }
        if (closed) {
            s.moveTo((px(n - 1) + px(0)) / 2f, (py(n - 1) + py(0)) / 2f);
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                s.quadTo(px(i), py(i), (px(i) + px(j)) / 2f, (py(i) + py(j)) / 2f);
            }
            s.close();
        } else {
            s.moveTo(px(0), py(0));
            s.lineTo((px(0) + px(1)) / 2f, (py(0) + py(1)) / 2f);
            for (int i = 1; i < n - 1; i++) {
                s.quadTo(px(i), py(i), (px(i) + px(i + 1)) / 2f, (py(i) + py(i + 1)) / 2f);
            }
            s.lineTo(px(n - 1), py(n - 1));
        }
    }

    // ------------------------------------------------------------------ text

    public static Typeface typeface(int font, boolean bold, boolean italic) {
        int f = Math.max(0, Math.min(FONT_FAMILIES.length - 1, font));
        int style = (bold ? Typeface.BOLD : 0) | (italic ? Typeface.ITALIC : 0);
        return Typeface.create(FONT_FAMILIES[f], style);
    }

    private String safeText() {
        return text == null ? "" : text.replace('\n', ' ');
    }

    /** A paint whose font is sized so that ascent..descent spans the box height. */
    private Paint textPaint() {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(typeface(font, bold, italic));
        p.setTextSize(100f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float k = (fm.descent - fm.ascent) / 100f;
        if (!(k > 0.1f)) k = 1.17f;
        p.setTextSize(Math.max(1f, h / k));
        return p;
    }

    /** Recomputes the box width from the text, the font and the box height. */
    public void fitText() {
        w = Math.max(1f, textPaint().measureText(safeText()));
    }

    private Path textPath() {
        Paint p = textPaint();
        Paint.FontMetrics fm = p.getFontMetrics();
        String t = safeText();
        Path out = new Path();
        p.getTextPath(t, 0, t.length(), -w / 2f, -h / 2f - fm.ascent, out);
        return out;
    }

    /** Text is exported as outlines, so a logo looks the same wherever the file is opened. */
    private void emitText(Sink s) {
        PathMeasure pm = new PathMeasure(textPath(), false);
        Path seg = new Path();
        float error = Math.max(0.02f, h / 3000f);
        do {
            float len = pm.getLength();
            if (len <= 0f) continue;
            seg.rewind();
            if (!pm.getSegment(0f, len, seg, true)) continue;
            float[] a = seg.approximate(error);
            if (a.length < 6) continue;
            for (int i = 0; i + 2 < a.length; i += 3) {
                if (i == 0) s.moveTo(a[i + 1], a[i + 2]);
                else s.lineTo(a[i + 1], a[i + 2]);
            }
            s.close();
        } while (pm.nextContour());
    }

    // ------------------------------------------------------------------ paths and hit testing

    public Path localPath() {
        if (type == TEXT) return textPath();
        final Path p = new Path();
        emit(new Sink() {
            @Override
            public void moveTo(float x, float y) {
                p.moveTo(x, y);
            }

            @Override
            public void lineTo(float x, float y) {
                p.lineTo(x, y);
            }

            @Override
            public void quadTo(float x1, float y1, float x, float y) {
                p.quadTo(x1, y1, x, y);
            }

            @Override
            public void cubicTo(float x1, float y1, float x2, float y2, float x, float y) {
                p.cubicTo(x1, y1, x2, y2, x, y);
            }

            @Override
            public void close() {
                p.close();
            }
        });
        return p;
    }

    /** The outline in document coordinates. */
    public Path worldPath() {
        Path p = localPath();
        p.transform(matrix());
        return p;
    }

    public boolean hasFill() {
        return fill != 0 && type != LINE;
    }

    public boolean hasStroke() {
        return stroke != 0 && strokeWidth > 0f;
    }

    /** Hit test in document coordinates; tol is the finger tolerance in document units. */
    public boolean hit(float x, float y, float tol) {
        if (!visible) return false;
        Matrix inv = new Matrix();
        if (!matrix().invert(inv)) return false;
        float[] p = {x, y};
        inv.mapPoints(p);
        float pad = tol + (hasStroke() ? strokeWidth / 2f : 0f);
        if (Math.abs(p[0]) > w / 2f + pad || Math.abs(p[1]) > h / 2f + pad) return false;
        // The inside of a figure counts as the figure even when it has no fill: an outlined
        // square is picked up by touching its middle, which is what a finger expects.
        if (type == RECT || type == TEXT) return true;
        if (type == ELLIPSE) {
            float a = w / 2f + pad, b = h / 2f + pad;
            return p[0] * p[0] / (a * a) + p[1] * p[1] / (b * b) <= 1f;
        }

        // Everything else is tested against its real outline: the stroke, fattened by the
        // finger tolerance, plus the inside where there is one.
        Path local = localPath();
        Paint sp = new Paint();
        sp.setStyle(Paint.Style.STROKE);
        sp.setStrokeCap(Paint.Cap.ROUND);
        sp.setStrokeJoin(Paint.Join.ROUND);
        sp.setStrokeWidth((hasStroke() ? strokeWidth : 0f) + Math.max(tol, 0.5f) * 2f);
        Path area = new Path();
        sp.getFillPath(local, area);
        if (hasFill() || type == POLYGON || type == STAR) area.addPath(local);
        // Region works on integers, so test in a coordinate system scaled up for precision.
        final float k = 8f;
        Matrix up = new Matrix();
        up.setScale(k, k);
        area.transform(up);
        RectF b = new RectF();
        area.computeBounds(b, true);
        Region clip = new Region((int) Math.floor(b.left) - 1, (int) Math.floor(b.top) - 1,
                (int) Math.ceil(b.right) + 1, (int) Math.ceil(b.bottom) + 1);
        Region region = new Region();
        region.setPath(area, clip);
        return region.contains(Math.round(p[0] * k), Math.round(p[1] * k));
    }

    // ------------------------------------------------------------------ JSON

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("t", type);
        o.put("cx", cx).put("cy", cy).put("w", w).put("h", h).put("r", rotation);
        o.put("fx", flipX).put("fy", flipY);
        o.put("f", fill).put("s", stroke).put("sw", strokeWidth);
        o.put("o", opacity).put("v", visible);
        switch (type) {
            case RECT:
                o.put("corner", corner);
                break;
            case POLYGON:
                o.put("sides", sides);
                break;
            case STAR:
                o.put("sides", sides).put("inner", inner);
                break;
            case PATH: {
                JSONArray a = new JSONArray();
                for (float v : pts) a.put(v);
                o.put("pts", a).put("closed", closed).put("smooth", smooth);
                break;
            }
            case TEXT:
                o.put("text", text).put("font", font).put("bold", bold).put("italic", italic);
                break;
            default:
                break;
        }
        return o;
    }

    public static Shape fromJson(JSONObject o) throws JSONException {
        Shape s = new Shape(o.getInt("t"));
        s.cx = (float) o.getDouble("cx");
        s.cy = (float) o.getDouble("cy");
        s.w = (float) o.getDouble("w");
        s.h = (float) o.getDouble("h");
        s.rotation = (float) o.optDouble("r", 0);
        s.flipX = o.optBoolean("fx", false);
        s.flipY = o.optBoolean("fy", false);
        s.fill = o.optInt("f", 0);
        s.stroke = o.optInt("s", 0);
        s.strokeWidth = (float) o.optDouble("sw", 0);
        s.opacity = (float) o.optDouble("o", 1);
        s.visible = o.optBoolean("v", true);
        s.corner = (float) o.optDouble("corner", 0);
        s.sides = o.optInt("sides", 5);
        s.inner = (float) o.optDouble("inner", 0.45);
        JSONArray a = o.optJSONArray("pts");
        if (a != null) {
            s.pts = new float[a.length() / 2 * 2];
            for (int i = 0; i < s.pts.length; i++) s.pts[i] = (float) a.getDouble(i);
        }
        s.closed = o.optBoolean("closed", false);
        s.smooth = o.optBoolean("smooth", true);
        s.text = o.optString("text", "");
        s.font = o.optInt("font", 0);
        s.bold = o.optBoolean("bold", false);
        s.italic = o.optBoolean("italic", false);
        return s;
    }
}
