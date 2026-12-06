package app.logostudio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Drives the editor the way a finger would and checks what ends up in the document. */
@RunWith(RobolectricTestRunner.class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class EditorTest {
    private MainActivity activity;
    private CanvasView canvas;
    private long downTime;

    @Before
    public void setUp() {
        activity = Robolectric.buildActivity(MainActivity.class).setup().get();
        ShadowLooper.idleMainLooper();
        canvas = findCanvas(activity.getWindow().getDecorView());
        assertNotNull(canvas);
        assertTrue("canvas must be laid out", canvas.getWidth() > 0 && canvas.getHeight() > 0);
    }

    // ------------------------------------------------------------------ helpers

    private static CanvasView findCanvas(View v) {
        if (v instanceof CanvasView) return (CanvasView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                CanvasView c = findCanvas(g.getChildAt(i));
                if (c != null) return c;
            }
        }
        return null;
    }

    private static View findByDescription(View v, String description) {
        if (description.contentEquals(String.valueOf(v.getContentDescription()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = findByDescription(g.getChildAt(i), description);
                if (c != null) return c;
            }
        }
        return null;
    }

    private void click(String description) {
        View v = findByDescription(activity.getWindow().getDecorView(), description);
        assertNotNull("no view described as " + description, v);
        assertTrue(v.performClick());
        ShadowLooper.idleMainLooper();
    }

    private void send(int action, float docX, float docY) {
        float[] p = canvas.docToScreen(docX, docY);
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, p[0], p[1], 0);
        canvas.dispatchTouchEvent(e);
        e.recycle();
    }

    /** A one-finger drag through the given document points. */
    private void drag(float... xy) {
        send(MotionEvent.ACTION_DOWN, xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) {
            // Approach every point in small steps, like a real finger.
            float fx = xy[i - 2], fy = xy[i - 1];
            for (int step = 1; step <= 8; step++) {
                float t = step / 8f;
                send(MotionEvent.ACTION_MOVE, fx + (xy[i] - fx) * t, fy + (xy[i + 1] - fy) * t);
            }
        }
        send(MotionEvent.ACTION_UP, xy[xy.length - 2], xy[xy.length - 1]);
    }

    private void tap(float docX, float docY) {
        send(MotionEvent.ACTION_DOWN, docX, docY);
        send(MotionEvent.ACTION_UP, docX, docY);
    }

    private void twoFingers(int action, float ax, float ay, float bx, float by) {
        MotionEvent.PointerProperties[] props = {new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()};
        props[0].id = 0;
        props[1].id = 1;
        MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        coords[0].x = ax;
        coords[0].y = ay;
        coords[1].x = bx;
        coords[1].y = by;
        MotionEvent e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, 2, props, coords,
                0, 0, 1f, 1f, 0, 0, 0, 0);
        canvas.dispatchTouchEvent(e);
        e.recycle();
    }

    private Shape rect(float x0, float y0, float x1, float y1) {
        canvas.setTool(CanvasView.T_RECT);
        drag(x0, y0, x1, y1);
        return canvas.getSelected();
    }

    private Shape only() {
        assertEquals(1, canvas.doc.shapes.size());
        return canvas.doc.shapes.get(0);
    }

    // ------------------------------------------------------------------ drawing

    @Test
    public void draggingWithRectToolCreatesRectangle() {
        canvas.setTool(CanvasView.T_RECT);
        drag(200, 200, 600, 500);
        Shape s = only();
        assertEquals(Shape.RECT, s.type);
        assertEquals(400f, s.cx, 1f);
        assertEquals(350f, s.cy, 1f);
        assertEquals(400f, s.w, 1f);
        assertEquals(300f, s.h, 1f);
        assertEquals("tool returns to selection", CanvasView.T_SELECT, canvas.getTool());
        assertSame(s, canvas.getSelected());
    }

    @Test
    public void nearlySquareDragBecomesExactCircle() {
        canvas.setTool(CanvasView.T_ELLIPSE);
        drag(300, 300, 600, 590);
        Shape s = only();
        assertEquals(Shape.ELLIPSE, s.type);
        assertEquals(s.w, s.h, 0.01f);
    }

    @Test
    public void tapPlacesDefaultSizedShapes() {
        int[] tools = {CanvasView.T_LINE, CanvasView.T_RECT, CanvasView.T_ELLIPSE, CanvasView.T_TRIANGLE,
                CanvasView.T_POLYGON, CanvasView.T_STAR};
        for (int tool : tools) {
            canvas.setTool(tool);
            tap(512, 512);
        }
        assertEquals(tools.length, canvas.doc.shapes.size());
        for (Shape s : canvas.doc.shapes) {
            assertEquals(512f, s.cx, 1f);
            assertEquals(320f, s.w, 1f);
            assertTrue("every new shape is visible", s.hasFill() || s.hasStroke());
        }
        assertEquals(3, canvas.doc.shapes.get(3).sides);
    }

    @Test
    public void brushDrawsSmoothedPathAndStaysActive() {
        canvas.setTool(CanvasView.T_BRUSH);
        drag(200, 600, 350, 300, 500, 600, 650, 300, 800, 600);
        Shape s = only();
        assertEquals(Shape.PATH, s.type);
        assertTrue(s.hasStroke());
        assertFalse(s.hasFill());
        int points = s.pts.length / 2;
        assertTrue("stroke is simplified, got " + points, points >= 5 && points < 33);
        assertEquals(500f, s.cx, 2f);
        assertEquals(600f, s.w, 2f);
        assertEquals(CanvasView.T_BRUSH, canvas.getTool());
        assertNull(canvas.getSelected());
        // The stroke is hit on the line itself but not in the empty space between the zigzags.
        assertTrue(s.hit(350, 300, 10));
        assertFalse(s.hit(350, 580, 10));
    }

    @Test
    public void brushTapLeavesDot() {
        canvas.setTool(CanvasView.T_BRUSH);
        tap(300, 300);
        Shape s = only();
        assertEquals(Shape.ELLIPSE, s.type);
        assertEquals(canvas.lineWidth(), s.w, 0.01f);
    }

    @Test
    public void lineSnapsToHorizontal() {
        canvas.setTool(CanvasView.T_LINE);
        drag(200, 500, 800, 510);
        Shape s = only();
        assertEquals(Shape.LINE, s.type);
        assertEquals(0f, s.rotation, 0.001f);
        assertEquals(500f, s.cy, 0.5f);
    }

    // ------------------------------------------------------------------ editing

    @Test
    public void draggingSelectedShapeMovesIt() {
        Shape s = rect(200, 200, 400, 400);
        drag(300, 300, 380, 420);
        assertEquals(380f, s.cx, 1f);
        assertEquals(420f, s.cy, 1f);
        assertEquals(200f, s.w, 1f);
    }

    @Test
    public void movingNearTheMiddleSnapsToCentre() {
        Shape s = rect(200, 200, 400, 400);
        drag(300, 300, 510, 514);
        assertEquals(512f, s.cx, 0.001f);
        assertEquals(512f, s.cy, 0.001f);
    }

    @Test
    public void cornerHandleScalesProportionallyAroundOppositeCorner() {
        Shape s = rect(200, 200, 600, 400);
        drag(600, 400, 1000, 600);
        assertEquals(800f, s.w, 2f);
        assertEquals(400f, s.h, 2f);
        assertEquals("top-left corner stays", 200f, s.cx - s.w / 2f, 1f);
        assertEquals(200f, s.cy - s.h / 2f, 1f);
    }

    @Test
    public void sideHandleStretchesOneAxis() {
        Shape s = rect(200, 200, 600, 600);
        drag(600, 400, 800, 430);
        assertEquals(600f, s.w, 2f);
        assertEquals(400f, s.h, 0.01f);
        assertEquals(200f, s.cx - s.w / 2f, 1f);
    }

    @Test
    public void rotationHandleRotatesAndSnaps() {
        Shape s = rect(300, 400, 700, 600);
        float gap = 30f * 3f / canvas.getZoom(); // the handle floats 30dp above the box
        drag(500, 400 - gap, 800, 505);
        assertEquals(90f, s.rotation, 0.001f);
        assertEquals(500f, s.cx, 0.001f);
        // A rotated box is hit along its new orientation.
        assertTrue(s.hit(500, 320, 0));
        assertFalse(s.hit(680, 500, 0));
    }

    @Test
    public void lineEndpointCanBeDragged() {
        canvas.setTool(CanvasView.T_LINE);
        drag(200, 200, 600, 200);
        Shape s = only();
        drag(600, 200, 600, 600); // grab the right end and pull it down
        assertEquals(400f, s.cx, 2f);
        assertEquals(400f, s.cy, 2f);
        assertEquals(565.7f, s.w, 3f);
    }

    @Test
    public void tapOnEmptySpaceDeselectsAndTapOnShapeSelects() {
        Shape a = rect(100, 100, 300, 300);
        Shape b = rect(600, 600, 900, 900);
        assertSame(b, canvas.getSelected());
        tap(450, 450);
        assertNull(canvas.getSelected());
        tap(200, 200);
        assertSame(a, canvas.getSelected());
    }

    @Test
    public void topmostShapeWinsAndReorderChangesIt() {
        Shape a = rect(200, 200, 600, 600);
        Shape b = rect(400, 400, 800, 800);
        tap(900, 100);
        tap(500, 500);
        assertSame(b, canvas.getSelected());
        canvas.reorderSelected(-1);
        tap(900, 100);
        tap(500, 500);
        assertSame(a, canvas.getSelected());
    }

    @Test
    public void duplicateDeleteAndFlip() {
        Shape s = rect(200, 200, 400, 400);
        canvas.duplicateSelected();
        assertEquals(2, canvas.doc.shapes.size());
        Shape copy = canvas.getSelected();
        assertTrue(copy != s && copy.cx > s.cx);
        copy.rotation = 30f;
        canvas.flipSelected(true);
        assertTrue(copy.flipX);
        assertEquals(-30f, copy.rotation, 0.001f);
        canvas.deleteSelected();
        assertEquals(1, canvas.doc.shapes.size());
        assertNull(canvas.getSelected());
    }

    @Test
    public void undoAndRedoStepThroughChanges() {
        rect(200, 200, 400, 400);
        canvas.setTool(CanvasView.T_ELLIPSE);
        drag(500, 500, 800, 700);
        assertEquals(2, canvas.doc.shapes.size());
        click("Отменить");
        assertEquals(1, canvas.doc.shapes.size());
        click("Отменить");
        assertEquals(0, canvas.doc.shapes.size());
        click("Отменить");
        assertEquals(0, canvas.doc.shapes.size());
        click("Вернуть");
        click("Вернуть");
        assertEquals(2, canvas.doc.shapes.size());
        assertEquals(Shape.ELLIPSE, canvas.doc.shapes.get(1).type);
    }

    @Test
    public void pinchZoomsWithoutTouchingTheDocument() {
        Shape s = rect(200, 200, 400, 400);
        String before = canvas.doc.serialize();
        float zoom = canvas.getZoom();
        float cx = canvas.getWidth() / 2f, cy = canvas.getHeight() / 2f;
        send(MotionEvent.ACTION_DOWN, 300, 300);
        twoFingers(MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                cx - 100, cy, cx + 100, cy);
        twoFingers(MotionEvent.ACTION_MOVE, cx - 200, cy, cx + 200, cy);
        twoFingers(MotionEvent.ACTION_MOVE, cx - 300, cy, cx + 300, cy);
        twoFingers(MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                cx - 300, cy, cx + 300, cy);
        MotionEvent up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx - 300, cy, 0);
        canvas.dispatchTouchEvent(up);
        up.recycle();
        assertEquals(zoom * 3f, canvas.getZoom(), 0.01f);
        assertEquals(before, canvas.doc.serialize());
        assertSame(s, canvas.getSelected());
        canvas.fit();
        assertEquals(zoom, canvas.getZoom(), 0.0001f);
    }

    @Test
    public void textIsAddedSelectedAndFitsTheArtboard() {
        canvas.setTool(CanvasView.T_TEXT);
        Shape s = canvas.addText(512, 512, "Очень длинное название компании", 0, true, false);
        assertSame(s, canvas.getSelected());
        assertEquals(CanvasView.T_SELECT, canvas.getTool());
        assertTrue("text width " + s.w, s.w > 100f && s.w <= Doc.SIZE * 0.9f + 1f);
        float ratio = s.w / s.h;
        drag(s.cx + s.w / 2f, s.cy + s.h / 2f, s.cx + s.w / 2f - 200, s.cy + s.h / 2f - 200 / ratio);
        assertEquals("text keeps its proportions", ratio, s.w / s.h, ratio * 0.03f);
    }

    // ------------------------------------------------------------------ files

    @Test
    public void documentSurvivesSerialization() throws Exception {
        buildSampleLogo();
        String json = canvas.doc.serialize();
        Doc copy = Doc.parse(json);
        assertEquals(json, copy.serialize());
        assertEquals(canvas.doc.shapes.size(), copy.shapes.size());
    }

    @Test
    public void svgContainsEveryVisibleShape() {
        buildSampleLogo();
        canvas.doc.shapes.get(1).visible = false;
        String svg = SvgExporter.export(canvas.doc);
        assertTrue(svg.startsWith("<?xml"));
        assertTrue(svg.contains("viewBox=\"0 0 1024 1024\""));
        int paths = svg.split("<path ", -1).length - 1;
        assertEquals(canvas.doc.shapes.size() - 1, paths);
        assertTrue("background is exported", svg.contains("<rect width=\"1024\" height=\"1024\" fill=\"#101828\""));
        assertFalse(svg.contains("NaN"));
    }

    @Test
    public void pngRenderHasTransparentBackgroundUnlessOneIsSet() {
        rect(200, 200, 800, 800);
        Bitmap b = canvas.doc.render(256);
        assertEquals(0, b.getPixel(10, 10));
        assertEquals(0xFF2F6BFF, b.getPixel(128, 128));
        canvas.doc.background = 0xFFFFFFFF;
        assertEquals(0xFFFFFFFF, canvas.doc.render(256).getPixel(10, 10));
    }

    @Test
    public void workSurvivesRestartThroughAutosave() {
        rect(200, 200, 400, 400);
        String saved = canvas.doc.serialize();
        activity.onPause();
        MainActivity second = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(saved, findCanvas(second.getWindow().getDecorView()).doc.serialize());
    }

    /** A small logo that uses every kind of shape. */
    private void buildSampleLogo() {
        canvas.doc.background = 0xFF101828;
        canvas.curFill = 0xFFFFC53D;
        canvas.setTool(CanvasView.T_ELLIPSE);
        drag(262, 150, 762, 650);
        canvas.curFill = 0xFF101828;
        canvas.setTool(CanvasView.T_STAR);
        drag(362, 250, 662, 550);
        canvas.getSelected().rotation = 18f;
        canvas.curFill = 0xFF4C8DFF;
        canvas.curCorner = 0.5f;
        canvas.setTool(CanvasView.T_RECT);
        drag(150, 560, 420, 660);
        canvas.getSelected().opacity = 0.6f;
        canvas.curFill = 0;
        canvas.curStroke = 0xFFFF5D8F;
        canvas.curStrokeWidth = 14f;
        canvas.setTool(CanvasView.T_POLYGON);
        drag(640, 520, 860, 720);
        canvas.setTool(CanvasView.T_TRIANGLE);
        drag(700, 120, 880, 280);
        canvas.getSelected().flipY = true;
        canvas.setTool(CanvasView.T_LINE);
        drag(150, 760, 874, 760);
        canvas.setTool(CanvasView.T_BRUSH);
        drag(170, 240, 220, 150, 270, 240, 320, 150, 370, 240);
        canvas.curFill = 0xFFFFFFFF;
        canvas.addText(512, 870, "Лого Studio", 0, true, false);
        canvas.select(null);
    }

    // ------------------------------------------------------------------ pictures for a human

    /** Writes screenshots when run with -Dlogo.out=dir; they are looked at, not asserted on. */
    @Test
    public void writePicturesForReview() throws Exception {
        String out = System.getProperty("logo.out");
        if (out == null || out.isEmpty()) return;
        File dir = new File(out);
        dir.mkdirs();
        screenshot(new File(dir, "1-empty.png"));
        buildSampleLogo();
        screenshot(new File(dir, "2-logo.png"));
        canvas.select(canvas.doc.shapes.get(1));
        canvas.showGrid = true;
        screenshot(new File(dir, "3-selected.png"));
        canvas.setTool(CanvasView.T_STAR);
        screenshot(new File(dir, "4-tool.png"));
        save(canvas.doc.render(1024), new File(dir, "export.png"));
        try (OutputStream o = new FileOutputStream(new File(dir, "export.svg"))) {
            o.write(SvgExporter.export(canvas.doc).getBytes(StandardCharsets.UTF_8));
        }
        for (int i = 0; i <= Icons.FIT; i++) {
            Bitmap b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Icons icon = new Icons(i, 0xFFFFFFFF);
            icon.setBounds(0, 0, 96, 96);
            Canvas c = new Canvas(b);
            c.drawColor(0xFF22242A);
            icon.draw(c);
            save(b, new File(dir, String.format("icon-%02d.png", i)));
        }
    }

    private void screenshot(File file) throws Exception {
        ShadowLooper.idleMainLooper();
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        save(b, file);
    }

    private static void save(Bitmap b, File file) throws Exception {
        try (OutputStream o = new FileOutputStream(file)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
        }
    }
}
