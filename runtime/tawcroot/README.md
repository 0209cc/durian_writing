# Android tawcroot 启动器

`app/src/main/jniLibs/{arm64-v8a,x86_64}/libtawcroot.so` 是随应用提供的独立程序，**不是**可用 `System.loadLibrary` 加载的 JNI 库。它把 Linux 客体的文件路径和部分系统调用转换到 Android 上，不提供内核虚拟化或额外的安全隔离。客体代码拥有应用进程可用的权限，只运行可信代码。

## 来源和授权

- [wmww/tawc · a49a4075228f4801dadc1eee584aed33fe8ea4ce](https://github.com/wmww/tawc/tree/a49a4075228f4801dadc1eee584aed33fe8ea4ce/tawcroot)，仅使用 `tawcroot/src` 与 `tawcroot/include` 中的上游生产代码，未修改源码，未链接 TAWC 应用、`deps/`、测试或其他项目的补丁。构建顺序和参数取自该版本的 [build.sh](https://github.com/wmww/tawc/blob/a49a4075228f4801dadc1eee584aed33fe8ea4ce/tawcroot/build.sh)。
- Copyright (c) 2026 Sophie Winter。根据[上游许可说明](https://github.com/wmww/tawc/blob/a49a4075228f4801dadc1eee584aed33fe8ea4ce/README.md)，以上源代码适用 MIT，完整原文见 [LICENSE.MIT](LICENSE.MIT)。构建时同时将原文写入每个 ELF 的非加载节 `.tawcroot.license`，分发时请保留声明。
- [源码 ZIP](https://codeload.github.com/wmww/tawc/zip/a49a4075228f4801dadc1eee584aed33fe8ea4ce) SHA-256：`74487243bde86c303e786e79cd4a13e98c3279cae4ab7725dcf5fa51c0b530c1`。构建前同时校验 ZIP 摘要、提交标识和许可文本，不执行归档中的脚本。

## 校验和复现

从项目根目录执行，Python 3.8+，仅使用标准库。已随源码提供两份程序，常规 APK 构建不必联网下载 tawc 或安装 NDK。

```sh
# 只核验现有二进制、架构、入口、静态链接、16 KiB 对齐和许可文本
python runtime/tawcroot/build.py --verify

# 用 Android NDK r28c (28.2.13676358) 从源码重建两种架构
python runtime/tawcroot/build.py --ndk /path/to/android-ndk-r28c
# 已有源码 ZIP 时完全离线
python runtime/tawcroot/build.py --ndk /path/to/android-ndk-r28c --archive /path/to/tawc.zip
```

也可设置 `ANDROID_NDK_HOME` 代替 `--ndk`。通过 SDK Manager 安装 `ndk;28.2.13676358`，或使用 [Google Windows x86-64 NDK r28c](https://dl.google.com/android/repository/android-ndk-r28c-windows.zip)（本次构建环境，SHA-256 `6bec98ac2354d8a919760889a1a41d020132e5e8cfa1b1fe51610a72c36a466b`）。两份成品都通过 [SHA256SUMS](SHA256SUMS) 校验后才写入 `jniLibs`，不清理或替换其他库。摘要路径以 `app/src/main/jniLibs/` 为基准。

## Android 接入约束

- 目标 API 29；只启动与 Android 进程 ABI 一致的 64 位 Linux 客体。受设备的 seccomp、SIGSYS 和系统策略影响，打包成功不能替代真机启动验证。
- 保留 `lib*.so` 文件名并让 Android 安装时将原生文件解压到 `applicationInfo.nativeLibraryDir`（AGP `jniLibs.useLegacyPackaging = true`），避免再次 strip。以 `ProcessBuilder` 直接执行绝对路径，不复制到可写目录执行；静态 `ET_EXEC`、固定基址和无解释器都是上游要求。
- 参数格式：`libtawcroot.so -s -r ROOTFS [-b HOST_DIR:GUEST_DIR[:ro]]... -- /absolute/guest/program [args...]`。使用分开的参数，不通过宿主 shell 拼接。`-s` 建立新会话；让启动线程保持存活直至进程退出。仅支持目录绑定，最多 32 项。为每份 rootfs 分配独立的可写父目录，同级 `tawcroot/` 用于硬链接模拟。不要将宿主 `LD_LIBRARY_PATH` 等注入客体。
