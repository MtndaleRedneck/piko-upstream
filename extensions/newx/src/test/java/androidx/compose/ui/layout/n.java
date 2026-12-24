package androidx.compose.ui.layout;

public final class n {
    public static final class Bounds {
        public final float a, b, c, d;
        Bounds(h0 coords) { a = coords.left; b = coords.top; c = coords.right; d = coords.bottom; }
    }
    public static Bounds g(h0 coords, boolean clipped) { return new Bounds(coords); }
}
