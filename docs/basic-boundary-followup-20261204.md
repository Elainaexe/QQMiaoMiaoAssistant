# Basic 接管配置边界收尾（2026-12-04）

根据发布复核后的两点反馈，补齐九个兼容配置属性的读取保护，并澄清 runner 初始化的含义。本轮不新增人格改动、不构建 APK。

## 配置修复

Basic 的下列属性现在直接返回固定安全值，不读取旧磁盘值；setter 为空操作，不再重新生成接管配置键。这样也不会因遗留键的类型错误影响这些 getter。

| 属性 | Basic 固定值 |
| --- | --- |
| proactiveCountdown | true |
| proactiveTimeWindow | true |
| proactiveStartHour / proactiveEndHour | 8 / 23 |
| proactivePostIntervalMin / proactiveForwardIntervalMin | 20 / 10 |
| proactiveAllowPrivateForward | false |
| proactiveSensitiveGuard | true |
| proactiveTargetGuard | true |

保护类开关保持开启，不套用会把接管布尔值统一关掉的 booleanSetting。总开关、说说/转发执行开关仍被 BasicEditionPolicy 禁用；本轮没有启用任何主动动作。

原项目的这些配置仍正常读写用户设置。两版规则、文字自动回复和其他共用基础功能不受影响；版本差异说明已同步。

## runner 注释

在 QQAccessibilityService 初始化处注明：这些 runner 和菜单是无动作兼容桩，EditionAgent 不调度接管动作，动作入口返回禁用状态，busy/blocksAutomation 固定空闲。窗口变化、取消和清理回调仍可能调用其空实现，因此没有写成“从不调用”。

## 版本与验证

- Basic 正式版本：1.3.78.98 / 137898；默认 Debug：1.0.8 / 1008。
- 原项目仅同步边界说明和版本索引，版本仍为 2.0.6 / 7。
- 两版共用检查通过：157 个一致 Kotlin、21 个共用区、108 个一致测试、115 段动画哈希一致。
- Basic 离线单元测试：925 项通过；发布 lint：0 错误 / 153 条既有警告，未新增警告。
- 验证记录：`verification/code-checks/20261204-222751-030/verification.json`；未执行 APK 生成或安装任务。
