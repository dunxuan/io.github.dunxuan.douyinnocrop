package io.github.dunxuan.douyinnocrop;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 视频/图文宽高比提取。无全局内容状态：每次从 Aweme 对象独立读取，
 * 读不到返回 0，由调用方决定回退策略——彻底杜绝跨内容的陈旧比例污染。
 *
 * 提取顺序（抖音 40.6.0 实测）：
 *   1. Video.width / Video.height      —— 语义字段名，25.0.0 为该名
 *   2. Video.t / Video.s               —— 40.6.0 的实际字段名（t=width, s=height，
 *                                         见 Video.toString() 的 "height= s, width= t"）
 *   3. Video.aspectRatio               —— 语义 float 字段（Video.LJIL 中按 t/s 计算，即 w/h）
 *   4. Aweme.imageInfos[0].width/height —— 图文/动图帖子：视频字段为空时
 *                                         从第一张图的 ImageInfo 读尺寸
 *
 * 性能（1.2.1）：宿主每秒会调用 getAweme() 数十次，原先每次调用都做 6 次左右
 * 未缓存的 getMethod/getField（Class 上全量查找，非 O(1)），并伴随 try/catch。
 * 这里做两层缓存：
 *   - 结构缓存：按 Class 一次性解析字段/方法句柄，解析失败也缓存（negative cache），
 *     此后不再抛异常；
 *   - 结果缓存：按 Aweme 实例缓存 {aspect, imagePost, aid}，同一内容重复读直接命中。
 *     抖音解析完的 Aweme 不再改宽高；重新解析会产生新实例，自然不会命中旧值。
 */
final class VideoAspect {

    private VideoAspect() {
    }

    /** 单个 Aweme 的提取结果（不可变，可安全缓存）。 */
    static final class Info {
        final float aspect;
        final boolean imagePost;
        final String aid;

        Info(float aspect, boolean imagePost, String aid) {
            this.aspect = aspect;
            this.imagePost = imagePost;
            this.aid = aid;
        }
    }

    /** Aweme 类的结构句柄（每 Class 解析一次）。字段/方法不可用时为 null。 */
    private static final class AwemeShape {
        Field video;
        Method getVideo;
        Field imageInfos;
        Field images;
        Field aid;
        Method getAid;
    }

    /** Video 类的结构句柄：选定的尺寸字段对与 aspectRatio。 */
    private static final class VideoShape {
        Field w;
        Field h;
        Field aspect;
    }

    /** Class → 结构句柄。解析失败同样入表（值里的字段为 null），不再重复尝试。 */
    private static final Map<Class<?>, AwemeShape> AWEME_SHAPES = new ConcurrentHashMap<>();
    private static final Map<Class<?>, VideoShape> VIDEO_SHAPES = new ConcurrentHashMap<>();

    /** Aweme 实例 → 提取结果。弱键：内容对象被回收即自动清理。 */
    private static final Map<Object, Info> INFO_CACHE = new WeakHashMap<>();

    // ---------------------------------------------------------------- 对外接口

    /** 一次性取出比例/是否图文/内容 id；结果按实例缓存。 */
    static Info info(Object aweme) {
        if (aweme == null) {
            return null;
        }
        synchronized (INFO_CACHE) {
            Info cached = INFO_CACHE.get(aweme);
            if (cached != null) {
                return cached;
            }
        }
        Info fresh = extract(aweme);
        // 只缓存**有效**结果。宿主可能在首次读取之后才往同一个 Aweme 实例回填
        // Video 宽高 / imageInfos（弱网、图文异步解析），把 0 冻结下来会让这条内容
        // 永久保持裁剪——正是 1.2.0 "读不到就 release，下次重绑能捡回来"的行为。
        // 结构句柄已缓存，重算只是几次 Field.get，成本可忽略。
        if (isSane(fresh.aspect)) {
            synchronized (INFO_CACHE) {
                INFO_CACHE.put(aweme, fresh);
            }
        }
        return fresh;
    }

    /** 从 Aweme 提取宽高比；失败返回 0（调用方不得拿别的内容的比例来填）。 */
    static float read(Object aweme) {
        Info i = info(aweme);
        return i != null ? i.aspect : 0f;
    }

    /** 该 Aweme 是否为图文/动图帖子（imageInfos 或 images 非空）。 */
    static boolean isImagePost(Object aweme) {
        Info i = info(aweme);
        return i != null && i.imagePost;
    }

    /** 该 Aweme 的帖子 id（用于识别 View 复用到了新内容，防止真实尺寸残留）。 */
    static String aid(Object aweme) {
        Info i = info(aweme);
        return i != null ? i.aid : null;
    }

    // ---------------------------------------------------------------- 提取实现

    private static Info extract(Object aweme) {
        AwemeShape shape = awemeShape(aweme.getClass());
        float aspect = 0f;
        try {
            Object video = readVideo(aweme, shape);
            if (video != null) {
                VideoShape vs = videoShape(video.getClass());
                aspect = fromSizeFields(video, vs);
                if (!isSane(aspect) && vs.aspect != null) {
                    aspect = asNumber(vs.aspect.get(video));
                }
            }
            if (!isSane(aspect)) {
                float fromImage = fromImageInfos(aweme, shape);
                if (isSane(fromImage)) {
                    aspect = fromImage;
                }
            }
        } catch (Throwable ignored) {
            // 反射失败按读不到处理（结构句柄已缓存，正常不会每次都走这里）
        }
        if (!isSane(aspect)) {
            aspect = 0f;
        }
        return new Info(aspect, hasImages(aweme, shape), readAid(aweme, shape));
    }

    private static Object readVideo(Object aweme, AwemeShape shape) throws Exception {
        if (shape.getVideo != null) {
            return shape.getVideo.invoke(aweme);
        }
        if (shape.video != null) {
            return shape.video.get(aweme);
        }
        return null;
    }

    private static boolean hasImages(Object aweme, AwemeShape shape) {
        try {
            if (shape.imageInfos != null) {
                Object infos = shape.imageInfos.get(aweme);
                if (infos instanceof List && !((List<?>) infos).isEmpty()) {
                    return true;
                }
            }
            if (shape.images != null) {
                Object imgs = shape.images.get(aweme);
                return imgs instanceof List && !((List<?>) imgs).isEmpty();
            }
        } catch (Throwable ignored) {
            // 字段不可达按非图文处理
        }
        return false;
    }

    private static String readAid(Object aweme, AwemeShape shape) {
        try {
            if (shape.getAid != null) {
                Object v = shape.getAid.invoke(aweme);
                if (v instanceof String) {
                    return (String) v;
                }
            }
            if (shape.aid != null) {
                Object v = shape.aid.get(aweme);
                if (v instanceof String) {
                    return (String) v;
                }
            }
        } catch (Throwable ignored) {
            // 读不到 aid 只是失去陈旧比例防护，不影响适配本身
        }
        return null;
    }

    private static float fromSizeFields(Object video, VideoShape vs) {
        if (vs.w == null || vs.h == null) {
            return 0f;
        }
        try {
            float w = asNumber(vs.w.get(video));
            float h = asNumber(vs.h.get(video));
            if (w > 0f && h > 0f) {
                return w / h;
            }
        } catch (Throwable ignored) {
            // 字段类型意外（改版）——按读不到处理
        }
        return 0f;
    }

    /** 图文/动图回退：Aweme.imageInfos 第一项的 width/height（ImageInfo 为语义字段名）。 */
    private static float fromImageInfos(Object aweme, AwemeShape shape) {
        if (shape.imageInfos == null) {
            return 0f;
        }
        try {
            Object infos = shape.imageInfos.get(aweme);
            if (!(infos instanceof List)) {
                return 0f;
            }
            List<?> list = (List<?>) infos;
            if (list.isEmpty() || list.get(0) == null) {
                return 0f;
            }
            Object info = list.get(0);
            Map<Class<?>, Field[]> cache = IMAGE_SIZE_FIELDS;
            Class<?> ic = info.getClass();
            Field[] wh = cache.get(ic);
            if (wh == null) {
                wh = resolveImageSizeFields(ic);
                cache.put(ic, wh);
            }
            if (wh[0] == null || wh[1] == null) {
                return 0f;
            }
            float w = asNumber(wh[0].get(info));
            float h = asNumber(wh[1].get(info));
            if (w > 0f && h > 0f) {
                return w / h;
            }
        } catch (Throwable ignored) {
            // 非图文帖子或字段不可达
        }
        return 0f;
    }

    /** ImageInfo 结构缓存：{width, height} 句柄（缺失项为 null）。 */
    private static final Map<Class<?>, Field[]> IMAGE_SIZE_FIELDS = new ConcurrentHashMap<>();

    private static Field[] resolveImageSizeFields(Class<?> c) {
        Field w = publicField(c, "width");
        Field h = publicField(c, "height");
        if (w != null && !isNumeric(w)) {
            w = null;
        }
        if (h != null && !isNumeric(h)) {
            h = null;
        }
        return new Field[]{w, h};
    }

    // ------------------------------------------------------------ 结构解析

    private static AwemeShape awemeShape(Class<?> c) {
        AwemeShape cached = AWEME_SHAPES.get(c);
        if (cached != null) {
            return cached;
        }
        AwemeShape s = new AwemeShape();
        s.video = publicField(c, "video");
        s.getVideo = publicMethod(c, "getVideo");
        s.imageInfos = publicField(c, "imageInfos");
        s.images = publicField(c, "images");
        s.aid = publicField(c, "aid");
        if (s.aid != null && !String.class.isAssignableFrom(s.aid.getType())) {
            s.aid = null;
        }
        s.getAid = publicMethod(c, "getAid");
        // getVideo/getAid 返回类型不符合预期时丢掉句柄（negative cache）
        if (s.getVideo != null && s.getVideo.getReturnType() == void.class) {
            s.getVideo = null;
        }
        if (s.getAid != null && !String.class.isAssignableFrom(s.getAid.getReturnType())) {
            s.getAid = null;
        }
        AWEME_SHAPES.put(c, s);
        return s;
    }

    private static VideoShape videoShape(Class<?> c) {
        VideoShape cached = VIDEO_SHAPES.get(c);
        if (cached != null) {
            return cached;
        }
        VideoShape s = new VideoShape();
        // 语义字段名优先（25.0.0），其次 40.6.0 的短名 t/s
        Field w = publicField(c, "width");
        Field h = publicField(c, "height");
        if (w == null || h == null || !isNumeric(w) || !isNumeric(h)) {
            w = publicField(c, "t");
            h = publicField(c, "s");
            if (w != null && h != null && (!isNumeric(w) || !isNumeric(h))) {
                w = null;
                h = null;
            }
        }
        s.w = w;
        s.h = h;
        s.aspect = publicField(c, "aspectRatio");
        if (s.aspect != null && !isNumeric(s.aspect)) {
            s.aspect = null;
        }
        VIDEO_SHAPES.put(c, s);
        return s;
    }

    /** getField 的替代：只取 public 字段并吞掉 NoSuchField（结果由调用方缓存）。 */
    private static Field publicField(Class<?> c, String name) {
        try {
            return c.getField(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method publicMethod(Class<?> c, String name) {
        try {
            return c.getMethod(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isNumeric(Field f) {
        Class<?> t = f.getType();
        return t == int.class || t == long.class || t == float.class || t == double.class
                || Number.class.isAssignableFrom(t);
    }

    private static float asNumber(Object value) {
        return (value instanceof Number) ? ((Number) value).floatValue() : 0f;
    }

    /** 合法的宽高比范围（横竖屏内容都覆盖，排除脏数据）。 */
    private static boolean isSane(float aspect) {
        return aspect > 0.1f && aspect < 20f;
    }
}
