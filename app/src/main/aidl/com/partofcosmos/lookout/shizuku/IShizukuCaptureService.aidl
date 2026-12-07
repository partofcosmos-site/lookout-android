package com.partofcosmos.lookout.shizuku;

import android.view.Surface;

interface IShizukuCaptureService {
    void destroy() = 16777114;

    boolean startMirroring(int width, int height, int displayId, in Surface surface) = 1;
    void resizeMirroring(int width, int height, int densityDpi) = 2;
    void setSurface(in Surface surface) = 3;
    void stopMirroring() = 4;
    int getServiceUid() = 5;
}
