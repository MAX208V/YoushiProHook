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
 * 有诗 PRO 会员解锁 - v3 精准探测+尝试解锁版
 *
 * 目标：
 * 1. 深度 hook 用户数据对象（x5.b 类型），打印字段和方法；
 * 2. 尝试把可疑的会员判定 boolean 方法改成返回 true；
 * 3. 观察会员页面是否变化。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";
    private static final String PKG_PREFIX = "tech.caicheng.youshi";

    private static final Set<String> hookedClasses = new HashSet<>();

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        XposedBridge.log(TAG + ": v3 hooked " + lpparam.packageName);
        Log.i(TAG, "v3 hooked " + lpparam.packageName);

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
                        if (className == null || !className.startsWith(PKG_PREFIX)) return;

                        Class<?> clazz = (Class<?>) param.getResult();
                        if (clazz != null) {
                            tryHookClass(clazz, className);
                        }
                    }
                }
        );
    }

    private void tryHookClass(Class<?> clazz, String className) {
        if (hookedClasses.contains(className)) return;
        hookedClasses.add(className);

        // 1. 打印类的字段信息（找 vip/member 相关字段）
        dumpFields(clazz, className);

        // 2. hook 所有方法
        Method[] methods = clazz.getDeclaredMethods();
        for (Method method : methods) {
            try {
                hookMethod(method, className, clazz);
            } catch (Throwable ignored) {}
        }
    }

    private void dumpFields(Class<?> clazz, String className) {
        try {
            Field[] fields = clazz.getDeclaredFields();
            if (fields.length == 0) return;

            StringBuilder sb = new StringBuilder();
            sb.append("FIELDS [").append(className).append("]:\n");
            boolean hasInteresting = false;

            for (Field f : fields) {
                String fn = f.getName().toLowerCase();
                String type = f.getType().getSimpleName();

                // 关注 vip/member/user/expire/time/type/status/level 相关字段
                if (fn.contains("vip") || fn.contains("member") || fn.contains("pro") ||
                    fn.contains("expire") || fn.contains("time") || fn.contains("type") ||
                    fn.contains("status") || fn.contains("level") || fn.contains("user") ||
                    fn.contains("login") || fn.contains("token")) {
                    sb.append("  ").append(type).append(" ").append(f.getName()).append("\n");
                    hasInteresting = true;
                }
            }

            if (hasInteresting) {
                Log.i(TAG, sb.toString());
            }
        } catch (Throwable t) {
            Log.e(TAG, "dumpFields failed for " + className, t);
        }
    }

    private void hookMethod(Method method, String className, Class<?> clazz) {
        String methodName = method.getName();
        Class<?> returnType = method.getReturnType();

        // 重点 hook boolean 返回方法，尝试改成 true
        boolean isBooleanReturn = returnType == boolean.class || returnType == Boolean.class;

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object result = param.getResult();

                // 尝试解锁：把可疑的 boolean false 改成 true
                if (isBooleanReturn && result != null && result.equals(false)) {
                    // 只改会员/用户相关类的判定方法
                    if (isMemberOrUserClass(className)) {
                        Log.i(TAG, "UNLOCK: " + className + "." + methodName + "() false -> true");
                        param.setResult(true);
                        return;
                    }
                }

                String resultStr = (result == null) ? "null" : result.toString();
                String marker = isBooleanReturn ? " <<< BOOLEAN" : "";

                // 只打印会员相关类的方法
                if (isMemberOrUserClass(className)) {
                    Log.i(TAG, "RET: " + className + "." + methodName + "() -> " + resultStr + marker);
                }
            }
        });
    }

    private boolean isMemberOrUserClass(String className) {
        String lower = className.toLowerCase();
        return lower.contains("member") ||
               lower.contains("user") ||
               lower.contains("vip") ||
               lower.contains("account") ||
               lower.contains("main") ||      // MainActivity 里有 X() false
               lower.contains("x5") ||        // x5.b 用户数据对象
               lower.contains("model") ||
               lower.contains("bean") ||
               lower.contains("entity") ||
               lower.contains("data");
    }
}
