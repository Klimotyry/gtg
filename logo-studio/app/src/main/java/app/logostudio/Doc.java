package app.logostudio;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;

/** A logo: a square artboard with a stack of shapes, bottom first. */
public final class Doc {
    /** Side of the artboard in document units. */
    public static final float SIZE = 1024f;

    public final ArrayList<Shape> shapes = new ArrayList<>();
    /** ARGB colour of the artboard, 0 means transparent. */
    public int background = 0;
    public String name = "";

    public String serialize() {
        try {
            JSONObject o = new JSONObject();
            o.put("version", 1);
            o.put("name", name);
            o.put("bg", background);
            JSONArray a = new JSONArray();
            for (Shape s : shapes) a.put(s.toJson());
            o.put("shapes", a);
            return o.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static Doc parse(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        Doc d = new Doc();
        d.name = o.optString("name", "");
        d.background = o.optInt("bg", 0);
        JSONArray a = o.optJSONArray("shapes");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) d.shapes.add(Shape.fromJson(a.getJSONObject(i)));
        }
        return d;
    }

    // ------------------------------------------------------------------ rendering

    /** Draws the artboard content in document coordinates (0..SIZE). */
    public void draw(Canvas c) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (background != 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(background);
            c.drawRect(0, 0, SIZE, SIZE, paint);
        }
        for (Shape s : shapes) drawShape(c, s, paint);
    }

    /** Draws one shape; the paint is scratch space and must have anti-aliasing enabled. */
    public static void drawShape(Canvas c, Shape s, Paint paint) {
        if (!s.visible) return;
        RectF bounds = new RectF();
        boolean fill = s.hasFill(), stroke = s.hasStroke();
        if (!fill && !stroke) return;
        Path p = s.worldPath();
        int layer = -1;
        if (s.opacity < 0.999f) {
            p.computeBounds(bounds, true);
            float pad = s.strokeWidth * 2f + 2f; // room for mitred corners
            bounds.inset(-pad, -pad);
            layer = c.saveLayerAlpha(bounds, Math.round(Math.max(0f, s.opacity) * 255f));
        }
        if (fill) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(s.fill);
            c.drawPath(p, paint);
        }
        if (stroke) {
            boolean round = roundStroke(s);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(s.stroke);
            paint.setStrokeWidth(s.strokeWidth);
            paint.setStrokeCap(round ? Paint.Cap.ROUND : Paint.Cap.BUTT);
            paint.setStrokeJoin(round ? Paint.Join.ROUND : Paint.Join.MITER);
            paint.setStrokeMiter(4f);
            c.drawPath(p, paint);
        }
        if (layer != -1) c.restoreToCount(layer);
    }

    /** Hand-drawn strokes, lines and text get round joins; figures keep sharp corners. */
    public static boolean roundStroke(Shape s) {
        return s.type == Shape.PATH || s.type == Shape.LINE || s.type == Shape.TEXT;
    }

    public Bitmap render(int sizePx) {
        Bitmap b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(sizePx / SIZE, sizePx / SIZE);
        draw(c);
        return b;
    }
}
