# 1.2.1 性能改动与归因方法

针对 issue #3（v1.2.0 滑动卡顿、启用模块时 CPU 99%）。原则：先砍掉可证明的重复工作，
再让日志能区分三种病因——**写入风暴 / 反射风暴 / 日志风暴**的指纹不同，只看 CPU 百分比无法归因。

## 改了什么

| 位置 | 改动 | 为什么 |
|---|---|---|
| `VideoAspect` | 结构句柄按 Class 缓存（含否定缓存）+ 按 Aweme 实例缓存 `{aspect, imagePost, aid}`，**只缓存有效比例** | 原来每次 `getAweme` 做 6 次左右未缓存的 `getMethod/getField`，而 `getAweme` 在 40.6.0 的 DEX 里有 **4783 个调用点**。负结果不入缓存：宿主可能在首次读取后才回填宽高/图文信息，冻结 0 会让该内容永久保持裁剪 |
| `NoCropModule` bind 钩子 | 同 params + 同 aweme + 同渲染 View + 状态仍在 → 直接返回（`hasState`） | feed 里绝大多数调用都是同一内容的重复绑定，重算只是把同样的绝对像素再写一遍 |
| `NoCropModule.resolveVideoView` | `getVideoView` 句柄按运行时类缓存 | `getMethod` 不是 O(1)，每调用一次都是一次全量方法查找 |
| `FitApplier.fit` | 评论上下文判定加缓存：容器尺寸 / Activity / **rootView 身份** / 200ms TTL 任一变化即重算 | 该判定要扫 FragmentManager（每 Fragment 反射 3 次）+ 走视图树，是最重的一次门控。rootView 身份是必需的 key：评论面板是独立 Dialog 窗口，尺寸可能与 Activity 窗口恰好相同 |
| `FitApplier.looksComment` | 按 Class 缓存布尔 | 判据 1 对每个祖先都调，每次都 `toLowerCase` 分配新串 |
| `FitApplier` 布局监听 | 同尺寸重复 layout 直接跳过 | 容器尺寸没变时结论必然相同；容器家族动画期间这是按帧率重复 |
| `NoCropModule` 清屏钩子 | 仅在 `noteCleanVm` 返回「状态真的翻转」时 `refitAll()` | 清屏是动画，`sA` 连发，原实现每次全量重算所有 View |
| `FitApplier` 日志 | 热路径 `Log.d` 全部改为 `DEBUG_LOG` 开关（`Log.isLoggable`） | 被门控拒绝的分支恰恰是命中率最高的路径，原来每次都打一条 |
| `FitApplier.runOnMain` | post 路径补 `try/catch` | 原来后台线程 rebind 时，异常会直接炸宿主主线程 |
| `FitApplier.STATES` | 改为 `Collections.synchronizedMap`，迭代点加同步 | `hasState` 会被 bind 钩子（任意线程）读，WeakHashMap 并发读也不安全 |

**没有动 `deoptimize()`**：它让锚点退出 JIT 内联，单次成本增加是纳秒级，量级解释不了 99% CPU；
而移除它的代价是「钩子被内联后间歇性不触发」——更难复现的 bug。

## 怎么归因（开发者自查，不要求用户配合）

打开热路径日志（仅本地复现时用）：

```bash
adb shell setprop log.tag.DouYinNoCrop DEBUG   # 改完需冷启动抖音进程
```

> 该开关在类加载时定格：改 prop 之后必须冷启动抖音，否则已经起来的进程仍是旧级别。

`getAweme` 每 512 次调用会打一行：

```
bind calls=512 memoHits=497 states=3 listenerFits=12
```

三个数对应三种病因，据此决定下一步查哪里：

| 现象 | 含义 | 下一步 |
|---|---|---|
| `memoHits / calls` 很高，`listenerFits` 每秒只涨个位数 | 重复绑定已被吃掉，反射风暴不存在 | 查写入频率与日志量 |
| `listenerFits` 每秒 > 50 且持续 | 容器在逐帧重排 → **布局抖动**假设成立 | 看 `fit` 那行日志里 cw/ch 与 target 是否来回翻转（收缩↔还原振荡） |
| 两者都正常但 CPU 仍高 | 归因到日志写入或宿主自身 | 关掉 DEBUG 再测 |

`listenerFits` 是**累计值**，取两个时间点做差。

## 行为变化（release note 要写）

1. **评论面板打开时，Feed 里自己的视频不再被还原。** 1.2.0 里 `params.commentFragment`
   回填会让判据 3 命中，把（非评论区的）Feed 视频 undo 掉；现在 bind 路径的重复调用被早退跳过，
   只在容器尺寸/窗口/Activity 变化时重判。这与「只处理全屏界面」的初衷更一致，
   但确实是与 1.2.0 不同的行为。
2. 热路径日志默认关闭（`DouYinNoCrop` tag 需要显式设为 DEBUG 并重启进程）。

## 还没做的（下一步候选）

1. **布局抖动护栏**：若实测证实 `cw/ch → target → 容器变小 → 再算` 的反馈环（尤其
   `isFullscreenLevel` 阈值抖振导致的 shrink/undo 振荡），再加「参考尺寸法」——
   目标始终按首次观测到的容器尺寸算，只有外部真实改变才刷新参考值。
   这需要真机数据确认形态，避免盲目加护栏改变现有正确行为。
2. `findFieldOfType` 按类缓存（图片 bind 路径全字段扫描，低频，收益小）。
3. `collectFragments` 按 Activity 缓存（当前已被 200ms 的评论门控缓存吸收大半）。
