package com.fix.youshipro;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 有诗 PRO 会员解锁 - v12
 * v11 结论：s8.r0 的 Map 是 DI 容器（class v9.a/e/e0... 17个服务），
 *          会员状态在其中某个 v9.* 服务里；okhttp/gson 需延迟到类加载后再 hook。
 * 本版：
 * 1. a0 时只 dump this.j (x5.b)，深度 6，掏出 DI Map 里每个 v9.* 实例的字段；
 * 2. v9.* / x5.b / s8.r0 / s8.s0 / j9.f 类加载时 hook 全部方法（参数+返回值，限流去重）；
 * 3. okhttp/gson/fastjson 在 loadClass 时延迟 hook；
 * 4. SP is_member 拦截保留。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static final String[] PROBE_PREFIXES = {"v9.", "x5.", "s8.", "j9."};
    private static final String[] SKIP_PREFIX = {
            "android.", "java.", "javax.", "kotlin.", "androidx.",
            "com.google.android.", "com.scwang", "gA.OX", "io.reactivex", "com.fix."
    };

    private static final Set<String> hookedClasses = new HashSet<>();
    private static final Set<Integer> dumpedInstances = new HashSet<>();
    private static final Set<Integer> seenResults = new HashSet<>();
    private static final HashMap<String, Integer> callCount = new HashMap<>();
    private static final Set<String> netHooked = new HashSet<>();
    private static ClassLoader appCl = null;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;
        Log.i(TAG, "v12 hooked " + lpparam.packageName);
        appCl = lpparam.classLoader;

        hookSpBoolean();
        hookAppWrite();
        hookClassLoader();
        hookText();
    }

    /* ---------- SP is_member 拦截 ---------- */
    private void hookSpBoolean() {
        try {
            Class<?> spImpl = Class.forName("android.app.SharedPreferencesImpl");
            XposedBridge.hookAllMethods(spImpl, "getBoolean", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length >= 1 && "is_member".equals(param.args[0])) {
                        if (!Boolean.TRUE.equals(param.getResult())) {
                            Log.i(TAG, "SP INTERCEPT: is_member -> true");
                        }
                        param.setResult(true);
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    /* ---------- 启动写 is_member=true ---------- */
    private void hookAppWrite() {
        XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    Context ctx = (Context) param.thisObject;
                    SharedPreferences sp = ctx.getSharedPreferences("spUtils", Context.MODE_PRIVATE);
                    sp.edit().putBoolean("is_member", true).commit();
                    Log.i(TAG, "SP WRITE: is_member=true committed");
                } catch (Throwable ignored) {}
            }
        });
    }

    /* ---------- 类加载：a0 dump + 探针类方法 hook + 延迟网络 hook ---------- */
    private void hookClassLoader() {
        XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    String name = (String) param.args[0];
                    Class<?> c = (Class<?>) param.getResult();
                    if (name == null || c == null) return;

                    // 延迟网络 hook
                    if (name.equals("okhttp3.ResponseBody") && netHooked.add("ok")) {
                        hookOkhttp(c);
                    } else if (name.equals("com.google.gson.Gson") && netHooked.add("gs")) {
                        hookGson(c);
                    } else if (name.equals("com.alibaba.fastjson.JSON") && netHooked.add("fj")) {
                        hookFastjson(c);
                    }

                    // MemberActivity.a0 -> dump DI 容器
                    if (name.equals("tech.caicheng.youshi.ui.member.MemberActivity")
                            && hookedClasses.add(name)) {
                        hookA0Dump(c);
                        return;
                    }

                    // 探针类方法 hook
                    boolean probe = false;
                    for (String p : PROBE_PREFIXES) {
                        if (name.startsWith(p) && name.indexOf('.', p.length()) < 0) {
                            probe = true; break;
                        }
                    }
                    if (probe && hookedClasses.add(name)) {
                        hookProbeClass(c, name);
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    /* ---------- a0：只 dump this.j 的 DI 容器，深度 6 ---------- */
    private void hookA0Dump(final Class<?> activityClass) {
        for (final Method m : activityClass.getDeclaredMethods()) {
            if (!m.getName().equals("a0")) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        try {
                            Object di = null;
                            for (Field f : activityClass.getDeclaredFields()) {
                                if (f.getType().getName().equals("x5.b")) {
                                    f.setAccessible(true);
                                    di = f.get(p.thisObject);
                                    break;
                                }
                            }
                            if (di == null) { Log.i(TAG, "A0: x5.b field null"); return; }
                            Integer ih = System.identityHashCode(di);
                            if (!dumpedInstances.add(ih)) return;

                            StringBuilder sb = new StringBuilder("=== DI DUMP (x5.b@" + ih + ") ===\n");
                            dumpObject(di, "di", 6, new ArrayList<Object>(), sb, 0);
                            logBig(sb.toString());
                        } catch (Throwable t) {
                            Log.e(TAG, "a0 dump fail", t);
                        }
                    }
                });
            } catch (Throwable ignored) {}
        }
        Log.i(TAG, "a0 hooked");
    }

    /* ---------- 探针类：全部方法 hook，参数+返回值 ---------- */
    private void hookProbeClass(final Class<?> c, final String name) {
        Log.i(TAG, "PROBE loaded: " + name);
        for (final Method m : c.getDeclaredMethods()) {
            final String mn = m.getName();
            if (mn.equals("toString") || mn.equals("hashCode")
                    || mn.equals("equals") || mn.equals("getClass")) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            String mk = name + "." + mn;
                            Integer n = callCount.get(mk);
                            if (n != null && n >= 5) return;
                            callCount.put(mk, n == null ? 1 : n + 1);

                            StringBuilder sb = new StringBuilder("CALL ").append(mk).append("(");
                            if (p.args != null) {
                                for (int i = 0; i < p.args.length; i++) {
                                    if (i > 0) sb.append(", ");
                                    sb.append(val(p.args[i]));
                                }
                            }
                            sb.append(")");
                            if (m.getReturnType() != void.class) {
                                sb.append(" -> ").append(val(p.getResult()));
                            }
                            Log.i(TAG, sb.toString());
                        } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    /* ---------- 值格式化 ---------- */
    private String val(Object v) {
        if (v == null) return "null";
        if (v instanceof String) {
            String s = (String) v;
            return "\"" + (s.length() > 200 ? s.substring(0, 200) + "..." : s) + "\"";
        }
        if (v instanceof Number || v instanceof Boolean || v instanceof Character) {
            return v.toString();
        }
        String cn = v.getClass().getName();
        if (cn.startsWith("tech.") || cn.startsWith("s8.") || cn.startsWith("x5.")
                || cn.startsWith("v9.") || cn.startsWith("j9.") || cn.startsWith("m8.")) {
            StringBuilder sb = new StringBuilder();
            dumpObject(v, "{" + cn.substring(cn.lastIndexOf('.') + 1) + "}", 3,
                    new ArrayList<Object>(), sb, 0);
            String s = sb.toString().replace("\n", " | ").replaceAll("  +", " ");
            return s.length() > 1200 ? s.substring(0, 1200) + "..." : s;
        }
        return "<" + cn + ">";
    }

    /* ---------- 对象图 dump ---------- */
    private void dumpObject(Object obj, String label, int maxDepth,
                            List<Object> seen, StringBuilder sb, int depth) {
        if (obj == null) { sb.append(indent(depth)).append(label).append(" = null\n"); return; }
        if (depth > maxDepth) return;

        if (obj instanceof String || obj instanceof Number || obj instanceof Boolean
                || obj instanceof Character) {
            String v = obj.toString();
            if (v.length() > 300) v = v.substring(0, 300) + "...";
            sb.append(indent(depth)).append(label).append(" = ").append(v).append("\n");
            return;
        }

        if (obj instanceof Map) {
            Map<?,?> map = (Map<?,?>) obj;
            sb.append(indent(depth)).append(label).append(" [Map size=").append(map.size()).append("]\n");
            if (depth >= maxDepth) return;
            seen.add(obj);
            int i = 0;
            for (Map.Entry<?,?> e : map.entrySet()) {
                if (++i > 40) { sb.append(indent(depth)).append("  ...more\n"); break; }
                dumpObject(e.getValue(), String.valueOf(e.getKey()), maxDepth, seen, sb, depth + 1);
            }
            return;
        }

        if (obj instanceof List || obj instanceof Set) {
            java.util.Collection<?> col = (java.util.Collection<?>) obj;
            sb.append(indent(depth)).append(label).append(" [Col size=").append(col.size()).append("]\n");
            if (depth >= maxDepth) return;
            seen.add(obj);
            int i = 0;
            for (Object v : col) {
                if (++i > 20) { sb.append(indent(depth)).append("  ...more\n"); break; }
                dumpObject(v, "[" + (i - 1) + "]", maxDepth, seen, sb, depth + 1);
            }
            return;
        }

        Class<?> c = obj.getClass();
        if (c.isArray()) {
            int len = java.lang.reflect.Array.getLength(obj);
            sb.append(indent(depth)).append(label).append(" [array ").append(len).append("]\n");
            if (depth >= maxDepth) return;
            seen.add(obj);
            for (int i = 0; i < Math.min(len, 20); i++) {
                dumpObject(java.lang.reflect.Array.get(obj, i), "[" + i + "]",
                        maxDepth, seen, sb, depth + 1);
            }
            return;
        }

        String cn = c.getName();
        boolean skip = false;
        for (String sp : SKIP_PREFIX) if (cn.startsWith(sp)) { skip = true; break; }
        if (skip) { sb.append(indent(depth)).append(label).append(" <").append(cn).append(">\n"); return; }

        if (seen.contains(obj)) {
            sb.append(indent(depth)).append(label).append(" <cycle ").append(cn).append(">\n");
            return;
        }
        seen.add(obj);

        sb.append(indent(depth)).append(label).append(" [").append(cn).append("]\n");
        if (depth >= maxDepth) return;
        for (Field f : c.getDeclaredFields()) {
            try {
                f.setAccessible(true);
                dumpObject(f.get(obj), f.getName(), maxDepth, seen, sb, depth + 1);
            } catch (Throwable ignored) {}
        }
    }

    private String indent(int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append("  ");
        return s.toString();
    }

    private void logBig(String body) {
        if (body.isEmpty()) return;
        int MAX = 1800;
        int idx = 0, part = 1;
        while (idx < body.length() && part <= 60) {
            int end = Math.min(body.length(), idx + MAX);
            if (end < body.length()) {
                int nl = body.lastIndexOf('\n', end);
                if (nl > idx + 100) end = nl + 1;
            }
            Log.i(TAG, "[" + part + "] " + body.substring(idx, end));
            idx = end;
            part++;
        }
    }

    /* ---------- 延迟网络 hook ---------- */
    private void hookOkhttp(Class<?> rb) {
        XposedBridge.hookAllMethods(rb, "string", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    Object r = p.getResult();
                    if (!(r instanceof String)) return;
                    String body = (String) r;
                    if (body.length() < 5 || body.length() > 200000) return;
                    String low = body.toLowerCase();
                    if (low.contains("member") || low.contains("vip") || low.contains("expire")
                            || low.contains("\"plan") || low.contains("is_member")) {
                        netLog(body);
                    }
                } catch (Throwable ignored) {}
            }
        });
        Log.i(TAG, "net: okhttp hooked (deferred)");
    }

    private void hookGson(Class<?> g) {
        XposedBridge.hookAllMethods(g, "fromJson", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    if (p.args.length >= 1 && p.args[0] instanceof String) {
                        String s = (String) p.args[0];
                        String low = s.toLowerCase();
                        if (low.contains("member") || low.contains("vip") || low.contains("expire")) {
                            netLog("GSON: " + s);
                        }
                    }
                } catch (Throwable ignored) {}
            }
        });
        Log.i(TAG, "net: gson hooked (deferred)");
    }

    private void hookFastjson(Class<?> fj) {
        XposedBridge.hookAllMethods(fj, "parseObject", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                try {
                    if (p.args.length >= 1 && p.args[0] instanceof String) {
                        String s = (String) p.args[0];
                        String low = s.toLowerCase();
                        if (low.contains("member") || low.contains("vip") || low.contains("expire")) {
                            netLog("FASTJSON: " + s);
                        }
                    }
                } catch (Throwable ignored) {}
            }
        });
        Log.i(TAG, "net: fastjson hooked (deferred)");
    }

    private void netLog(String s) {
        try {
            if (!seenResults.add(s.hashCode())) return;
            if (seenResults.size() > 200) return;
            if (s.length() > 3000) s = s.substring(0, 3000) + "...(trunc)";
            Log.i(TAG, "NET: " + s);
        } catch (Throwable ignored) {}
    }

    /* ---------- 文案 ---------- */
    private void hookText() {
        try {
            XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        TextView v = (TextView) param.thisObject;
                        CharSequence t = v.getText();
                        if (t == null) return;
                        String s = t.toString();
                        if (s.isEmpty() || s.length() > 60) return;
                        if (s.contains("会员") || s.contains("开通") || s.contains("特权")
                                || s.contains("到期")) {
                            Log.i(TAG, "TEXT: \"" + s + "\"");
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }
}
