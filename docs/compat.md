# 跨版本兼容矩阵（compat）

模块的五个钩子锚点全部按**结构**解析：精确名 → 结构匹配 → 放弃并降级。
代码里没有 `if (versionCode == ...)` 分支，也没有按版本号写死的字段名。

数据来源：`apks/douyin_40.6.0.apk` 与 `apks/douyin_25.0.0.apk`（豌豆荚 v25.0.0，md5 `992b1804bea119dd12e1439202855ad4`）
的 DEX 静态测量，脚本见 `scripts/dex-anchors.sql`。

## 实测矩阵

| 锚点 | 40.6.0 | 25.0.0 | 解析策略 | 缺失后果 |
|---|---|---|---|---|
| `VideoItemParams` 上返回 Aweme 的无参 getter | `getAweme()`（DEX 内 4783 个调用点） | 无 `getAweme`；等价物 `LJIILLIIL()`（唯一有调用点的 Aweme getter，`LJIIJ()` 存在但 0 调用） | **语义名优先**：存在 `getAweme` 就只挂它；不存在才枚举类层次上所有无参返回 Aweme 的方法 | **致命**：整个模块不工作，安装期打 ERROR |
| `mAweme` / `mBaseFeedPlayerView` 字段 | 有 | 有（`mBaseFeedPlayerView` 类型为混淆的 `X/Yi2`） | `fieldInHierarchy` 按名取，取不到就退回 getter 返回值 | 轻微：player 取不到只是少一层 attach 归属校验 |
| `Video.width/height` | 无（该版本是 `t`/`s`） | 有 | 先语义名，再 `t`/`s`，带数值类型校验 | 退回 `aspectRatio` 或 imageInfos |
| `Video.aspectRatio` | 有 | 有 | 语义名 | 失去兜底比例 |
| `Aweme.getVideo()` | 有 | 有（另有 lancet 包装静态方法） | 顺序：`getAid` 无需；`getVideo` → 字段 `video` | 完全读不到比例 |
| `Aweme.getAid()` / `aid` 字段 | `getAid()` | **无 getAid**，只有 `aid` 字段 | 方法优先，字段兜底 | 失去「View 复用后旧比例作废」防护 |
| `Aweme.imageInfos` / `images` | 有 | 有 | 语义字段名 | 图文帖识别失败 |
| player → 渲染 View | 运行时类声明 `getVideoView()` | 基类 `X/Yi2` 没有；运行时子类 `LX/Zh1` 有 `getVideoView()`；另有 `LJIIJJI()→VideoSurfaceHolder` 两跳路径 | 名字 → 无参返回 View（按名/返回类型打分）→ 两跳 holder（限 playerkit/videoshop 包名）；**结果按 player 运行时类缓存** | 只在 attach 时补偿，bind 当场不适配 |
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
- **三处 102 用法都必须显式守卫**，libxposed 自带的 lint 规则 `XposedNewApi` 会在
  `minApiVersion=101` 时报错：
  - `detach()`（进程摘除）
  - `HookHandle.getId()`（热重载时筛选上代钩子）
  - `HookHandle.replaceHook()`（原子接管）

  只用 `try/catch` 兜住是**不够**的：`setId` 在 101 上抛 `NoSuchMethodError`，
  被外层 catch 吞掉后结果是**所有钩子静默装不上**。守卫写成 `getApiVersion() >= 102`
  既是运行时保护，也是给读者的契约声明。
- 经典 API（`de.robv.android.xposed`）的旧管理器不加载现代模块，不在支持范围。

### 验证

```powershell
.\gradlew.bat lintDebug    # XposedNewApi 零报错是降 minApi 的必要条件
```

改动 API 版本门槛后必须跑一次；当前两条分支均为 0 error / 0 warning。

## 新增版本时怎么验

1. 拿到该版本的 APK（`apks/` 下），用 dexsql 打开：
   `open_dataset` → 跑 `scripts/dex-anchors.sql`；
2. 对照上表填新列，标出「漂移项」；
3. 只对漂移项加候选（候选集必须有界 + 类型校验），不要引入版本号分支；
4. 找不到的锚点确认能优雅降级后再发布，并把降级后果写进 release note。

## 结构探测的两条硬约束

1. **只在宿主类层次上找，绝不走进 `android.*` / `java.*` / `androidx.*`。**
   player 本身是 `View`，不加这条限制时「无参返回 View」会匹配到
   `View#getRootView()`——收缩的就是整个 decor root，是必然错误而不是偶发。
2. **候选必须有界且带类型校验**：无参、非静态、返回类型可赋值；两跳只允许
   `playerkit` / `videoshop` / `aweme.player` 包内的 holder 类型。
   钩错方法的代价高于钩不上。

## 已知未验证项（发布时不要当作已确认）

| 项 | 状态 | 失败模式 |
|---|---|---|
| 25.0.0 两跳拿到的 holder 内部 View，收缩后是否等价于直接收缩渲染 View | **未真机验证（中风险）** | 若该 View 的直接父容器不满足 `isFullscreenLevel`（宽 ≥ 窗口 85%、高 ≥ 40%），会被门控三拒绝 → 表现为「装了没效果」。缓解：门控三拒绝现在打限频 INFO（5s 一条，含容器类名与尺寸） |
| `CleanModeViewModel.a` 字段没有结构兜底 | 类存在但字段改名 → ERROR 降级 | 清屏联动失效，其余自洽 |
| `VideoItemParams` 结构枚举在 40.6.0 上命中的 4 个低频 getter | 语义名优先策略已把它们排除 | 若将来某版本删掉 `getAweme` 但保留多个返回 Aweme 的方法，可能选出非「当前内容」的那个；靠 `onVideoSizeChanged` 的真实比例自愈 |

## 与 1.2.1（性能）的关系

本分支已合并 `perf-hotpath-cache`，因此同时具备：反射/结果缓存、bind 早退 memo
（多 getter 共用一张 `BOUND` 表，候选数量不放大成本）、日志开关、清屏翻转门控、
post 路径异常兜底、`STATES` 同步表。诊断入口见 `docs/perf.md`。
