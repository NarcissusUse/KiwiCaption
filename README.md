# 听见 Kiwi · KiwiCaption

Android 上的离线英语听写与简体中文字幕。点「开始聆听」后，英文草稿和绿色中文预览随说话更新。深色字幕是复核后的结果，定稿会保存到本机历史。识别和翻译全程在手机上运行，不需要账号或云端 API。

**Offline English speech recognition and English-to-Simplified-Chinese live captions for Android.** All models run on the device. The APK bundles a small Silero speech detector. On first launch the app downloads about 2.16 GB of recognition and translation models over HTTPS and verifies their SHA-256 checksums.

### 安装或升级 v0.4

- 新安装默认使用 Parakeet v3。已有同签名的 v0.2 或 v0.3 时，直接覆盖安装即可。已就绪的 v2 会继续工作，升级不强制重新下载。
- 停止聆听后，点右上方「离线模型」可在 Parakeet v2、v3 之间切换。只补齐缺少的文件，首次从 v2 切换到 v3 约需 672 MB。原模型会保留，切回时无需联网。两套都装约占 2.82 GB，建议预留 4 GB。
- [同词表对照](benchmarks/v0.4-asr/README.md)中 v3 在 Mac 上处理每分钟音频的耗时中位数较低，v2 有一次正确听出 Kaikoura，两版在强车噪下都出现地名错误。复核模型的选择不改变语言方向。
- 首次安装或从 v0.1 升级时，建议预留 3 GB 可用空间，连接 Wi-Fi，在前台点「下载模型」。显示「离线就绪」后可以关网使用。
- 使用期间保持应用在前台。锁屏或切换应用会停止收音。绿色预览可能随上下文改变，请以定稿为准。重要金额和时间请核对英文。

### 关于网络权限

v0.2 起应用申请 `INTERNET` 权限，**只用于下载模型**（[ModelStore.java](app/src/main/java/nz/kiwi/caption/ModelStore.java)，固定版本的 Hugging Face 地址，失败时改用 hf-mirror 或 ModelScope 镜像）。下载完成后可以关闭网络使用；录音、英文和中文都不会离开手机。下载支持暂停和断点续传，在计费网络（如移动数据）下会提醒。

<p align="center">
  <img src="docs/Home.png" width="30%" alt="离线就绪与开始聆听">
  <img src="docs/Example.png" width="30%" alt="英中双语字幕">
  <img src="docs/History.png" width="30%" alt="历史记录、收藏与文本导出">
</p>

截图来自早期版本的 Android 模拟器，示例内容为测试数据。

## 能做什么

- 英文草稿由 FastConformer 流式生成。累计至少四个新词后，会尝试生成一条可修订的中文预览。同一句的预览按约 2.8 秒间隔更新，正式翻译和历史重译优先。繁忙时只保留最新的预览请求，短答可能直接定稿。
- 每次停顿或连续讲话约 8 秒后，Silero VAD 检查这段音频是否有人声，再交给 Parakeet 复核英文。未完的句子可跨段保留。复核时可保留前一段至多 1 秒的已提交声音，通过词的开始时间和上句末尾去除重复。长句超过 6 秒时会尝试在逗号处分段，实际定稿时间取决于停顿、标点和设备速度。
- Hy-MT3 1.8B 翻译定稿时参考前一句和新西兰术语表。遇到地标前后转向、临时改道和一刻钟等表达时会添加相关提示。遇到金额时会先检查完整译文，尽量保留原始货币符号。数字缺失会再试一次。
- Android 10 及以上系统报告严重发热时，自动暂停中文预览，保留英文草稿和正式翻译。温度状态回落至轻度或正常时重新开启预览。
- 点击定稿可以编辑英文、重新翻译和收藏。历史支持双语搜索、按会话删除和导出 UTF-8 TXT。
- 只保存应用私有目录里的双语文字，不保存录音，不参加 Android 自动备份。卸载应用会丢失历史，已导出的文件仍保留。
- 切换应用或锁屏后停止使用麦克风，回到前台需重新开始。聆听期间屏幕保持点亮。

### 长句表现

[v0.4 端到端回放](benchmarks/v0.4-app/README.md) · [v0.3 离线回归结果](benchmarks/v0.3-app/README.md) · [复测方法](benchmarks/v0.3-app/HOWTO.md)

[一分钟新西兰历史讲解测试](benchmarks/README.md)使用两种合成声线和真实公交车内录音。v0.2 在 0 dB 车噪（噪声与人声等响）下，两种声线的年份、日期、人数、Waitangi、Māori、the Crown 以及「主权 / 政府」的区别全部正确，见 [v0.2 端到端结果](benchmarks/v0.2-app/README.md)。偶尔会把两句并成一句或在句中断开。重要信息请向说话人核实。暂不支持后台录音、说话人区分或双向翻译。

## 从源码构建

需要 Android 9 或更高版本的 **arm64-v8a** 设备，CPU 需支持 dotprod、FP16 和 i8mm，建议 8 GB 以上内存、3 GB 可用空间。开发环境为 JDK 21、Android SDK 36、NDK 29.0.14206865、CMake 4.1.2、Python 3.10+、curl。请先阅读[识别模型条款](licenses/asr-NOTICE.txt)与[翻译模型说明](licenses/mt-NOTICE.txt)。仓库不附带模型、APK、私钥和测试录音。

```sh
git clone https://github.com/NarcissusUse/KiwiCaption.git
cd KiwiCaption
# 将 JAVA_HOME 和 ANDROID_HOME 指向自己的 JDK 与 Android SDK
python3 tools/bootstrap.py      # sherpa-onnx AAR、Silero VAD 和 llama.cpp 源码，均校验 SHA-256
./gradlew :app:assembleDebug
```

生成的安装包在 `app/build/outputs/apk/debug/app-debug.apk`。可用 Android Studio 打开项目，也可连接启用 USB 调试的测试机，运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。首次打开点「下载模型」，建议连 Wi-Fi；下载完成并显示「离线就绪」后，点「开始聆听」并允许在使用期间访问麦克风。

本地签名版可用 `bash tools/release.sh` 生成，需要 OpenSSL 与 Android Build Tools 36.1.0。首次执行会创建项目专用的签名材料，请单独备份并保护 `.signing/`，切勿公开。签名不同的 APK 不能直接覆盖安装。

## 设计与测试

| 模块 | 实现 |
|---|---|
| 音频 | Android AudioRecord，16 kHz、单声道，80 ms 一块 |
| 英文草稿 | sherpa-onnx 1.13.8 与 NVIDIA FastConformer Streaming 480 ms INT8（137 MB），实时显示并检测停顿 |
| 人声检测 | [Silero VAD 6.3](licenses/silero-vad-MIT.txt)，约 1.25 MB，内置在安装包中 |
| 英文定稿 | NVIDIA Parakeet TDT 0.6B INT8，v3（672 MB）或 v2（661 MB），停顿后重新识别，beam search 加新西兰地名热词，按词级时间戳断句（[Segmenter](app/src/main/java/nz/kiwi/caption/Segmenter.java)） |
| 英译中 | Tencent Hy-MT3 1.8B Q4_K_M（1.35 GB），llama.cpp b13368 纯 CPU（JNI，ARMv8.2 dotprod/i8mm），逐字流式输出，带上一句背景、术语表和数字校验 |
| 本地历史 | SQLite，按会话和句子存储 |

桌面翻译检查（与 App 使用同一份提示词、术语表和数字校验，生成交给本机 `llama-server` 和同一个 GGUF）：

```sh
bash tools/test-numbers.sh
javac -d build/desktop app/src/main/java/nz/kiwi/caption/{Glossary,TranslationPrompt,LocalPhrases,Money}.java \
  tools/desktop/nz/kiwi/caption/DesktopBridge.java tools/TranslateCheck.java
llama-server -m Hy-MT3-1.8B-Q4_K_M.gguf --port 18931 &
echo "Ten years later, its powers were extended." | java -cp build/desktop TranslateCheck http://127.0.0.1:18931
```

端到端仪器测试在**关闭网络**的设备上运行，要求模型已经下载到应用目录。可用 `python tools/fixture.py /path/to/test.wav` 准备 16 kHz 单声道 PCM16 音频，推到设备后用 `pcm` 参数指定；`realtime=true` 按说话速度送入音频，用来测字幕延迟。

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell svc wifi disable; adb shell svc data disable
adb push test.pcm /data/local/tmp/test.pcm
adb shell am instrument -w -e pcm /data/local/tmp/test.pcm -e realtime true nz.kiwi.caption.test/nz.kiwi.caption.OfflineTest
```

## 许可

本项目原创代码按 [MIT](LICENSE) 许可。Gradle Wrapper、第三方库与模型各自遵守上游许可。APK 包含 MIT 许可的 Silero VAD。其余三个模型由应用从上游下载。FastConformer 涉及 NVIDIA NGC 条款，Parakeet TDT 0.6B v2 和 v3 为 CC-BY-4.0，Hy-MT3 为 Apache-2.0，MIT 许可不覆盖模型权重。llama.cpp 为 MIT。详见 [licenses](licenses/)。
