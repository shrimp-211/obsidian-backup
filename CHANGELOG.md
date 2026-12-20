# 更新日志

本项目的变更记录（[Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 风格，遵循 [语义化版本](https://semver.org/lang/zh-CN/)）。

## [Unreleased]

### 新增
- Fabric 与 Paper/Bukkit 增加 1.19.2、1.19.4、1.20.4、1.20.6、1.21.4、1.21.8 的独立构建。游戏服使用对应的 Java 17 或 21，备份机可以统一使用 Java 21。
- CI 读取同一份版本配置，对照目标检查加载器元数据和内置引擎的字节码。发布流程复用测试通过的构建产物。
- Java 内置引擎接入本地定时备份、可选存储根目录、排除列表、自动保留策略和游戏内 `/obsidian list`。
- 独立 `obsidian-cli.jar` 支持离线备份、通过 SSH 主动拉取、巡检、按天保护、清理和整份或单文件恢复。备份机只需出站网络。

### 变更
- 默认每 30 分钟自动备份，保留最近 10 份自动快照。升级前可将 `obsidian.auto_backup_minutes` 设为 0 关闭。
- 游戏内置恢复导出到独立目录。取消或中断不再发布残缺快照，按保留清单回收无引用对象。
- 移除未使用且缺少认证的 Java 明文 TCP 同步接口。读取签名仓库时，缺失或无效签名将导致操作失败。
- 修复 Bukkit 指令未注册、权限检查缺失及部分加载器未正确打包共享引擎的问题。

## [0.2.0] - 2026-08-12

### 新增
- 加载器端一致性与功能补齐：
  - Kotlin IPC 协议补全 `AUTH` / `EXPORT` / `IMPORT` / `REMOTE_SYNC` 操作码。
  - Kotlin `IpcClient.connect()` 补上认证握手（与 Java common 端一致）。
  - 修复 `snapshot export|import` 误用 `BACKUP` 操作码的问题。
  - 新增 `/obsidian remote-sync push|pull|serve` 指令（远程同步）。
  - common `IpcClient` 新增同步请求方法 `sendRequestSync`。

### 变更
- 许可证从 MIT 切换为 **MPL-2.0**。
- NeoForge 元数据统一为 `mod_version=0.2.0`。

## [0.1.0] - 2026-07-14

### 新增
- 多加载器架构：NeoForge (Kotlin) / Fabric / Forge / Bukkit + common 共享库。
- Brigadier 指令树（status / top / forecast / backup / restore / diff / browse / clone / rollback / verify / pin / snapshot）。
- BossBar 四色进度指示器、富文本状态渲染。
- 多 MC 版本构建矩阵（1.21.1 / 1.20.1）。
