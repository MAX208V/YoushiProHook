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
 * 有诗 PRO 会员解锁 - v4 核心数据对象探测版
 *
 * 目标：直接 hook x5.b / v9.e0 / v9.f0 等核心数据类，
 * 打印字段值和方法返回值，找到真正的会员判定链。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";
    private static final String PKG_PREFIX = "tech.caicheng.youshi";

    private static final Set<String> hookedClasses = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        XposedBridge.log(TAG + ": v4 hooked " + lpparam.packageName);
        Log.i(TAG, "v4 hooked " + lpparam.packageName);

        hookLoadClass(lpparam);
    }

    private void hookLoadClass(XC_LoadPackage.LoadPackageParam lpparam) {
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

                        // 只 hook 核心类
                        if (isCoreClass(className)) {
                            tryHookCoreClass(clazz, className);
                        }
                    }
                }
        );
    }

    private boolean isCoreClass(String className) {
        // x5.b - MainActivity.d0() 返回的用户数据对象
        // v9.e0 - MemberActivity.Y() 返回的会员页面数据源
        // v9.f0 - MainActivity.c0() 返回的全局数据
        // q9.e - MainActivity.i0() 返回的对象
        return className.equals("x5.b") ||
               className.equals("v9.e0") ||
               className.equals("v9.f0") ||
               className.equals("q9.e") ||
               className.startsWith("x5.") ||
               className.startsWith("v9.") ||
               className.startsWith("q9.");
    }

    private void tryHookCoreClass(Class<?> clazz, String className) {
        if (hookedClasses.contains(className)) return;
        hookedClasses.add(className);

        Log.i(TAG, "=== CORE CLASS: " + className + " ===");

        // 打印所有字段
        dumpAllFields(clazz, className);

        // hook 所有方法
        Method[] methods = clazz.getDeclaredMethods();
        for (Method method : methods) {
            try {
                hookMethod(method, className);
            } catch (Throwable ignored) {}
        }

        // hook 构造函数，打印实例字段值
        try {
            java.lang.reflect.Constructor<?>[] ctors = clazz.getDeclaredConstructors();
            for (java.lang.reflect.Constructor<?> ctor : ctors) {
                XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                        Log.i(TAG, "NEW INSTANCE: " + className);
                        dumpInstanceFields(param.thisObject, className);
                    }
                });
            }
        } catch (Throwable ignored) {}
    }

    private void dumpAllFields(Class<?> clazz, String className) {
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
            Log.e(TAG, "dumpAllFields failed", t);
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
                    // 只打印前 200 字符，避免太长
                    if (valStr.length() > 200) valStr = valStr.substring(0, 200) + "...";
                    sb.append("  ").append(f.getName()).append(" = ").append(valStr).append("\n");
                } catch (Throwable ignored) {}
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable t) {
            Log.e(TAG, "dumpInstanceFields failed", t);
        }
    }

    private void hookMethod(Method method, String className) {
        String methodName = method.getName();
        Class<?> returnType = method.getReturnType();

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object result = param.getResult();
                String resultStr = formatResult(result);
                String marker = (returnType == boolean.class || returnType == Boolean.class) ? " <<< BOOLEAN" : "";

                Log.i(TAG, "RET: " + className + "." + methodName + "() -> " + resultStr + marker);
            }
        });
    }

    private String formatResult(Object result) {
        if (result == null) return "null";
        String str = result.toString();
        if (str.length() > 200) str = str.substring(0, 200) + "...";
        return str;
    }
}
