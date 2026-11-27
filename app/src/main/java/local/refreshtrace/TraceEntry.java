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
    private static final Map<String, Integer> METHOD_LINES = new HashMap<>();
    private static final Map<String, Integer> STACK_LINES = new HashMap<>();
    private static long windowStart;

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
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRatePolicyImpl",
                "getCorrectCandidateMode", float.class);
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRatePolicyImpl",
                "getCorrectCandidateMode", int.class);
        hook(p.classLoader, "com.android.server.wm.OplusRefreshRatePolicyImpl",
                "defaultPickPreferredId");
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
                        boolean fake165 = false;
                        if (isRateConversion(name) && !p.hasThrowable() && p.args != null
                                && p.args.length > 0 && p.args[0] instanceof Float
                                && Math.abs(((Float) p.args[0]) - 165.0f) < 1.0f
                                && fake165Enabled()) {
                            Object original = p.getResult();
                            p.setResult(3);
                            result = String.valueOf(original) + " -> FORCED_ID3";
                            fake165 = true;
                        }
                        String key = label + " args=" + Arrays.toString(p.args) + " -> " + result
                                + (fake165 ? " [EXPERIMENT_ENABLED]" : "");
                        long now = SystemClock.elapsedRealtime();
                        boolean stack;
                        synchronized (LOCK) {
                            if (now - windowStart >= 60000L) {
                                windowStart = now;
                                METHOD_LINES.clear();
                            }
                            Long prev = LAST.get(key);
                            int lines = METHOD_LINES.containsKey(label) ? METHOD_LINES.get(label) : 0;
                            if (lines >= 4 || (prev != null && now - prev < 15000L)) return;
                            if (LAST.size() >= 128) LAST.clear();
                            LAST.put(key, now);
                            METHOD_LINES.put(label, lines + 1);
                            int stacks = STACK_LINES.containsKey(label) ? STACK_LINES.get(label) : 0;
                            stack = stacks < 2;
                            if (stack) STACK_LINES.put(label, stacks + 1);
                        }
                        StringBuilder text = new StringBuilder(key)
                                .append(" thread=").append(Thread.currentThread().getName())
                                .append(" uptimeMs=").append(now);
                        if ((name.equals("getPreferredModeIdInternal")
                                || name.equals("getCorrectCandidateMode")) && !p.hasThrowable()) {
                            Object selected = p.getResult();
                            if (selected instanceof android.view.Display.Mode) {
                                android.view.Display.Mode mode = (android.view.Display.Mode) selected;
                                text.append(" candidateHz=").append(mode.getRefreshRate());
                                selected = mode.getModeId();
                            }
                            appendPolicyContext(text, p.thisObject, selected);
                        }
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

    private static boolean isRateConversion(String name) {
        return "getRefreshRateIdByRate".equals(name);
    }

    private static boolean fake165Enabled() {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method m = c.getDeclaredMethod("get", String.class, String.class);
            Object v = m.invoke(null, "persist.sys.refreshtrace.fake165", "0");
            return "1".equals(String.valueOf(v));
        } catch (Throwable ignored) { return false; }
    }

    private static Object field(Object obj, String name) {
        if (obj == null) return null;
        try { return XposedHelpers.getObjectField(obj, name); }
        catch (Throwable ignored) { return null; }
    }

    private static void appendPolicyContext(StringBuilder text, Object policy, Object result) {
        Object content = field(policy, "mDisplayContent");
        Object focus = field(content, "mCurrentFocus");
        Object attrs = field(focus, "mAttrs");
        Object pkg = field(attrs, "packageName");
        text.append(" focusedPackage=").append(pkg == null ? "unknown" : pkg);
        text.append(" (focus snapshot, not necessarily requesting window)");
        text.append(" androidModeId=").append(result);
        Object displayInfo = field(policy, "mDisplayInfo");
        text.append(" contextFields=displayContent:").append(content != null)
                .append(",focus:").append(focus != null)
                .append(",attrs:").append(attrs != null);
        Object modes = field(displayInfo, "supportedModes");
        if (modes instanceof Object[]) {
            text.append(" supportedModes=[");
            int count = 0;
            for (Object item : (Object[]) modes) {
                if (count++ == 12) { text.append("..."); break; }
                if (item instanceof android.view.Display.Mode) {
                    android.view.Display.Mode m = (android.view.Display.Mode) item;
                    text.append(m.getModeId()).append(':').append(m.getRefreshRate()).append("Hz,");
                }
            }
            text.append(']');
        }
        if (!(result instanceof Number) || !(modes instanceof Object[])) {
            text.append(" modeHz=unknown");
            return;
        }
        int id = ((Number) result).intValue();
        try {
            for (Object mode : (Object[]) modes) {
                if (mode instanceof android.view.Display.Mode) {
                    android.view.Display.Mode m = (android.view.Display.Mode) mode;
                    if (m.getModeId() == id) {
                        text.append(" modeHz=").append(m.getRefreshRate());
                        return;
                    }
                }
            }
        } catch (Throwable ignored) { }
        text.append(" modeHz=unmatched");
    }

    private static void status(String text) {
        try { Log.i(TAG, text); } catch (Throwable ignored) { }
        try { XposedBridge.log(TAG + ": " + text); } catch (Throwable ignored) { }
    }
}
