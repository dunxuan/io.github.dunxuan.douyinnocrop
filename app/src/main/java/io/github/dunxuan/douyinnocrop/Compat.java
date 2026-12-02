package io.github.dunxuan.douyinnocrop;

import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 跨版本锚点解析：只按**结构**找，不按版本号分支。
 *
 * 背景（实测两个版本）：
 *   抖音 40.6.0：VideoItemParams#getAweme() 是语义名；Video 用混淆字段 t/s；
 *                CleanModeViewModel 存在；player 运行时类声明 getVideoView()。
 *   抖音 25.0.0：VideoItemParams 没有 getAweme()，等价的取 Aweme 方法是混淆名
 *                LJIILLIIL()（同类的 LJIIJ() 存在但全 DEX 无调用点）；
 *                Video 用语义字段 width/height；没有 CleanModeViewModel
 *                （清屏由 X/j0v 管理器承担）；Aweme 没有 getAid()，只有 aid 字段；
 *                player 基类 X/Yi2 没有 getVideoView()，但运行时子类 LX/Zh1 有。
 *
 * 规则：语义名优先（确定性强）→ 结构匹配兜底（旧版改名时仍可用）→ 放弃并降级。
 * 结构匹配有两条硬约束：
 *   1) 只在宿主类层次上找，**绝不走进 android.* / java.***——player 本身是 View，
 *      否则会匹配到 View#getRootView() 把整个 decor 收缩掉；
 *   2) 候选必须是无参、非静态、返回类型可赋值给目标类型。
 * 解析结果按运行时类缓存（含否定结果），热路径只查一次表。
 */
final class Compat {

    private Compat() {
    }

    /** 语义名候选：命中即只挂这些，不再做结构枚举（避免多 getter 返回非当前内容）。 */
    private static final String[] SEMANTIC_AWEME_GETTERS = {"getAweme"};

    /**
     * VideoItemParams 上「无参、返回 Aweme」的绑定入口。
     * 40.6.0 命中语义名 getAweme()（DEX 内 4783 个调用点）；
     * 25.0.0 没有该名，退回结构枚举命中 LJIILLIIL()。
     * 返回空列表表示这个版本完全找不到绑定入口（模块整体不可用，需明示降级）。
     */
    static List<Method> awemeGetters(Class<?> paramsCls, Class<?> awemeCls) {
        List<Method> semantic = new ArrayList<>(2);
        for (String name : SEMANTIC_AWEME_GETTERS) {
            Method m = methodInHierarchy(paramsCls, name);
            if (m != null && m.getParameterCount() == 0
                    && awemeCls.isAssignableFrom(m.getReturnType())) {
                semantic.add(m);
            }
        }
        if (!semantic.isEmpty()) {
            return semantic;
        }
        List<Method> out = new ArrayList<>(4);
        for (Class<?> c = paramsCls; c != null; c = hostSuper(c)) {
            for (Method m : c.getDeclaredMethods()) {
                if (!isCandidate(m, awemeCls)) {
                    continue;
                }
                out.add(m);
            }
        }
        return out;
    }

    /** 沿类层次找方法（旧版可能把回调声明在父类，getDeclaredMethod 会漏）。 */
    static Method methodInHierarchy(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null; k = hostSuper(k)) {
            try {
                Method m = k.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (Throwable ignored) {
                // 继续向上找
            }
        }
        return null;
    }

    /** 沿类层次找 public 字段（含继承）。 */
    static Field fieldInHierarchy(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = hostSuper(k)) {
            try {
                return k.getField(name);
            } catch (Throwable ignored) {
                // 继续向上找
            }
        }
        return null;
    }

    // ------------------------------------------------------ player → 渲染 View

    /** 解析结果：一跳直接返回 View；两跳先拿 holder 再取 View。 */
    private static final class ViewAccessor {
        final Method outer;
        final Method inner; // null = 一跳

        ViewAccessor(Method outer, Method inner) {
            this.outer = outer;
            this.inner = inner;
        }
    }

    /** 运行时类 → 解析结果；NONE 表示该类确定没有可用路径（否定缓存）。 */
    private static final Map<Class<?>, Object> VIEW_ACCESSORS = new ConcurrentHashMap<>();
    private static final Object NONE = new Object();

    /**
     * playerView → 渲染 View。三条路径按代价递增，结果按运行时类缓存：
     *   1) 语义名 getVideoView()（40.6.0 及 25.0.0 的运行时子类 LX/Zh1 都有）；
     *   2) 结构匹配：本类层次上「无参、返回 View」的方法，按方法名/返回类型打分；
     *   3) 两跳：无参方法返回 playerkit/videoshop 的 holder，holder 上再取 View
     *      （25.0.0 的 X/Yi2.LJIIJJI() → VideoSurfaceHolder.LIZ()）。
     */
    static View viewOf(Object playerView) {
        if (playerView == null) {
            return null;
        }
        Class<?> cls = playerView.getClass();
        Object cached = VIEW_ACCESSORS.get(cls);
        if (cached == null) {
            ViewAccessor resolved = resolveAccessor(cls);
            cached = (resolved != null) ? resolved : NONE;
            VIEW_ACCESSORS.put(cls, cached);
        }
        if (cached == NONE) {
            return null;
        }
        ViewAccessor acc = (ViewAccessor) cached;
        Object target = playerView;
        if (acc.inner != null) {
            target = invoke(acc.outer, playerView);
            if (target == null) {
                return null;
            }
        }
        Object v = invoke(acc.inner != null ? acc.inner : acc.outer, target);
        return (v instanceof View) ? (View) v : null;
    }

    private static ViewAccessor resolveAccessor(Class<?> cls) {
        // 语义名一旦存在就以它为准：此时返回 null 只表示"播放器还没准备好"，
        // 不能继续往下探测别的 getter —— 那会拿到直播播放器 View 之类的无关对象，
        // 既适配错目标，又让绑定早退的 view 身份比较永远不成立（实测命中率从
        // 99.9% 掉到 80%）。结构探测只服务于"根本没这个方法"的版本。
        Method named = methodInHierarchy(cls, "getVideoView");
        if (named != null && View.class.isAssignableFrom(named.getReturnType())) {
            return new ViewAccessor(named, null);
        }
        Method direct = bestViewGetter(cls);
        if (direct != null) {
            return new ViewAccessor(direct, null);
        }
        for (Class<?> k = cls; k != null; k = hostSuper(k)) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                Class<?> rt = m.getReturnType();
                if (rt == void.class || rt.isPrimitive() || !isHolderType(rt)) {
                    continue;
                }
                Method inner = bestViewGetter(rt);
                if (inner == null) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                } catch (Throwable ignored) {
                    continue;
                }
                return new ViewAccessor(m, inner);
            }
        }
        return null;
    }

    /**
     * 本类层次上「无参、返回 View」的方法，按启发式挑最像渲染 View 的一个：
     * 先按名字（video > surface > view），再按返回类型（TextureView/SurfaceView > View）。
     * 绝不走进 android.* / java.*——View#getRootView() 会把 decor 整个收缩掉。
     */
    private static Method bestViewGetter(Class<?> cls) {
        Method best = null;
        int bestScore = -1;
        for (Class<?> k = cls; k != null; k = hostSuper(k)) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (!View.class.isAssignableFrom(m.getReturnType())) {
                    continue;
                }
                int score = score(m);
                if (score > bestScore) {
                    try {
                        m.setAccessible(true);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    best = m;
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static int score(Method m) {
        String n = m.getName().toLowerCase(java.util.Locale.ROOT);
        int score = 0;
        if (n.contains("video")) {
            score += 8;
        } else if (n.contains("surface")) {
            score += 6;
        } else if (n.contains("view")) {
            score += 4;
        }
        Class<?> rt = m.getReturnType();
        if (TextureView.class.isAssignableFrom(rt) || SurfaceView.class.isAssignableFrom(rt)) {
            score += 3;
        }
        return score;
    }

    private static Object invoke(Method m, Object target) {
        try {
            return m.invoke(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** holder 类型限定：只在播放器相关包里做两跳，避免误调无关 getter。 */
    private static boolean isHolderType(Class<?> t) {
        String n = t.getName();
        return n.startsWith("com.ss.android.ugc.playerkit.")
                || n.startsWith("com.ss.android.videoshop.")
                || n.startsWith("com.ss.android.ugc.aweme.player.");
    }

    // ---------------------------------------------------------------- 工具

    /** 类层次上溯，遇到 android.* / java.* 就停（不把系统类的 getter 当锚点）。 */
    private static Class<?> hostSuper(Class<?> c) {
        Class<?> s = c.getSuperclass();
        if (s == null) {
            return null;
        }
        String n = s.getName();
        if (n.startsWith("android.") || n.startsWith("java.") || n.startsWith("androidx.")) {
            return null;
        }
        return s;
    }

    private static boolean isCandidate(Method m, Class<?> returnType) {
        if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
            return false;
        }
        if (m.isBridge() || m.isSynthetic()) {
            return false;
        }
        if (!returnType.isAssignableFrom(m.getReturnType())) {
            return false;
        }
        try {
            m.setAccessible(true);
        } catch (Throwable ignored) {
            return false;
        }
        return true;
    }
}
