# 在自己的电脑上自测 Harness

本地自测会在你指定的新目录里安装独立的 Fabric 服务端、生成训练世界，连接你自己启动的 Minecraft 客户端，运行 Python Harness 并用**你自己的模型 API**处理决策。正常结束后保存游戏分数、评分证据和逐轮 MP4。

这是**本地训练，不是赛事成绩**；模型费用由所用 API 账户承担。默认运行到龙死亡或 30 分钟游戏时间，现实时间可能更长。正式比赛以主办方的评测配置和最终规则为准。

## 事先准备

1. Python 3.11 或更新版本、Java 25、FFmpeg（需要 `libx264`）和 Git。
2. 用你的启动器创建一个**单独的** Minecraft Java 26.3 客户端实例，安装 Fabric Loader 0.19.5 或兼容版本；先退出客户端。需要知道该实例的游戏目录（含 `mods` 的目录；Prism Launcher 中通常是实例内的 `minecraft` 目录）。
3. 一份支持图片输入及流式 Chat Completions、能报告 token 用量并执行生成上限的模型 API；API 密钥放到本机终端环境变量。公开演示中的模拟模型不能代替这一项。

安装 Python 视频依赖，并检查 FFmpeg：

```bash
git clone https://github.com/TheSatchel/rsagi-harness-starter.git
cd rsagi-harness-starter
python3 -m pip install -r sdk/video-requirements.txt
ffmpeg -version
```

不需要视频时，可在后续 `run` 命令加 `--no-video`，无需安装 Pillow 和 FFmpeg。

## 1. 创建一次新的测试世界

将以下路径替换成自己的路径，注意客户端目录必须已经存在，`--workdir` 必须是**不存在的新目录**：

```bash
python3 local_test/run.py prepare \
  --client-dir "/path/to/dedicated/minecraft" \
  --workdir "$HOME/rsagi-local/run-01"
```

如果 `java` 没有指向 Java 25，在命令后加 `--java "/path/to/java"`。默认从 Fabric 官方 Maven 下载固定版本的安装器并校验 SHA-512，再运行它安装服务端；也可以通过 `--fabric-installer "/path/to/fabric-installer.jar"` 使用自己准备的安装器。安装服务端需要网络。Fabric 的安装选项详见[官方安装说明](https://wiki.fabricmc.net/install)。

脚本会把 RSAGI 客户端 Mod 放进指定实例，并创建本机回环地址控制配置。若该实例已有另一个 RSAGI Mod 或冲突的控制配置，脚本会拒绝覆盖。服务端、客户端配对令牌与世界均保存在各自本机目录；请不要把令牌或本地记录提交到 GitHub。

先阅读 [Minecraft EULA](https://www.minecraft.net/eula)，同意后自行编辑新建的 `run-01/server/eula.txt`，将 `eula=false` 改为 `eula=true`。

想先验证整条链路而不跑长局，可以在 `prepare` 时加 `--ticks 20`；这只推进 1 秒游戏时间，适合检查接线，不代表完整比赛成绩。默认是 36,000 tick（30 分钟游戏时间）。每次新局都要使用新的 `--workdir`。

## 2. 配置模型并启动

在终端设置自己的密钥，**不要把密钥写进代码或发给主办方**。下面是 macOS / Linux 示例：

```bash
export OPENAI_API_KEY='你的本机 API 密钥'
python3 local_test/run.py run \
  --workdir "$HOME/rsagi-local/run-01" \
  --player 你的游戏名 \
  --model gpt-6.1-terra
```

模型必须对你自己的 API 账户可用。Windows PowerShell 将环境变量设置写作 `$env:OPENAI_API_KEY = '你的本机 API 密钥'`；如果电脑没有 `python3` 命令，可将其换成 `py -3`，并将路径替换为 Windows 路径。可用 `--model` 更换模型、`--api-base` 指定兼容接口；不同服务的视觉输入、上限参数和 token 用量字段必须符合要求；非推理模型不提供推理 token 明细时，可显式加 `--allow-no-reasoning-usage`。上游返回的模型名与请求别名不同时，可用 `--returned-model` 明确允许实际名称。`--dialect deepseek` 使用 DeepSeek 的 `max_tokens`，默认是 OpenAI 的 `max_completion_tokens`。如需**仅对模型请求**使用本机 HTTP 代理，可加 `--proxy http://127.0.0.1:端口`；脚本不会设置系统全局代理。

脚本准备好地图后会提示启动 Minecraft。用刚才指定的 Fabric 客户端实例登录，以 `--player` 的游戏名加入：

```text
127.0.0.1:25565
```

客户端将被临时接管；比赛开局前会预加载出生区。默认运行仓库的 `sdk/examples/baseline.py`，不需要参赛者另开终端输入比赛令牌。

要测试最终提交的 ZIP，可以直接运行其 `submission.json` 指定的 Python 入口。运行器先检查 ZIP 结构、大小和摘要，再在工作目录下解压运行；`result.json` 会记录包的 SHA-256：

```bash
python3 local_test/run.py run \
  --workdir "$HOME/rsagi-local/run-01" \
  --player 你的游戏名 \
  --model gpt-6.1-terra \
  --submission-zip "/path/to/your-submission.zip"
```

要直接测试开发目录，在 `--command` 后提供启动命令；`--harness-dir` 是运行工作目录。例如：

```bash
python3 local_test/run.py run \
  --workdir "$HOME/rsagi-local/run-01" \
  --player 你的游戏名 \
  --model gpt-6.1-terra \
  --harness-dir "/path/to/your-harness" \
  --command python3 main.py
```

运行器自动设置 `RSAGI_API_URL`、`RSAGI_TEAM_TOKEN`、`RSAGI_MATCH_ID` 和 SDK 搜索路径。模型 API 密钥不会放入 Harness 或 Minecraft 子进程环境；但本地运行器**不提供不可信代码沙箱**，请只运行自己信任的 Harness。

## 3. 查看结果

结束后在工作目录查看：

- `result.json`：游戏分、分项证据、结束原因和计分版本；解释分需人工审核，故标记待审核。
- `round-video.mp4`：逐轮决策视频。WAIT 在没有旧截图时显示等待占位；有旧截图时在上一张画面上显示 WAIT，并注明本轮没有发送新画面。
- `gateway-audit.jsonl`、`server.log`、服务端审计及世界：用于排查和复核，可能包含画面、模型输入输出或游戏数据，请自行保管。

逐轮 MP4 是静态决策快照。本工具默认不安装 ServerReplay，连续动态 Replay 需要另外安装相应服务端组件。

如程序中断，原有工作目录及日志会保留；测试不会自动复用该局、回滚世界或伪造分数。请检查 `server.log`，修正问题后用新的 `--workdir` 重新准备。当前工具沿用线上 `rsagi-speedrun-v1` 计分；旧版独立训练包与其他计分版本不应直接比较。
