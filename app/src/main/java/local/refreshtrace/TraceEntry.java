package local.refreshtrace;

import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Observes original calls only. No result/argument replacement or hardware writes. */
public final class TraceEntry implements IXposedHookLoadPackage {
    private static final String TAG = "RefreshTrace";
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();
    private static final Object LOCK = new Object();
    private static final Map<String, Long> LAST = new HashMap<>();
    private static final ThreadLocal<Boolean> LOGGING = new ThreadLocal<>();
    private static long windowStart;
    private static int windowLines;
    private static int stackCount;

    @Override public void handleLoadPackage(XC_LoadPackage.LoadPackageParam p) {
        if (!"android".equals(p.packageName)) return;
        if (!("android".equals(p.processName) || "system_server".equals(p.processName))) return;
        if (!INSTALLED.compareAndSet(false, true)) return;
        status("loaded process=" + p.processName);
        String utils = "com.android.server.wm.OplusRefreshRateUtils";
        hook(p.classLoader, utils, "getRefreshRateIdByRate", float.class);
        hook(p.classLoader, utils, "getRefreshRateIdByRate", float.class, int.class);
        hook(p.classLoader, utils, "getRefreshRateById", int.class);
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRateCore",
                "getFinalDisplayRefreshRateIdLocked", boolean.class);
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRatePolicyImpl",
                "getFinalDisplayRefreshRateId", int.class);
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRatePolicyImpl",
                "getPreferredModeIdInternal", float.class, int.class);
    }

    private static void hook(ClassLoader loader, String cls, String name, Class<?>... args) {
        String label = cls.substring(cls.lastIndexOf('.') + 1) + "." + name
                + Arrays.toString(args);
        try {
            Class<?> c = XposedHelpers.findClass(cls, loader);
            Method m = XposedHelpers.findMethodExact(c, name, args);
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    // Errors in logging must never replace the original return value/exception.
                    if (Boolean.TRUE.equals(LOGGING.get())) return;
                    LOGGING.set(true);
                    try {
                        String result = p.hasThrowable()
                                ? "throws:" + p.getThrowable().getClass().getSimpleName()
                                : String.valueOf(p.getResult());
                        String key = label + " args=" + Arrays.toString(p.args) + " -> " + result;
                        long now = SystemClock.elapsedRealtime();
                        boolean stack;
                        synchronized (LOCK) {
                            if (now - windowStart >= 60000L) {
                                windowStart = now;
                                windowLines = 0;
                            }
                            Long prev = LAST.get(key);
                            if (windowLines >= 12 || (prev != null && now - prev < 60000L)) return;
                            if (LAST.size() >= 128) LAST.clear();
                            LAST.put(key, now);
                            windowLines++;
                            stack = stackCount < 12;
                            if (stack) stackCount++;
                        }
                        StringBuilder text = new StringBuilder(key)
                                .append(" thread=").append(Thread.currentThread().getName());
                        if (stack) {
                            StackTraceElement[] trace = Thread.currentThread().getStackTrace();
                            int kept = 0;
                            for (StackTraceElement e : trace) {
                                String n = e.getClassName();
                                if (!(n.startsWith("com.android.server.")
                                        || n.startsWith("com.oplus."))) continue;
                                text.append("\n  at ").append(e);
                                if (++kept == 6) break;
                            }
                        }
                        Log.i(TAG, text.toString());
                    } catch (Throwable ignored) {
                        // Observe only: preserve original control flow even if formatting fails.
                    } finally {
                        LOGGING.remove();
                    }
                }
            });
            status("hook OK " + label);
        } catch (Throwable e) {
            status("hook SKIP " + label + " : " + e.getClass().getSimpleName());
        }
    }

    private static void status(String text) {
        try { Log.i(TAG, text); } catch (Throwable ignored) { }
        try { XposedBridge.log(TAG + ": " + text); } catch (Throwable ignored) { }
    }
}
