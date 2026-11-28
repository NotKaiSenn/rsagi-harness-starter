# Local test runtime

For participant instructions see [本地自测指南](../docs/LOCAL_SELF_TEST.md).

This directory contains the loopback-only local gateway, a pinned client mod, the same `rsagi-speedrun-v1` server artifact used by the trial evaluator, and the single-portal training datapack. The current server source and shared rules are provided under `server_source/` for review; the client mod source is available in the [client mod release](https://github.com/TheSatchel/rsagi-harness-starter/releases/tag/client-mod-v0.1.1). The pinned binaries are checked by SHA-256 before setup and before every run. Reproducing the exact binary from source has not yet been independently verified.

Local tests run the participant's own code directly on their own computer; they are not a sandbox or an official competition result. The server and gateway bind loopback; model requests use only the locally configured provider and optional explicit proxy. The Minecraft, Fabric, Pillow and FFmpeg dependencies are not bundled.
