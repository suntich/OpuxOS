package io.github.lengsukq.opaldesk.daemon.platform;

import android.graphics.Rect;
import android.os.Binder;
import android.os.IBinder;
import android.view.WindowInsets;

import java.lang.reflect.Method;

/** One owned, 1 px statusBar inset source; removal never uses another task's source ID. */
final class TaskWindowStatusInsetSource implements TaskLocalStatusInset.Source {
    private static final int SOURCE_INDEX = 0;
    private static final int INSET_HEIGHT_PX = 1;
    private final IBinder owner = new Binder();

    @Override public void submit(Object token, int width) throws ReflectiveOperationException {
        Class<?> transaction = Class.forName("android.window.WindowContainerTransaction");
        Class<?> containerToken = Class.forName("android.window.WindowContainerToken");
        Object wct = transaction.getConstructor().newInstance();
        Rect frame = new Rect(0, 0, width, INSET_HEIGHT_PX);
        int type = WindowInsets.Type.statusBars();
        try {
            Method add = transaction.getMethod("addInsetsSource", containerToken, IBinder.class,
                    int.class, int.class, Rect.class, Rect[].class, int.class);
            add.invoke(wct, token, owner, SOURCE_INDEX, type, frame, null, 0);
        } catch (NoSuchMethodException older) {
            Method add = transaction.getMethod("addInsetsSource", containerToken, IBinder.class,
                    int.class, int.class, Rect.class);
            add.invoke(wct, token, owner, SOURCE_INDEX, type, frame);
        }
        apply(transaction, wct);
    }

    @Override public void remove(Object token) throws ReflectiveOperationException {
        Class<?> transaction = Class.forName("android.window.WindowContainerTransaction");
        Class<?> containerToken = Class.forName("android.window.WindowContainerToken");
        Object wct = transaction.getConstructor().newInstance();
        transaction.getMethod("removeInsetsSource", containerToken, IBinder.class, int.class, int.class)
                .invoke(wct, token, owner, SOURCE_INDEX, WindowInsets.Type.statusBars());
        apply(transaction, wct);
    }

    private static void apply(Class<?> transaction, Object wct) throws ReflectiveOperationException {
        Class<?> organizer = Class.forName("android.window.WindowOrganizer");
        organizer.getMethod("applyTransaction", transaction)
                .invoke(organizer.getConstructor().newInstance(), wct);
    }
}
