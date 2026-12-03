package com.appliedenhancements.client.plan;

/** Local canvas coordinates. Zoom keeps the point under the cursor stationary. */
public final class AelisGraphViewport {
    private double zoom = 0.85;
    private double x = 22, y = 12;
    public double zoom() { return zoom; }
    public double x() { return x; }
    public double y() { return y; }
    public double worldX(double screen) { return (screen - x) / zoom; }
    public double worldY(double screen) { return (screen - y) / zoom; }
    public void pan(double dx, double dy) {
        x = Math.clamp(x + dx, -200_000, 200_000);
        y = Math.clamp(y + dy, -200_000, 200_000);
    }
    public void zoom(double factor, double anchorX, double anchorY) {
        place(zoom * factor, anchorX, anchorY, worldX(anchorX), worldY(anchorY));
    }
    void place(double scale, double screenX, double screenY, double worldX, double worldY) {
        zoom = Math.clamp(scale, 0.25, 2.0);
        x = screenX - worldX * zoom;
        y = screenY - worldY * zoom;
    }
    public void reset() { zoom = 0.85; x = 22; y = 12; }
}
