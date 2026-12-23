package org.ngicollective.ftcsim.app;

import android.app.Activity;
import android.os.Looper;
import android.widget.LinearLayout;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;

import org.firstinspires.ftc.robotcore.internal.system.AppUtil;
import org.mockito.Mockito;
import org.ngicollective.ftcsim.harness.OpModeHarness;
import org.ngicollective.ftcsim.vision.VisionNatives;
import org.openftc.easyopencv.SyntheticCameras;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * What the plain JVM execution target needs before a vision OpMode will run on it.
 *
 * <p>The counterpart of {@code RobotUnderTest}, which does the same job on the emulator by
 * performing a real robot start. There is no robot start here &mdash; a harness runs the OpMode
 * &mdash; so the four things a started robot would have published have to be arranged directly.
 * Everything else the SDK reaches for on the way to a frame (an application, a package manager,
 * the resource table the built-in camera calibrations live in, a Wi-Fi service, an activity
 * manager) comes from Robolectric, which is why these tests run under it.</p>
 *
 * <p>Call {@link #start()} first, then {@link #pump()} once per control cycle. Both belong on the
 * test's own thread: Robolectric's main looper is paused, and nothing posted to it runs unless
 * something drains it.</p>
 */
public final class PlainJvmVision {

    private PlainJvmVision() {
    }

    /** Arranges everything a vision OpMode expects to find, and installs the simulated camera. */
    public static void start() throws Exception {
        VisionNatives.ensureLoaded();
        provideAnActivity();
        registerAnOpModeManager();
        SyntheticCameras.install();
    }

    /**
     * Runs whatever the camera has posted to the Android main thread.
     *
     * <p>On a robot the UI thread drains that queue by itself. Under Robolectric the looper is
     * paused, so a camera that opens asynchronously never finishes opening unless the test does
     * this between control cycles.</p>
     */
    public static void pump() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * An Activity carrying the view EasyOpenCV's LiveView attaches its viewport to.
     *
     * <p>The view has to exist and has to be a {@code LinearLayout}, which is what EasyOpenCV
     * casts it to; the Robot Controller's own layout supplies both on a robot. The Activity is
     * fitted into AppUtil's fields directly because {@code AppUtil.initialize} does a great deal
     * more than this and wants a Looper of its own.</p>
     */
    private static void provideAnActivity() throws Exception {
        Activity activity = Robolectric.buildActivity(Activity.class).create().start().resume()
                .get();

        int container = activity.getResources().getIdentifier(
                "cameraMonitorViewId", "id", activity.getPackageName());
        LinearLayout monitor = new LinearLayout(activity);
        monitor.setId(container);
        activity.setContentView(monitor);

        AppUtil appUtil = AppUtil.getInstance();
        for (String name : new String[] {"rootActivity", "currentActivity"}) {
            Field field = AppUtil.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(appUtil, activity);
        }
    }

    /**
     * The OpMode manager EasyOpenCV and {@code VisionPortalImpl} both register a stopped-listener
     * with, and the stop notification a real one would send them.
     *
     * <p>Without a manager the portal throws <em>after</em> claiming the LiveView container id,
     * and the next portal in the process fails with a complaint about multiple vision portals.
     * Registering is not enough on its own, though: the listeners are how the SDK cleans up after
     * an OpMode that never called {@code visionPortal.close()} &mdash; EasyOpenCV closes the
     * camera, which takes its viewport out of the container, and the portal gives its container id
     * back. A dashboard session runs one OpMode after another in one process, so without the
     * notification the second vision OpMode found the first one's portal still holding both.</p>
     *
     * <p>Held weakly, as {@code OpModeManagerImpl} holds them: a portal registers once and never
     * unregisters, so a strong set would keep every portal a session ever built.</p>
     */
    private static void registerAnOpModeManager() throws Exception {
        final Set<OpModeManagerNotifier.Notifications> listeners =
                Collections.synchronizedSet(Collections.newSetFromMap(
                        new WeakHashMap<OpModeManagerNotifier.Notifications, Boolean>()));

        OpModeManagerImpl manager = Mockito.mock(OpModeManagerImpl.class);
        Mockito.doAnswer(invocation -> {
            listeners.add(invocation.getArgument(0));
            return null;
        }).when(manager).registerListener(Mockito.any());
        Mockito.doAnswer(invocation -> {
            listeners.remove(invocation.getArgument(0));
            return null;
        }).when(manager).unregisterListener(Mockito.any());

        Field registry = OpModeManagerImpl.class.getDeclaredField("mapActivityToOpModeManager");
        registry.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Activity, OpModeManagerImpl> byActivity =
                (Map<Activity, OpModeManagerImpl>) registry.get(null);
        byActivity.put(AppUtil.getInstance().getActivity(), manager);

        if (stopNotifier != null) {
            OpModeHarness.removeStopListener(stopNotifier);
        }
        stopNotifier = opMode -> {
            List<OpModeManagerNotifier.Notifications> snapshot;
            synchronized (listeners) {
                snapshot = new ArrayList<>(listeners);
            }
            for (OpModeManagerNotifier.Notifications listener : snapshot) {
                listener.onOpModePostStop(opMode);
            }
        };
        OpModeHarness.addStopListener(stopNotifier);
    }

    /** The one notifier this process has installed; replaced, not added to, by a second start. */
    private static OpModeHarness.StopListener stopNotifier;
}
