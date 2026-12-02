# 跨版本兼容矩阵（compat）

模块的五个钩子锚点全部按**结构**解析：精确名 → 结构匹配 → 放弃并降级。
代码里没有 `if (versionCode == ...)` 分支，也没有按版本号写死的字段名。

数据来源：`apks/douyin_40.6.0.apk` 与 `apks/douyin_25.0.0.apk`（豌豆荚 v25.0.0，md5 `992b1804bea119dd12e1439202855ad4`）
的 DEX 静态测量，脚本见 `scripts/dex-anchors.sql`。

## 实测矩阵

| 锚点 | 40.6.0 | 25.0.0 | 解析策略 | 缺失后果 |
|---|---|---|---|---|
| `VideoItemParams` 上返回 Aweme 的无参 getter | `getAweme()`（DEX 内 4783 个调用点） | 无 `getAweme`；等价物 `LJIILLIIL()`（唯一有调用点的 Aweme getter，`LJIIJ()` 存在但 0 调用） | 枚举类层次上所有无参返回 Aweme 的方法，逐个挂 | **致命**：整个模块不工作，安装期打 ERROR |
| `mAweme` / `mBaseFeedPlayerView` 字段 | 有 | 有（`mBaseFeedPlayerView` 类型为混淆的 `X/Yi2`） | `fieldInHierarchy` 按名取，取不到就退回 getter 返回值 | 轻微：player 取不到只是少一层 attach 归属校验 |
| `Video.width/height` | 无（该版本是 `t`/`s`） | 有 | 先语义名，再 `t`/`s`，带数值类型校验 | 退回 `aspectRatio` 或 imageInfos |
| `Video.aspectRatio` | 有 | 有 | 语义名 | 失去兜底比例 |
| `Aweme.getVideo()` | 有 | 有（另有 lancet 包装静态方法） | 顺序：`getAid` 无需；`getVideo` → 字段 `video` | 完全读不到比例 |
| `Aweme.getAid()` / `aid` 字段 | `getAid()` | **无 getAid**，只有 `aid` 字段 | 方法优先，字段兜底 | 失去「View 复用后旧比例作废」防护 |
| `Aweme.imageInfos` / `images` | 有 | 有 | 语义字段名 | 图文帖识别失败 |
| player → 渲染 View | 运行时类声明 `getVideoView()` | 基类 `X/Yi2` 没有；运行时子类 `LX/Zh1` 有 `getVideoView()`；另有 `LJIIJJI()→VideoSurfaceHolder` 两跳路径 | 名字 → 无参返回 View → 两跳 holder（限 playerkit/videoshop 包名） | 只在 attach 时补偿，bind 当场不适配 |
| `KeepSurfaceTextureView#onAttachedToWindow()` | 有 | 有 | 精确名 | 少一层时序补偿 |
| `FeedImageViewHolder#bind(Aweme)` / `bind(Aweme,int)` | 有（封面字段混淆为 `g`，按类型定位） | 有（封面字段 `mCoverView`） | 双签名探测 + 按 `RemoteImageView` 类型找字段 | 图文封面不适配 |
| `CleanModeViewModel#sA(CleanModeCommand,String,boolean)` + 字段 `a` | 有 | **无该类**（清屏由 `X/j0v` 管理器承担） | 类/方法/字段任一步失败即跳过，打 INFO 降级日志 | 清屏联动失效；进清屏不收缩、退清屏无需还原，状态自洽 |
| `VideoPatchLayout#onVideoSizeChanged(VideoStateInquirer,PlayEntity,int,int)` | 有 | 有（签名完全一致） | `methodInHierarchy`（防声明在父类） | 失去权威比例，退回 Aweme 字段猜测 |

## 能力位与降级

安装期解析完即冻结，热路径零版本判断：

```
BIND_VIDEO   → 视频/动图适配（必须有）
ATTACH_COMP  → attach 时序补偿
REAL_SIZE    → 播放器真实尺寸覆盖
IMAGE_COVER  → 图文封面 FIT
CLEAN_MODE   → 清屏进出重算
```

`onPackageReady` 的日志会逐项打印「hooked / absent」，用户报 issue 时贴这段即可定位。

## API 版本

`module.prop` 现为 `minApiVersion=101` / `targetApiVersion=102`。

- 101 是拦截器链、`ExceptionMode`、`deoptimize` 的首个稳定版本；102 才有 `setId`、
  `replaceHook`、`detach`、热重载。
- `setId` 已按 `getApiVersion() >= 102` 守卫——否则在 101 框架上会抛
  `NoSuchMethodError`，被外层 catch 吞掉，结果是**所有钩子静默装不上**。
- 经典 API（`de.robv.android.xposed`）的旧管理器不加载现代模块，不在支持范围。

## 新增版本时怎么验

1. 拿到该版本的 APK（`apks/` 下），用 dexsql 打开：
   `open_dataset` → 跑 `scripts/dex-anchors.sql`；
2. 对照上表填新列，标出「漂移项」；
3. 只对漂移项加候选（候选集必须有界 + 类型校验），不要引入版本号分支；
4. 找不到的锚点确认能优雅降级后再发布，并把降级后果写进 release note。
