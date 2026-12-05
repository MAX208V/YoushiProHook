package com.fix.youshipro;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 有诗 PRO 会员解锁 - 深度探测版 v2
 *
 * 新增：
 * 1. hook MemberActivity 生命周期；
 * 2. hook 所有 tech.caicheng.youshi 包下类的所有方法，
 *    打印方法名、参数、返回值；
 * 3. 重点标注返回值是 boolean 的方法（可能是会员判定）。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";
    private static final String PKG_PREFIX = "tech.caicheng.youshi";

    // 已 hook 过的类，避免重复 hook
    private static final Set<String> hookedClasses = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        XposedBridge.log(TAG + ": v2 hooked package " + lpparam.packageName);
        Log.i(TAG, "v2 hooked package " + lpparam.packageName);

        hookLoadClassDeep(lpparam);
    }

    private void hookLoadClassDeep(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedBridge.hookAllMethods(
                    ClassLoader.class,
                    "loadClass",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                            if (param.args == null || param.args.length == 0) return;
                            String className = (String) param.args[0];
                            if (className == null) return;

                            // 只处理业务包下的类
                            if (!className.startsWith(PKG_PREFIX)) return;

                            // 打印类加载
                            Log.i(TAG, "LOAD: " + className);

                            // 拿到 Class 对象并 hook 其所有方法
                            Class<?> clazz = (Class<?>) param.getResult();
                            if (clazz != null) {
                                hookAllMethodsOfClass(clazz, className);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            Log.e(TAG, "hookLoadClassDeep failed", t);
        }
    }

    private void hookAllMethodsOfClass(Class<?> clazz, String className) {
        // 避免重复 hook
        if (hookedClasses.contains(className)) return;
        hookedClasses.add(className);

        try {
            // hook 该类的所有声明方法
            Method[] methods = clazz.getDeclaredMethods();
            for (Method method : methods) {
                try {
                    hookMethod(method, className);
                } catch (Throwable t) {
                    // 单个方法 hook 失败不影响其他方法
                }
            }

            // hook 构造函数
            try {
                java.lang.reflect.Constructor<?>[] constructors = clazz.getDeclaredConstructors();
                for (java.lang.reflect.Constructor<?> ctor : constructors) {
                    try {
                        XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                                Log.i(TAG, "CTOR: " + className + " new instance created");
                            }
                        });
                    } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}

        } catch (Throwable t) {
            Log.e(TAG, "hookAllMethodsOfClass failed for " + className, t);
        }
    }

    private void hookMethod(Method method, String className) {
        String methodName = method.getName();
        Class<?> returnType = method.getReturnType();

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                // 打印参数（对会员判定可能有用的入参）
                if (param.args != null && param.args.length > 0) {
                    StringBuilder sb = new StringBuilder();
                    sb.append("CALL: ").append(className).append(".").append(methodName).append("(");
                    for (int i = 0; i < param.args.length; i++) {
                        if (i > 0) sb.append(", ");
                        Object arg = param.args[i];
                        if (arg == null) {
                            sb.append("null");
                        } else {
                            sb.append(arg.getClass().getSimpleName()).append("=").append(arg.toString());
                        }
                    }
                    sb.append(")");
                    Log.i(TAG, sb.toString());
                }
            }

            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object result = param.getResult();
                String resultStr = (result == null) ? "null" : result.toString();

                // 重点标注 boolean 返回值（会员判定通常是 boolean）
                boolean isBooleanReturn = returnType == boolean.class || returnType == Boolean.class;
                String marker = isBooleanReturn ? " <<< BOOLEAN" : "";

                Log.i(TAG, "RET: " + className + "." + methodName + "() -> " + resultStr + marker);
            }
        });
    }
}
