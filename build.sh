#!/usr/bin/env bash
# PLevel 构建脚本
# 编译不需要 Gradle/Maven，直接复用服务器自带的 libraries/ 作为 classpath。
#
# 用法：
#   ./build.sh              # 使用默认服务器路径
#   MC_SERVER=/path/to/mc ./build.sh
#
# 产物：dist/PLevel-<version>.jar

set -euo pipefail

SERVER="${MC_SERVER:-C:/Users/VOS-User/Desktop/26.3}"
JDK="${JDK_HOME:-C:/Program Files/Java/jdk-26.0.2.1}/bin"
LIB="$SERVER/libraries"
PROJ="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT="$PROJ/build/classes"
DIST="$PROJ/dist"
VERSION=$(grep '^version:' "$PROJ/src/main/resources/plugin.yml" | awk '{print $2}' | tr -d "'\"")

if [ ! -d "$LIB" ]; then
  echo "找不到服务器 libraries 目录：$LIB" >&2
  echo "请用 MC_SERVER=/你的服务器目录 ./build.sh 指定" >&2
  exit 1
fi

CP="$LIB/cn/dreeam/leaf/leaf-api/26.3.build.13-alpha/leaf-api-26.3.build.13-alpha.jar"
CP="$CP;$LIB/net/kyori/adventure-api/5.2.0/adventure-api-5.2.0.jar"
CP="$CP;$LIB/net/kyori/adventure-key/5.2.0/adventure-key-5.2.0.jar"
CP="$CP;$LIB/net/kyori/adventure-text-minimessage/5.2.0/adventure-text-minimessage-5.2.0.jar"
CP="$CP;$LIB/net/kyori/adventure-text-serializer-legacy/5.2.0/adventure-text-serializer-legacy-5.2.0.jar"
CP="$CP;$LIB/net/kyori/adventure-text-serializer-gson/5.2.0/adventure-text-serializer-gson-5.2.0.jar"
CP="$CP;$LIB/net/kyori/adventure-text-serializer-plain/5.2.0/adventure-text-serializer-plain-5.2.0.jar"
CP="$CP;$LIB/net/kyori/examination-api/1.3.0/examination-api-1.3.0.jar"
CP="$CP;$LIB/org/xerial/sqlite-jdbc/3.46.0.0/sqlite-jdbc-3.46.0.0.jar"

# Material 的 getItemAttributes() 签名里带 com.google.common.collect.Multimap，
# 只要源码引用了 Material，javac 就必须能读到 guava，否则报「找不到 Multimap」
GUAVA=$(find "$LIB/com/google/guava/guava" -name 'guava-*.jar' 2>/dev/null | sort | tail -1)
if [ -n "$GUAVA" ]; then
  CP="$CP;$GUAVA"
else
  echo "警告：未找到 guava，引用 Material 的源码会编译失败" >&2
fi

# @NotNull / @Nullable 注解（仅编译期需要，运行时不加载）
ANN=$(find "$LIB/org/jetbrains/annotations" -name 'annotations-*.jar' 2>/dev/null | sort | tail -1)
if [ -n "$ANN" ]; then
  CP="$CP;$ANN"
else
  echo "警告：未找到 jetbrains annotations，源码里的 @NotNull 会编译失败" >&2
fi

# CommandSender 的 BaseComponent 重载需要 bungeecord-chat
CHAT_JAR=$(find "$LIB/net/md-5/bungeecord-chat" -name '*.jar' 2>/dev/null | head -1)
if [ -n "$CHAT_JAR" ]; then
  CP="$CP;$CHAT_JAR"
else
  echo "警告：未找到 bungeecord-chat，sendMessage(String) 可能编译失败" >&2
fi

# 可选软依赖
[ -f "$SERVER/plugins/[变量]PlaceholderAPI-2.12.3.jar" ] && CP="$CP;$SERVER/plugins/[变量]PlaceholderAPI-2.12.3.jar"

mkdir -p "$OUT" "$DIST"
# 注意：javac 的 argfile 里反斜杠是转义符，所以源码清单必须用相对路径，
# 绝对不能写带盘符的 Windows 路径（否则 \U \P 会被吃掉成乱码路径）。
( cd "$PROJ" && find src/main/java -name '*.java' | sort > build/sources.txt )

echo "编译中…"
"$JDK/javac" -encoding UTF-8 --release 21 -nowarn -d "$OUT" -cp "$CP" "@$PROJ/build/sources.txt"

echo "打包中…"
"$JDK/jar" --create --file "$DIST/PLevel-$VERSION.jar" \
  -C "$OUT" . -C "$PROJ/src/main/resources" .

echo "完成：dist/PLevel-$VERSION.jar"
echo "部署：cp \"$DIST/PLevel-$VERSION.jar\" \"$SERVER/plugins/[等级]PLevel-$VERSION.jar\" 后重启服务端"
