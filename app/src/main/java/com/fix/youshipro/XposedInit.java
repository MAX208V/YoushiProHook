package com.fix.youshipro;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.widget.TextView;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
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
 * 有诗 PRO 会员解锁 - v11
 * v10 结论：a0() 读了 is_member（已拦成 true）仍显示"开通会员" -> 还有别的状态字段；
 * s8.r0 只有一个 Map 字段（服务端用户数据？），v10 因 java.* 过滤没打出内容。
 * 本版：掏 Map 内容 + 修正网络 hook 用应用 classLoader + Bean 类字段名 dump。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static final String[] PROBE_CLASSES = {"x5.b", "s8.r0", "s8.s0", "v9.e0", "j9.f"};
    private static final String[] SKIP_PREFIX = {
            "android.", "java.", "javax.", "kotlin.", "androidx.",
            "com.google.android.", "com.scwang", "gA.OX", "io.reactivex"
    };

    private static final Set<String> hookedClasses = new HashSet<>();
    private static final Set<String> seenStrings = new HashSet<>();
    private static final Set<String> spCallers = new HashSet<>();
    private static final HashMap<String, Integer> callLimits = new HashMap<>();
    private static boolean spWritten = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;
        Log.i(TAG, "v11 hooked " + lpparam.packageName);

        hookSpBoolean();
        hookAppWrite();
        hookClassLoaderProbes();
        hookNetwork(lpparam.classLoader);
        hookText();
    }

    /* ---------- SP is_member：拦截 + 记录调用者（去重） ---------- */
    private void hookSpBoolean() {
        try {
            Class<?> spImpl = Class.forName("android.app.SharedPreferencesImpl");
            XposedBridge.hookAllMethods(spImpl, "getBoolean", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args.length < 1 || !"is_member".equals(param.args[0])) return;
                        Object orig = param.getResult();
                        param.setResult(true);
                        if (Boolean.TRUE.equals(orig)) return;

                        StackTraceElement[] st = new Throwable().getStackTrace();
                        String key = null;
                        StringBuilder frames = new StringBuilder();
                        int n = 0;
                        for (StackTraceElement e : st) {
                            String cn = e.getClassName();
                            if (cn.startsWith("android.") || cn.startsWith("java.")
                                    || cn.startsWith("de.robv") || cn.startsWith("com.fix.")) continue;
                            if (key == null) key = cn + "." + e.getMethodName();
                            if (++n <= 8) {
                                frames.append("  at ").append(cn).append(".").append(e.getMethodName()).append("\n");
                            }
                        }
                        if (key == null || !spCallers.add(key)) return;
                        Log.i(TAG, "SP READ is_member (was " + orig + ") caller=" + key + "\n" + frames);
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /* ---------- 启动后无条件写 is_member=true ---------- */
    private void hookAppWrite() {
        XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (spWritten) return;
                    spWritten = true;
                    Context ctx = (Context) param.thisObject;
                    SharedPreferences sp = ctx.getSharedPreferences("spUtils", Context.MODE_PRIVATE);
                    sp.edit().putBoolean("is_member", true).commit();
                    Log.i(TAG, "SP WRITE: is_member=true committed");
                } catch (Throwable t) {
                    Log.e(TAG, "SP WRITE failed", t);
                }
            }
        });
    }

    /* ---------- 类加载监控：a0 dump + 探针类 hook + Bean 字段名 ---------- */
    private void hookClassLoaderProbes() {
        XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                try {
                    if (param.args == null || param.args.length == 0) return;
                    String name = (String) param.args[0];
                    Class<?> c = (Class<?>) param.getResult();
                    if (name == null || c == null) return;

                    // MemberActivity.a0 dump
                    if (name.equals("tech.caicheng.youshi.ui.member.MemberActivity")
                            && hookedClasses.add(name)) {
                        for (final Method m : c.getDeclaredMethods()) {
                            if (!m.getName().equals("a0")) continue;
                            XposedBridge.hookMethod(m, new XC_MethodHook() {
                                @Override
                                protected void beforeHookedMethod(MethodHookParam p) {
                                    try {
                                        StringBuilder sb = new StringBuilder();
                                        dumpObject(p.thisObject, "this", 4,
                                                new ArrayList<Object>(), sb, 0);
                                        String text = sb.toString();
                                        if (!seenStrings.add("dump" + text.hashCode())) return;
                                        logBig("A0-DUMP", text);
                                    } catch (Throwable t) {
                                        Log.e(TAG, "dump fail", t);
                                    }
                                }
                            });
                        }
                        Log.i(TAG, "a0 hooked");
                        return;
                    }

                    // 探针类：方法调用/返回值
                    boolean probe = false;
                    for (String pc : PROBE_CLASSES) if (name.equals(pc)) { probe = true; break; }
                    if (probe && hookedClasses.add(name)) {
                        Log.i(TAG, "PROBE-CLASS loaded: " + name);
                        StringBuilder sb = new StringBuilder();
                        for (Field f : c.getDeclaredFields()) {
                            sb.append("  ").append(f.getType().getSimpleName())
                              .append(" ").append(f.getName()).append("\n");
                        }
                        logBig("FIELDS " + name, sb.toString());
                        hookAllDeclared(c, name);
                        return;
                    }

                    // 未混淆 Bean 类：只 dump 字段名
                    if (name.startsWith("tech.") && name.contains("Bean") && hookedClasses.add(name)) {
                        StringBuilder sb = new StringBuilder();
                        for (Field f : c.getDeclaredFields()) {
                            sb.append("  ").append(f.getType().getSimpleName())
                              .append(" ").append(f.getName()).append("\n");
                        }
                        logBig("BEAN " + name, sb.toString());
                    }
                } catch (Throwable ignored) {}
            }
        });
    }

    private void hookAllDeclared(final Class<?> c, final String name) {
        for (final Method m : c.getDeclaredMethods()) {
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        try {
                            String mk = name + "." + m.getName();
                            Integer cnt = callLimits.get(mk);
                            if (cnt != null && cnt >= 8) return;
                            callLimits.put(mk, cnt == null ? 1 : cnt + 1);

                            StringBuilder sb = new StringBuilder("PROBE " + mk);
                            if (p.args != null && p.args.length > 0) {
                                sb.append(" args=[");
                                for (int i = 0; i < p.args.length; i++) {
                                    sb.append(i == 0 ? "" : ", ").append(shortVal(p.args[i], 400));
                                }
                                sb.append("]");
                            }
                            if (m.getReturnType() != void.class) {
                                sb.append(" -> ").append(shortVal(p.getResult(), 800));
                            }
                            Log.i(TAG, sb.toString());
                        } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    /* ---------- 值格式化：业务对象内联 dump ---------- */
    private String shortVal(Object v, int maxLen) {
        if (v == null) return "null";
        if (v instanceof String || v instanceof Number || v instanceof Boolean
                || v instanceof Character) {
            String s = v.toString();
            return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
        }
        String cn = v.getClass().getName();
        if (cn.startsWith("tech.") || cn.startsWith("s8.") || cn.startsWith("x5.")
                || cn.startsWith("v9.") || cn.startsWith("j9.")) {
            StringBuilder sb = new StringBuilder();
            dumpObject(v, "{" + cn, 2, new ArrayList<Object>(), sb, 0);
            String s = sb.toString().replace("\n", " | ");
            return s.length() > maxLen * 3 ? s.substring(0, maxLen * 3) + "..." : s;
        }
        return "<" + cn + ">";
    }

    /* ---------- 深度对象图 dump（Map/集合/数组支持，修正误判 cycle） ---------- */
    private void dumpObject(Object obj, String label, int maxDepth,
                            List<Object> seen, StringBuilder sb, int depth) {
        if (obj == null) {
            sb.append(indent(depth)).append(label).append(" = null\n");
            return;
        }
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
                if (++i > 80) { sb.append(indent(depth)).append("  ...truncated\n"); break; }
                Object v = e.getValue();
                if (v instanceof String || v instanceof Number || v instanceof Boolean) {
                    String vs = v.toString();
                    if (vs.length() > 300) vs = vs.substring(0, 300) + "...";
                    sb.append(indent(depth)).append("  ").append(e.getKey()).append(" = ").append(vs).append("\n");
                } else {
                    sb.append(indent(depth)).append("  ").append(e.getKey()).append(":\n");
                    dumpObject(v, "", maxDepth, seen, sb, depth + 2);
                }
            }
            return;
        }

        if (obj instanceof Collection) {
            Collection<?> col = (Collection<?>) obj;
            sb.append(indent(depth)).append(label).append(" [Collection size=").append(col.size()).append("]\n");
            if (depth >= maxDepth) return;
            seen.add(obj);
            int i = 0;
            for (Object v : col) {
                if (++i > 30) { sb.append(indent(depth)).append("  ...truncated\n"); break; }
                dumpObject(v, "[" + (i - 1) + "]", maxDepth, seen, sb, depth + 1);
            }
            return;
        }

        Class<?> c = obj.getClass();
        if (c.isArray()) {
            int len = Array.getLength(obj);
            sb.append(indent(depth)).append(label).append(" [array len=").append(len).append("]\n");
            if (depth >= maxDepth) return;
            seen.add(obj);
            int n = Math.min(len, 30);
            for (int i = 0; i < n; i++) {
                dumpObject(Array.get(obj, i), "[" + i + "]", maxDepth, seen, sb, depth + 1);
            }
            return;
        }

        String cn = c.getName();
        boolean skip = false;
        for (String p : SKIP_PREFIX) if (cn.startsWith(p)) { skip = true; break; }
        if (skip) {
            sb.append(indent(depth)).append(label).append(" [").append(cn).append("]\n");
            return;
        }

        if (seen.contains(obj)) {
            sb.append(indent(depth)).append(label).append(" = <cycle ").append(cn).append(">\n");
            return;
        }
        seen.add(obj);

        sb.append(indent(depth)).append(label).append(" [").append(cn).append("]\n");
        if (depth >= maxDepth) return;
        for (Field f : c.getDeclaredFields()) {
            try {
                f.setAccessible(true);
                dumpObject(f.get(obj), f.getName() + " (" + f.getType().getSimpleName() + ")",
                        maxDepth, seen, sb, depth + 1);
            } catch (Throwable ignored) {}
        }
    }

    private String indent(int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append("  ");
        return s.toString();
    }

    private void logBig(String head, String body) {
        if (body.length() == 0) body = "(empty)\n";
        int MAX = 2200;
        int idx = 0, part = 1;
        while (idx < body.length() && part <= 40) {
            int end = Math.min(body.length(), idx + MAX);
            if (end < body.length()) {
                int nl = body.lastIndexOf('\n', end);
                if (nl > idx + 200) end = nl + 1;
            }
            Log.i(TAG, head + "[" + part + "] " + body.substring(idx, end));
            idx = end;
            part++;
        }
    }

    /* ---------- 网络抓包（应用 classLoader） ---------- */
    private void hookNetwork(ClassLoader cl) {
        try {
            Class<?> rb = cl.loadClass("okhttp3.ResponseBody");
            XposedBridge.hookAllMethods(rb, "string", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object r = p.getResult();
                        if (!(r instanceof String)) return;
                        String body = (String) r;
                        if (body.length() < 5 || body.length() > 200000) return;
                        String low = body.toLowerCase();
                        if (low.contains("member") || low.contains("vip")
                                || low.contains("expire") || low.contains("\"plan")
                                || low.contains("is_member")) {
                            netLog(body);
                        }
                    } catch (Throwable ignored) {}
                }
            });
            Log.i(TAG, "net: okhttp ok");
        } catch (Throwable t) {
            Log.i(TAG, "net: no okhttp");
        }

        try {
            Class<?> g = cl.loadClass("com.google.gson.Gson");
            XposedBridge.hookAllMethods(g, "fromJson", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args.length >= 1 && p.args[0] instanceof String) {
                            String s = (String) p.args[0];
                            String low = s.toLowerCase();
                            if (low.contains("member") || low.contains("vip") || low.contains("expire")) {
                                netLog("GSON-JSON: " + s);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
            Log.i(TAG, "net: gson ok");
        } catch (Throwable t) {
            Log.i(TAG, "net: no gson");
        }

        try {
            Class<?> fj = cl.loadClass("com.alibaba.fastjson.JSON");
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
            Log.i(TAG, "net: fastjson ok");
        } catch (Throwable t) {
            Log.i(TAG, "net: no fastjson");
        }

        try {
            XposedBridge.hookAllConstructors(org.json.JSONObject.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        if (p.args.length >= 1 && p.args[0] instanceof String) {
                            String s = (String) p.args[0];
                            String low = s.toLowerCase();
                            if (low.contains("member") || low.contains("vip")
                                    || low.contains("expire") || low.contains("\"plan")) {
                                netLog("ORGJSON: " + s);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
            Log.i(TAG, "net: org.json ok");
        } catch (Throwable ignored) {}
    }

    private void netLog(String s) {
        try {
            if (!seenStrings.add("h" + s.hashCode())) return;
            if (seenStrings.size() > 150) return;
            if (s.length() > 3000) s = s.substring(0, 3000) + "...(trunc)";
            Log.i(TAG, "NET: " + s);
        } catch (Throwable ignored) {}
    }

    /* ---------- 文案观察 ---------- */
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
