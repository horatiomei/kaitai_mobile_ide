# Kaitai IDE Mobile — R8 规则(release 压缩)

# snakeyaml 解析 .ksy 依赖内部反射/Bean 机制,整体保留最稳
-keep class org.yaml.snakeyaml.** { *; }
-dontwarn org.yaml.snakeyaml.**

# 引擎把 schema 读成 Map<String, Any?>,值类型全靠运行时类型,不走反射,无需额外 keep。
# Compose / AndroidX 由各自 AAR 的 consumer rules 兜底。
