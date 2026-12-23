package org.ngicollective.ftcsim.camera;

import org.junit.jupiter.api.Test;
import org.ngicollective.ftcsim.sim.Pose2d;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What happens to a surface that does not fit in front of the camera.
 *
 * <p>The cases here are the ones a rasteriser that projected its corners and filled the result
 * would get catastrophically wrong rather than slightly wrong: a plane running back underneath the
 * lens has corners whose projection is meaningless, and using them anyway paints a plausible
 * polygon over entirely the wrong half of the image. Every assertion is against pixels the
 * geometry says must or must not be touched, not against the clipper's own idea of its output.</p>
 */
class SurfaceRasteriserTest {

    private static final CameraIntrinsics LENS = CameraIntrinsics.of(640, 480, 500.0);

    /** Level, at the field origin, half a metre above the surfaces used here. */
    private static final SimulatedCamera CAMERA =
            new SimulatedCamera("Webcam 1", LENS, Pose3d.facingForward(new Vec3(0.0, 0.0, 0.5)));

    private static final int BACKGROUND = 128;

    /** Nothing like the background or the frame's grey, so a stray fill is unmistakable. */
    private static final int RED = 10;
    private static final int GREEN = 200;
    private static final int BLUE = 90;

    /** A 6 m square of floor, centred on the origin: it runs back well behind the camera. */
    private static Surface floor() {
        return new Surface(new Vec3[] {
                new Vec3(-3.0, -3.0, 0.0), new Vec3(3.0, -3.0, 0.0),
                new Vec3(3.0, 3.0, 0.0), new Vec3(-3.0, 3.0, 0.0),
        }, RED, GREEN, BLUE);
    }

    @Test
    void aSurfaceEntirelyBehindTheCameraDrawsNothing() {
        Surface behind = new Surface(new Vec3[] {
                new Vec3(-3.0, -1.0, 0.0), new Vec3(-1.0, -1.0, 0.0),
                new Vec3(-1.0, 1.0, 0.0), new Vec3(-3.0, 1.0, 0.0),
        }, RED, GREEN, BLUE);
        CameraView view = CAMERA.viewFrom(Pose2d.ORIGIN);
        SyntheticFrame frame = blank();

        assertFalse(SurfaceRasteriser.draw(frame, view, behind));
        assertUntouched(frame, 0, frame.height() - 1);
    }

    @Test
    void aSurfaceStraddlingTheNearPlaneDrawsOnlyThePartInFront() {
        // Two headings, because how many corners are behind the camera changes with it: square on,
        // two of the floor's corners are behind and the clipped shape is another quad; at
        // forty-five degrees only one is, and the clip has to hand back a five-sided polygon. A
        // clipper that dropped the corner it gained would leave a wedge of background across the
        // floor, and one that projected the corners as given would paint the floor over the sky.
        double[] headings = {0.0, 45.0};
        for (double heading : headings) {
            CameraView view = CAMERA.viewFrom(new Pose2d(0.0, 0.0, Math.toRadians(heading)));
            SyntheticFrame frame = blank();

            assertTrue(SurfaceRasteriser.draw(frame, view, floor()),
                    "the floor in front of the camera should be drawn at " + heading + " degrees");

            // The camera is level and the floor is below it, so every pixel of it belongs below
            // the horizon, which for a centred principal point is the middle row.
            assertUntouched(frame, 0, (int) LENS.centreY() - 1);

            // Three points on the floor straight ahead, and the pixel directly under the camera,
            // which exists in the image only because the part behind the near plane was clipped
            // away rather than the whole surface being abandoned.
            for (double ahead : new double[] {1.5, 2.0, 2.5}) {
                Vec3 point = view.pose().position()
                        .plus(view.pose().forward().scaled(ahead))
                        .plus(new Vec3(0.0, 0.0, -0.5));
                Pixel pixel = view.project(point);
                assertFill(frame, (int) Math.round(pixel.x()), (int) Math.round(pixel.y()),
                        "the floor " + ahead + " m ahead at " + heading + " degrees");
            }
            assertFill(frame, frame.width() / 2, frame.height() - 1,
                    "the floor under the camera at " + heading + " degrees");
        }
    }

    @Test
    void aSurfaceSeenExactlyEdgeOnDrawsNothing() {
        // A camera lying on the floor sees it as a line. There is nothing there to draw, and the
        // homography-free fill would otherwise walk a bounding box spanning the whole frame.
        SimulatedCamera onTheFloor =
                new SimulatedCamera("Webcam 1", LENS, Pose3d.facingForward(Vec3.ZERO));
        SyntheticFrame frame = blank();

        assertFalse(SurfaceRasteriser.draw(frame, onTheFloor.viewFrom(Pose2d.ORIGIN), floor()));
        assertUntouched(frame, 0, frame.height() - 1);
    }

    /**
     * The fill skips and shortcuts most pixels, so it is held to a reference that does neither:
     * sixteen samples of every pixel in the frame, against every edge.
     */
    @Test
    void everyPixelMatchesSamplingTheWholeFrame() {
        // A power-of-two focal length and a plane one metre away make the projection exact, so
        // corners meant to land on pixel boundaries do.
        CameraIntrinsics lens = CameraIntrinsics.of(64, 48, 64.0);
        CameraView view = new SimulatedCamera("Webcam 1", lens, Pose3d.facingForward(Vec3.ZERO))
                .viewFrom(Pose2d.ORIGIN);
        Random random = new Random(20261223);
        int drawn = 0;
        for (int i = 0; i < 2000; i++) {
            Pixel[] outline = randomConvexOutline(random, lens);
            Vec3[] corners = new Vec3[outline.length];
            for (int c = 0; c < corners.length; c++) {
                corners[c] = new Vec3(1.0,
                        -(outline[c].x() - lens.centreX()) / lens.focalX(),
                        -(outline[c].y() - lens.centreY()) / lens.focalY());
                outline[c] = view.project(corners[c]);
            }
            int alpha = random.nextBoolean() ? Solid.OPAQUE : 102;

            SyntheticFrame expected = new SyntheticFrame(lens.width(), lens.height());
            expected.fillGrey(BACKGROUND);
            boolean touched = sampleWholeFrame(expected, outline, alpha / (double) Solid.OPAQUE);
            SyntheticFrame actual = new SyntheticFrame(lens.width(), lens.height());
            actual.fillGrey(BACKGROUND);

            String what = "polygon " + i + " " + Arrays.toString(outline);
            assertEquals(touched, SurfaceRasteriser.draw(actual, view,
                    new Surface(corners, RED, GREEN, BLUE, alpha)), what);
            assertArrayEquals(expected.rgba(), actual.rgba(), what);
            drawn += touched ? 1 : 0;
        }
        assertTrue(drawn > 1000, "most polygons should reach the frame; only " + drawn + " did");
    }

    /**
     * Three to six corners in order round an ellipse, or an upright rectangle: either winding,
     * from a few pixels to millions across, some squashed to slivers, some on whole pixels.
     */
    private static Pixel[] randomConvexOutline(Random random, CameraIntrinsics lens) {
        double centreX = random.nextDouble() * lens.width();
        double centreY = random.nextDouble() * lens.height();
        double radiusX = 3.0 * Math.pow(10.0, random.nextInt(4) == 0
                ? 6.0 * random.nextDouble() : 1.5 * random.nextDouble());
        double radiusY = radiusX * (random.nextInt(4) == 0 ? 0.02 : 0.3 + random.nextDouble());
        boolean rectangle = random.nextInt(4) == 0;
        boolean wholePixels = random.nextInt(3) == 0;

        double[] angles = rectangle
                ? new double[] {0.25 * Math.PI, 0.75 * Math.PI, 1.25 * Math.PI, 1.75 * Math.PI}
                : random.doubles(3 + random.nextInt(4), 0.0, 2.0 * Math.PI).sorted().toArray();
        double tilt = rectangle ? 0.0 : random.nextDouble() * Math.PI;
        boolean reversed = random.nextBoolean();
        Pixel[] outline = new Pixel[angles.length];
        for (int i = 0; i < angles.length; i++) {
            double acrossX = radiusX * Math.cos(angles[i]);
            double acrossY = radiusY * Math.sin(angles[i]);
            double x = centreX + acrossX * Math.cos(tilt) - acrossY * Math.sin(tilt);
            double y = centreY + acrossX * Math.sin(tilt) + acrossY * Math.cos(tilt);
            outline[reversed ? angles.length - 1 - i : i] = wholePixels
                    ? new Pixel(Math.rint(x), Math.rint(y)) : new Pixel(x, y);
        }
        return outline;
    }

    private static boolean sampleWholeFrame(SyntheticFrame frame, Pixel[] outline,
                                            double opacity) {
        double area = Pixel.signedAreaOf(outline);
        if (Math.abs(area) < 1.0) {
            return false;
        }
        boolean drew = false;
        for (int y = 0; y < frame.height(); y++) {
            for (int x = 0; x < frame.width(); x++) {
                int covered = 0;
                for (int sample = 0; sample < 16; sample++) {
                    if (contains(outline, Math.signum(area),
                            x + (sample % 4 + 0.5) / 4.0, y + (sample / 4 + 0.5) / 4.0)) {
                        covered++;
                    }
                }
                frame.blend(x, y, RED, GREEN, BLUE, opacity * covered / 16);
                drew |= covered > 0;
            }
        }
        return drew;
    }

    private static boolean contains(Pixel[] outline, double winding, double x, double y) {
        for (int i = 0; i < outline.length; i++) {
            Pixel from = outline[i];
            Pixel to = outline[(i + 1) % outline.length];
            if (winding * (to.x() - from.x()) * (y - from.y())
                    - winding * (to.y() - from.y()) * (x - from.x()) < 0.0) {
                return false;
            }
        }
        return true;
    }

    private static SyntheticFrame blank() {
        SyntheticFrame frame = new SyntheticFrame(LENS.width(), LENS.height());
        frame.fillGrey(BACKGROUND);
        return frame;
    }

    private static void assertFill(SyntheticFrame frame, int x, int y, String what) {
        assertEquals(RED, frame.redAt(x, y), what + ": red at (" + x + ", " + y + ")");
        assertEquals(GREEN, frame.greenAt(x, y), what + ": green at (" + x + ", " + y + ")");
        assertEquals(BLUE, frame.blueAt(x, y), what + ": blue at (" + x + ", " + y + ")");
    }

    private static void assertUntouched(SyntheticFrame frame, int firstRow, int lastRow) {
        for (int y = firstRow; y <= lastRow; y++) {
            for (int x = 0; x < frame.width(); x++) {
                assertEquals(BACKGROUND, frame.luminanceAt(x, y),
                        "pixel (" + x + ", " + y + ") should be untouched");
            }
        }
    }
}
