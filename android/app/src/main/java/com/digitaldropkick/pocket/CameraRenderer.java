package com.digitaldropkick.pocket;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;
import android.os.SystemClock;

import com.google.ar.core.Anchor;
import com.google.ar.core.Camera;
import com.google.ar.core.Frame;
import com.google.ar.core.Pose;
import com.google.ar.core.Session;
import com.google.ar.core.TrackingFailureReason;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.CameraNotAvailableException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.IntSupplier;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Owns the GL texture and a single session-local anchor shared by all receiver positions. */
final class CameraRenderer implements GLSurfaceView.Renderer {
    interface Display {
        void frame(List<CameraMap.Marker> markers, String status, float turn);

        void failed(String reason);
    }

    private final Session session;
    private final boolean realtime;
    private final IntSupplier rotation;
    private final Display display;
    private final CameraBackground preview = new CameraBackground();
    private final CameraTrail trail;
    private final float[] view = new float[16], projection = new float[16], clip = new float[16];
    private final float[] world = new float[4], screen = new float[4];
    private Anchor origin;
    private int width, height, lastRotation = -1;
    private boolean failed, tracked;
    private long published;
    private String lastStatus = "";

    CameraRenderer(
            Session session,
            boolean realtime,
            IntSupplier rotation,
            String address,
            boolean mesh,
            Display display) {
        this.session = session;
        this.realtime = realtime;
        this.rotation = rotation;
        this.display = display;
        trail = new CameraTrail(address, mesh);
    }

    void clearTrail() {
        trail.clear();
    }

    void sample(String address, long stamp, long arrival, int dbm) {
        trail.sample(address, stamp, arrival, dbm);
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        if (failed) return;
        try {
            reset();
            session.setCameraTextureName(preview.create());
            GLES20.glClearColor(.025f, .04f, .06f, 1);
        } catch (RuntimeException ex) {
            fail("Camera preview could not start.");
        }
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int w, int h) {
        width = w;
        height = h;
        lastRotation = -1;
        GLES20.glViewport(0, 0, w, h);
    }

    private void reset() {
        trail.clear();
        if (origin != null) origin.detach();
        origin = null;
        tracked = false;
    }

    private void fail(String reason) {
        failed = true;
        display.failed(reason);
    }

    private void waiting(String status) {
        if (tracked) reset();
        if (!status.equals(lastStatus)) {
            lastStatus = status;
            display.frame(Collections.emptyList(), status, Float.NaN);
        }
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (failed || width <= 0 || height <= 0) return;
        try {
            int orientation = rotation.getAsInt();
            if (orientation != lastRotation) {
                session.setDisplayGeometry(orientation, width, height);
                lastRotation = orientation;
            }
            Frame frame = session.update();
            if (frame.getTimestamp() == 0) {
                waiting("Waiting for camera frames");
                return;
            }
            preview.draw(frame);
            Camera camera = frame.getCamera();
            if (!realtime) {
                waiting("Camera clock unverified · use the signal meter");
                return;
            }
            if (camera.getTrackingState() != TrackingState.TRACKING) {
                TrackingFailureReason why = camera.getTrackingFailureReason();
                String hint =
                        why == TrackingFailureReason.INSUFFICIENT_LIGHT
                                ? "More light needed"
                                : why == TrackingFailureReason.EXCESSIVE_MOTION
                                        ? "Move more slowly"
                                        : "Aim at a well-lit, textured surface";
                waiting("Tracking paused · " + hint);
                return;
            }
            long at = frame.getAndroidCameraTimestamp(), now = SystemClock.elapsedRealtimeNanos();
            if (!CameraTrail.clockValid(at, now)) {
                waiting("Waiting for synchronized camera frames");
                return;
            }
            if (origin != null && origin.getTrackingState() != TrackingState.TRACKING) {
                reset();
                waiting("Tracking interrupted · rebuilding the trail");
                return;
            }
            Pose position = camera.getPose();
            if (origin == null)
                origin = session.createAnchor(Pose.makeTranslation(position.getTranslation()));
            Pose root = origin.getPose();
            float[] here = root.inverse().transformPoint(position.getTranslation());
            tracked = true;
            trail.frame(new CameraTrail.Position(at, here[0], here[1], here[2]), now);
            if (now - published < 100 * CameraTrail.MS) return;
            published = now;
            camera.getViewMatrix(view, 0);
            camera.getProjectionMatrix(projection, 0, .05f, 100f);
            Matrix.multiplyMM(clip, 0, projection, 0, view, 0);
            List<CameraMap.Marker> markers = new ArrayList<>(trail.spots.size());
            for (CameraTrail.Spot s : trail.spots) {
                float[] p =
                        root.transformPoint(new float[] {s.position.x, s.position.y, s.position.z});
                System.arraycopy(p, 0, world, 0, 3);
                world[3] = 1;
                Matrix.multiplyMV(screen, 0, clip, 0, world, 0);
                float x = Float.NaN, y = Float.NaN;
                if (screen[3] > .05f) {
                    x = .5f * (1 + screen[0] / screen[3]);
                    y = .5f * (1 - screen[1] / screen[3]);
                    if (x < 0 || x > 1 || y < 0 || y > 1) {
                        x = Float.NaN;
                        y = Float.NaN;
                    }
                }
                markers.add(new CameraMap.Marker(s, x, y));
            }
            CameraTrail.Guidance guidance = trail.guidance(now);
            String status = guidance.text;
            float turn = Float.NaN;
            if (guidance.target != null) {
                CameraTrail.Position target = guidance.target.position;
                float[] dest = root.transformPoint(new float[] {target.x, target.y, target.z});
                double dx = dest[0] - position.tx(), dz = dest[2] - position.tz();
                float[] forward =
                        camera.getDisplayOrientedPose().rotateVector(new float[] {0, 0, -1});
                turn = CameraTrail.turnDegrees(forward[0], forward[2], dx, dz);
                if (Math.hypot(dx, dz) <= CameraTrail.SPOT_RADIUS) status += " · you're here";
                else if (!Float.isFinite(turn)) status += " · hold phone upright";
            }
            lastStatus = status;
            display.frame(markers, status, turn);
        } catch (CameraNotAvailableException ex) {
            fail("The camera became unavailable.");
        } catch (RuntimeException ex) {
            fail("Camera tracking stopped. Reopen Camera locator to retry.");
        }
    }
}
