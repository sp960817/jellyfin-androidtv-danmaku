# Jellyfin 弹幕版

这是基于 Jellyfin Android TV `v0.20.3` 制作的自定义稳定版，使用独立包名
`org.jellyfin.androidtv.danmaku`，可与官方版和 Debug 版同时安装。当前定制版本号为
`v0.20.3-danmaku.1`。

## 弹幕功能

- 支持在播放设置中填写自定义 `danmu_api` 服务地址
- 自动匹配当前电影或剧集的弹幕
- 自动匹配错误时，可在播放控制栏中手动搜索节目和剧集
- 手动匹配按 Jellyfin 媒体项目保存，也可恢复自动匹配
- 播放时可调整显示区域、透明度、字体大小、滚动速度和时间偏移
- 弹幕的测量、排布和文字渲染在后台完成，绘制时按屏幕刷新时间移动，降低卡顿和抖动；暂停时不重复绘制
- 按物理行调度滚动、顶部和底部弹幕，避免互相覆盖；弹幕过密时优先丢弃无法安全排列的项目。可打开“允许弹幕重叠”，让滚动弹幕穿过顶部和底部弹幕，以多显示一些
- 10 秒内内容相同的弹幕合并为一条，并标注“×次数”
- 不显示高级弹幕和脚本弹幕（模式 7、8、9），多行弹幕合并为一行，深色弹幕使用白色描边
- 跳转时立即对齐播放进度；暂停、继续和缓冲时原位冻结或续播，轻微漂移通过微调速度消除，不产生跳动

## 安装与数据

最低要求为 Android 6（API 23）及 Jellyfin Server 10.11。弹幕设置已迁移到新版设置中的“播放 → 弹幕”，沿用原有偏好键和签名，可从旧弹幕版覆盖升级并保留配置。

定制版采用独立应用数据目录，首次安装后需要重新登录 Jellyfin，并重新设置弹幕源。
固定签名用于后续覆盖升级；签名密钥和密码文件不会提交到 GitHub。

## 构建

在项目根目录执行：

```powershell
.\gradlew.bat assembleDanmaku
```

构建需要在项目根目录准备以下两个被 Git 忽略的文件：

- `danmaku-signing.properties`
- `signing/jellyfin-danmaku.jks`

输出位于 `app/build/outputs/apk/danmaku/`。

## 上游与许可

本项目基于 [Jellyfin Android TV](https://github.com/jellyfin/jellyfin-androidtv)，
并继续遵循上游项目的 GNU GPL v2.0 许可。
