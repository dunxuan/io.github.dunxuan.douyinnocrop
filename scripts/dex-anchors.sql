-- 跨版本锚点探测（配合 dexsql MCP 使用）
-- 用法：open_dataset(["apks/douyin_XX.apk"]) → query(dataset_id, 下面的语句)
-- 输出直接填进 docs/compat.md 的矩阵。

-- 1) VideoItemParams 上所有「无参、返回 Aweme」的方法 —— 绑定入口候选
SELECT method_name, method_descriptor
FROM class_methods
WHERE class_descriptor = 'Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;'
  AND method_descriptor LIKE '%)Lcom/ss/android/ugc/aweme/feed/model/Aweme;';

-- 2) 这些候选里哪些真的有调用点（挑出「绑定期会被调」的那个）
SELECT callee_name, COUNT(*) AS call_sites
FROM method_calls
WHERE callee_class = 'Lcom/ss/android/ugc/aweme/feed/model/VideoItemParams;'
  AND callee LIKE '%Aweme;'
GROUP BY callee_name
ORDER BY call_sites DESC;

-- 3) Video 的比例字段候选（语义名 / 混淆短名）
SELECT field_name, field_descriptor
FROM class_fields
WHERE class_descriptor = 'Lcom/ss/android/ugc/aweme/feed/model/Video;'
  AND field_name IN ('width', 'height', 't', 's', 'aspectRatio');

-- 4) Aweme 的 id 与图文列表
SELECT field_name, field_descriptor
FROM class_fields
WHERE class_descriptor = 'Lcom/ss/android/ugc/aweme/feed/model/Aweme;'
  AND field_name IN ('aid', 'imageInfos', 'images', 'video');

-- 5) CleanMode 锚点是否存在（旧版可能没有该 ViewModel）
SELECT descriptor FROM classes WHERE descriptor LIKE '%CleanModeViewModel;';
SELECT method_name, method_descriptor
FROM class_methods
WHERE class_descriptor LIKE '%CleanModeViewModel;'
  AND method_name = 'sA';

-- 6) 播放器上报真实尺寸的回调（签名必须一致）
SELECT method_name, method_descriptor
FROM class_methods
WHERE class_descriptor = 'Lcom/ss/android/videoshop/mediaview/VideoPatchLayout;'
  AND method_name = 'onVideoSizeChanged';

-- 7) player → 渲染 View：谁声明了 getVideoView()
SELECT m.class_descriptor, c.superclass_descriptor
FROM class_methods m
JOIN classes c ON c.descriptor = m.class_descriptor
WHERE m.method_name = 'getVideoView';

-- 8) 图文 holder 的 bind 重载与封面字段类型
SELECT method_name, method_descriptor
FROM class_methods
WHERE class_descriptor = 'Lcom/ss/android/ugc/aweme/feed/adapter/FeedImageViewHolder;'
  AND method_name = 'bind';

SELECT field_name, field_descriptor
FROM class_fields
WHERE class_descriptor = 'Lcom/ss/android/ugc/aweme/feed/adapter/FeedImageViewHolder;'
  AND field_descriptor LIKE '%RemoteImageView%';
