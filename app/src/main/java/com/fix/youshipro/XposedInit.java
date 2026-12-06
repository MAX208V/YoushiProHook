package com.fix.youshipro;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static final Set<String> hookedClasses = new HashSet<>();
    private static Context appContext = null;
    private static boolean prefsDumped = false;

    private static final String[] KEYWORDS = {
            "\u4f1a\u5458", "\u5f00\u901a", "\u7279\u6743", "\u5230\u671f", "\u7eed\u8d39",
            "\u89e3\u9501", "PRO", "Pro", "VIP", "Vip", "vip"
    };

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;

        Log.i(TAG, "v8 hooked " + lpparam.packageName);

        hookTextView();
        hookApplicationContext();
        hookClassLoader(lpparam);
    }

    private void hookTextView() {
        try {
            XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        TextView tv = (TextView) param.thisObject;
                        CharSequence text = tv.getText();
                        if (text == null) return;

                        String s = text.toString();
                        if (s.length() == 0 || s.length() > 200) return;

                        boolean hit = false;
                        for (String k : KEYWORDS) {
                            if (s.contains(k)) { hit = true; break; }
                        }
                        if (!hit) return;

                        Log.i(TAG, "TEXT: \"" + s + "\"  (id=" + idName(tv) + ")");
                        logStack();
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "hookTextView failed", t);
        }
    }

    private String idName(TextView tv) {
        try {
            int id = tv.getId();
            if (id == -1) return "none";
            return tv.getResources().getResourceEntryName(id);
        } catch (Throwable t) {
            return "?";
        }
    }

    private void logStack() {
        StackTraceElement[] st = new Throwable().getStackTrace();
        StringBuilder sb = new StringBuilder("  STACK:\n");
        int count = 0;
        for (StackTraceElement e : st) {
            String cn = e.getClassName();
            if (cn.startsWith("android.") || cn.startsWith("java.") ||
                cn.startsWith("de.robv.") || cn.startsWith("com.fix.")) continue;
            sb.append("    at ").append(cn).append(".").append(e.getMethodName())
              .append("(").append(e.getFileName()).append(":").append(e.getLineNumber()).append(")\n");
            if (++count >= 12) break;
        }
        Log.i(TAG, sb.toString());
    }

    private void hookApplicationContext() {
        try {
            XposedBridge.hookAllMethods(Application.class, "attachBaseContext", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    appContext = (Context) param.thisObject;
                }
            });
            XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    if (appContext == null) appContext = (Context) param.thisObject;
                    scheduleDumpPrefs(500);
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "hookApplicationContext failed", t);
        }
    }

    private void scheduleDumpPrefs(long delayMs) {
        try {
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    dumpPrefs();
                }
            }, delayMs);
        } catch (Throwable ignored) {}
    }

    private void dumpPrefs() {
        if (prefsDumped || appContext == null) return;
        prefsDumped = true;
        try {
            File dir = new File(appContext.getFilesDir().getParentFile(), "shared_prefs");
            File[] files = dir.listFiles();
            if (files == null || files.length == 0) {
                Log.i(TAG, "PREFS: (none)");
                return;
            }
            for (File f : files) {
                StringBuilder sb = new StringBuilder();
                sb.append("PREFS FILE: ").append(f.getName()).append("\n");
                BufferedReader br = null;
                try {
                    br = new BufferedReader(new FileReader(f));
                    String line;
                    int total = 0;
                    while ((line = br.readLine()) != null && total < 6000) {
                        sb.append(line).append("\n");
                        total += line.length();
                    }
                } finally {
                    if (br != null) br.close();
                }
                Log.i(TAG, sb.toString());
            }
        } catch (Throwable t) {
            Log.e(TAG, "dumpPrefs failed", t);
        }
    }

    private void hookClassLoader(XC_LoadPackage.LoadPackageParam lpparam) {
        XposedBridge.hookAllMethods(ClassLoader.class, "loadClass", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                if (param.args == null || param.args.length == 0) return;
                String className = (String) param.args[0];
                if (className == null) return;

                Class<?> clazz = (Class<?>) param.getResult();
                if (clazz == null) return;

                if (className.contains("MemberActivity")) {
                    scheduleDumpPrefs(1500);
                }

                if (className.startsWith("s8.") && !hookedClasses.contains(className)) {
                    hookedClasses.add(className);
                    dumpFields(clazz, className);
                    for (Method m : clazz.getDeclaredMethods()) {
                        try { hookNumericMethod(m, className, clazz); } catch (Throwable ignored) {}
                    }
                }
            }
        });
    }

    private void dumpFields(Class<?> clazz, String className) {
        try {
            Field[] fields = clazz.getDeclaredFields();
            if (fields.length == 0) return;
            StringBuilder sb = new StringBuilder();
            sb.append("FIELDS [").append(className).append("]:\n");
            for (Field f : fields) {
                sb.append("  ").append(f.getType().getSimpleName())
                  .append(" ").append(f.getName()).append("\n");
            }
            Log.i(TAG, sb.toString());
        } catch (Throwable ignored) {}
    }

    private void hookNumericMethod(Method method, String className, Class<?> clazz) {
        Class<?> rt = method.getReturnType();
        boolean numeric = rt == boolean.class || rt == Boolean.class
                || rt == long.class || rt == Long.class
                || rt == int.class || rt == Integer.class;
        if (!numeric) return;

        XposedBridge.hookMethod(method, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                Object r = param.getResult();
                Log.i(TAG, "RET: " + clazz.getSimpleName() + "." + method.getName() + "() -> " + r);
            }
        });
    }
}
