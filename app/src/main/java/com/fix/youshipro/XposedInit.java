package com.fix.youshipro;

import android.util.Log;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 有诗 PRO 会员解锁 - 探测版
 *
 * 第一阶段：枚举加固壳释放的真实业务类，找出会员判定方法。
 * 使用方式：
 *   1. 安装本模块，LSPosed 作用域勾选「有诗」；
 *   2. 强制停止有诗后重新打开；
 *   3. adb logcat -s YoushiProbe 查看输出；
 *   4. 把日志发给分析者。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        XposedBridge.log(TAG + ": hooked package " + lpparam.packageName);
        Log.i(TAG, "hooked package " + lpparam.packageName);

        // 1. Hook Application.onCreate，在应用启动完成后枚举已加载类
        hookApplicationOnCreate(lpparam);

        // 2. Hook ClassLoader.loadClass，实时打印加载的业务类
        hookClassLoader(lpparam);
    }

    private void hookApplicationOnCreate(XC_LoadPackage.LoadPackageParam lpparam) {
        try {
            XposedBridge.hookAllMethods(
                    android.app.Application.class,
                    "onCreate",
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                            Log.i(TAG, "Application.onCreate finished, dumping loaded classes...");
                            dumpLoadedClasses();
                        }
                    }
            );
        } catch (Throwable t) {
            Log.e(TAG, "hookApplicationOnCreate failed", t);
        }
    }

    private void hookClassLoader(XC_LoadPackage.LoadPackageParam lpparam) {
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

                            // 只关心业务包，过滤掉系统和第三方库
                            if (isInterestingClass(className)) {
                                Log.i(TAG, "loadClass: " + className);
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            Log.e(TAG, "hookClassLoader failed", t);
        }
    }

    private boolean isInterestingClass(String className) {
        if (className == null) return false;
        String lower = className.toLowerCase();

        // 排除明显无关的包
        if (lower.startsWith("android.") ||
            lower.startsWith("androidx.") ||
            lower.startsWith("java.") ||
            lower.startsWith("kotlin.") ||
            lower.startsWith("com.qihoo.") ||
            lower.startsWith("com.stub.") ||
            lower.startsWith("com.byted.") ||
            lower.startsWith("com.tencent.") ||
            lower.startsWith("com.umeng.") ||
            lower.startsWith("com.alipay.") ||
            lower.startsWith("com.weibo.") ||
            lower.startsWith("okhttp3.") ||
            lower.startsWith("retrofit2.") ||
            lower.startsWith("com.google.")) {
            return false;
        }

        // 命中关键词的类重点打印
        return lower.contains("vip") ||
               lower.contains("member") ||
               lower.contains("pro") ||
               lower.contains("user") ||
               lower.contains("account") ||
               lower.contains("premium") ||
               lower.contains("subscribe") ||
               lower.contains("pay") ||
               lower.contains("purchase") ||
               lower.contains("youshi") ||
               lower.contains("caicheng");
    }

    private void dumpLoadedClasses() {
        // 通过反射拿到当前 ClassLoader 已加载的类
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl == null) {
                Log.w(TAG, "context ClassLoader is null");
                return;
            }

            // 尝试常见 ClassLoader 字段
            java.lang.reflect.Field classesField = findClassesField(cl.getClass());
            if (classesField == null) {
                Log.w(TAG, "cannot find classes field in " + cl.getClass().getName());
                return;
            }

            classesField.setAccessible(true);
            Object classes = classesField.get(cl);

            if (classes instanceof java.util.List) {
                java.util.List<?> list = (java.util.List<?>) classes;
                Log.i(TAG, "total loaded classes: " + list.size());
                for (Object obj : list) {
                    if (obj instanceof Class) {
                        String name = ((Class<?>) obj).getName();
                        if (isInterestingClass(name)) {
                            dumpClassInfo((Class<?>) obj);
                        }
                    }
                }
            } else {
                Log.w(TAG, "classes object is not a List: " + (classes == null ? "null" : classes.getClass().getName()));
            }
        } catch (Throwable t) {
            Log.e(TAG, "dumpLoadedClasses failed", t);
        }
    }

    private java.lang.reflect.Field findClassesField(Class<?> clazz) {
        Class<?> c = clazz;
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField("classes");
                return f;
            } catch (NoSuchFieldException ignored) {}
            c = c.getSuperclass();
        }
        return null;
    }

    private void dumpClassInfo(Class<?> clazz) {
        StringBuilder sb = new StringBuilder();
        sb.append("CLASS: ").append(clazz.getName()).append("\n");

        // 字段
        try {
            java.lang.reflect.Field[] fields = clazz.getDeclaredFields();
            for (java.lang.reflect.Field f : fields) {
                String fn = f.getName().toLowerCase();
                if (fn.contains("vip") || fn.contains("member") || fn.contains("pro") ||
                    fn.contains("expire") || fn.contains("time") || fn.contains("type") ||
                    fn.contains("status") || fn.contains("level")) {
                    sb.append("  FIELD: ").append(f.getType().getSimpleName())
                      .append(" ").append(f.getName()).append("\n");
                }
            }
        } catch (Throwable ignored) {}

        // 方法
        try {
            java.lang.reflect.Method[] methods = clazz.getDeclaredMethods();
            for (java.lang.reflect.Method m : methods) {
                String mn = m.getName().toLowerCase();
                if (mn.contains("vip") || mn.contains("member") || mn.contains("pro") ||
                    mn.contains("is") || mn.contains("get") || mn.contains("check") ||
                    mn.contains("expire") || mn.contains("valid")) {
                    sb.append("  METHOD: ")
                      .append(m.getReturnType().getSimpleName()).append(" ")
                      .append(m.getName()).append("(");
                    Class<?>[] pts = m.getParameterTypes();
                    for (int i = 0; i < pts.length; i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(pts[i].getSimpleName());
                    }
                    sb.append(")\n");
                }
            }
        } catch (Throwable ignored) {}

        Log.i(TAG, sb.toString());
    }
}
