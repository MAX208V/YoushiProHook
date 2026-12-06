package com.fix.youshipro;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/**
 * 有诗 PRO 会员解锁 - v7 最终数据层探测
 *
 * 目标：hook s8.s0 和 s8.r0（x5.b 的内部数据对象），
 * 打印字段值，找到 vip 到期时间/会员等级等关键数据。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static final Set<String> hookedClasses = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        Log.i(TAG, "v7 hooked " + lpparam.packageName);

        hookClassLoader(lpparam);
    }

    private void hookClassLoader(XC_LoadPackage.LoadPackageParam lpparam) {
        XposedBridge.hookAllMethods(
                ClassLoader.class,
                "loadClass",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        if (param.args == null || param.args.length == 0) return;
                        String className = (String) param.args[0];
                        if (className == null) return;

                        Class<?> clazz = (Class<?>) param.getResult();
                        if (clazz == null) return;

                        // hook s8 包下的数据类
                        if (className.startsWith("s8.")) {
                            if (!hookedClasses.contains(className)) {
                                tryHookS8Class(clazz, className);
                            }
                        }
                    }
                }
        );
    }

    private void tryHookS8Class(Class<?> clazz, String className) {
        hookedClasses.add(className);

        Log.i(TAG, "=== S8 CLASS: " + className + " ===");

        // 打印字段
        dumpFields(clazz, className);

        // hook 所有方法
        Method[] methods = clazz.getDeclaredMethods();
        for (Method m : methods) {
            try {
                hookMethod(m, className, clazz);
            } catch (Throwable ignored) {}
        }

        // hook 构造函数，打印实例字段
        try {
            java.lang.reflect.Constructor<?>[] ctors = clazz.getDeclaredConstructors();
            for (java.lang.reflect.Constructor<?> ctor : ctors) {
                XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Log.i(TAG, "NEW: " + className);
                        dumpInstanceFields(param.thisObject, className);
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private void dumpFields(Class<?> clazz, String className) {
        try {
            Field[] fields = clazz.getDeclaredFields();
            if (fields.length == 0) {
                Log.i(TAG, "  (no fields)");
                return;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("FIELDS [").append(className).append("]:\n");
            for (Field f : fields) {
                f.setAccessible(true);
                sb.append("  ").append(f.getType().getSimpleName())
                  .append(" ").append(f.getName()).append("\n");
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable t) {
            Log.e(TAG, "dumpFields failed", t);
        }
    }

    private void dumpInstanceFields(Object obj, String className) {
        if (obj == null) return;
        try {
            Class<?> clazz = obj.getClass();
            Field[] fields = clazz.getDeclaredFields();
            StringBuilder sb = new StringBuilder();
            sb.append("INSTANCE FIELDS [").append(className).append("]:\n");
            for (Field f : fields) {
                f.setAccessible(true);
                try {
                    Object value = f.get(obj);
                    String valStr = (value == null) ? "null" : value.toString();
                    if (valStr.length() > 200) valStr = valStr.substring(0, 200) + "...";
                    sb.append("  ").append(f.getName()).append(" = ").append(valStr).append("\n");
                } catch (Throwable ignored) {}
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable t) {
            Log.e(TAG, "dumpInstanceFields failed", t);
        }
    }

    private void hookMethod(Method method, String className, Class<?> clazz) {
        String methodName = method.getName();

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object result = param.getResult();
                Class<?> returnType = method.getReturnType();

                boolean isBoolean = returnType == boolean.class || returnType == Boolean.class;
                boolean isLong = returnType == long.class || returnType == Long.class;
                boolean isInt = returnType == int.class || returnType == Integer.class;

                if (isBoolean || isLong || isInt) {
                    String marker = isBoolean ? " <<< BOOLEAN" : (isLong ? " <<< LONG" : " <<< INT");
                    Log.i(TAG, "RET: " + clazz.getSimpleName() + "." + methodName + "() -> " + result + marker);
                }
            }
        });
    }
}
