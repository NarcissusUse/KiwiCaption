# 大巴上能听懂一分钟的新西兰历史讲解吗？

**v0.1.0 能抓住部分大意，但中文不足以可靠复述历史。** 即使没有背景噪声，英文识别也会把 Māori 和 Waitangi 听成别的词。翻译还可能省略整段内容，甚至把年份译错。

[英文参考稿](new-zealand-history.txt) · [六组英中输出](desktop-results.json) · [离线 Android APK 实测输出](android-output.txt)

## 测试结果

同一篇 161 词的原创导游讲稿，含六个长句，涉及《怀唐伊条约》的不同文本和怀唐伊法庭。两种合成声线分别朗读，背景为 DEMAND 数据库的真实公交车内录音。下表是桌面端相同模型的英文词错误率（WER），越低越好。

| 合成声线 | 时长 | 无附加噪声 | 车噪 +10 dB SNR | 车噪 0 dB SNR |
|---|---:|---:|---:|---:|
| Karen（澳大利亚英语） | 59.90 秒 | 8.07% | 8.70% | 9.94% |
| Daniel（英国英语） | 62.50 秒 | 6.21% | 8.70% | 9.32% |
| 合并，每列 322 个参考词 | | 7.14% | 8.70% | 9.63% |

另用签名版 APK 在飞行模式下的 Android 15 ARM64 模拟器复核 Karen +10 dB，得到 **9.94%**（7 个替换、9 个漏词、0 个多词）。同一输入在桌面端分为 5 段，Android 端分成 6 段，末尾识别结果也不同。桌面数据不能直接作为手机实测值。模拟器通过测试程序给识别器输入 PCM，绕过了物理麦克风，不测实时播放延迟。

### 对照中文，错误比词错率看起来更严重

- 地点与词义。讲稿里的 coach 指长途客车，模拟器译作“教练”。专有名词 Māori 两次被识别成 malory、maleri。
- 条约含义。英文识别保留了 gave up sovereignty，中文却只剩“超过四十位酋长与英国王室代表签署协议”，漏掉两个文本对权力的不同表述。
- 年份与因果。nineteen seventy five 识别正确，分段后译作“十九十五年”。ten years later 本应修饰下一句的扩权，和上一句合并后却变成王室在十年后违约。
- 对照实验。按原稿的完整句子逐句输入翻译模型，主权与治理权的对照可以保留，但仍把 1975 年译成“十九十五岁”。只把英文年份写法换成 1975 再翻译，同一句变成“直到1975年，议会才设立威坦哲法庭……”。这项诊断没有改动当前安装包。

### 方法与边界

按全段均方根幅度混音。+10 dB 表示讲解的平均功率是噪声的 10 倍，0 dB 表示两者功率相同。先去直流偏置，再取车内录音开头等长的片段，混音后统一峰值防止削波。WER 为替换、删除、插入次数之和除以参考词数。英文转为小写，忽略标点、撇号及长元音符号。中文为定性对照，未给出未经标注的“准确率”。

这是一篇稿件和两个合成声音的压力测试。车内噪声来自真实公交车，讲解没有通过车载扩音器播放，没有模拟车厢混响、乘客抢话、真实新西兰口音或手机麦克风指向。结果不代表所有导游和设备。

## 复现

在项目根目录执行。先按主文档配置 JDK、Android SDK 和虚拟环境，再准备两个 16 kHz 单声道 PCM16 WAV。评测使用 macOS 系统语音，系统语音版本可能影响结果。

```sh
python tools/bootstrap.py --desktop
python -m pip install numpy sherpa-onnx==1.13.8
mkdir -p .test/tour
for voice in Karen Daniel; do
  say -v "$voice" -r 154 -f benchmarks/new-zealand-history.txt -o ".test/tour/${voice}tour.aiff"
  ffmpeg -i ".test/tour/${voice}tour.aiff" -ac 1 -ar 16000 ".test/tour/${voice}tour.wav"
done
python benchmarks/tour.py .test/tour/*tour.wav --noise .test/tour/noise.wav --out .test/tour/results
```

运行前把 DEMAND 的 `TBUS_16k/TBUS/ch01.wav` 放到 `.test/tour/noise.wav`。选项 `--asr-only` 跳过翻译。不传 `--noise` 只测安静条件。复核 Android 时，将生成的 `Karentour-snr10.pcm` 原样复制到 `.test/fixtures/voice.pcm`，按主文档构建和运行测试包。仅在独立测试设备使用，测试会写入文字历史。

噪声来源为 Joachim Thiemann、Nobutaka Ito、Emmanuel Vincent 制作的 [DEMAND](https://doi.org/10.5281/zenodo.1227121)，可从 [Kaggle 镜像](https://www.kaggle.com/datasets/chrisfilo/demand) 获取。所用文件的 SHA-256 为 `d3a0412801945488cab88dc23125b1cccaf31f0579ce9037aad5cdcc667810b6`。本仓库不分发录音或混音。
