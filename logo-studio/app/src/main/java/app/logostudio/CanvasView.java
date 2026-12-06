package app.logostudio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** The artboard: draws the document and turns touches into drawing and editing. */
public final class CanvasView extends View {

    public interface Listener {
        /** Another shape (or nothing) became selected. */
        void onSelectionChanged();

        /** The document was modified by a finished gesture. */
        void onDocChanged();

        /** The user tapped with the text tool, or double-tapped an existing text. */
        void onTextRequested(float docX, float docY, Shape existing);

        /** The view switched tools by itself (after creating a figure). */
        void onToolChanged();
    }

    public static final int T_SELECT = 0, T_BRUSH = 1, T_LINE = 2, T_RECT = 3, T_ELLIPSE = 4,
            T_TRIANGLE = 5, T_POLYGON = 6, T_STAR = 7, T_TEXT = 8;
    public static final float GRID = 32f;

    private static final int M_NONE = 0, M_BRUSH = 1, M_CREATE = 2, M_MOVE = 3, M_HANDLE = 4,
            M_PAN = 5, M_PINCH = 6, M_IGNORE = 7, M_TAP = 8;
    private static final int H_NONE = -1, H_TL = 0, H_BL = 3, H_T = 4, H_B = 6, H_L = 7,
            H_ROT = 8, H_P1 = 9, H_P2 = 10;
    /** Position of the eight box handles, in half-sizes of the box: corners first, then sides. */
    private static final float[] HX = {-1, 1, 1, -1, 0, 1, 0, -1};
    private static final float[] HY = {-1, -1, 1, 1, -1, 0, 1, 0};
    private static final int[] HANDLE_ORDER = {H_ROT, 0, 1, 2, 3, 4, 5, 6, 7, H_P1, H_P2};

    private static final int WORKSPACE = 0xFF101114, ACCENT = 0xFF4C8DFF, GUIDE = 0xFFFF4D9A;
    private static final float MIN_ZOOM = 0.1f, MAX_ZOOM = 40f;

    public Doc doc = new Doc();
    public Listener listener;

    // Style given to new shapes.
    public int curFill = 0xFF2F6BFF, curStroke = 0;
    public float curStrokeWidth = 12f, curCorner = 0f, curInner = 0.45f;
    public int curSides = 6, curRays = 5;
    public boolean showGrid, snapGrid;

    private Shape selected;
    private int tool = T_SELECT;

    // screen = doc * zoom + off
    private float zoom = 1f, offX, offY;
    private boolean fitted;

    private int mode = M_NONE;
    private boolean moved;
    private float downX, downY, startDocX, startDocY;
    private Shape backup, creating;
    private int handle = H_NONE;
    private float anchorX, anchorY;
    private float pinchDist, pinchMidX, pinchMidY, pinchZoom, pinchOffX, pinchOffY, panOffX, panOffY;
    private boolean guideV, guideH;
    private long lastTapTime;
    private Shape lastTapShape;

    private float[] brush = new float[512];
    private int brushN;
    private final Path brushPath = new Path(), tmpPath = new Path();

    private final float density, slop;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint checker = new Paint();
    private final float[] pt = new float[2], pt2 = new float[2];

    public CanvasView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        Bitmap tile = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
        tile.setPixel(0, 0, 0xFFFFFFFF);
        tile.setPixel(1, 1, 0xFFFFFFFF);
        tile.setPixel(1, 0, 0xFFDFE1E5);
        tile.setPixel(0, 1, 0xFFDFE1E5);
        BitmapShader shader = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        Matrix m = new Matrix();
        m.setScale(16f, 16f);
        shader.setLocalMatrix(m);
        checker.setShader(shader);
        checker.setFilterBitmap(false);
    }

    private float dp(float v) {
        return v * density;
    }

    // ------------------------------------------------------------------ public API

    public Shape getSelected() {
        return selected;
    }

    public void select(Shape s) {
        if (s != null && !doc.shapes.contains(s)) s = null;
        if (selected == s) return;
        selected = s;
        invalidate();
        if (listener != null) listener.onSelectionChanged();
    }

    public int getTool() {
        return tool;
    }

    public void setTool(int t) {
        tool = t;
        if (t != T_SELECT) select(null);
        invalidate();
    }

    /** Replaces the document; selectIndex is the shape to select, or -1. */
    public void setDoc(Doc d, int selectIndex) {
        cancelGesture();
        doc = d;
        selected = selectIndex >= 0 && selectIndex < d.shapes.size() ? d.shapes.get(selectIndex) : null;
        invalidate();
        if (listener != null) listener.onSelectionChanged();
    }

    /** Call after changing the document from outside; saves an undo step. */
    public void changed() {
        invalidate();
        if (listener != null) listener.onDocChanged();
    }

    public void deleteSelected() {
        if (selected == null) return;
        doc.shapes.remove(selected);
        selected = null;
        if (listener != null) listener.onSelectionChanged();
        changed();
    }

    public void duplicateSelected() {
        if (selected == null) return;
        Shape c = selected.copy();
        c.cx += GRID;
        c.cy += GRID;
        doc.shapes.add(doc.shapes.indexOf(selected) + 1, c);
        selected = c;
        if (listener != null) listener.onSelectionChanged();
        changed();
    }

    /** Moves the selected shape one step up (dir = 1) or down (dir = -1) in the stack. */
    public void reorderSelected(int dir) {
        int i = doc.shapes.indexOf(selected);
        int j = i + dir;
        if (i < 0 || j < 0 || j >= doc.shapes.size()) return;
        doc.shapes.set(i, doc.shapes.get(j));
        doc.shapes.set(j, selected);
        changed();
    }

    public void flipSelected(boolean horizontal) {
        if (selected == null) return;
        // Mirror on screen: for a rotated shape this is a local flip plus a mirrored rotation.
        if (horizontal) selected.flipX = !selected.flipX;
        else selected.flipY = !selected.flipY;
        selected.rotation = norm(-selected.rotation);
        changed();
    }

    public Shape addText(float x, float y, String text, int font, boolean bold, boolean italic) {
        Shape s = new Shape(Shape.TEXT);
        s.text = text;
        s.font = font;
        s.bold = bold;
        s.italic = italic;
        s.cx = x;
        s.cy = y;
        s.h = 140f;
        s.fitText();
        float max = Doc.SIZE * 0.9f;
        if (s.w > max) {
            s.h *= max / s.w;
            s.fitText();
        }
        s.fill = curFill != 0 ? curFill : lineColor();
        doc.shapes.add(s);
        tool = T_SELECT;
        selected = s;
        if (listener != null) {
            listener.onToolChanged();
            listener.onSelectionChanged();
        }
        changed();
        return s;
    }

    public void fit() {
        int vw = getWidth(), vh = getHeight();
        if (vw == 0 || vh == 0) return;
        zoom = Math.min(vw, vh) * 0.9f / Doc.SIZE;
        offX = (vw - Doc.SIZE * zoom) / 2f;
        offY = (vh - Doc.SIZE * zoom) / 2f;
        fitted = true;
        invalidate();
    }

    public float getZoom() {
        return zoom;
    }

    /** Converts a document point to view pixels. */
    public float[] docToScreen(float x, float y) {
        return new float[]{x * zoom + offX, y * zoom + offY};
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (!fitted) {
            fit();
        } else {
            offX += (w - oldw) / 2f;
            offY += (h - oldh) / 2f;
        }
    }

    // ------------------------------------------------------------------ coordinates

    private float toDocX(float sx) {
        return (sx - offX) / zoom;
    }

    private float toDocY(float sy) {
        return (sy - offY) / zoom;
    }

    private static void localToDoc(Shape s, float lx, float ly, float[] out) {
        double a = Math.toRadians(s.rotation);
        float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        out[0] = s.cx + lx * cos - ly * sin;
        out[1] = s.cy + lx * sin + ly * cos;
    }

    private static float norm(float deg) {
        deg %= 360f;
        if (deg > 180f) deg -= 360f;
        if (deg <= -180f) deg += 360f;
        return deg;
    }

    private static float snapAngle(float deg, float step, float tol) {
        float nearest = Math.round(deg / step) * step;
        return Math.abs(deg - nearest) <= tol ? nearest : deg;
    }

    private static float snapGrid(float v) {
        return Math.round(v / GRID) * GRID;
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(WORKSPACE);
        final float size = Doc.SIZE;

        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(zoom, zoom);
        if (doc.background == 0) canvas.drawRect(0, 0, size, size, checker);
        canvas.save();
        canvas.clipRect(0, 0, size, size);
        doc.draw(canvas);
        if (mode == M_BRUSH && brushN > 0) {
            tmpPath.set(brushPath);
            tmpPath.lineTo(brush[(brushN - 1) * 2], brush[(brushN - 1) * 2 + 1]);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(lineColor());
            paint.setStrokeWidth(lineWidth());
            canvas.drawPath(tmpPath, paint);
        }
        canvas.restore();

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        if (showGrid) {
            paint.setStrokeWidth(0f);
            for (float g = GRID; g < size; g += GRID) {
                boolean major = Math.round(g / GRID) % 4 == 0;
                paint.setColor(major ? 0x553D6BFF : 0x2A3D6BFF);
                canvas.drawLine(g, 0, g, size, paint);
                canvas.drawLine(0, g, size, g, paint);
            }
        }
        paint.setColor(0xFF3A3D46);
        paint.setStrokeWidth(0f);
        canvas.drawRect(0, 0, size, size, paint);
        canvas.restore();

        if (guideV || guideH) {
            paint.setColor(GUIDE);
            paint.setStrokeWidth(dp(1f));
            float c = size / 2f * zoom;
            if (guideV) canvas.drawLine(offX + c, offY, offX + c, offY + size * zoom, paint);
            if (guideH) canvas.drawLine(offX, offY + c, offX + size * zoom, offY + c, paint);
        }
        if (selected != null && mode != M_BRUSH) drawSelection(canvas, selected);
    }

    private void drawSelection(Canvas canvas, Shape s) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setColor(ACCENT);
        paint.setStrokeWidth(dp(1.5f));
        if (s.type != Shape.LINE) {
            tmpPath.rewind();
            for (int i = 0; i < 4; i++) {
                handlePos(s, i, pt);
                if (i == 0) tmpPath.moveTo(pt[0], pt[1]);
                else tmpPath.lineTo(pt[0], pt[1]);
            }
            tmpPath.close();
            canvas.drawPath(tmpPath, paint);
            handlePos(s, H_T, pt);
            handlePos(s, H_ROT, pt2);
            canvas.drawLine(pt[0], pt[1], pt2[0], pt2[1], paint);
        }
        for (int id : HANDLE_ORDER) {
            if (!handleVisible(s, id)) continue;
            handlePos(s, id, pt);
            float r = dp(id == H_ROT ? 7f : 6f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(id == H_ROT ? ACCENT : 0xFFFFFFFF);
            canvas.drawCircle(pt[0], pt[1], r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(id == H_ROT ? 0xFFFFFFFF : ACCENT);
            canvas.drawCircle(pt[0], pt[1], r, paint);
        }
    }

    /** Screen position of a handle of the given shape. */
    private void handlePos(Shape s, int id, float[] out) {
        float lx, ly;
        if (id == H_P1) {
            lx = -s.w / 2f;
            ly = 0f;
        } else if (id == H_P2) {
            lx = s.w / 2f;
            ly = 0f;
        } else if (id == H_ROT) {
            lx = 0f;
            ly = -s.h / 2f - dp(30f) / zoom;
        } else {
            lx = HX[id] * s.w / 2f;
            ly = HY[id] * s.h / 2f;
        }
        localToDoc(s, lx, ly, out);
        out[0] = out[0] * zoom + offX;
        out[1] = out[1] * zoom + offY;
    }

    private boolean handleVisible(Shape s, int id) {
        boolean endpoint = id == H_P1 || id == H_P2;
        if (s.type == Shape.LINE) return endpoint;
        if (endpoint) return false;
        if (id >= H_T && id <= H_L) {
            if (s.type == Shape.TEXT) return false;
            // A side handle sits in the middle of an edge; hide it when the edge is too short.
            float edge = (id == H_T || id == H_B) ? s.w : s.h;
            return edge * zoom > dp(64f);
        }
        return true;
    }

    private int hitHandle(Shape s, float sx, float sy) {
        float best = dp(22f);
        int result = H_NONE;
        for (int id : HANDLE_ORDER) {
            if (!handleVisible(s, id)) continue;
            handlePos(s, id, pt);
            float d = (float) Math.hypot(pt[0] - sx, pt[1] - sy);
            if (d < best) {
                best = d;
                result = id;
            }
        }
        return result;
    }

    private Shape pick(float x, float y) {
        float tol = dp(10f) / zoom;
        for (int i = doc.shapes.size() - 1; i >= 0; i--) {
            Shape s = doc.shapes.get(i);
            if (s.hit(x, y, tol)) return s;
        }
        return null;
    }

    // ------------------------------------------------------------------ style of new shapes

    /** Colour used by the brush and the line tool. */
    public int lineColor() {
        if (curStroke != 0) return curStroke;
        return curFill != 0 ? curFill : 0xFF14161A;
    }

    public float lineWidth() {
        return Math.max(curStrokeWidth, 1f);
    }

    private Shape newShape() {
        Shape s;
        switch (tool) {
            case T_LINE:
                s = new Shape(Shape.LINE);
                break;
            case T_ELLIPSE:
                s = new Shape(Shape.ELLIPSE);
                break;
            case T_TRIANGLE:
                s = new Shape(Shape.POLYGON);
                s.sides = 3;
                break;
            case T_POLYGON:
                s = new Shape(Shape.POLYGON);
                s.sides = curSides;
                break;
            case T_STAR:
                s = new Shape(Shape.STAR);
                s.sides = curRays;
                s.inner = curInner;
                break;
            default:
                s = new Shape(Shape.RECT);
                s.corner = curCorner;
                break;
        }
        if (s.type == Shape.LINE) {
            s.stroke = lineColor();
            s.strokeWidth = lineWidth();
        } else {
            s.fill = curFill;
            s.stroke = curStroke;
            s.strokeWidth = curStrokeWidth;
            if (s.fill == 0 && !s.hasStroke()) {
                // Never create an invisible figure.
                s.stroke = lineColor();
                s.strokeWidth = Math.max(curStrokeWidth, 6f);
            }
        }
        return s;
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                downX = x;
                downY = y;
                moved = false;
                begin(x, y);
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (e.getPointerCount() == 2) {
                    cancelGesture();
                    startPinch(e);
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (mode == M_PINCH) {
                    if (e.getPointerCount() >= 2) pinch(e);
                } else if (mode != M_NONE && mode != M_IGNORE) {
                    if (!moved && Math.hypot(x - downX, y - downY) > slop) moved = true;
                    if (mode == M_BRUSH) {
                        for (int i = 0; i < e.getHistorySize(); i++) {
                            addBrushPoint(toDocX(e.getHistoricalX(i)), toDocY(e.getHistoricalY(i)));
                        }
                        addBrushPoint(toDocX(x), toDocY(y));
                    } else if (moved) {
                        drag(x, y);
                    }
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (mode == M_PINCH) mode = M_IGNORE;
                return true;
            case MotionEvent.ACTION_UP:
                finish(x, y);
                mode = M_NONE;
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelGesture();
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void begin(float x, float y) {
        float dx = toDocX(x), dy = toDocY(y);
        startDocX = dx;
        startDocY = dy;
        guideV = guideH = false;
        backup = null;
        creating = null;
        switch (tool) {
            case T_SELECT: {
                if (selected != null) {
                    int h = hitHandle(selected, x, y);
                    if (h != H_NONE) {
                        handle = h;
                        backup = selected.copy();
                        float lx, ly;
                        if (h == H_P1 || h == H_P2) {
                            lx = (h == H_P1 ? 1 : -1) * selected.w / 2f; // the opposite end stays
                            ly = 0f;
                        } else if (h == H_ROT) {
                            lx = ly = 0f;
                        } else {
                            lx = -HX[h] * selected.w / 2f;
                            ly = -HY[h] * selected.h / 2f;
                        }
                        localToDoc(selected, lx, ly, pt);
                        anchorX = pt[0];
                        anchorY = pt[1];
                        mode = M_HANDLE;
                        return;
                    }
                }
                Shape hit = pick(dx, dy);
                if (hit != null) {
                    if (hit != selected) {
                        selected = hit;
                        if (listener != null) listener.onSelectionChanged();
                    }
                    backup = hit.copy();
                    mode = M_MOVE;
                } else {
                    panOffX = offX;
                    panOffY = offY;
                    mode = M_PAN;
                }
                break;
            }
            case T_BRUSH:
                brushN = 0;
                brushPath.rewind();
                addBrushPoint(dx, dy);
                mode = M_BRUSH;
                break;
            case T_TEXT:
                mode = M_TAP;
                break;
            default:
                mode = M_CREATE;
                break;
        }
    }

    private void drag(float x, float y) {
        float dx = toDocX(x), dy = toDocY(y);
        switch (mode) {
            case M_CREATE:
                if (creating == null) {
                    creating = newShape();
                    doc.shapes.add(creating);
                }
                layoutCreating(startDocX, startDocY, dx, dy);
                break;
            case M_MOVE: {
                float nx = backup.cx + dx - startDocX, ny = backup.cy + dy - startDocY;
                if (snapGrid) {
                    nx = snapGrid(nx);
                    ny = snapGrid(ny);
                }
                float tol = dp(6f) / zoom, c = Doc.SIZE / 2f;
                guideV = Math.abs(nx - c) < tol;
                guideH = Math.abs(ny - c) < tol;
                selected.cx = guideV ? c : nx;
                selected.cy = guideH ? c : ny;
                break;
            }
            case M_HANDLE:
                dragHandle(dx, dy);
                break;
            case M_PAN:
                offX = panOffX + x - downX;
                offY = panOffY + y - downY;
                break;
            default:
                break;
        }
    }

    private void finish(float x, float y) {
        float dx = toDocX(x), dy = toDocY(y);
        guideV = guideH = false;
        switch (mode) {
            case M_BRUSH:
                commitBrush();
                break;
            case M_CREATE: {
                if (creating == null) {
                    // A tap: put a figure of a default size under the finger.
                    creating = newShape();
                    doc.shapes.add(creating);
                    float d = 320f;
                    if (creating.type == Shape.LINE) {
                        setLine(creating, dx - d / 2f, dy, dx + d / 2f, dy, false);
                    } else {
                        creating.cx = dx;
                        creating.cy = dy;
                        creating.w = creating.h = d;
                    }
                }
                Shape made = creating;
                creating = null;
                tool = T_SELECT;
                selected = made;
                if (listener != null) {
                    listener.onToolChanged();
                    listener.onSelectionChanged();
                    listener.onDocChanged();
                }
                break;
            }
            case M_MOVE:
                if (moved) {
                    if (listener != null) listener.onDocChanged();
                } else {
                    long now = SystemClock.uptimeMillis();
                    boolean again = lastTapShape == selected && now - lastTapTime < 400;
                    lastTapTime = now;
                    lastTapShape = selected;
                    if (again && selected != null && selected.type == Shape.TEXT && listener != null) {
                        lastTapShape = null;
                        listener.onTextRequested(selected.cx, selected.cy, selected);
                    }
                }
                break;
            case M_HANDLE:
                if (moved && listener != null) listener.onDocChanged();
                break;
            case M_PAN:
                if (!moved && selected != null) {
                    selected = null;
                    if (listener != null) listener.onSelectionChanged();
                }
                break;
            case M_TAP:
                if (!moved && listener != null) listener.onTextRequested(dx, dy, null);
                break;
            default:
                break;
        }
        backup = null;
    }

    /** Abandons the gesture in progress and undoes whatever it did so far. */
    private void cancelGesture() {
        switch (mode) {
            case M_CREATE:
                if (creating != null) doc.shapes.remove(creating);
                break;
            case M_MOVE:
            case M_HANDLE:
                if (backup != null && selected != null) {
                    selected.cx = backup.cx;
                    selected.cy = backup.cy;
                    selected.w = backup.w;
                    selected.h = backup.h;
                    selected.rotation = backup.rotation;
                }
                break;
            default:
                break;
        }
        brushN = 0;
        brushPath.rewind();
        creating = null;
        backup = null;
        guideV = guideH = false;
        mode = M_NONE;
        invalidate();
    }

    // ------------------------------------------------------------------ zoom and pan

    private void startPinch(MotionEvent e) {
        float ax = e.getX(0), ay = e.getY(0), bx = e.getX(1), by = e.getY(1);
        pinchDist = Math.max(1f, (float) Math.hypot(bx - ax, by - ay));
        pinchMidX = (ax + bx) / 2f;
        pinchMidY = (ay + by) / 2f;
        pinchZoom = zoom;
        pinchOffX = offX;
        pinchOffY = offY;
        mode = M_PINCH;
    }

    private void pinch(MotionEvent e) {
        float ax = e.getX(0), ay = e.getY(0), bx = e.getX(1), by = e.getY(1);
        float dist = Math.max(1f, (float) Math.hypot(bx - ax, by - ay));
        float z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, pinchZoom * dist / pinchDist));
        // Keep the document point that was between the fingers under their midpoint.
        float docX = (pinchMidX - pinchOffX) / pinchZoom, docY = (pinchMidY - pinchOffY) / pinchZoom;
        zoom = z;
        offX = (ax + bx) / 2f - docX * z;
        offY = (ay + by) / 2f - docY * z;
    }

    // ------------------------------------------------------------------ creating figures

    private void layoutCreating(float x0, float y0, float x1, float y1) {
        if (snapGrid) {
            x0 = snapGrid(x0);
            y0 = snapGrid(y0);
            x1 = snapGrid(x1);
            y1 = snapGrid(y1);
        }
        Shape s = creating;
        if (s.type == Shape.LINE) {
            setLine(s, x0, y0, x1, y1, true);
            return;
        }
        float w = Math.abs(x1 - x0), h = Math.abs(y1 - y0);
        float m = Math.max(w, h);
        if (m > 0f && Math.abs(w - h) < m * 0.08f) {
            // Nearly square: make it exactly square, so circles and squares are easy to draw.
            x1 = x0 + Math.copySign(m, x1 - x0);
            y1 = y0 + Math.copySign(m, y1 - y0);
            w = h = m;
        }
        s.cx = (x0 + x1) / 2f;
        s.cy = (y0 + y1) / 2f;
        s.w = Math.max(w, 1f);
        s.h = Math.max(h, 1f);
    }

    /** Lays a line out from (x0, y0) to (x1, y1); the first point is the one that stays put. */
    private static void setLine(Shape s, float x0, float y0, float x1, float y1, boolean snap) {
        float len = (float) Math.hypot(x1 - x0, y1 - y0);
        float angle = (float) Math.toDegrees(Math.atan2(y1 - y0, x1 - x0));
        if (snap) {
            float snapped = snapAngle(angle, 45f, 3f);
            if (snapped != angle) {
                angle = snapped;
                x1 = x0 + len * (float) Math.cos(Math.toRadians(angle));
                y1 = y0 + len * (float) Math.sin(Math.toRadians(angle));
            }
        }
        s.cx = (x0 + x1) / 2f;
        s.cy = (y0 + y1) / 2f;
        s.w = Math.max(len, 0.5f);
        s.h = 0f;
        s.rotation = norm(angle);
    }

    // ------------------------------------------------------------------ transforming

    private void dragHandle(float px, float py) {
        Shape s = selected, b = backup;
        if (handle == H_ROT) {
            float a = (float) Math.toDegrees(Math.atan2(py - b.cy, px - b.cx)) + 90f;
            s.rotation = norm(snapAngle(norm(a), 45f, 4f));
            return;
        }
        if (snapGrid) {
            px = snapGrid(px);
            py = snapGrid(py);
        }
        if (handle == H_P1 || handle == H_P2) {
            setLine(s, anchorX, anchorY, px, py, true);
            return;
        }
        double a = Math.toRadians(b.rotation);
        float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
        // The pointer relative to the fixed (opposite) point, in the box's own axes.
        float dx = px - anchorX, dy = py - anchorY;
        float vx = dx * cos + dy * sin, vy = -dx * sin + dy * cos;
        float sx = HX[handle], sy = HY[handle];
        float w, h;
        if (handle <= H_BL) {
            // Corners scale proportionally: project the pointer on the box diagonal.
            float diagX = sx * b.w, diagY = sy * b.h;
            float len2 = diagX * diagX + diagY * diagY;
            if (len2 < 1e-6f) return;
            float k = (vx * diagX + vy * diagY) / len2;
            k = Math.max(k, 4f / Math.max(b.w, b.h));
            w = b.w * k;
            h = b.h * k;
            if (s.type == Shape.TEXT) {
                s.h = h;
                s.fitText();
                w = s.w;
            }
        } else if (sx != 0f) {
            w = Math.max(2f, vx * sx);
            h = b.h;
        } else {
            w = b.w;
            h = Math.max(2f, vy * sy);
        }
        s.w = w;
        s.h = h;
        float lx = sx * w / 2f, ly = sy * h / 2f;
        s.cx = anchorX + lx * cos - ly * sin;
        s.cy = anchorY + lx * sin + ly * cos;
    }

    // ------------------------------------------------------------------ brush

    private void addBrushPoint(float x, float y) {
        if (brushN > 0) {
            float lx = brush[(brushN - 1) * 2], ly = brush[(brushN - 1) * 2 + 1];
            if (Math.hypot(x - lx, y - ly) < 1.5f / zoom) return;
            float mx = (lx + x) / 2f, my = (ly + y) / 2f;
            if (brushN == 1) brushPath.lineTo(mx, my);
            else brushPath.quadTo(lx, ly, mx, my);
        } else {
            brushPath.moveTo(x, y);
        }
        if (brushN * 2 + 2 > brush.length) brush = java.util.Arrays.copyOf(brush, brush.length * 2);
        brush[brushN * 2] = x;
        brush[brushN * 2 + 1] = y;
        brushN++;
    }

    private void commitBrush() {
        Shape s;
        if (brushN < 2 || !moved) {
            // A tap leaves a dot.
            s = new Shape(Shape.ELLIPSE);
            s.cx = startDocX;
            s.cy = startDocY;
            s.w = s.h = Math.max(lineWidth(), 4f);
            s.fill = lineColor();
        } else {
            float[] p = simplify(brush, brushN, 1.2f / zoom);
            float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
            for (int i = 0; i < p.length; i += 2) {
                minX = Math.min(minX, p[i]);
                maxX = Math.max(maxX, p[i]);
                minY = Math.min(minY, p[i + 1]);
                maxY = Math.max(maxY, p[i + 1]);
            }
            s = new Shape(Shape.PATH);
            s.cx = (minX + maxX) / 2f;
            s.cy = (minY + maxY) / 2f;
            s.w = Math.max(maxX - minX, 0.01f);
            s.h = Math.max(maxY - minY, 0.01f);
            for (int i = 0; i < p.length; i += 2) {
                p[i] = (p[i] - s.cx) / s.w;
                p[i + 1] = (p[i + 1] - s.cy) / s.h;
            }
            s.pts = p;
            s.stroke = lineColor();
            s.strokeWidth = lineWidth();
        }
        brushN = 0;
        brushPath.rewind();
        doc.shapes.add(s);
        if (listener != null) listener.onDocChanged();
    }

    /** Ramer-Douglas-Peucker: drops points that do not change the shape of the stroke. */
    static float[] simplify(float[] p, int n, float eps) {
        if (n < 3) return java.util.Arrays.copyOf(p, n * 2);
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        int[] stack = new int[n * 2];
        int top = 0;
        stack[top++] = 0;
        stack[top++] = n - 1;
        while (top > 0) {
            int last = stack[--top], first = stack[--top];
            float ax = p[first * 2], ay = p[first * 2 + 1], bx = p[last * 2], by = p[last * 2 + 1];
            float abx = bx - ax, aby = by - ay, len2 = abx * abx + aby * aby;
            float worst = -1f;
            int index = -1;
            for (int i = first + 1; i < last; i++) {
                float qx = p[i * 2] - ax, qy = p[i * 2 + 1] - ay;
                float t = len2 > 0f ? Math.max(0f, Math.min(1f, (qx * abx + qy * aby) / len2)) : 0f;
                float ex = qx - t * abx, ey = qy - t * aby;
                float d = ex * ex + ey * ey;
                if (d > worst) {
                    worst = d;
                    index = i;
                }
            }
            if (index >= 0 && worst > eps * eps) {
                keep[index] = true;
                stack[top++] = first;
                stack[top++] = index;
                stack[top++] = index;
                stack[top++] = last;
            }
        }
        int count = 0;
        for (boolean k : keep) if (k) count++;
        float[] out = new float[count * 2];
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (!keep[i]) continue;
            out[j++] = p[i * 2];
            out[j++] = p[i * 2 + 1];
        }
        return out;
    }
}
