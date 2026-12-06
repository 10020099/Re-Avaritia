package committee.nova.mods.avaritia.ward.client;

/** Screen-space policy. No game, GL, mod IDs or texture-name heuristics. */
public final class OcclusionPolicy {
    private OcclusionPolicy() {
    }

    /** Normalized screen coordinates, after transforms and clipping. */
    public record Rect(double left, double top, double right, double bottom) {
        public static Rect of(double x0, double y0, double x1, double y1) {
            return new Rect(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1));
        }

        public Rect intersect(Rect other) {
            return new Rect(Math.max(left, other.left), Math.max(top, other.top),
                    Math.min(right, other.right), Math.min(bottom, other.bottom));
        }

        public double width() {
            return Math.max(0.0, right - left);
        }

        public double height() {
            return Math.max(0.0, bottom - top);
        }

        public double area() {
            return width() * height();
        }

        public boolean finite() {
            return Double.isFinite(left) && Double.isFinite(top)
                    && Double.isFinite(right) && Double.isFinite(bottom);
        }
    }

    public static final Rect SCREEN = new Rect(0.0, 0.0, 1.0, 1.0);
    private static final Rect CENTER = new Rect(0.2, 0.2, 0.8, 0.8);

    public static boolean obstructs(Rect bounds, Rect clip, boolean textured, double alpha) {
        if (bounds == null || !bounds.finite() || !Double.isFinite(alpha) || alpha <= 0.0) {
            return false;
        }
        Rect visible = bounds.intersect(SCREEN);
        if (clip != null) {
            if (!clip.finite()) {
                return false;
            }
            visible = visible.intersect(clip);
        }
        double w = visible.width();
        double h = visible.height();
        if (w <= 0.0 || h <= 0.0) {
            return false;
        }
        if (visible.area() >= (textured ? 0.20 : 0.12)) {
            return true;
        }
        // A one-pixel signal band remains visible at high resolution and at the
        // start/end of a fade. No positive alpha or minimum thickness is safe to ignore.
        if (w >= 0.85 && h <= 0.12 || h >= 0.85 && w <= 0.08) {
            return true;
        }
        // Letterbox bars and side curtains; small widgets do not meet either span.
        if (w >= 0.80 && h >= 0.04 || h >= 0.80 && w >= 0.06) {
            return true;
        }
        // An opaque central panel can hide the crosshair without covering most of the screen.
        return alpha >= 0.35 && visible.intersect(CENTER).area() >= 0.08;
    }

    /** Per-source occupied cells, not a bounding box: distant small widgets do not cover the gap. */
    public static final class Coverage {
        private static final int COLUMNS = 40;
        private static final int ROWS = 24;
        private final boolean[] cells = new boolean[COLUMNS * ROWS];
        private int occupied;
        private int central;

        public boolean add(Rect rectangle, boolean textured, double alpha) {
            if (rectangle == null || !rectangle.finite() || !Double.isFinite(alpha) || alpha <= 0.0) {
                return false;
            }
            Rect visible = rectangle.intersect(SCREEN);
            for (int y = 0; y < ROWS; y++) {
                double py = (y + 0.5) / ROWS;
                if (py < visible.top || py > visible.bottom) {
                    continue;
                }
                for (int x = 0; x < COLUMNS; x++) {
                    double px = (x + 0.5) / COLUMNS;
                    int index = y * COLUMNS + x;
                    if (px < visible.left || px > visible.right || cells[index]) {
                        continue;
                    }
                    cells[index] = true;
                    occupied++;
                    if (px >= CENTER.left && px <= CENTER.right && py >= CENTER.top && py <= CENTER.bottom) {
                        central++;
                    }
                }
            }
            return occupied / (double) cells.length >= (textured ? 0.20 : 0.12)
                    || alpha >= 0.35 && central / (double) cells.length >= 0.08;
        }
    }

    /** Exact, case-sensitive glob matching. A rule cannot create a per-tick trust window. */
    public static boolean wildcard(String pattern, String value) {
        int p = 0;
        int v = 0;
        int star = -1;
        int retry = 0;
        while (v < value.length()) {
            if (p < pattern.length() && pattern.charAt(p) == value.charAt(v)) {
                p++;
                v++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                retry = v;
            } else if (star >= 0) {
                p = star + 1;
                v = ++retry;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') {
            p++;
        }
        return p == pattern.length();
    }
}
