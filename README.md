# 有诗 PRO 会员解锁模块

> LSPosed 模块：解锁「有诗」App 的 PRO 会员功能

## 快速开始

### 1. 上传到 GitHub

```bash
cd YoushiProHook
git init
git add .
git commit -m "feat: 有诗 PRO 解锁模块 v1.0 探测版"
git remote add origin https://github.com/你的用户名/YoushiProHook.git
git branch -M main
git push -u origin main
```

### 2. 自动编译

1. 进入你的 GitHub 仓库页面；
2. 点击 **Actions** 标签；
3. 如果提示启用 Actions，点击启用；
4. 左侧选择 **Build APK**；
5. 点击右侧 **Run workflow** → **Run workflow**；
6. 等待编译完成（约 2-5 分钟）；
7. 在编译结果页面底部 **Artifacts** 中下载 `youshi-pro-hook-debug`。

### 3. 安装与启用

1. 安装下载的 `app-debug.apk`；
2. 打开 **LSPosed 管理器**；
3. 在 **模块** 列表中启用「有诗PRO解锁」；
4. 点击模块进入设置，**作用域**勾选「有诗」（`tech.caicheng.youshi`）；
5. **强制停止**有诗 App，然后重新打开。

### 4. 查看探测日志

```bash
adb logcat -s YoushiProbe
```

把日志内容发给分析者，用于确定正式的 hook 点。

## 当前版本说明

**v1.0 探测版：**
- Hook `Application.onCreate`，启动后枚举已加载类；
- Hook `ClassLoader.loadClass`，实时监控业务类加载；
- 过滤出包含 `vip/member/pro/user` 等关键词的类；
- 打印这些类的字段和方法名到 logcat。

**后续计划：**
根据探测日志，把 `XposedInit.java` 中的探测逻辑替换为：
- 直接 hook 会员判定方法，返回 `true`；
- 或者 hook 用户实体，修改会员到期时间为永久。

## 技术参考

参考项目：[AmiyaHooks-GwdFix](https://github.com/MAX208V/AmiyaHooks-GwdFix)

## 免责声明

仅供学习与技术研究。使用本模块绕过应用内购/会员校验，请自行确认使用场景合法；因使用本模块产生的任何后果由使用者自负。
