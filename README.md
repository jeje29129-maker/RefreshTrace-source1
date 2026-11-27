# RefreshTrace：只读刷新率诊断模块

状态：源代码已生成；尚未编译成 APK，尚未安装或完成实机测试。

## 做什么
- 传统 Xposed API 82 / LSPosed 模块，建议作用域只选“系统框架”。
- 入口同时检查包名 android 和进程名 android/system_server，不注入一般应用。
- 记录实际 OPLUS 框架六个已核实签名的原始参数/返回值或异常类型。
- 不修改参数、返回值；不调用显示设置命令；不读写面板寄存器。
- 每分钟最多12条事件；相同输入/输出每分钟至多一条；最多记录12次短调用栈。
- 类或方法不匹配则标记 SKIP，不猜测签名、不强行改框架。

## 构建
在有 JDK17、Android SDK34 和 Gradle8.7 的环境中，项目根目录执行：

```
gradle --no-daemon assembleDebug
```

也可将本目录作为独立仓库，手动触发提供的 GitHub Actions。
产物：`app/build/outputs/apk/debug/app-debug.apk`。
调试签名由构建环境生成，跨环境重编可能需要卸载旧包再装。

## 初次安装与验证
1. 确认手机保持原厂 DTBO、显示正常。
2. 安装 APK，在 LSPosed 中启用，仅选择系统框架。重启。
3. 查看日志（Windows CMD）：

```
adb logcat -d -s RefreshTrace:I "*:S"
```

应先看到 loaded 和六条 hook OK（若显示 SKIP，先排查，不进行更改结果的实验）。
在设置列表中手动滑动、停止，再采日志。系统日志和 LSPosed 模块日志也记录安装结果。

首次只观察60/120Hz，不刷入历史90/135/150Hz实验镜像，不发送0x60等寄存器命令。

## 回滚
在 LSPosed 中禁用 RefreshTrace 后重启；需要时卸载应用。
运行时钩子涉及 system_server，即使观察型也不能保证零风险；若启动异常，按所用 LSPosed/Root 管理器的恢复方式禁用模块。

## 限制
- 这只能验证 Java 策略调用，不测量面板物理 TE，不证明任何超频成功。
- ART 内联、不同类加载器、ROM变化可能导致部分钩子无事件。
- 输出的输入/输出数值可能是 OPLUS 内部档位 ID、Android mode ID 或其他参数，不可混用。
- 要完整诊断未知刷新率回退，仍需另外评估可控实验；本模块本身不创建未知模式。
