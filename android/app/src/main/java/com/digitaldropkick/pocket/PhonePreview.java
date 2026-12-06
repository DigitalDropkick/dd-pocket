package com.digitaldropkick.pocket;

import android.app.Activity;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.view.TextureView;

import java.io.IOException;
import java.util.function.Consumer;

/** Local viewfinder for devices without synchronized AR poses. Never records frames. */
@SuppressWarnings("deprecation")
final class PhonePreview extends TextureView implements TextureView.SurfaceTextureListener {
    private final Activity owner;
    private final Consumer<String> status;
    private Camera camera;
    private boolean closed;

    PhonePreview(Activity owner, Consumer<String> status) {
        super(owner);
        this.owner = owner;
        this.status = status;
        setSurfaceTextureListener(this);
        setContentDescription("Rear camera preview");
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (closed) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int id = 0;
            for (; id < Camera.getNumberOfCameras(); id++) {
                Camera.getCameraInfo(id, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) break;
            }
            if (id >= Camera.getNumberOfCameras())
                throw new IllegalStateException("No rear camera");
            camera = Camera.open(id);
            int degrees = 90 * owner.getWindowManager().getDefaultDisplay().getRotation();
            int rotation = (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(rotation);
            camera.setErrorCallback((error, device) -> failed());
            camera.setPreviewTexture(texture);
            camera.startPreview();
            fit(width, height, rotation);
            status.accept("Camera preview · spatial tracking unavailable");
        } catch (RuntimeException | IOException ex) {
            failed();
        }
    }

    private void fit(int w, int h, int rotation) {
        Camera.Size size = camera.getParameters().getPreviewSize();
        double ratio =
                rotation % 180 == 0
                        ? (double) size.width / size.height
                        : (double) size.height / size.width;
        android.graphics.Matrix m = new android.graphics.Matrix();
        float x = (float) (h * ratio / w);
        m.setScale(Math.max(1, x), Math.max(1, 1 / x), w / 2f, h / 2f);
        setTransform(m);
    }

    private void failed() {
        release();
        if (!closed) status.accept("Camera unavailable · signal graph still active");
    }

    private void release() {
        Camera device = camera;
        camera = null;
        if (device != null) {
            try {
                device.setErrorCallback(null);
            } finally {
                device.release();
            }
        }
    }

    void close() {
        closed = true;
        release();
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        release();
        return true;
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {
        if (camera != null) {
            release();
            onSurfaceTextureAvailable(t, w, h);
        }
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture texture) {}
}
