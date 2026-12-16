# v0.2 端到端结果（App 实际链路，关闭网络）

2026-12-17，Android 15 arm64 模拟器（Apple silicon Mac 上运行，4 核、6 GB），debug 包。
输入为[一分钟新西兰历史讲解](../README.md)的两种声线叠加公交车内录音，信噪比 0 dB（噪声与人声等响），
用 `OfflineTest` 按说话速度（`realtime=true`）送入 App 的真实链路：
流式 FastConformer 检测停顿 → Parakeet TDT 0.6B v2 + 热词复核与断句 → Hy-MT3 1.8B Q4_K_M（llama.cpp，4 线程）流式翻译。

| 录音 | 音频 | 模型加载 | 音频结束到最后一句中文 | 关键信息 |
|---|---|---|---|---|
| Karentour-snr0 | 59.9 s | 5.6 s | 5.8 s | 全部正确 |
| Danieltour-snr0 | 62.5 s | 5.5 s | 3.7 s | 全部正确 |

关键信息：1840（两次）、2月6日、40 多位、怀唐伊 / 怀唐伊法庭、毛利、英国王室、「主权」与「政府」的区别、
1975、十年后、因果关系（差异 → 争端 → 战争）。v0.1 在同样录音上把 Māori、Waitangi 全部识别错，且年份不稳定。

已知不足：Karen 一段把 "treasures. That difference…" 并成一句（Parakeet 在被截断的音频末尾给了逗号）；
长句在逗号处提前切分，中文偶有「在2月6日，在怀唐伊，」这类不完整半句。

模拟器在 Mac 上运行，速度不代表 Redmi K60 Ultra 的真实表现，延迟需上真机复测。
原始输出见同目录 `*-snr0.txt`。
