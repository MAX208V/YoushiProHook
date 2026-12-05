package com.fix.youshipro;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView tv = new TextView(this);
        tv.setText("有诗 PRO 解锁模块已安装\n\n1. 在 LSPosed 中启用本模块\n2. 作用域勾选「有诗」\n3. 强制停止有诗后重新打开\n4. 查看 logcat: adb logcat -s YoushiProbe");
        tv.setPadding(50, 50, 50, 50);
        setContentView(tv);
    }
}
