# Parakeet v2 与 v3 同词表对照

## 结果

| 配置 | 历史 +10 | 渡轮 +10 | 渡轮 0 | 观鲸 +10 | 观鲸 0 | 总词错率 | 每分钟音频计算秒数 |
|---|---:|---:|---:|---:|---:|---:|---:|
| v2 加热词 | 3 | 1 | 1 | 0 | 1 | 6/695，0.86% | 2.73 |
| v3 加热词 | 3 | 0 | 0 | 1 | 1 | 5/695，0.72% | 2.44 |

场景栏为各段错词数，+10 与 0 为信噪比，单位 dB。Apple M2 上 v3 这次计算耗时较短，单次运行受机器负载影响明显。两者仅相差一个词，样本量不足以据此推断真实旅程中的准确率或手机续航。

- v2 在两次渡轮通知中均将 round 写成 around，基本不影响行程理解。两版都保留了 $12.50、提前 15 分钟、集合时间及排除的时间。
- v2 在 +10 dB 正确写出 Kaikoura，0 dB 写成 Kaikura。v3 在这两档都写成 Cura。两者都有地名热词，仍可能漏听地名。
- 历史讲解在 12.24 秒切开，两个模型都漏了 on the sixth。两版在 30 秒车内背景片段中都输出了文字，背景中可能混有乘客声音。这一段不计入词错率及计时。

## 测试设置

使用 CPU 双线程、sherpa-onnx 1.13.8、INT8 权重。在两个版本上都按 [Refiner](../../app/src/main/java/nz/kiwi/caption/Refiner.java) 的方法从各自 tokens.txt 构建 BPE 词表，并使用[相同的新西兰热词](hotwords.txt)、2.0 热词分数、modified_beam_search 和 4 条候选路径。两者各用 8 秒音频预热，再依次跑同一组录音，每段和每轮交换先后顺序。按每轮五段语音解码秒数之和除以音频总秒数再乘以 60，取四轮中位数。计时不含加载、翻译、界面或额外的纯背景测试。

五段有目标语音的输入来自三篇稿件，共 242.46 秒、695 个参考词。两篇重复使用不同强度的背景声。背景来自 [DEMAND 的 TBUS](../README.md)，+10 dB 表示语音平均功率为噪声的十倍，0 dB 表示功率相同。合成发音无法代表所有真实口音。三篇内容如下。

- [怀唐伊条约历史](../new-zealand-history.txt)和[渡轮改班](../v0.3-app/ferry.txt)使用 Karen，已用于应用调试。
- [凯库拉海岸地震及观鲸改期](unseen.txt)使用 Daniel。讲稿在 v0.3 调试之后编写，其中的 Kaikoura 已在原词表中。

每次从 12–18 秒内选择能量较低的位置切开，一旦剩余不超过 20 秒就直接解完整段。0 dB 复用对应 +10 dB 的切点。模型间的切点、音频和归一化规则相同。词错率是词级替换、插入和删除次数之和除以参考词数，统一大小写、附加符号、部分英美拼写及常见数字日期，也保留了 round 与 around 等措辞差异。具体规则见 [compare.py](compare.py)。这里单独测复核模型，未接入 Android 的人声检测、切段、译文生成或麦克风。

## 复核方法

离线核算已有[逐段输出和计时](results.json)只需在项目根目录运行下列命令。

```sh
python3 benchmarks/v0.4-asr/compare.py
```

从头运行需要 Python 3.13、NumPy 2.5.5、sherpa-onnx 1.13.8、macOS Daniel 声音和 FFmpeg。使用 [v0.3 方法](../v0.3-app/HOWTO.md)生成 .test/v03 下的 history、trip10、trip0 和 noise 四个 PCM 文件。下载 [v2](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/tree/84b478d541cdbf0c296a7ab5f1e20a6f8f998114) 和 [v3](https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/tree/47ae16ffe8296c615b38407145d645adf5f9e8c0) 各自的 encoder.int8.onnx、decoder.int8.onnx、joiner.int8.onnx 和 tokens.txt，分别放入 .test/v04/v2 和 .test/v04/v3。

```sh
say -v Daniel -r 155 -f benchmarks/v0.4-asr/unseen.txt -o .test/v04/daniel.aiff
ffmpeg -v error -i .test/v04/daniel.aiff -ac 1 -ar 16000 -f s16le .test/v04/daniel.pcm
python3 benchmarks/v0.4-asr/compare.py --run
```

本次结果写入 .test/v04/asr-results.json。语音版本可能随系统变化，比较时应核对结果中的每段 float32 SHA-256 和切点。将 --run 改成 --prepare 可只混音，跳过模型加载。桌面使用浮点混音，脚本另导出 16 位小端的 new0.pcm、new10.pcm 用于 Android 回放，量化舍入可能使识别结果略有变化。
