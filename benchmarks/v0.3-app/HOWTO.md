# 在断网 Android 测试机重放字幕用例

这些测试把录音按 80 毫秒一块送入 App 的识别、复核、翻译、界面和历史记录。测试会写入文字历史，请使用独立测试设备。麦克风、扬声器回声、系统降噪、发热和耗电需要另外在真机验证。

## 生成录音

在仓库根目录执行。准备好 Python 3、NumPy、FFmpeg、macOS 的 Karen 英语语音，以及 [DEMAND 公交录音](../README.md) 中的单声道 16 kHz 文件 `TBUS_16k/TBUS/ch01.wav`。无需下载 v0.1 的识别模型。

```sh
python3 benchmarks/v0.3-app/fixtures.py --noise /path/to/TBUS_16k/TBUS/ch01.wav
```

如果已有历史讲解的 `Karentour-clean.pcm`、`Karentour-snr0.pcm` 和 `Karentour-snr10.pcm`，可以改用下面的命令。脚本根据两种已知信噪比及干净人声，解出同一段车噪。可加 `--speech /path/to/ferry.pcm` 直接使用预先合成的渡轮干声，此时无需 macOS。所有 PCM 均为 16 kHz、单声道、有符号 16 位小端格式。

```sh
python3 benchmarks/v0.3-app/fixtures.py --source .test/bus/all
```

默认输出目录为 `.test/v03/`。脚本为每个文件打印时长与 SHA-256。不同系统的 Karen 声音可能略有区别。比较两个版本时请复用同一份 PCM，确认渡轮录音的第一句在 4.68 秒前已说完，且第二句还未开始。请勿把录音提交到仓库。

| 文件 | 输入 | 核对重点 |
|---|---|---|
| history | [约一分钟的历史讲稿](../new-zealand-history.txt)，+10 dB | 1840、1975、怀唐伊、毛利，以及主权和政府的区别 |
| trip0、trip10 | [渡轮通知](ferry.txt)，0 dB 和 +10 dB | 集合时间是 2 点 45 分，排除 3 点 15 分。票价是 12.50，原文未指定币种。检查是否拆开金额、补入澳元或漏译否定词 |
| pausetrip0、pausetrip10 | 上一组的前 4.68 秒，随后只保留相同背景声 6 秒 | 第一条通知后的延迟和多余字幕 |
| silent、random | 10 秒全零静音、12 秒平滑随机噪声 | 草稿、翻译预览和正式字幕都应为空 |
| noise | 从原混音分离的前 30 秒车厢背景声 | 检查环境声误报。原始录音可能含有乘客说话或广播 |

0 dB 表示全段语音和噪声的平均功率相等。+10 dB 表示语音平均功率为噪声的十倍。

## 运行测试

使用同一份源码构建并安装 debug 和 androidTest 包。先按[主说明](../../README.md)准备依赖。在测试设备上完成模型下载，等待离线就绪，再关闭 Wi-Fi 和移动数据。下面的命令假设仅连接一台测试机，多设备时给每条 adb 命令加 `-s 设备编号`。

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb push .test/v03/*.pcm /data/local/tmp/
```

```sh
mkdir -p .test/v03-logs
run_kiwi_case() {
    name="$1"
    shift
    adb shell am instrument -w -e realtime true \
        -e pcm "/data/local/tmp/$name.pcm" "$@" \
        nz.kiwi.caption.test/nz.kiwi.caption.OfflineTest | tee ".test/v03-logs/$name.txt"
}

run_kiwi_case history
run_kiwi_case trip0 -e expectPreview true
run_kiwi_case trip10 -e expectPreview true
run_kiwi_case pausetrip0 -e maxLines 1
run_kiwi_case pausetrip10 -e maxLines 1
run_kiwi_case silent -e expectEmpty true
run_kiwi_case random -e expectEmpty true
run_kiwi_case noise -e expectEmpty true
python3 benchmarks/v0.3-app/verify.py .test/v03-logs
```

每组都应检查 `INSTRUMENTATION_CODE`。成功值为 `-1`，失败值为 `0`，失败说明见 `failure`。普通语音用例检查至少一条记录和译文是否生成，仍需逐句人工核对内容。`expectEmpty` 也检查一闪而过的草稿，`expectPreview` 要求至少有一次中文预览，`maxLines` 限制最终记录条数。真实背景声触发断言时，请先听原始录音，区分误报与真实人声。

## 读懂计时

所有时长均为毫秒。只在 `realtime=true` 时解读实时延迟。测试程序观察字幕列表更新，记录 App 发布给界面的内容。屏幕实际绘制和显示还会有短暂延迟。

- `loadMillis` 从启动 Activity 到模型就绪。下列首次时间均从开始按语速喂入 PCM 算起，未出现时记作 `-1`。
- `firstEnglishMillis`、`firstPreviewMillis` 分别记录英文草稿和中文预览。预览可能被修正。
- `firstCommitMillis` 是首条英文进入定稿列表的时间。`firstChineseMillis` 是该条译文开始显示的时间，译文仍可能继续增长。
- `audioMillis` 记录录音长度。`feedMillis` 记录实际输入所用时间。如果后者显著更长，说明识别线程跟不上实时输入。
- `tailMillis` 从喂完最后一块到复核、翻译和界面更新队列排空。它只反映收尾等待。要衡量一句话结束到中文出现的延迟，请用对应的中文开始时间减去那句话在原录音中的结束时间。


## 其他检查

- 运行 `bash tools/test-numbers.sh` 检查货币、时间和小数点在真实分词格式下的断句与校验。需要 JDK 21、ANDROID_HOME 和 bootstrap 恢复的 AAR。
- 已安装 Python 的 `numpy`、`sherpa-onnx==1.13.8` 时可运行 `python3 benchmarks/v0.3-app/vad_check.py --replies`。这是人声检测器的独立检查，短答部分使用 macOS 的两种语音及 FFmpeg。
- 运行 `python3 benchmarks/v0.3-app/verify.py` 复核已提交的模拟器日志。检查覆盖词错误率、部分史实、票价、英文集合时间、停顿后多余字幕和纯噪声误报。脚本按本组措辞匹配，换用不同表述时请逐条核查。

## 真机持续运行

在 K60 Ultra 上安装正式包，联网准备好模型之后再断网。建议固定屏幕亮度，拔掉充电线，使用手机麦克风连续听一小时。每隔 15 分钟记录剩余电量和实际字幕延迟。以同一段约一分钟的英语为起点和终点，对比首条预览出现时间、英文是否漏句、停下后还有多久出完译文，以及是否出现温度提示。其余时间穿插安静、对话和车内背景声，检查没人讲话时是否有误报。结束后检查历史中只有定稿。只有这类实机结果才能用来估计续航和降频后的速度。
