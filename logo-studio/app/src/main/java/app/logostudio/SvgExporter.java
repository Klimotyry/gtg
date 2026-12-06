package app.logostudio;

import android.graphics.Matrix;

import java.util.Locale;

/** Writes a document as a standalone SVG file. Every shape becomes one &lt;path&gt;. */
public final class SvgExporter {
    private SvgExporter() {
    }

    public static String export(Doc doc) {
        String size = num(Doc.SIZE);
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"").append(size)
                .append("\" height=\"").append(size)
                .append("\" viewBox=\"0 0 ").append(size).append(' ').append(size).append("\">\n");
        if (doc.background != 0) {
            sb.append("  <rect width=\"").append(size).append("\" height=\"").append(size).append('"');
            paint(sb, "fill", doc.background);
            sb.append("/>\n");
        }
        for (Shape s : doc.shapes) {
            if (!s.visible || (!s.hasFill() && !s.hasStroke())) continue;
            PathData d = new PathData(s.matrix());
            s.emit(d);
            if (d.sb.length() == 0) continue;
            sb.append("  <path d=\"").append(d.sb).append('"');
            if (s.hasFill()) paint(sb, "fill", s.fill);
            else sb.append(" fill=\"none\"");
            if (s.hasStroke()) {
                boolean round = Doc.roundStroke(s);
                paint(sb, "stroke", s.stroke);
                sb.append(" stroke-width=\"").append(num(s.strokeWidth)).append('"');
                sb.append(round ? " stroke-linecap=\"round\" stroke-linejoin=\"round\""
                        : " stroke-linejoin=\"miter\" stroke-miterlimit=\"4\"");
            }
            if (s.opacity < 0.999f) sb.append(" opacity=\"").append(num(Math.max(0f, s.opacity))).append('"');
            sb.append("/>\n");
        }
        sb.append("</svg>\n");
        return sb.toString();
    }

    private static void paint(StringBuilder sb, String attr, int argb) {
        sb.append(' ').append(attr).append("=\"")
                .append(String.format(Locale.US, "#%06X", argb & 0xFFFFFF)).append('"');
        int a = argb >>> 24;
        if (a < 255) sb.append(' ').append(attr).append("-opacity=\"").append(num(a / 255f)).append('"');
    }

    static String num(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return "0";
        String s = String.format(Locale.US, "%.2f", v);
        if (s.indexOf('.') >= 0) {
            int end = s.length();
            while (s.charAt(end - 1) == '0') end--;
            if (s.charAt(end - 1) == '.') end--;
            s = s.substring(0, end);
        }
        return s.equals("-0") ? "0" : s;
    }

    /** Collects path commands, mapping local coordinates into document coordinates. */
    private static final class PathData implements Shape.Sink {
        final StringBuilder sb = new StringBuilder(256);
        private final Matrix m;
        private final float[] p = new float[6];

        PathData(Matrix m) {
            this.m = m;
        }

        private void cmd(char c, int n) {
            m.mapPoints(p, 0, p, 0, n);
            if (sb.length() > 0) sb.append(' ');
            sb.append(c);
            for (int i = 0; i < n * 2; i++) {
                if (i > 0) sb.append(' ');
                sb.append(num(p[i]));
            }
        }

        @Override
        public void moveTo(float x, float y) {
            p[0] = x;
            p[1] = y;
            cmd('M', 1);
        }

        @Override
        public void lineTo(float x, float y) {
            p[0] = x;
            p[1] = y;
            cmd('L', 1);
        }

        @Override
        public void quadTo(float x1, float y1, float x, float y) {
            p[0] = x1;
            p[1] = y1;
            p[2] = x;
            p[3] = y;
            cmd('Q', 2);
        }

        @Override
        public void cubicTo(float x1, float y1, float x2, float y2, float x, float y) {
            p[0] = x1;
            p[1] = y1;
            p[2] = x2;
            p[3] = y2;
            p[4] = x;
            p[5] = y;
            cmd('C', 3);
        }

        @Override
        public void close() {
            sb.append(" Z");
        }
    }
}
