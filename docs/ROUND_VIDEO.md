# 逐轮视频导出

逐轮视频用于回看模型的决策过程：左侧显示第一人称画面，右侧显示用量、模型返回的行动原因和服务端记录的动作。每页默认停留 3 秒；文本较长会分成多页。WAIT 轮在已有截图时复用上一张截图并叠加 WAIT，注明本轮未向模型发送画面；没有此前截图时显示等待占位。动作已经提交但未确认推进时会明确标注。推理正文未提供时显示未提供，token 用量按服务商记录展示。

这是**逐轮静态快照视频**，适合核对模型看到什么、说了什么和做了什么；连续动态场景仍使用 ServerReplay 的 `.mcpr` 回放文件。模型内部推理 token、密钥和后台世界真值不放进视频。

## 本地 SDK 测试

在已启动、使用真实原生客户端的主办方网关测试结束后，准备网关的 `gateway-audit.jsonl` 和同一局服务端的 `audit.jsonl`。这两个文件必须来自同一场测试，且保留原样；导出器会检查审计链和画面 SHA-256。纯 `protocol_mock` demo 不调用真实模型，也没有真实游戏画面，无法凭空生成观察视频。

视频工具需要 Python 3.11 或更新版本、Pillow 和带 `libx264` 的 FFmpeg。SDK 本身仍可独立使用，不强制安装视频依赖。

```bash
python3 -m pip install -r sdk/video-requirements.txt
PYTHONPATH=sdk/src python3 -m rsagi_harness.round_video \
  --gateway-journal /path/to/gateway-audit.jsonl \
  --server-audit /path/to/audit.jsonl \
  --output ./round-video.mp4
```

Windows PowerShell 可先运行 `$env:PYTHONPATH = 'sdk/src'`，再用 `py -3 -m rsagi_harness.round_video` 执行相同参数。若 FFmpeg 不在 PATH 中，可传 `--ffmpeg` 指定可执行文件；缺少中文字体时可通过 `--font` 指定字体文件。可用 `--seconds-per-page 5` 调整每页展示时间，范围 1–30 秒。输出文件已存在时，工具会拒绝覆盖。

## 自动评测

自动评测完成后，评测机会从本局私有审计记录生成 MP4，并在对应队伍的提交记录中提供在线播放和下载。只有提交该作品的队伍账号可访问；主办方原始审计和 Replay 文件仍保存在服务器私有目录。

视频生成失败不会改变或伪造已封存的游戏分数，页面会显示视频暂不可用。长赛局或大量分页需要较长编码时间，分数和视频在处理完成后发布。
