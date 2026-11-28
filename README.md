<div align="center">

# 远征杯 · RSAGI Harness Starter

**让你的 AI 以玩家的视角，探索 Minecraft 世界。**

面向参赛队伍的接入协议、Python SDK 与本地训练工具。

[赛事官网](https://s4.kokobot.cn/) · [申请参赛](https://s4.kokobot.cn/register) · [队伍登录](https://s4.kokobot.cn/login) · [文档导航](docs/README.md) · [比赛规则](docs/COMPETITION_RULES.md) · [下载训练包](https://github.com/TheSatchel/rsagi-harness-starter/releases)

[![协议测试](https://github.com/TheSatchel/rsagi-harness-starter/actions/workflows/ci.yml/badge.svg)](https://github.com/TheSatchel/rsagi-harness-starter/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-416e5b.svg)](LICENSE)

</div>

> [!IMPORTANT]
> **报名和自动评测正在试运行。** 审核通过的队伍可提交 Python Harness；系统每天北京时间 12:00 检查新提交，无新增时不启动评测。游戏分结算后显示，解释分由主办方审核。客户端偶发退出、完整自然赛局及正式公平性认证仍在验收。

## 这是什么？

在远征杯中，参赛队编写 **Python Harness**，让模型根据玩家实际可见的画面及允许的声音提示作出决策，通过统一接口控制游戏角色。主办方负责比赛环境、模型调用和评测。这个仓库提供：

| 内容 | 用途 |
| --- | --- |
| 协议与 Python SDK | 接入比赛接口，处理轮次、额度、重试和恢复 |
| 本地 Mock 与示例 | 不用 Minecraft 或模型密钥，先验证协议接入 |
| 客户端与服务端训练说明 | 在自己的环境中体验真实游戏接入 |
| 规则与接入文档 | 理解动作格式、玩家感知边界和提交材料 |

## 五分钟开始

需要 **Python 3.9 或更新版本**。演示不需要额外 Python 运行依赖、模型密钥、Minecraft 账号或 Docker。

```bash
git clone https://github.com/TheSatchel/rsagi-harness-starter.git
cd rsagi-harness-starter
python3 sdk/examples/demo.py
```

Windows 可将 `python3` 换为 `py -3`；也可以从 [Releases](https://github.com/TheSatchel/rsagi-harness-starter/releases) 下载源码 ZIP。成功时输出包含：

```json
{
  "mode": "protocol_mock",
  "barrier_rounds": 12,
  "mock_ticks": 60,
  "native_minecraft": false,
  "real_model": false,
  "strict_certified": false
}
```

这是本地协议模拟，验证轮次与接入流程；它不启动 Minecraft、不调用真实模型，也不代表正式比赛认证。完整合同检查运行：

```bash
python3 scripts/verify_harness_api.py
```

## 参赛路线

1. **申请队伍**：[提交报名](https://s4.kokobot.cn/register)，等待主办方审核。
2. **熟悉接口**：运行上面的 demo，阅读[队伍接入规范](docs/TEAM_INTEGRATION.md)，从[最小 Harness](sdk/examples/baseline.py) 开始。
3. **实现并自测**：按 [Harness API](docs/HARNESS_API.md)、[动作协议](docs/CONTROL_API.md)和[玩家感知规则](docs/PLAYER_PERCEPTION.md)完善你的方案。
4. **上传作品**：审核通过后登录队伍中心，按[提交指南](docs/SUBMISSION.md)上传 ZIP，系统每天中午检查新增提交并安排试运行。

## 选择你的路径

<table>
<tr><td><strong>接入比赛协议</strong><br>使用 CompetitionClient 和本地 Mock 开发 Harness。</td><td><a href="docs/TEAM_INTEGRATION.md">队伍接入规范 →</a><br><a href="docs/HARNESS_API.md">Harness API →</a></td></tr>
<tr><td><strong>体验本地游戏</strong><br>安装 Fabric 模组，使用 ModClient 连接自己启动的游戏。</td><td><a href="docs/CLIENT_MOD.md">客户端安装 →</a><br><a href="docs/SERVER_MOD.md">训练服务端安装 →</a></td></tr>
<tr><td><strong>查看规则边界</strong><br>了解角色动作和参赛者可用的玩家视角信息。</td><td><a href="docs/CONTROL_API.md">动作协议 →</a><br><a href="docs/PLAYER_PERCEPTION.md">玩家感知规则 →</a></td></tr>
</table>

本地真实游戏使用 `ModClient` 与 Fabric 双端模组；`CompetitionClient` 的 demo 使用 Mock。两条路径各自验证不同能力；主办方试运行已接通真实游戏与模型，完整自然生存试跑和正式公平性认证仍待完成。

## 仓库结构

```text
api/        OpenAPI 与模型决策 schema
sdk/        Python SDK、示例与测试
docs/       接入、规则、训练与提交文档
config/     公开的感知策略与交付范围
scripts/    协议检查及 SDK 打包工具
```

当前 SDK 与比赛协议为 **v0.3.0 原型**。示例中的额度、模型和画面参数是开发配置，最终以正式规程为准。更多资料见[文档导航](docs/README.md)和 [更新记录](CHANGELOG.md)。

## 反馈与许可

遇到问题或有改进建议，请到 [GitHub Issues](https://github.com/TheSatchel/rsagi-harness-starter/issues) 描述复现方式；参与项目开发请看[贡献指南](CONTRIBUTING.md)。请勿在公开 Issue 中提交密钥、队伍凭据或未公开赛题。

本 Starter 使用 [MIT 许可证](LICENSE)。参赛作品的源码共享及赛后公开授权，以报名及正式赛事规程为准。

## 自己进行真实游戏自测

使用自己的 Minecraft 客户端和模型 API，可在电脑上运行本地训练、保存评分及逐轮视频。安装、启动和自测入口见 [本地自测指南](docs/LOCAL_SELF_TEST.md)。本地结果不是正式比赛成绩。

## 逐轮视频

完成的试运行会尝试生成逐轮视频，生成后队伍可在提交记录查看和下载：左侧是模型实际收到的画面，右侧是模型输出和已确认的动作。本地导出及依赖见 [逐轮视频导出](docs/ROUND_VIDEO.md)。视频为静态决策快照，连续游戏回放使用 ServerReplay。
