# 两版基础功能与允许差异

基础功能包括规则与 AI 回复、人格/吐槽/傲娇、聊天记忆、多厂商、费用与预算、独立对话、配置教程、设置入口、赞赏说明。两版必须一致。

原项目专属 AstrBot、全自动接管、主动动作队列/执行器、接管专用预算、随机收藏表情及其配套教程仍保留；副本的相关入口是禁用桩，配置导入会清理这些专属字段。

## 三层检查

1. 自动枚举两版所有 main Kotlin 源码。两边都有且不在差异清单中的文件，归一 CRLF 后必须完全一致；新文件自动纳入检查。
2. 混合文件的基础功能区域用 `COMMON-BEGIN/END` 标记；缺标记、重复标记、内容不同均失败。当前共 138 个区域，以 JSON 清单和检查输出为准。覆盖傲娇配置/导入导出、开关/加载/保存、提示词/审稿/日志及最终兜底、基础设置/赞赏/服务页、缺价格提示刷新、直连接口、群发言人/@ 归属、确认发送后的群额度、群聊 @ 租约/降温计数/忙群阈值（含配置导入导出与设置页）、大肥鱼双档配置和正文选源、离开会话时的 @ 点击状态清理、启动前昵称提醒，以及纯 AI 模式、模式切换取消旧发送、喵化发送保护和群名话题。
3. 每个混合差异和单版文件都在 [edition-differences.json](edition-differences.json) 逐项说明；未列入的单版文件或差异直接报错。共享傲娇/计费/连接/错误策略测试与赞赏资源另做全文检查。

检查不会把桥接或接管代码覆盖到副本，也不声称允许差异文件的其它内容自动得到行为等价证明。修改混合文件的新基础段落时，应补入标记和清单。

## 运行

在任一项目根目录使用 PowerShell 7：

```powershell
pwsh -NoProfile -ExecutionPolicy Bypass -File ./tools/check-common-fixes.ps1
```

这里只对当前脚本进程绕过签名限制，不修改系统执行策略。交付脚本在每版编译前执行检查，并把输出存入各项目 `verification/common-alignment-20261202/shared-check.log`。

共用检查脚本兼容 Windows PowerShell 5.1 和 PowerShell 7。

## 副本约定

- BasicEditionMigration 在应用启动时尝试一次清理旧接管配置，避免每次构造 AppConfig 都同步写盘。清理失败会写处理历史并保留待迁移文件；页面/服务创建配置对象不应执行清理。
- 副本不继承完整版的每小时动作预算或目标间隔，只沿用既有回复限频和冷却，并额外保留按会话连续发送失败 3 次后退避 10 分钟。该记录不决定是否执行任何主动接管动作。
- QQAccessibilityService 中少数旧私有接管实现暂留以保持和完整版的结构相近，入口由本版 stub 阻断。已在代码附近标记为不可达；不得从 Basic 新增调用点。
- Basic 的接管倒计时、时段限制、敏感内容保护、目标保护固定开启，私聊转发许可固定关闭；时段固定 08–23 点，说说/转发间隔固定 20/10 分钟。这九个兼容属性不读磁盘，setter 为空操作，避免旧配置影响或写回接管参数。完整版继续使用其用户配置。
- Basic 的所有两版共有单测逐文件检查。测试差异写入 testDifferences，接管独有测试写入 testFullOnly，副本专有测试写入 testBasicOnly。
- 傲娇日常场景测试 `core/TsundereDailyChatTest.kt` 已同步到两版并纳入精确检查；Basic 配置导入净化测试单独保留在副本。

## 混合文件允许差异

| 文件 | 理由 |
| --- | --- |
| `config/AppConfig.kt` | AstrBot/接管配置与副本导入隔离；标记内基础配置必须相同 |
| `core/AiCapabilityPolicy.kt` | 桥接/接管动作能力声明 |
| `core/AiReply.kt` | AstrBot请求、主动提议、收藏；标记内生成/审稿/直连必须相同 |
| `core/AssistantRuntime.kt` | 停止时原项目额外关闭桥接 |
| `core/AutoReplyEngine.kt` | 桥接真实会话键及动作提议 |
| `core/ChatMonitor.kt` | 接管调度与桥接会话键 |
| `core/ProactiveEngine.kt` | 接管提议器与副本禁用桩 |
| `core/ProactiveQueue.kt` | 接管队列与副本禁用桩 |
| `core/QqActionStartResult.kt` | 接管动作回执 |
| `core/QqFavoriteRunner.kt` | 收藏执行器与禁用桩 |
| `core/QqForwardRunner.kt` | 转发执行器与禁用桩 |
| `core/QqMomentDraftRunner.kt` | 说说执行器与禁用桩 |
| `core/QqVisualMenu.kt` | 接管转发菜单OCR与禁用桩 |
| `core/StartupPlan.kt` | AstrBot模式不启动页面扫描 |
| `MainActivity.kt` | 原项目AstrBot及接管页面；基础UI受标记检查 |
| `PersonaLibraryActivity.kt` | 额外的接管收藏表情习惯 |
| `service/EditionAgent.kt` | 接管服务入口与禁用桩 |
| `service/QQAccessibilityService.kt` | 接管动作与截图/桥接隔离 |
| `service/QQNotificationListener.kt` | 桥接模式不重复处理QQ通知 |
| `SettingsDialogs.kt` | 专属教程与基础版范围说明 |
| `SettingsShizuku.kt` | AstrBot诊断分支 |

## 单版文件

以下名单也由机器清单逐文件约束。

### 原项目独有

- `StickerLibraryActivity.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/AgentSettingsActivity.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/AstrBotRuntime.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeActionActivity.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeActions.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeBurstBuffer.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeCodec.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeController.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeDiagnostics.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeGroupEvents.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeHttp.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgePolicy.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeRuntimeService.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeSettingsActivity.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeStore.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeVision.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeWebActivity.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeWebEndpoint.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/BridgeWorldModel.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/EnvironmentPackage.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `bridge/GuestArchivePaths.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/AiTokenEstimate.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/AssistantTutorial.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/ReplyPort.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/StickerPolicy.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/StickerStore.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/ActionBus.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/AgentBudget.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/AgentRiskPolicy.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/AgentScheduler.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/AgentSchedules.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `core/agent/CapabilityMatrix.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。
- `service/AgentService.kt`：AstrBot、接管执行/预算、收藏表情或专属教程支持；ReplyPort 为桥接抽象接口。

### 副本独有

- `core/BasicEditionPolicy.kt`：副本配置禁用桥接与接管。

## 测试包编号

副本 release 当前名称 1.3.78.113、versionCode 137913；debug 使用可传参数：

```powershell
./gradlew.bat -PtestBuild=1023 assembleDebug
```

1023 对应 1.0.23；范围 1001～9999。本轮默认 1023，后续交付必须递增。相同参数用于可复现同一轮构建，不自动生成随时钟变化的编号。原项目 2.0.21 / 22。本轮只运行代码检查，未执行以上 APK 构建命令。

release 元信息验证只做本地编译，不发布；缺少正式签名时产物为 unsigned，不能当作已签名安装包交付。

## 本机依赖位置

本轮统一复用 D 盘现有目录：SDK 为 `D:/githubproject/AndroidstudioSdk`，JDK 为 `D:/Andriod studio/jdk-21.0.2`，两版 Gradle 共用工作区 `.gradle-home`，Android 用户缓存为工作区 `.android-home`，临时目录为 `.gradle-home/tmp`。构建脚本设置 TEMP/TMP 和 Java 临时目录，后续不向 C 盘新下载项目依赖。

D:/.gradle 等既有缓存只做读取核对；未覆盖、移动或删除其它项目缓存。缺少的 Lint 31.7.3 已下载进入当前共用缓存，后续离线复用。

复用的代码检查、同步工具及参数见 [共用代码同步与验证](code-checks.md)。

## 大肥鱼宠物

两版共用 pet/ 源码、设置底部工具区和 115 段动画。共用检查同时校验素材 SHA-256；`python tools/check-pet-assets.py` 进一步解码核对 H.264 帧、原始分辨率/帧率和许可文件。来源与非商业形象授权见 [宠物来源声明](../docs/dsh-pet-android.md)。

悬浮宠物的 ViewRoot、输入、Choreographer、MediaPlayer 和控制回调属于独立 `pet-window` 线程，隔开无障碍扫描和页面跳转的主线程负载；设置页预览仍属于 Activity 主线程，GPU 合成仍使用独立渲染线程。跨线程入口统一投递，窗口必须在创建它的线程销毁。不要重新把播放回调绑定到主 Looper，也不要从 Activity 直接操作宠物 View。

## 本地梗库与宠物抛掷（2026-12-05）

两版共用 MemeLibrary/MemeRuntime、管理与导入页、内置 catalog、梗库配置/导入导出和回复注入区域，以及宠物物理、透明身体命中与计分。梗库接口测试现已同步为共用测试；词条 JSON 与校验脚本、资源纳入 extraExactFiles。原项目 AstrBot/全自动接管仍保留，Basic 的接管禁用边界不变。

## 多人群聊（2026-12-06）

两版共用 GroupMentionPolicy、GroupParticipationPolicy、GroupConversationSamples 与 GroupReplyRuntime。
新增区域检查涵盖群参与配置/导入导出/设置页、@ 队首选择与有界定位、待办重试、发送后额度、群单气泡和插话输出校验。
群限频状态存入独立 prefs，仅保存群名/队形内容的 SHA-256 与时间戳，不随配置导出；插话独立每小时两次，不占普通 @ 回复次数。
已有规则优先、群 AI 关闭和只回 @ 的入口约束保留。完整说明及手机验收剧本见 [多人群聊发布复核](../docs/group-conversation-release-20261206.md)。

## 群公告与全群模式（2026-12-06）

群模式 3 表示“无限制”：两版共享 GroupReplyPolicy 的 AI 名单判定与普通文字参与，规则名单另算。保存原白名单设置，切回旧模式恢复作用。新共用区域覆盖配置/UI/启动状态、ChatMonitor 公告恢复及 QQAccessibilityService 公告检测。右上角未读数和无标签按钮不独立提供 @ 证据；公告只执行有界 BACK。完整依据、边界与复测见 [修复说明](../docs/group-unrestricted-announcement-20261206.md)。

## 屏内 @ 与群机器人过滤（2026-12-07）

两版共用 GroupAutomationPolicy、空正文预览的 @ 定位、底部原生入口、卡片读取边界，以及本机忽略成员配置/UI。新增群聊预过滤区域防止列表入口漂移，扩展过滤仅对已确认群聊生效，私聊沿用原判定。回归测试纳入 extraExactFiles。详细依据及手机复测见 [发布复核说明](../docs/group-mention-bot-release-20261207.md)。
