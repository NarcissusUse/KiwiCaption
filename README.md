# 听见 Kiwi · KiwiCaption

Android 上的离线英语听写与简体中文字幕。按一下开始聆听，边听边看英文草稿和临时译文。说话人停顿后，应用再次翻译完整片段。运行时只申请麦克风权限，不需要网络、账号或云端 API。

**Offline English speech recognition and English-to-Simplified-Chinese live captions for Android.** Both models run on the device. Build-time downloads are verified by SHA-256. The app has no Internet permission.

<p align="center">
  <img src="docs/Home.png" width="30%" alt="离线就绪与开始聆听">
  <img src="docs/Example.png" width="30%" alt="英中双语字幕">
  <img src="docs/History.png" width="30%" alt="历史记录、收藏与文本导出">
</p>

截图来自 Android 模拟器，示例内容为测试数据。

## 能做什么

- 在前台持续聆听英语，按停顿分段，逐句显示英中对照。标有「识别中」的内容可能变化。
- 点击定稿可以编辑英文、重新翻译和收藏。历史支持双语搜索、按会话删除和导出 UTF-8 TXT。
- 只保存应用私有目录里的双语文字，不保存录音，不参加 Android 自动备份。卸载应用会丢失历史，已导出的文件仍保留。
- 切换应用或锁屏后停止使用麦克风，回到前台需重新开始。聆听期间屏幕保持点亮。

### 长句表现

[一分钟新西兰历史讲解测试](benchmarks/README.md)使用两种合成声线和真实公交车内录音。专有名词、连续长句和年份仍有明显错误，中文可能遗漏整段意思。重要信息请向说话人核实。首版按片段独立翻译，暂不支持后台录音、说话人区分或双向翻译。

## 从源码构建

需要 Android 9 或更高版本的 **arm64-v8a** 设备。开发环境为 JDK 21、Android SDK 36、Python 3.10+、curl。首次构建需联网下载依赖和模型。请先阅读[识别模型条款](licenses/asr-NOTICE.txt)与[翻译模型说明](licenses/mt-NOTICE.txt)。仓库不附带模型、APK、私钥和测试录音。

```sh
git clone https://github.com/NarcissusUse/KiwiCaption.git
cd KiwiCaption
# 将 JAVA_HOME 和 ANDROID_HOME 指向自己的 JDK 与 Android SDK
python3 -m venv tools/.venv
. tools/.venv/bin/activate
python -m pip install sentencepiece protobuf
python tools/bootstrap.py
./gradlew :app:assembleDebug
```

生成的安装包在 `app/build/outputs/apk/debug/app-debug.apk`。可用 Android Studio 打开项目，也可连接启用 USB 调试的测试机，运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。首次打开应用请等到「离线就绪」，再点「开始聆听」并允许在使用期间访问麦克风。

本地签名版可用 `bash tools/release.sh` 生成，需要 OpenSSL 与 Android Build Tools 36.1.0。首次执行会创建项目专用的签名材料，请单独备份并保护 `.signing/`，切勿公开。签名不同的 APK 不能直接覆盖安装。

## 设计与测试

| 模块 | 实现 |
|---|---|
| 音频 | Android AudioRecord，16 kHz、单声道，80 ms 一块 |
| 英文识别 | sherpa-onnx 1.13.8 与 NVIDIA FastConformer Streaming 480 ms INT8。480 ms 是模型上下文参数，实际字幕延迟取决于设备和语音 |
| 英译中 | OPUS-MT en-zh、SentencePiece 与 ONNX Runtime 1.22.0。使用简体中文目标标记、解码缓存和常用短句词典 |
| 本地历史 | SQLite，按会话和句子存储 |

```sh
python tools/bootstrap.py --desktop
python tools/tokenizer_test.py
bash tools/test-translation.sh "Where is the nearest bus stop?"
```

在独立的测试设备上可用 `python tools/fixture.py /path/to/test.wav` 准备 16 kHz 单声道 PCM16 音频。运行 `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest`，安装调试包与测试包后执行以下命令。测试会产生测试文字记录，音频只打入测试包。

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w nz.kiwi.caption.test/nz.kiwi.caption.OfflineTest
```

## 许可

本项目原创代码按 [MIT](LICENSE) 许可。Gradle Wrapper、第三方库与模型各自遵守上游许可。FastConformer 模型涉及 NVIDIA NGC 条款，MIT 许可不覆盖模型权重。分发带模型的 APK 前，请自行核对相关使用与分发权限。详见 [licenses](licenses/)。
