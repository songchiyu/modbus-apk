#!/bin/bash
# Modbus 调试助手 APK 构建脚本
# 用法: bash build.sh
# 前提: 已安装 Android Studio 或 Android SDK + Java 17+

set -e

echo "========================================="
echo "  Modbus 调试助手 APK 构建脚本"
echo "========================================="
echo ""

# 检查 Java
if ! command -v java &> /dev/null; then
    echo "❌ 未找到 Java，请安装 JDK 17+"
    exit 1
fi
echo "✅ Java: $(java -version 2>&1 | head -1)"

# 检查 Android SDK
if [ -z "$ANDROID_HOME" ] && [ -z "$ANDROID_SDK_ROOT" ]; then
    echo "⚠ 未设置 ANDROID_HOME，尝试自动检测..."
    if [ -d "$HOME/Android/Sdk" ]; then
        export ANDROID_HOME="$HOME/Android/Sdk"
        echo "   检测到: $ANDROID_HOME"
    elif [ -d "/opt/android-sdk" ]; then
        export ANDROID_HOME="/opt/android-sdk"
        echo "   检测到: $ANDROID_HOME"
    else
        echo "❌ 未找到 Android SDK，请设置 ANDROID_HOME 环境变量"
        echo "   下载: https://developer.android.com/studio"
        exit 1
    fi
fi

# 确保使用 Java 17（AGP 8.2 要求）
JAVA_VER=$(java -version 2>&1 | head -1 | grep -oP '\d+' | head -1)
if [ "$JAVA_VER" -lt 17 ]; then
    echo "❌ 需要 Java 17+，当前版本: $JAVA_VER"
    exit 1
fi

echo "✅ ANDROID_HOME: $ANDROID_HOME"

# 如果没有 gradlew，生成 wrapper
if [ ! -f "gradlew" ]; then
    echo "📦 生成 Gradle Wrapper..."
    gradle wrapper --gradle-version 8.5 2>/dev/null || {
        echo "⚠ 无法自动生成 gradlew，请手动运行: gradle wrapper --gradle-version 8.5"
        exit 1
    }
fi

echo ""
echo "🔨 开始构建 Debug APK..."
./gradlew assembleDebug

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ -f "$APK_PATH" ]; then
    cp "$APK_PATH" ./ModbusAssistant-v2.0.apk
    echo ""
    echo "========================================="
    echo "  ✅ 构建成功！"
    echo "  APK 位置: $(realpath ModbusAssistant-v2.0.apk)"
    echo "  文件大小: $(du -h ModbusAssistant-v2.0.apk | cut -f1)"
    echo "========================================="
    echo ""
    echo "📱 安装方法："
    echo "   1. 将 APK 传到手机"
    echo "   2. 手机设置 → 安全 → 允许安装未知来源应用"
    echo "   3. 点击 APK 安装"
    echo ""
else
    echo "❌ 构建失败，请检查上方错误信息"
    exit 1
fi
