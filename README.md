# Modbus 调试助手（安卓版）

> 作者：**雷神汤汤饭**
> 定位：油气井口仪表工现场调试 / 快速扫描工具（手机版）

手机版 Modbus 调试助手 APK，面向现场快速扫描与调试，包含 float32 快速扫描等功能。

桌面版（Windows）请看：[songchiyu/modbus-master](https://github.com/songchiyu/modbus-master)

## 构建

前提：JDK 17+、Android SDK（Android Studio 或命令行 SDK）。

```bash
bash build.sh
```

构建成功后，APK 在仓库根目录生成为 `ModbusAssistant-v2.0.apk`
（原始产物在 `app/build/outputs/apk/debug/app-debug.apk`）。

## 安装

1. 把 APK 传到手机。
2. 手机设置 → 安全 → 允许安装未知来源应用。
3. 点击 APK 安装。

## 说明

- 不要把 GitHub Token / 任何凭证写进本仓库。
- 现场点位、工程文件只存本地，不外传。
