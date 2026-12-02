package io.github.dunxuan.douyinnocrop;

import android.view.View;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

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
 * 因此每个锚点都走「精确名 → 结构匹配 → 放弃并降级」三步，候选集合有界，
 * 匹配必须带返回类型/参数类型校验——**钩错方法比钩不上更糟**。
 */
final class Compat {

    private Compat() {
    }

    /**
     * VideoItemParams 上所有「无参、返回 Aweme」的方法（含继承）。
     * 按结构探测而不是按名，40.6.0 与 25.0.0 可以共用一套代码。
     * 返回空列表表示这个版本完全找不到绑定入口（模块整体不可用，需明示降级）。
     */
    static List<Method> awemeGetters(Class<?> paramsCls, Class<?> awemeCls) {
        List<Method> out = new ArrayList<>(4);
        for (Class<?> c = paramsCls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getParameterCount() != 0) {
                    continue;
                }
                if (!awemeCls.isAssignableFrom(m.getReturnType())) {
                    continue;
                }
                if (Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (m.isBridge() || m.isSynthetic()) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                } catch (Throwable ignored) {
                    continue;
                }
                out.add(m);
            }
        }
        return out;
    }

    /** 沿类层次找方法（旧版可能把回调声明在父类，getDeclaredMethod 会漏）。 */
    static Method methodInHierarchy(Class<?> c, String name, Class<?>... params) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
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
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            try {
                return k.getField(name);
            } catch (Throwable ignored) {
                // 继续向上找
            }
        }
        return null;
    }

    /**
     * playerView → 渲染 View。三条路径按代价递增：
     *   1) 语义名 getVideoView()（40.6.0 及 25.0.0 的运行时子类 LX/Zh1 都有）；
     *   2) 结构匹配：本类层次上「无参、返回 View」的方法（旧版混淆改名时兜底）；
     *   3) 两跳：无参方法返回一个 playerkit/videoshop 的 holder，holder 上再有
     *      「无参、返回 View」的方法（25.0.0 的 X/Yi2.LJIIJJI() → VideoSurfaceHolder.LIZ()）。
     * 第 3 条限定包名，避免误调宿主里任意 getter。
     */
    static View viewOf(Object playerView) {
        if (playerView == null) {
            return null;
        }
        Class<?> cls = playerView.getClass();
        Method named = methodInHierarchy(cls, "getVideoView");
        if (named != null) {
            View v = invokeView(named, playerView);
            if (v != null) {
                return v;
            }
        }
        Method direct = noArgReturning(cls, View.class);
        if (direct != null) {
            View v = invokeView(direct, playerView);
            if (v != null) {
                return v;
            }
        }
        for (Class<?> k = cls; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (m.getReturnType() == void.class || m.getReturnType().isPrimitive()) {
                    continue;
                }
                if (!isHolderType(m.getReturnType())) {
                    continue;
                }
                Object holder;
                try {
                    m.setAccessible(true);
                    holder = m.invoke(playerView);
                } catch (Throwable ignored) {
                    continue;
                }
                if (holder == null) {
                    continue;
                }
                Method inner = noArgReturning(holder.getClass(), View.class);
                if (inner == null) {
                    continue;
                }
                View v = invokeView(inner, holder);
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }

    private static View invokeView(Method m, Object target) {
        try {
            Object v = m.invoke(target);
            return (v instanceof View) ? (View) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 本类层次上第一个「无参、返回 type」的非静态方法。 */
    private static Method noArgReturning(Class<?> cls, Class<?> type) {
        for (Class<?> k = cls; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
                    continue;
                }
                if (type.isAssignableFrom(m.getReturnType()) && m.getReturnType() != Object.class) {
                    try {
                        m.setAccessible(true);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    return m;
                }
            }
        }
        return null;
    }

    /** holder 类型限定：只在播放器相关包里做两跳，避免误调无关 getter。 */
    private static boolean isHolderType(Class<?> t) {
        String n = t.getName();
        return n.startsWith("com.ss.android.ugc.playerkit.")
                || n.startsWith("com.ss.android.videoshop.")
                || n.startsWith("com.ss.android.ugc.aweme.player.");
    }
}
