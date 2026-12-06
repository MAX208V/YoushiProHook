package com.fix.youshipro;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.widget.TextView;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 有诗 PRO 会员解锁 - v9 正式解锁版
 *
 * 依据 v8 探测结论：
 * 1. spUtils.xml 里有 <boolean name="is_member" value="false"/>，这是本地会员开关；
 * 2. MemberActivity.a0() 根据会员状态渲染"开通会员，畅享特权"/"立即开通"。
 *
 * 本版动作：
 * 1. 拦截所有 SharedPreferences.getBoolean("is_member") -> true；
 * 2. 应用启动后把 spUtils 的 is_member 直接写成 true（commit 持久化）；
 * 3. 记录会员相关文案变化。
 */
public class XposedInit implements IXposedHookLoadPackage {

    private static final String TAG = "YoushiProbe";
    private static final String TARGET_PKG = "tech.caicheng.youshi";

    private static final String[] KEYWORDS = {
            "会员", "开通", "特权", "到期", "续费", "解锁", "PRO", "VIP", "vip"
    };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!lpparam.packageName.equals(TARGET_PKG)) return;
        Log.i(TAG, "v9 UNLOCK hooked " + lpparam.packageName);

        hookSpGetBoolean();
        hookAppOnCreate();
        hookTextViewLog();
    }

    /* 1. 内存层拦截：任何 SP 读 is_member 一律 true */
    private void hookSpGetBoolean() {
        try {
            Class<?> spImpl = Class.forName("android.app.SharedPreferencesImpl");
            XposedBridge.hookAllMethods(spImpl, "getBoolean", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    if (param.args.length >= 1 && "is_member".equals(param.args[0])) {
                        Object orig = param.getResult();
                        if (!Boolean.TRUE.equals(orig)) {
                            Log.i(TAG, "SP INTERCEPT: is_member " + orig + " -> true");
                        }
                        param.setResult(true);
                    }
                }
            });
            Log.i(TAG, "hookSpGetBoolean ok");
        } catch (Throwable t) {
            Log.e(TAG, "hookSpGetBoolean failed", t);
        }
    }

    /* 2. 磁盘层修改：启动后把 spUtils 的 is_member 写成 true */
    private void hookAppOnCreate() {
        XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                try {
                    Context ctx = (Context) param.thisObject;
                    SharedPreferences sp = ctx.getSharedPreferences("spUtils", Context.MODE_PRIVATE);
                    boolean cur = sp.getBoolean("is_member", false);
                    if (!cur) {
                        sp.edit().putBoolean("is_member", true).commit();
                        Log.i(TAG, "SP WRITE: is_member false -> true (committed)");
                    } else {
                        Log.i(TAG, "SP CHECK: is_member already true");
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "SP WRITE failed", t);
                }
            }
        });
    }

    /* 3. 观察界面文案 */
    private void hookTextViewLog() {
        try {
            XposedBridge.hookAllMethods(TextView.class, "setText", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    try {
                        TextView tv = (TextView) param.thisObject;
                        CharSequence text = tv.getText();
                        if (text == null) return;
                        String s = text.toString();
                        if (s.isEmpty() || s.length() > 100) return;
                        for (String k : KEYWORDS) {
                            if (s.contains(k)) {
                                Log.i(TAG, "TEXT: \"" + s + "\"");
                                return;
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable ignored) {}
    }
}
