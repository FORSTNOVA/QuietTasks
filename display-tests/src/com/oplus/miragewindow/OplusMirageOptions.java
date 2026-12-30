package com.oplus.miragewindow;

import android.os.Bundle;

public final class OplusMirageOptions {
    private final Bundle bundle = new Bundle();
    public static OplusMirageOptions makeAppKeepModeOptions() { return new OplusMirageOptions(); }
    public void setDensityDpi(int value) { bundle.density = value; }
    public void setXDpi(float value) { bundle.xdpi = value; }
    public void setYDpi(float value) { bundle.ydpi = value; }
    public void setDisplayWidth(int value) { bundle.width = value; }
    public void setDisplayHeight(int value) { bundle.height = value; }
    public void setRefreshRate(int value) { bundle.refreshRate = value; }
    public Bundle toBundle() { return bundle; }
}
