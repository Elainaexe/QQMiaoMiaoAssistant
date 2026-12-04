# 大肥鱼宠物 Android 适配与授权

本功能基于 PC2005-cloud 的开源项目 dsh-pet 0.4.11 适配。
原作者 GitHub：https://github.com/PC2005-cloud/dsh-pet

代码许可：MIT。原项目版权与 MIT 许可原文保存在应用素材目录的 LICENSE-MIT.txt 中。
素材（动画／提示词／源视频）：允许开源使用，具体授权参考下方形象授权。本应用随包使用经格式转换的动画；未打包原项目的提示词和源视频。

二次创作约定：基于本项目的衍生、改版或换皮作品，在 GitHub 仓库、产品官网等公开渠道上须附上原作者 GitHub 地址：https://github.com/PC2005-cloud/dsh-pet

形象出处：宠物形象为社区二创的 DeepSeek「大肥鱼」（鲸鱼娘），非 DeepSeek 官方形象。原型「溟月」出自 B 站 @上善无形；DeepSeek 版（女仆鲸鱼娘）设计出自 B 站 @ZipZipPipe。
@上善无形：https://space.bilibili.com/4456176
@ZipZipPipe：https://space.bilibili.com/4168597

形象授权：CC BY-NC-SA 4.0（署名 · 非商业 · 相同方式共享）。素材及其改编不得商业化；再分发、改编时应保留署名，并按相同许可共享。代码的 MIT 许可不改变形象和素材的限制。
许可：https://creativecommons.org/licenses/by-nc-sa/4.0/deed.zh-hans
声明：https://www.bilibili.com/opus/1247156596114456581
声明原文：「大肥鱼是遵守CC BY-NC-SA 4.0协议的形象，不可以以任何形式商业化。若您非常喜爱该形象，希望其拥有实体，您可以自行定制。」

本应用改动：将透明 VP9 动画转为 Android 7 起可用的透明 GIF，适配原生悬浮窗、触摸交互、睡眠和设置；原动画内容未重绘。转换后的素材沿用 CC BY-NC-SA 4.0。本功能免费，不绑定赞赏或付费权益。

## Android 功能

设置最底部「休息、声音与宠物喵」的宠物入口，和假息屏、防打扰、音频放在一起。两版使用相同源码和素材，原项目的 AstrBot/全自动接管保持独立。

- 115 段透明本地动画，点击回应、拖动、随机待机、睡觉/唤醒、分类点播、大小调整与位置保存。
- 原生前台服务和可停止通知，默认不运行；进程结束或重启后不自动恢复。锁屏、真/假息屏及管理页显示时暂停并隐藏。
- Android 7 起使用原生 GIF 解码；无 Electron、Node 或 WebView 依赖。只保留至多两段解码素材缓存，后台暂停绘制，不持有唤醒锁。
- 本次移植本地桌宠交互；未移植上游 DSH/Electron 的 HTTP 服务、AI 碎碎念、余额查询、天气或待办。状态类动画只是表演，不代表真实余额或 AI 工作状态。
- 宠物小窗的矩形区域接收触摸；可拖开、缩小或随时关闭。本功能不读取 QQ 消息，不发送聊天内容。

## 素材来源与再生成

源版本：dsh-pet 0.4.11。全部 115 段 WebM 经 libvpx-vp9 保留 alpha 解码，转换为宽 220 像素、10fps、96 色透明 GIF，总计约 45.3 MiB；画幅和动作内容未重绘。GIF 为兼容 Android 7 的有损格式适配，透明边缘和颜色会有量化差异。原始 WebM、提示词、源视频及桌面构建产物未打包。

`catalog.json` 保留每段原素材 SHA-256 与转换后 SHA-256。`tools/import-dsh-pet.py` 可从原仓库重新转换，使用 `--overwrite` 覆盖旧转换结果；`python tools/check-pet-assets.py` 检查两版文件、哈希、帧数、透明标志及署名。运行应用不需要安装 Python 或 FFmpeg。

## 本轮验证与版本

- Basic：1.3.78.94 / versionCode 137894；Android Studio 默认 Debug：1.0.5 / 1005。
- 原项目：2.0.3 / versionCode 4。
- Basic 离线单测 920 项通过，原项目离线单测 938 项通过；Basic lintRelease 0 错误、153 条既有警告，宠物目录无新增 lint 警告。
- 两版共用检查通过：156 个一致 Kotlin 文件、21 个共用区域、108 个一致测试；额外检查 115 段素材的 SHA-256。
- 素材检查通过：115 段、11292 帧，GIF 透明标志、两版哈希和许可文件一致；待机首帧已导出目检。
- 未构建 APK、未安装或发布。实际系统悬浮窗权限、透明播放、拖动、锁屏及假息屏隐藏仍需 Android 真机验收；本轮未宣称真机通过。

代码检查报告见各仓库 `verification/code-checks/`：Basic `20261204-184857-633`，原项目 `20261204-185243-527`。
