# 贡献与接入反馈

感谢帮助改进远征杯 Harness Starter。提交问题、修正文档和改进代码都很有帮助。

## 报告问题

在 [Issues](https://github.com/TheSatchel/rsagi-harness-starter/issues) 中尽量提供：

- 操作系统、Python 版本和使用的 Starter 版本；
- 可复现的命令与步骤；
- 预期结果、实际结果和经过脱敏的错误信息。

请勿公开队伍凭据、模型密钥、未公开赛题或服务端存档。

## 本地检查

```bash
python3 sdk/examples/demo.py
python3 scripts/verify_harness_api.py
```

Windows 可使用 `py -3`。这些检查使用本地回环网络和合成模型，不调用真实供应商，也不启动 Minecraft。Mock 成功不代表真实感知、游戏运行或正式公平性通过。

## 提交改动

1. 为改动创建分支，尽量让每次提交聚焦一个问题。
2. 修改协议时同步检查 SDK、OpenAPI、动作 schema、示例与接入文档；保持队伍隔离、调用前扣费和幂等行为一致。
3. 运行适用的本地检查，并在 Pull Request 中说明问题、改动和验证结果。
4. 提交 Pull Request，等待维护者审核。

参赛接入请查看 [队伍接入规范](docs/TEAM_INTEGRATION.md)和[提交指南](docs/SUBMISSION.md)。贡献代码按本仓库 [MIT 许可证](LICENSE)发布；参赛作品授权以正式赛事规程为准。
