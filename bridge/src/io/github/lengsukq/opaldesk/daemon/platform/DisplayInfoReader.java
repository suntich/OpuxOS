package io.github.lengsukq.opaldesk.daemon.platform;

import android.view.Display;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

final class DisplayInfoReader {
    private DisplayInfoReader() {}

    static int queryDisplayTypeReflective(Display d) {
        if (d == null) return ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN;
        try {
            Method m = AndroidServices.findMethodOrNull(Display.class, "getType");
            if (m != null) {
                Object val = m.invoke(d);
                if (val instanceof Number) return ((Number) val).intValue();
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return ConnectedDisplayEnablerPolicy.TYPE_UNKNOWN;
    }

    static int readIntFieldQuietly(Object target, String fieldName, int fallback) {
        try {
            Field f = target.getClass().getField(fieldName);
            Object val = f.get(target);
            if (val instanceof Number) return ((Number) val).intValue();
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return fallback;
    }

    static String readStringFieldQuietly(Object target, String fieldName) {
        try {
            Field f = target.getClass().getField(fieldName);
            Object val = f.get(target);
            if (val instanceof String) return (String) val;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        return "";
    }
}
