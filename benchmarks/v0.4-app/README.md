# v0.4 离线字幕回放

在 Apple M2 的 Android 15 ARM64 模拟器（4 核、6 GB）中使用调试构建，飞行模式，按 80 毫秒一块输入 16 kHz 单声道 PCM。自动测试经过应用内人声检测、断句、识别、翻译、字幕列表和历史记录。绕过麦克风和系统音效，不计物理显示刷新时间。未测红米实机的延迟、散热、电量或连续一小时的表现。

## 长句实测

每行是一轮按正常语速回放，单位为秒。从开始送入音频计时，排除模型加载。中文预览随时可能被更正。定稿栏记录第一条定稿译文开始出现的时间，收尾栏记录最后一块音频送达后等待全部流水线完成的时间。

| 录音 | 模型 | 英文草稿 | 中文预览 | 中文定稿开始 | 收尾 |
|---|---|---:|---:|---:|---:|
| [怀唐伊 +10 dB](results/v3-history.txt) | v3 | 1.26 | 3.10 | 10.85 | 2.18 |
| [渡轮 0 dB](results/v3-trip0.txt) | v3 | 1.27 | 2.28 | 9.55 | 3.46 |
| [渡轮 +10 dB](results/v3-trip10.txt) | v3 | 1.26 | 2.26 | 10.25 | 2.68 |
| [观鲸 0 dB](results/v3-new0.txt) | v3 | 0.71 | 2.20 | 10.09 | 4.57 |
| [观鲸 +10 dB](results/v3-new10.txt) | v3 | 0.72 | 1.94 | 9.77 | 4.98 |
| [怀唐伊 +10 dB](results/v2-history.txt) | v2 | 1.26 | 2.80 | 10.12 | 2.32 |
| [渡轮 0 dB](results/v2-trip0.txt) | v2 | 1.26 | 2.26 | 10.38 | 3.87 |

三篇稿件使用英语合成语音和真实公交车内背景录音。+10 dB 表示语音平均功率约为噪声十倍，0 dB 表示两者相同。相同稿件的两档噪声不能当作两篇独立内容。回放过程中调整了翻译和分段策略，样本结论不能当作任意场景的通用准确率。

- 历史讲解有 161 个参考词，人工重点核对 1840、2 月 6 日、40 多位酋长、1975、主权和政府。桌面[同词表对照](../v0.4-asr/README.md)的固定切点会漏掉日期，应用使用自己的断句及重叠复核逻辑。不同的分段会改变识别和译文。
- 渡轮通知核对是否提前 15 分钟、集合时间、否定、转弯位置、票价和取消后的改道。[上版 0 dB 结果](../v0.3-app/results/trip0.txt)曾把“在桥前左转”译成“在桥即将拐弯处左转”。
- 观鲸通知里含有相似的两个时刻。此前遇到单独成句的 “Not 10 to 11.”，会译成“不是10点到11点”。修正仅作用于翻译输入，保留原始英文。缺少明确时刻上下文时，不能武断地把所有 “10 to 11” 都理解成 10:50。
- [短句后停顿](results/v3-pausetrip0.txt)只出现一行。[静音](results/v3-silent.txt)、[平滑随机噪声](results/v3-random.txt)和[公交背景](results/v3-noise.txt)都没有草稿、中文预览或定稿。这四条加速回放只检查内容，不能用作实时延迟数据。背景声可能含乘客交谈。

## 关键结果和限制

- 两版复核模型在应用内都保留了历史讲解的 2 月 6 日。v3 的历史样本收尾为 2.18 秒，[v0.3 的另一次记录](../v0.3-app/README.md)为 9.09 秒。相同 0 dB 渡轮样本则从 3.23 秒变为 3.46 秒。样本很少，机器负载不同，不能断言所有场景都提速。
- 强车噪的渡轮通知中，v2 和 v3 都保留了 $12.50，清楚表达了“不要过桥，在桥前左转”和取消后开车绕行。v3 两段观鲸通知都保留了集合时间 11:10、排除的 10:50 和全额退款条件。两段也都把 Kaikoura 写成了 Cura，译文跟着误写成库拉。仍需核实生僻地名。
- 测试分批完成。v3 历史、0 dB 渡轮及四条短测在补充分钟时刻规则之前录得，这些样本不含对应时刻表达。另两条观鲸样本、v2 和 v3 的其余长句使用时间修正版。加速长句试跑曾触发缺少预览的断言，改用真实语速复核。所有长句记录均要求有中文预览。
- 另有 `bash tools/test-long-session.sh`，用替代识别器和人声检测器，将相当于一小时的 45,000 个 PCM 块加速送入实际分段流水线。检查 3,600 个标记组成的 900 句话无重漏、结束后清空及静音重开。这个检查不测模型、耗电、真机内存或续航。

## 复核

1. 在项目根目录运行 `bash tools/test-numbers.sh`、`bash tools/test-preview.sh` 和 `python3 benchmarks/v0.4-app/verify.py`。前两项检查词边界、金额、时间、翻译提示和预览调度，最后一项核对保存的回放结果。
2. 完整重跑时参考 [v0.3 录音与模拟器准备](../v0.3-app/HOWTO.md)，另外用 [v0.4 的准备脚本](../v0.4-asr/README.md)生成 new0.pcm、new10.pcm。测试会写入历史及模型偏好，请使用独立模拟器。安装本版调试包和测试包，在「离线模型」中让 v2 和 v3 分别就绪，关闭模拟器网络。
3. 把以下示例的设备号替换成测试模拟器的序列号。长句要求预览并按真实语速输入。若加速输入，定稿可能先于预览排入队列，不能据此判定真人语速时没有预览。

```sh
export ANDROID_SERIAL=emulator-5588
adb push .test/v03/*.pcm .test/v04/new0.pcm .test/v04/new10.pcm /data/local/tmp/
mkdir -p .test/v04/replays
run_caption_case() {
    model="$1"
    name="$2"
    shift 2
    adb shell am instrument -w -e model "$model" -e pcm "/data/local/tmp/$name.pcm" "$@" \
        nz.kiwi.caption.test/nz.kiwi.caption.OfflineTest > ".test/v04/replays/$model-$name.txt"
}
for case_name in history trip0 trip10 new0 new10; do
    run_caption_case v3 "$case_name" -e realtime true -e expectPreview true
done
for case_name in history trip0; do
    run_caption_case v2 "$case_name" -e realtime true -e expectPreview true
done
for case_name in noise silent random; do
    run_caption_case v3 "$case_name" -e expectEmpty true
done
run_caption_case v3 pausetrip0 -e maxLines 1
python3 benchmarks/v0.4-app/verify.py .test/v04/replays
```

## 离线升级检查

在独立模拟器中安装 v0.3 签名包，预置 v2、实时识别和翻译文件，并把 v3 四个原始文件放在独立目录。全程飞行模式。用同一证书签署 v0.4 测试构建后覆盖安装，确认保留 v2。通过界面取消一次切换、重新选择 v3，应用校验已预置的文件后加载，随后切回 v2。回放完成后用签名正式包覆盖，确认版本 0.4.0、模型选择 v3 和「离线就绪」。此检查不包含从手机网络下载模型。
