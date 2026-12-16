# v0.2 候选模型本机验证原始输出

结论和对比表见 [docs/research/v0.2-model-survey.md](../../docs/research/v0.2-model-survey.md)。

- `asr-*.json`：6 段一分钟讲解（Karen/Daniel × 安静/+10 dB/0 dB 车噪）的英文识别结果。base 是 v0.1 FastConformer，whisper5 是 Whisper small int8 beam 5，v2 是 Parakeet-TDT-0.6B-v2 int8，v2-segments 是按 v0.1 端点切段后的 v2，parakeet-v2-hotwords 是 v2 加 Maori/Waitangi 热词。
- `asr-normalized-wer.txt`：由 `nwer.py` 统一数字写法（1840↔eighteen forty 等）后算出的 WER 和关键词遗漏。
- `mt-*.json`：Hy-MT3 1.8B / 7B（Q4_K_M，llama.cpp b13368 Metal，temperature 0）的逐句译文。plain 是直接翻译，gloss 是加专名词典，ctx 是加背景、上一句和词典；`vadcuts` 是按 VAD 切段直接翻译。
- 脚本里的路径指向本机临时目录（模型放在 /private/tmp），只用于记录方法，不能直接复现。
