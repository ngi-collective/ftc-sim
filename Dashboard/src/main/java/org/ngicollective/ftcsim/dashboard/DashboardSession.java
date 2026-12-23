package org.ngicollective.ftcsim.dashboard;

import org.ngicollective.ftcsim.camerastream.MjpegServer;
import org.ngicollective.ftcsim.dashboard.protocol.CameraStreamInfo;

/**
 * A running simulation as the socket serves it: the backend, and the camera stream beside it.
 *
 * <p>What {@link DashboardMain} builds once it has a robot, either at startup or, through
 * {@link DashboardSetup}, when a robot config saved in the builder lets the session start.</p>
 */
final class DashboardSession {

    final DashboardBackend backend;

    /** Where the stream listens, or null for a robot with no camera. */
    final CameraStreamInfo cameraStream;

    /** The stream's server, or null with {@link #cameraStream}. */
    final MjpegServer camera;

    DashboardSession(DashboardBackend backend, CameraStreamInfo cameraStream, MjpegServer camera) {
        this.backend = backend;
        this.cameraStream = cameraStream;
        this.camera = camera;
    }

    void close() {
        backend.close();
        if (camera != null) {
            camera.close();
        }
    }
}
