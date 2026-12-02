# 真机实测记录（2026-12-02）

设备：Xiaomi 23049RAD8C（Redmi Note 12 Turbo），Android 14 内核 + 澎湃，
Magisk 31.1 + Zygisk + **LSPosed 2.2.2 (7954)，api 102**，1080x2400 @440dpi。
宿主：**抖音 41.3.0**（versionCode 410301，2026-11-25 安装）。
adb：`192.168.1.108:5555`（无线调试）。

## 1. 41.3.0 的锚点核对（DEX 静态）

| 锚点 | 41.3.0 现状 | 与 40.6.0 对比 | 处理 |
|---|---|---|---|
| `VideoItemParams#getAweme()` | 存在，**4956** 个调用点 | 存在（4783） | 不变 |
| 其余返回 Aweme 的无参方法 | 4 个：`LJJJJLL`(84) `LJJIJ`(3) `LJJJJLI`(2) `LJIIIZ`(2) | 同类结构 | 语义名优先策略把它们排除，实测只挂 `getAweme` |
| `Video.width/height` | **不存在**，仍是 `t`/`s` | 同样是 `t`/`s` | 多候选探测已覆盖 |
| `Video.aspectRatio` | 存在 | 存在 | 不变 |
| `Aweme.aid` / `imageInfos` / `images` / `video` | 都在 | 都在 | 不变 |
| `Aweme#getAid()` | 无（只有字段） | 无 | 字段兜底已覆盖 |
| `VideoItemParams.mBaseFeedPlayerView` | 类型变成 `BaseFeedPlayerView`（不再是混淆的 `X/Yi2`） | `X/Yi2` | 按字段名取，不受影响 |
| `getVideoView()` | 在 **`FeedVideoPlayerView`**（`BaseFeedPlayerView` 的子类） | 在 `LX/Zh1` 等子类 | 按运行时类找，能拿到 |
| `KeepSurfaceTextureView#onAttachedToWindow` | 存在 | 存在 | 不变 |
| `FeedImageViewHolder#bind(Aweme)` / `bind(Aweme,int)` | 都在 | 都在 | 不变 |
| `VideoPatchLayout#onVideoSizeChanged` | 签名完全一致 | 一致 | 不变 |
| `CleanModeViewModel` | 类在，字段 `a` 仍是 `LinkedList`，**但入口方法从 `sA` 改名成 `IF`** | `sA` | **已改为按签名探测** |

`CleanModeViewModel` 这次是本轮唯一真正会坏的锚点：只按名匹配会抛
`NoSuchMethodException`，清屏联动整条失效，而且日志是 ERROR 级。

## 2. 安装期钩子结果（1.3.0，修复后）

```
hooked 1 aweme getter(s): getAweme
hooked KeepSurfaceTextureView.onAttachedToWindow
hooked image holder binds: 2
hooked CleanModeViewModel.IF          <- 按签名找到
hooked VideoPatchLayout.onVideoSizeChanged
hooks installed for com.ss.android.ugc.aweme
```

`loaded in com.ss.android.ugc.aweme:sandboxed_process0` 之后紧跟
`detached from irrelevant process ...:sandboxed_process0`，进程摘除正常。
`:miniappX` 子进程保留加载（判据保守，符合设计）。

## 3. 性能实测

同一台设备、同样滑动操作，读模块自己的归因计数：

| 分支 | bind 调用 | memoHits | 命中率 | listenerFits |
|---|---:|---:|---:|---:|
| 1.2.1（perf） | 8192 | 8180 | **99.85%** | 4 |
| 1.3.0 修复前 | 10240 | 8193 | 80.0% | 5 |
| 1.3.0 修复后 | 10752 | 10735 | **99.84%** | 5 |

两点结论：

1. **`getAweme` 每秒数十到上百次调用里，99.8% 是同一条内容的重复绑定**——
   早退把这块计算整个砍掉了。这是 issue #3 里最实的一条改进。
2. **`listenerFits` 始终是个位数**（一万次绑定只触发 4~5 次布局适配），
   说明「容器逐帧重排导致收缩↔还原振荡」这个假设**在 41.3.0 的日常使用下不成立**，
   不需要再加布局抖动护栏。

日志量：1.2.0 在某个界面 6 秒刷 180 条 `skip comment context`；1.2.1 滑 5 个视频
总共 7 条。

## 4. 功能验证（截图）

| 内容比例 | 容器 | 适配结果 |
|---|---|---|
| 1:1 方屏 | 1080x2265 | `-> 1080x1072` |
| 4:3 横屏 | 1080x2265 | `-> 1080x810` |
| 9:16 竖屏 | 1080x2265 | `-> 1080x1920` |

三种比例都按内接矩形收缩，左右内容没有被裁，上下留深色背景。
横屏内容上出现抖音自己的「全屏观看」按钮，说明宿主识别到画面是横屏——符合预期。

## 5. 已知行为（不是 bug，但要记录）

**feed 广告不参与适配。** 日志给出：

```
comment reason=5 foreign window root=com.ss.android.ugc.aweme.ad.feed.VideoViewHolderRootView
act=com.ss.android.ugc.aweme.main.MainActivity
```

广告的 ViewHolder 用了自己的 root，与 Activity 的 decorView 不同，命中门控五
（"全屏级独立窗口"，本意是排除评论 Dialog）。结果是广告保持抖音原生裁剪。
普通视频不受影响。如果以后希望广告也适配，需要把判据 5 收窄为"类名含 comment/cmt
的独立窗口"。

## 6. 没能验证的

- **帧率 A/B 对比无效**。用 `dumpsys gfxinfo` 对比"模块启用/禁用"两组，
  抖动率分别是 9.41% 和 13.73%，但两次播放的视频内容不同、网络状态不同，
  噪声盖过了信号，不足以下结论。模块自身开销已由第 3 节的计数间接证明很小。
- 详情页、清屏全屏、图文帖的逐项视觉验证没做（只覆盖了主 Feed）。
- 25.0.0 仍未真机验证（设备上只有 41.3.0）。
