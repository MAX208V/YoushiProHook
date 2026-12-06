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
 * 有诗 PRO 会员解锁 - v6 修复版
 *
 * 修复：在 handleLoadPackage 时类还没加载（360 加固延迟加载），
 * 所以改回监听 ClassLoader.loadClass，等类真正加载后再 hook。
 *
 * 目标：hook MainActivity.d0() / MemberActivity.Y() 等关键方法，
 * 打印返回对象的字段值。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";
    private static final String PKG_PREFIX = "tech.caicheng.youshi";

    private static final Set<String> hookedClasses = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        Log.i(TAG, "v6 hooked " + lpparam.packageName);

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

                        // 只处理业务类，且没 hook 过
                        if (!className.startsWith(PKG_PREFIX)) return;
                        if (hookedClasses.contains(className)) return;

                        tryHookClass(clazz, className);
                    }
                }
        );
    }

    private void tryHookClass(Class<?> clazz, String className) {
        hookedClasses.add(className);

        // 只 hook 关键类
        if (!isKeyClass(className)) return;

        Log.i(TAG, "=== KEY CLASS LOADED: " + className + " ===");

        Method[] methods = clazz.getDeclaredMethods();
        for (Method m : methods) {
            try {
                hookMethod(m, className, clazz);
            } catch (Throwable ignored) {}
        }
    }

    private boolean isKeyClass(String className) {
        return className.contains("MainActivity") ||
               className.contains("MemberActivity") ||
               className.contains("BaseApplication");
    }

    private void hookMethod(Method method, String className, Class<?> clazz) {
        String methodName = method.getName();

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object result = param.getResult();
                Class<?> returnType = method.getReturnType();

                // 打印 boolean 返回
                if (returnType == boolean.class || returnType == Boolean.class) {
                    Log.i(TAG, "BOOLEAN: " + clazz.getSimpleName() + "." + methodName + "() -> " + result);
                }

                // 打印返回对象字段（针对 d0/c0/i0/Y 等方法）
                if (result != null && isDataMethod(methodName)) {
                    String resultClass = result.getClass().getName();
                    Log.i(TAG, "DATA: " + clazz.getSimpleName() + "." + methodName + "() -> " + resultClass + "@" + Integer.toHexString(result.hashCode()));
                    dumpObjectFields(result, resultClass);
                }
            }
        });
    }

    private boolean isDataMethod(String methodName) {
        return methodName.equals("d0") || methodName.equals("c0") ||
               methodName.equals("i0") || methodName.equals("Y") ||
               methodName.equals("a0");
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
