# 抖音不裁剪 (DouYin NoCrop)

[![release](https://img.shields.io/github/v/release/Xposed-Modules-Repo/io.github.dunxuan.douyinnocrop)](https://github.com/Xposed-Modules-Repo/io.github.dunxuan.douyinnocrop/releases)
[![module](https://img.shields.io/badge/LSPosed-模块仓库-blue)](https://modules.lsposed.org/module/io.github.dunxuan.douyinnocrop)
[![api](https://img.shields.io/badge/Xposed%20API-102-green)](https://github.com/libxposed/api)

一个 LSPosed 模块:让抖音视频按**原始宽高比完整显示**,不再被左右裁剪。

A modern LSPosed module (Xposed API **102**) that makes Douyin render videos at their
original aspect ratio — no more left/right cropping.

## 下载 / Download

- **LSPosed 模块仓库**:<https://modules.lsposed.org/module/io.github.dunxuan.douyinnocrop>
- **安装包 Releases**(Xposed-Modules-Repo 镜像):<https://github.com/Xposed-Modules-Repo/io.github.dunxuan.douyinnocrop/releases>
- **源码**:<https://github.com/dunxuan/io.github.dunxuan.douyinnocrop>

## 版本 / Version

当前版本 **v1.3.0**(versionCode 16)。在 v1.2.1 基础上的要点(回应 issue #2 的旧版支持):

- **锚点改为结构探测**:五个钩子锚点不再按固定名字硬编码,而是「语义名优先 → 结构匹配兜底
  → 解析不到就降级」。代码里没有任何版本号分支
- **已用抖音 25.0.0 实测核对**:该版本 `VideoItemParams` 没有 `getAweme()`(等价物是混淆名
  `LJIILLIIL()`)、`Aweme` 没有 `getAid()`、`Video` 的比例字段是语义名 `width/height`
  (40.6.0 反而是短名 `t/s`)、且**没有 `CleanModeViewModel`**
- **`minApiVersion` 降到 101**:`setId` 等 102 才有的能力按 `getApiVersion()` 守卫,
  老一代管理器也能加载;经典 API(`de.robv.android.xposed`)的管理器仍不在支持范围
- **降级可诊断**:安装期逐项打印每个锚点 `hooked / absent`;门控拒绝打印限频 INFO
- 跨版本矩阵与未验证项见 [`docs/compat.md`](docs/compat.md)

v1.2.1(versionCode 15)。在 v1.2.0 基础上的要点(回应 issue #3 的滑动卡顿):

- **热路径反射缓存**:`VideoAspect` 按类缓存方法/字段句柄(含否定缓存),并按内容实例缓存
  比例;`getAweme()` 在 40.6.0 里有 4783 个调用点,原来每次调用都重新反射一遍
- **绑定早退**:同一 params、同一内容、同一渲染 View 且状态仍在 → 直接返回,不再重跑整套适配
- **门控缓存**:评论区判定按「容器尺寸 / Activity / rootView / 200ms」缓存;
  类名判定按 Class 缓存;容器同尺寸重复 layout 直接跳过
- **清屏重算收敛**:`sA` 连发(清屏是动画)时,只有活跃状态真的翻转才全量重算
- **日志可控**:热路径 `Log.d` 收进 `Log.isLoggable` 开关(需重启进程生效)
- **后台线程兜底**:`post` 路径补 `try/catch`,原来非主线程 rebind 抛异常会炸宿主主线程
- **归因日志**:`bind calls / memoHits / listenerFits` 每 512 次一行,用于区分
  反射风暴 / 布局抖动 / 日志风暴,详见 [`docs/perf.md`](docs/perf.md)

**未改动 `deoptimize()`**:其单次开销是纳秒级,解释不了报告里的 CPU 占用;
移除会带来「钩子被 JIT 内联后间歇性不触发」这一更难复现的问题。

v1.2.0(versionCode 14,2026-10-25 发布)。在 v1.1.0 基础上的要点:

- **静态作用域**:模块作用域锁死为 `scope.list` 里的抖音,LSPosed 中不能勾选其他应用
- **热重载**:模块更新后可把新代码热重载进正在运行的抖音进程,免强停重启;
  换代时交出适配状态(仅宿主对象与基本类型),新代用 `replaceHook` 原子接管全部钩子
- **反优化**:全部锚点调用 `deoptimize()`,防 JIT 内联绕过钩子
- **进程摘除**:WebView 沙箱等无关进程用 `detach()` 直接摘掉
- `module.prop` 显式声明 `exceptionMode=protective`

v1.1.0(versionCode 8,2026-09-28 发布)相对 v1.0 的要点:

- 适配范围严格限定三处全屏界面:推荐主 Feed、搜索打开的视频详情播放器、清屏全屏
- 评论区五重门控(视图树 / Activity / params Fragment / 可见评论 Fragment 子树 / 全屏级独立窗口),评论动图与图片完全保持抖音原生行为
- 图文详情浏览(捏合缩放层)、搜索列表卡片不触碰
- 容器尺寸持久监听:进出全屏、面板开合自动重算/还原
- 静态图文改 Fresco FIT_CENTER,不破坏捏合缩放

## 效果对比

![修改前 cover 填满裁左右 · 修改后 内接适配零裁剪](https://raw.githubusercontent.com/dunxuan/io.github.dunxuan.douyinnocrop/master/assets/before-after.svg)

*左:抖音原生 cover 放大填满 → 视频比屏幕宽时左右被裁;右:本模块把渲染 View 收成视频宽高比的内接矩形 → 完整显示,多余部分留背景。*

## 原理 / How it works

抖音播放引擎按 cover(放大填满)模式把视频渲染进与容器同尺寸的 surface,当视频比容器
更"宽"时,左右两侧内容会被裁掉。

本模块 hook 抖音换视频的时机(`VideoItemParams.getAweme()`),读取内容宽高比,把视频
渲染 View 的 `LayoutParams` 收缩为"内容宽高比在容器内的最大内接矩形"(保留原有居中
gravity)。这样 surface 宽高比 == 视频宽高比,引擎的 cover 渲染在数学上等价于 fit,
裁剪自然消失,容器多余部分显示背景。容器尺寸变化时(进出全屏、面板开合)由持久
layout 监听驱动重算/还原,对抗抖音 `FeedAllScreenHelper` 等对布局的覆写,幂等写入。

Douyin renders video frames with a "cover" (fill-and-crop) strategy. This module shrinks
the render view to the largest rectangle matching the video's aspect ratio (centered),
so the surface ratio equals the video ratio and nothing gets cropped.

## 功能 / Features

- 视频/动图按原始比例完整显示,左右不再裁剪
- 场所白名单:仅处理主 Feed(`*MainActivity`)、详情播放器(`*DetailActivity`)、清屏
  三处全屏界面;搜索列表、广告、直播等未知上下文自动还原
- 评论区五重门控完全不碰,评论动图/图片保持抖音原生行为
- 宽高比四级回退提取(`width/height` → `t/s` → `aspectRatio` → `imageInfos`),
  每次从 Aweme 对象独立读取、无全局状态,杜绝跨内容陈旧比例污染
- 状态按 View 弱表记账,还原前比对是否仍是我们写入的值;只改 View 布局参数,
  不碰播放器内核
- 全部 Hook 使用 `PROTECTIVE` 异常模式:钩子出错自动降级,不会导致抖音闪退

## 现代 API 特性 / Modern API features

模块基于 **libxposed 现代 API**,`minApiVersion=101` / `targetApiVersion=102`,
不含任何旧版 API(`de.robv.android.xposed` / `XposedHelpers` / `assets/xposed_init` /
`xposedscope` meta-data 一概不用)。101 是拦截器链 / `ExceptionMode` / `deoptimize`
的首个稳定版本;标注 **(102)** 的项在 101 框架上自动退化,有守卫:

| 特性 | 配置 | 说明 |
|---|---|---|
| **静态作用域** | `module.prop: staticScope=true` | 作用域锁死为 `scope.list` 里的抖音,用户在 LSPosed 中**不能**勾选其他应用,杜绝误注入 |
| **热重载 (102)** | `module.prop: autoHotReload=true` + `onHotReloading`/`onHotReloaded` | 更新 APK 后把新代码热重载进正在运行的抖音进程,免强停重启;换代时交出适配状态(只含宿主 View 与基本类型,不含模块类),新代用 `replaceHook` **原子接管**钩子,新旧钩子之间不留空档 |
| **反优化** | `deoptimize()` | 各锚点逐一反优化,防止 JIT 把小方法内联进调用点后绕过钩子 |
| **进程摘除 (102)** | `detach()` | WebView 沙箱等无关进程直接摘掉模块,不再收后续生命周期回调 |
| **异常模式** | `exceptionMode=protective` | 与代码里每条 hook 的 `setExceptionMode(PROTECTIVE)` 一致 |
| **钩子 id (102)** | `setId()` | 每条钩子有稳定 id,同 id 再安装即原子替换;**由 `getApiVersion() >= 102` 守卫**,101 框架上跳过(否则会抛 `NoSuchMethodError`,被外层 catch 吞掉后所有钩子静默装不上) |

作用域列表只有抖音一个包名(`scope.list`),见下节"要求"。

补充说明:

- **热重载**依赖框架实现 API 102 热重载;框架不支持或拒绝时无副作用,
  模块更新照常在下次强停重启抖音后生效- **未接入** libxposed `service`(状态页 / Remote Preferences / 动态申请作用域):
  模块没有自己的界面,也没有需要跨进程同步的配置;静态作用域下动态申请作用域同样无意义

## 要求 / Requirements

- **LSPosed**(支持 libxposed 现代 API 101 及以上;要热重载 / `detach` / 静态作用域
  等 102 能力则需 102)
- **作用域**:`com.ss.android.ugc.aweme`(抖音)。本模块为**静态作用域**
  (`staticScope=true`),LSPosed 里该模块的作用域固定为抖音,不可添加其他应用
- Android 9+ (minSdk 28)
- **抖音版本**:适配主 Feed / 详情播放器 / 清屏全屏三类界面。锚点按结构探测,
  40.6.0 与 25.0.0 均已核对;其他版本的降级情况见 [`docs/compat.md`](docs/compat.md)

## 安装 / Install

1. 从 [Releases](https://github.com/Xposed-Modules-Repo/io.github.dunxuan.douyinnocrop/releases) 下载最新 APK 并安装
2. LSPosed → 模块 → 启用 **抖音不裁剪**
3. 作用域已固定为 **抖音**(静态作用域,无需也不能更改)
4. 强行停止并重启抖音

验证日志:`adb logcat -s DouYinNoCrop:D`

## 构建 / Build

```powershell
.\gradlew.bat assembleRelease
# 产物: app\build\outputs\apk\release\app-release.apk
```

- AGP 9.2.1 / Gradle 9.4.1 / compileSdk 37 / minSdk 28 / Java 17
- 依赖仅一行:`compileOnly("io.github.libxposed:api:102.0.0")`(Maven Central)

## 兼容性说明 / Compatibility

Hook 锚点均为未混淆的接口方法与 public 字段(在抖音 40.6.0 上实测):

| 锚点 | 用途 |
|---|---|
| `VideoItemParams#getAweme()` | 换视频时取内容宽高比(绑定即收缩) |
| `VideoItemParams#mAweme` / `#mBaseFeedPlayerView` | 取 Aweme 与播放器 View |
| `Aweme#getVideo()` / `#imageInfos` | 视频/图文宽高比回退提取 |
| `BaseFeedPlayerView#getVideoView()` | 拿真正渲染 View(覆盖 Texture/Surface 两条路径) |
| `KeepSurfaceTextureView#onAttachedToWindow()` | attach 时序补偿(TextureView 路径) |
| `CleanModeViewModel#sA(...)` | 清屏状态进出,驱动全量重算/还原 |

抖音大版本更新后如失效,可用 droidasc 等 dex 分析工具重新验证上述锚点,
只需更新 `NoCropModule.java` 中的类名/方法名常量。

## License

MIT
