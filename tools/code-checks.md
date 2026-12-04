# 共用代码同步与验证

在项目根目录用 Windows PowerShell 5.1 或 PowerShell 7 运行。以下检查不运行 APK 构建、安装或发布。

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File ./tools/check-common-fixes.ps1
pwsh -NoProfile -ExecutionPolicy Bypass -File ./tools/verify-code.ps1
python ./tools/test_sync_common.py
```

`verify-code.ps1` 在当前项目运行离线单元测试与 `lintRelease`，两版均默认执行，避免原项目的专属路径漏检。旧的 `-IncludeLint` 参数仍兼容。输出写入本项目 `verification/code-checks/<时间>/`，包括检查日志、验证 JSON，以及按运行相关/维护整理分类的 `lint-warnings.json`。分类仅用于安排复核，警告不代表已证实的运行故障；不新增 lint baseline、不关闭错误检查。

优先使用 `JAVA_HOME` 和 `ANDROID_HOME`；也可传 `-JavaHome`、`-SdkPath`。本机未配置环境变量时复用 D 盘现有 JDK/SDK。Gradle 默认使用两版项目同级的 `.gradle-home`，可用 `-GradleHome` 指定；临时目录在此缓存的 `tmp/` 下，不写全局缓存。`--offline` 不下载缺失依赖。

共用检查默认要求工作区有两份项目。如果只有单版源码，可显式加 `-SkipCommonCheck`；验证 JSON 会记录共用检查未执行。

## 同步

```powershell
python ./tools/sync-common.py
python ./tools/sync-common.py --apply
python ./tools/sync-common.py --source full
```

默认 Basic → 原项目，`--source full` 反向；`--workspace <路径>` 可以指定两份项目的父目录。

- 不加 `--apply` 只显示差异。
- 共用独立 Kotlin 文件全文同步；含 AstrBot/接管差异的混合文件只同步清单内 `COMMON-BEGIN/END` 区域。
- 清单的测试、资源与工具文件全文同步。单版文件不互相复制。
- 两版差异清单必须先人工对齐；区域缺失、重复或未声明的单版来源文件会中止同步。
- 所有待改目标先备份到目标项目 `verification/common-sync/<时间>/`，再写入；没有差异就不写文件。恢复时用备份覆盖同名文件即可。
- 新增共用区域时先在两版加好标记并更新清单；工具不会自动把整份混合文件复制过去。

同步后运行共用检查和两版单元测试。代码同步不能验证手机页面布局或真实服务商行为。
