package androidx.compose.ui.layout;

public final class h0 {
    public float top;
    public final float left, right;
    public final float bottom;
    public boolean attached = true;
    public h0(float top, float bottom) { this(0, top, 300, bottom); }
    public h0(float left, float top, float right, float bottom) {
        this.left = left; this.top = top; this.right = right; this.bottom = bottom;
    }
    public boolean K() { return attached; }
}
