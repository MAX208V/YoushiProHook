package com.fix.youshipro;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 有诗 PRO 会员解锁 - v10 深挖内存会员状态 + 网络抓包
 *
 * v9 结论：SP is_member 拦截生效但界面不变 -> a0() 用的是服务端内存对象。
 * 本版：
 * 1. hook MemberActivity.a0() 入口，深度 dump this 对象图（4层），找真实会员字段；
 * 2. hook OkHttp ResponseBody.string / Gson.fromJson / fastjson，抓 member/vip 响应；
 * 3. 修复 SP 写入（无条件 commit 一次）。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static boolean sSpWritten = false;
    private static final Set<Integer> sBodyHashes = new HashSet<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;
        Log.i(TAG, "v10 hooked " + lpparam.packageName);

        hookSpBoolean();
        hookAppWrite();
        hookMemberActivity(lpparam);
        hookNetwork();
        hookTextShort();
    }

    /* ---------- 1. SP is_member 拦截（保留） ---------- */
    private void hookSpBoolean() {
        try {
            Class<?> spImpl = Class.forName("android.app.SharedPreferencesImpl");
            XposedBridge.hookAllMethods(spImpl, "getBoolean", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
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

    /* ---------- 2. 无条件把 is_member 写成 true（修复 v9 bug） ---------- */
    private void hookAppWrite() {
        XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                try {
                    Context ctx = (Context) param.thisObject;
                    if (!sSpWritten) {
                        sSpWritten = true;
                        SharedPreferences sp = ctx.getSharedPreferences("spUtils", Context.MODE_PRIVATE);
                        sp.edit().putBoolean("is_member", true).commit();
                        Log.i(TAG, "SP WRITE: is_member=true committed (no read check)");
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "SP WRITE failed", t);
                }
            }
        });
    }

    /* ---------- 3. MemberActivity.a0() 深度 dump ---------- */
    private void hookMemberActivity(final XC_LoadPackage.LoadPackageParam lpparam) {
        XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                if (param.args == null || param.args.length == 0) return;
                String name = (String) param.args[0];
                if (!"tech.caicheng.youshi.ui.member.MemberActivity".equals(name)) return;

                Class<?> clazz = (Class<?>) param.getResult();
                if (clazz == null) return;

                for (final Method m : clazz.getDeclaredMethods()) {
                    if (!m.getName().equals("a0")) continue;
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                            try {
                                StringBuilder sb = new StringBuilder("=== DUMP at MemberActivity.a0 ===\n");
                                dumpObject(param.thisObject, "this", 4, new ArrayList<Object>(), sb, 0);
                                Log.i(TAG, sb.toString());
                            } catch (Throwable t) {
                                Log.e(TAG, "dump failed", t);
                            }
                        }
                    });
                }
                Log.i(TAG, "a0 hooked");
            }
        });
    }

    private static final String[] SKIP_PREFIX = {
            "android.", "java.", "javax.", "kotlin.", "kotlinx.",
            "androidx.", "com.google.android.material.", "gA.OX"
    };

    private void dumpObject(Object obj, String label, int maxDepth,
                            List<Object> seen, StringBuilder sb, int depth) {
        if (obj == null) { sb.append(indent(depth)).append(label).append(" = null\n"); return; }
        if (depth > maxDepth) return;

        // 环检测
        for (Object o : seen) if (o == obj) {
            sb.append(indent(depth)).append(label).append(" = <cycle ")
              .append(obj.getClass().getName()).append(">\n");
            return;
        }
        seen.add(obj);

        Class<?> c = obj.getClass();
        String cn = c.getName();
        sb.append(indent(depth)).append(label).append(" [").append(cn).append("]\n");

        // 基础类型直接打值
        if (obj instanceof String || obj instanceof Number || obj instanceof Boolean
                || obj instanceof Character) {
            String v = obj.toString();
            if (v.length() > 120) v = v.substring(0, 120) + "...";
            sb.append(indent(depth)).append("  value = ").append(v).append("\n");
            return;
        }

        boolean skip = false;
        for (String p : SKIP_PREFIX) if (cn.startsWith(p)) { skip = true; break; }
        if (skip || depth >= maxDepth) return;

        Field[] fields = c.getDeclaredFields();
        for (Field f : fields) {
            try {
                f.setAccessible(true);
                Object v = f.get(obj);
                dumpObject(v, f.getName() + " (" + f.getType().getSimpleName() + ")",
                        maxDepth, seen, sb, depth + 1);
            } catch (Throwable ignored) {}
        }
    }

    private String indent(int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append("  ");
        return s.toString();
    }

    /* ---------- 4. 网络抓包 ---------- */
    private void hookNetwork() {
        // OkHttp ResponseBody.string()
        try {
            Class<?> rb = Class.forName("okhttp3.ResponseBody");
            XposedBridge.hookAllMethods(rb, "string", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        String body = (String) param.getResult();
                        if (body == null || body.length() < 5 || body.length() > 100000) return;
                        String low = body.toLowerCase();
                        if (!(low.contains("member") || low.contains("vip")
                                || low.contains("expire") || low.contains("is_member")
                                || low.contains("plan"))) return;
                        int h = body.hashCode();
                        if (!sBodyHashes.add(h)) return;
                        Log.i(TAG, "NET-BODY[" + h + "]: "
                                + body.substring(0, Math.min(2500, body.length())));
                    } catch (Throwable ignored) {}
                }
            });
            Log.i(TAG, "okhttp body hook ok");
        } catch (Throwable t) {
            Log.i(TAG, "okhttp not found: " + t.getMessage());
        }

        // Gson fromJson
        try {
            Class<?> gson = Class.forName("com.google.gson.Gson");
            XposedBridge.hookAllMethods(gson, "fromJson", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        Object r = param.getResult();
                        if (r == null || r instanceof String) return;
                        String clsName = r.getClass().getName().toLowerCase();
                        if (!(clsName.contains("user") || clsName.contains("member")
                                || clsName.contains("vip") || clsName.contains("account"))) return;
                        StringBuilder sb = new StringBuilder("GSON-BEAN: " + r.getClass().getName() + "\n");
                        dumpObject(r, "bean", 3, new ArrayList<Object>(), sb, 0);
                        Log.i(TAG, sb.toString());
                    } catch (Throwable ignored) {}
                }
            });
            Log.i(TAG, "gson hook ok");
        } catch (Throwable ignored) {}

        // fastjson
        try {
            Class<?> fj = Class.forName("com.alibaba.fastjson.JSON");
            XposedBridge.hookAllMethods(fj, "parseObject", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        Object r = param.getResult();
                        if (r == null) return;
                        String s = r.toString();
                        String low = s.toLowerCase();
                        if (low.contains("member") || low.contains("vip") || low.contains("expire")) {
                            int h = s.hashCode();
                            if (sBodyHashes.add(h)) {
                                Log.i(TAG, "FASTJSON: " + s.substring(0, Math.min(2000, s.length())));
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }

    /* ---------- 5. 精简版文案观察 ---------- */
    private void hookTextShort() {
        try {
            Class<?> tv = Class.forName("android.widget.TextView");
            XposedBridge.hookAllMethods(tv, "setText", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        android.widget.TextView v = (android.widget.TextView) param.thisObject;
                        CharSequence t = v.getText();
                        if (t == null) return;
                        String s = t.toString();
                        if (s.isEmpty() || s.length() > 60) return;
                        if (s.contains("会员") || s.contains("开通") || s.contains("特权")) {
                            Log.i(TAG, "TEXT: \"" + s + "\"");
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }
}
