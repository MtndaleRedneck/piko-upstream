package androidx.compose.foundation.lazy;

public final class y {
    private final int index;
    private final int height;
    private final Object key;
    public final int p;
    public y(int index, int offset) { this(index, offset, 100); }
    public y(int index, int offset, int height) { this(index, offset, height, index); }
    public y(int index, int offset, int height, Object key) {
        this.index = index; this.p = offset; this.height = height; this.key = key;
    }
    public Object getKey() { return key; }
    public int getIndex() { return index; }
    public int a() { return height; }
    public int m() { return height; }
}
