package com.fix.youshipro;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/**
 * 有诗 PRO 会员解锁 - v5 直接 hook 返回对象版
 *
 * 策略改变：
 * 1. hook MainActivity.d0() / c0() / i0()，打印返回对象的 Class 和字段；
 * 2. hook MemberActivity.Y()，打印返回对象；
 * 3. 对所有返回 boolean false 的方法做记录，但不改（避免误判）。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";
    private static final String PKG_PREFIX = "tech.caicheng.youshi";

    private static final Set<String> hookedMethods = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        Log.i(TAG, "v5 hooked " + lpparam.packageName);

        // 直接 hook 已知的关键方法
        hookMainActivityMethods(lpparam);
        hookMemberActivityMethods(lpparam);
    }

    private void hookMainActivityMethods(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> mainActivity = lpparam.classLoader.loadClass("tech.caicheng.youshi.ui.main.MainActivity");
            if (mainActivity == null) return;

            // hook d0() - 返回 x5.b 用户对象
            hookMethodAndDumpResult(mainActivity, "d0", lpparam);

            // hook c0() - 返回 v9.f0
            hookMethodAndDumpResult(mainActivity, "c0", lpparam);

            // hook i0() - 返回 q9.e
            hookMethodAndDumpResult(mainActivity, "i0", lpparam);

            // hook X() - boolean
            hookBooleanMethod(mainActivity, "X", lpparam);

            // hook a0() - boolean
            hookBooleanMethod(mainActivity, "a0", lpparam);

            // hook Q() / S() - boolean
            hookBooleanMethod(mainActivity, "Q", lpparam);
            hookBooleanMethod(mainActivity, "S", lpparam);

        } catch (Throwable t) {
            Log.e(TAG, "hookMainActivityMethods failed", t);
        }
    }

    private void hookMemberActivityMethods(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Class<?> memberActivity = lpparam.classLoader.loadClass("tech.caicheng.youshi.ui.member.MemberActivity");
            if (memberActivity == null) return;

            // hook Y() - 返回 v9.e0
            hookMethodAndDumpResult(memberActivity, "Y", lpparam);

            // hook S() - boolean
            hookBooleanMethod(memberActivity, "S", lpparam);

        } catch (Throwable t) {
            Log.e(TAG, "hookMemberActivityMethods failed", t);
        }
    }

    private void hookMethodAndDumpResult(Class<?> clazz, String methodName, XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Method[] methods = clazz.getDeclaredMethods();
            for (Method m : methods) {
                if (!m.getName().equals(methodName)) continue;

                String key = clazz.getName() + "." + methodName;
                if (hookedMethods.contains(key)) continue;
                hookedMethods.add(key);

                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object result = param.getResult();
                        if (result == null) {
                            Log.i(TAG, "RESULT: " + clazz.getSimpleName() + "." + methodName + "() -> null");
                            return;
                        }

                        Class<?> resultClass = result.getClass();
                        String resultClassName = resultClass.getName();
                        Log.i(TAG, "RESULT: " + clazz.getSimpleName() + "." + methodName + "() -> " + resultClassName + "@" + Integer.toHexString(result.hashCode()));

                        // 打印返回对象的字段
                        dumpObjectFields(result, resultClassName);
                    }
                });
            }
        } catch (Throwable t) {
            Log.e(TAG, "hookMethodAndDumpResult failed for " + methodName, t);
        }
    }

    private void hookBooleanMethod(Class<?> clazz, String methodName, XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            Method[] methods = clazz.getDeclaredMethods();
            for (Method m : methods) {
                if (!m.getName().equals(methodName)) continue;
                if (m.getReturnType() != boolean.class && m.getReturnType() != Boolean.class) continue;

                String key = clazz.getName() + "." + methodName;
                if (hookedMethods.contains(key)) continue;
                hookedMethods.add(key);

                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Object result = param.getResult();
                        Log.i(TAG, "BOOLEAN: " + clazz.getSimpleName() + "." + methodName + "() -> " + result);
                    }
                });
            }
        } catch (Throwable t) {
            Log.e(TAG, "hookBooleanMethod failed for " + methodName, t);
        }
    }

    private void dumpObjectFields(Object obj, String className) {
        if (obj == null) return;
        try {
            Class<?> clazz = obj.getClass();
            Field[] fields = clazz.getDeclaredFields();
            if (fields.length == 0) {
                Log.i(TAG, "  (no fields in " + className + ")");
                return;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("FIELDS of ").append(className).append(":\n");
            for (Field f : fields) {
                f.setAccessible(true);
                try {
                    Object value = f.get(obj);
                    String valStr = (value == null) ? "null" : value.toString();
                    if (valStr.length() > 150) valStr = valStr.substring(0, 150) + "...";
                    sb.append("  ").append(f.getType().getSimpleName())
                      .append(" ").append(f.getName()).append(" = ").append(valStr).append("\n");
                } catch (Throwable ignored) {}
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable t) {
            Log.e(TAG, "dumpObjectFields failed", t);
        }
    }
}
