package io.github.lengsukq.opaldesk.daemon.platform;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Attaches an invisible, non-interactive AOSP {@code TYPE_STATUS_BAR} inset window to a managed
 * {@link android.hardware.display.VirtualDisplay} so apps receive a consistent
 * {@code WindowInsets.Type.statusBars()} top inset instead of suffering split-layout bugs
 * (such as WeChat's duplicate ActionBar / TaskBar header when {@code insets.top == 0}).
 */
public final class VirtualDisplayStatusBarInset {
    /**
     * Only attach shell-owned {@code TYPE_STATUS_BAR} inset windows on Android 14+ (API 34+),
     * where {@code InsetsFrameProvider} is standard. On Android 11-13 (API 30-33, e.g. Lenovo ZUI
     * Android 12), adding a {@code ViewRootImpl} inside headless shell {@code app_process} can
     * crash asynchronously on the main Looper ~1s after VirtualDisplay creation.
     */
    public static final int MIN_SUPPORTED_SDK = 34;
    private static final long ATTACH_WAIT_MS = 800L;
    private static final long INSET_LOG_INTERVAL_MS = 1_000L;

    public static boolean isSdkSupported(int sdkInt) {
        return io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.isVirtualDisplayStatusBarInsetSupported(sdkInt);
    }

    boolean requiresTaskLocalFallback(int displayId) {
        Attachment request = requestedByDisplay.get(displayId);
        return request != null && request.safeFallback;
    }

    /**
     * Shell app_process is not a normal ActivityThread application. Do not create
     * a fake process-global shared memory instance just to register a WM window.
     */
    private static boolean hasInitializedApplicationSharedMemory() {
        try {
            Class<?> cls = Class.forName("com.android.internal.os.ApplicationSharedMemory");
            return cls.getMethod("getInstance").invoke(null) != null;
        } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            return true;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return false;
        }
    }

    static boolean shouldDisableInsetAttachment(Throwable t) {
        return io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.shouldDisableStatusBarInsetOnError(t);
    }

    private static final class Attachment {
        volatile boolean safeFallback;
        // The application main looper owns the following callback state.
        int lastStatus = -1;
        int lastCaption = -1;
        int lastNav = -1;
        long lastLogMs;
    }

    private static final class Entry {
        final WindowManager wm;
        final View view;

        Entry(WindowManager wm, View view) {
            this.wm = wm;
            this.view = view;
        }
    }

    private final Context baseContext;
    private final Handler mainHandler;
    private final Map<Integer, Attachment> requestedByDisplay = new ConcurrentHashMap<>();
    private final Map<Integer, Entry> activeByDisplay = new ConcurrentHashMap<>();
    private volatile boolean windowAddUnsupported = false;

    public VirtualDisplayStatusBarInset(Context baseContext, Handler mainHandler) {
        this.baseContext = baseContext;
        this.mainHandler = (mainHandler != null) ? mainHandler : new Handler(Looper.getMainLooper());
    }

    /**
     * Attaches a transparent {@code TYPE_STATUS_BAR} inset window of {@code heightPx} pixels to {@code display}.
     * Returns {@code true} if WindowManager accepted the inset window.
     */
    public boolean attach(Display display, int heightPx) {
        if (!isSdkSupported(Build.VERSION.SDK_INT) || baseContext == null || display == null || heightPx <= 0) {
            return false;
        }
        int displayId = display.getDisplayId();
        if (displayId <= 0) return false;
        detach(displayId);
        Attachment request = new Attachment();
        requestedByDisplay.put(displayId, request);
        CountDownLatch completed = new CountDownLatch(1);
        Runnable task = () -> {
            try {
                if (requestedByDisplay.get(displayId) == request) attachOnMain(display, displayId, heightPx, request);
            } finally {
                completed.countDown();
            }
        };
        if (Looper.myLooper() == mainHandler.getLooper()) task.run();
        else if (mainHandler.post(task)) awaitAttach(completed, displayId);
        else logUnavailable(displayId, "main_looper_unavailable");
        return requestedByDisplay.get(displayId) == request && activeByDisplay.containsKey(displayId);
    }

    private void attachOnMain(Display display, int displayId, int heightPx, Attachment request) {
        if (windowAddUnsupported || (Build.VERSION.SDK_INT >= 37 && !hasInitializedApplicationSharedMemory())) {
            windowAddUnsupported = true;
            allowTaskFallback(displayId, request, "shell_window_unavailable");
            return;
        }
        try {
            WindowManager.LayoutParams params = makeLayoutParams(displayId, heightPx);
            if (configureProvider(displayId, request, params, heightPx)) {
                attachProviderView(display, displayId, request, params);
            }
        } catch (Throwable failure) {
            if (shouldDisableInsetAttachment(failure)) {
                windowAddUnsupported = true;
                allowTaskFallback(displayId, request, "shell_window_rejected");
            } else {
                // An arbitrary permission error or ambiguous WM result is not a fallback grant.
                logUnavailable(displayId, failure.getClass().getSimpleName());
            }
        }
    }

    private static boolean configureProvider(int displayId, Attachment request,
            WindowManager.LayoutParams params, int heightPx) throws ReflectiveOperationException {
        try {
            configureStatusBarInsetProvider(params, heightPx);
            return true;
        } catch (ReflectiveOperationException failure) {
            if (!io.github.lengsukq.opaldesk.daemon.geometry.DisplayGeometryUtil.isMissingStatusBarProviderApi(failure)) {
                throw failure;
            }
            allowTaskFallback(displayId, request, "provider_api_missing");
            return false;
        }
    }

    private static WindowManager.LayoutParams makeLayoutParams(int displayId, int heightPx) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, heightPx, WindowManager.LayoutParams.TYPE_STATUS_BAR,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.FILL_HORIZONTAL;
        // The provider itself must not fit the status insets it publishes.
        params.setFitInsetsTypes(0);
        params.setTitle("OpalDeskStatusInset-" + displayId);
        return params;
    }

    private void attachProviderView(Display display, int displayId, Attachment request,
            WindowManager.LayoutParams params) {
        Context context = AndroidServices.fixShellContext(baseContext.createDisplayContext(display));
        WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            logUnavailable(displayId, "window_manager_unavailable");
            return;
        }
        View view = new View(context);
        view.setBackgroundColor(Color.TRANSPARENT);
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            logProviderInsets(displayId, request, insets);
            return insets;
        });
        if (requestedByDisplay.get(displayId) != request) return;
        wm.addView(view, params);
        Entry entry = new Entry(wm, view);
        activeByDisplay.put(displayId, entry);
        if (requestedByDisplay.get(displayId) != request) {
            if (activeByDisplay.remove(displayId, entry)) removeProviderView(entry);
        } else {
            System.out.println("OPALDESK_STATUS_INSET_ATTACHED displayId=" + displayId
                    + " heightPx=" + params.height + " path=display");
        }
    }

    private void logProviderInsets(int displayId, Attachment request, WindowInsets insets) {
        if (requestedByDisplay.get(displayId) != request) return;
        int status = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
        int caption = insets.getInsetsIgnoringVisibility(WindowInsets.Type.captionBar()).top;
        int nav = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom;
        long now = SystemClock.uptimeMillis();
        if (request.lastStatus >= 0 && (now - request.lastLogMs < INSET_LOG_INTERVAL_MS
                || (status == request.lastStatus && caption == request.lastCaption && nav == request.lastNav))) return;
        request.lastStatus = status;
        request.lastCaption = caption;
        request.lastNav = nav;
        request.lastLogMs = now;
        // This sample is from the provider view, not the application's delivered WindowInsets.
        System.out.println("OPALDESK_VD_INSET_DIAG displayId=" + displayId + " source=provider_view"
                + " status=" + status + " caption=" + caption + " nav=" + nav);
    }

    private static void awaitAttach(CountDownLatch completed, int displayId) {
        try {
            if (!completed.await(ATTACH_WAIT_MS, TimeUnit.MILLISECONDS)) logUnavailable(displayId, "attach_pending");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            logUnavailable(displayId, "attach_interrupted");
        }
    }

    private static void allowTaskFallback(int displayId, Attachment request, String reason) {
        request.safeFallback = true;
        System.out.println("OPALDESK_STATUS_INSET_FALLBACK displayId=" + displayId + " reason=" + reason);
    }

    private static void logUnavailable(int displayId, String reason) {
        System.err.println("OPALDESK_STATUS_INSET_UNAVAILABLE displayId=" + displayId + " reason=" + reason);
    }

    public void detach(int displayId) {
        if (displayId <= 0) return;
        requestedByDisplay.remove(displayId);
        Entry removed = activeByDisplay.remove(displayId);
        if (removed == null) return;
        if (Looper.myLooper() == mainHandler.getLooper()) removeProviderView(removed);
        else if (!mainHandler.post(() -> removeProviderView(removed))) logUnavailable(displayId, "detach_looper_unavailable");
    }

    private static void removeProviderView(Entry entry) {
        try {
            entry.wm.removeViewImmediate(entry.view);
        } catch (RuntimeException failure) {
            System.err.println("OPALDESK_STATUS_INSET_REMOVE_WARN error=" + failure.getClass().getSimpleName());
        }
    }

    public void detachAll() {
        for (Integer displayId : requestedByDisplay.keySet()) detach(displayId);
    }

    private static void configureStatusBarInsetProvider(WindowManager.LayoutParams params, int heightPx)
            throws ReflectiveOperationException {
        Class<?> providerClass = Class.forName("android.view.InsetsFrameProvider");
        Constructor<?> constructor;
        try {
            constructor = providerClass.getConstructor(IBinder.class, int.class, int.class);
        } catch (NoSuchMethodException older) {
            constructor = providerClass.getConstructor(Object.class, int.class, int.class);
        }
        Object provider = constructor.newInstance(new Binder(), 0, WindowInsets.Type.statusBars());
        // Explicit frame-relative top inset, never a full display/container frame.
        providerClass.getMethod("setSource", int.class).invoke(provider,
                providerClass.getField("SOURCE_FRAME").getInt(null));
        providerClass.getMethod("setInsetsSize", Insets.class).invoke(provider,
                Insets.of(0, heightPx, 0, 0));
        Object sources = Array.newInstance(providerClass, 1);
        Array.set(sources, 0, provider);
        WindowManager.LayoutParams.class.getField("providedInsets").set(params, sources);
    }
}
