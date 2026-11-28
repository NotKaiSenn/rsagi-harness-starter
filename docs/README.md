# 文档导航

从你的目标出发，选择对应文档。赛事入口与当前开放状态见[项目首页](../README.md)。

## 我想参赛

1. 阅读[提交指南](SUBMISSION.md)，了解报名、审核和作品上传流程。
2. 按[队伍接入规范](TEAM_INTEGRATION.md)准备启动入口、依赖、状态恢复与自测。
3. 查阅 [Harness API](HARNESS_API.md) 和 [OpenAPI 描述](../api/openapi.json)。

## 我想理解规则

- [比赛时长、额度与计分](COMPETITION_RULES.md)：30 分钟、token 额度和得分方式。

- [动作控制协议](CONTROL_API.md)：移动、视线、交互及动作格式。
- [玩家感知规则](PLAYER_PERCEPTION.md)：真实画面、F3 与原版声音提示的边界。
- [机器可读感知策略](../config/perception-policy.json)：公开策略配置。

文档中的原型参数可能调整，正式赛事以主办方公布的最终规则为准。

## 我想在本机体验 Minecraft

- [客户端 Mod 安装与连接](CLIENT_MOD.md)：使用 `ModClient` 接入真实客户端。
- [训练服务端安装](SERVER_MOD.md)：安装服务端与数据包，准备独立训练世界。
- [Releases](https://github.com/TheSatchel/rsagi-harness-starter/releases)：下载已发布的训练组件和源码包。

本地训练与正式比赛是不同路径；训练环境通过不代表正式评测已开放或完成认证。

## 我想修改或贡献 Starter

- [贡献指南](../CONTRIBUTING.md)：本地检查、Issue 与协议变更要求。
- [更新记录](../CHANGELOG.md)：已发布版本的变化。
- [最小 Harness 示例](../sdk/examples/baseline.py)与[协议模拟演示](../sdk/examples/demo.py)。

## 我想自测自己的 Harness

- [本地真实游戏与模型自测](LOCAL_SELF_TEST.md)：准备独立世界，运行 Harness，导出分数和逐轮视频。
