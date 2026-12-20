# 贡献指南

感谢您对 Obsidian Backup 的关注！本项目是面向 Minecraft 服务器的企业级备份系统，
包含两个仓库：

- **[obsidian-backup](https://github.com/shrimp-211/obsidian-backup)**（本仓库）— MC 服务端加载器（Java/Kotlin）
- **[obsidian-backup_server](https://github.com/shrimp-211/obsidian-backup_server)** — Rust 备份引擎（Sidecar + CLI）

## 工作流

1. Fork 本仓库并创建功能分支：`git checkout -b feat/your-feature`
2. 遵循 [Conventional Commits](https://www.conventionalcommits.org/) 规范提交
   （`feat:` / `fix:` / `docs:` / `refactor:` / `test:` / `chore:`）。
3. 提交信息建议中英双语：标题英文、正文中文。
4. 运行 `./gradlew build` 确认构建通过后，发起 Pull Request。
5. 所有 PR 需通过 GitHub Actions CI（多 MC 版本 × 多加载器矩阵）。

## 环境要求

- JDK 21 运行 Gradle 8，1.19.2 至 1.20.4 使用 JDK 17 工具链，26.2 在独立工程中用 JDK 25
- Gradle 8.x（建议使用仓库内 `./gradlew`）

## 增加 Minecraft 版本

Gradle 8 工程和 GitHub Actions 共用 [gradle/minecraft.json](gradle/minecraft.json)。每行包含 Java 版本、Fabric Loader 和不带 MC 后缀的 Fabric API 版本。仅对已适配的目标填写 `forge_version` 或 `neoforge_version`。权限接口默认复用 1.21.1 的 `McCompat`，遇到新 API 时指定 `compat` 并提供对应源码。

在仓库根目录运行以下命令检查实际产物。检查脚本需要 Python 3.11 或更高版本。

```bash
./gradlew :common:test :fabric:build :bukkit:build -Pmc=1.20.4 --configure-on-demand
python3 .github/scripts/verify_build.py 1.20.4 fabric
python3 .github/scripts/verify_build.py 1.20.4 bukkit
python3 .github/scripts/verify_build.py --matrix
```

26.2 的依赖仍由 `mc26.2/versions.gradle` 单独管理。

## 代码风格

- Java：遵循项目现有风格（4 空格缩进、无尾随空格）。
- Kotlin：遵循 Kotlin 官方风格指南。
- 新增指令 / IPC 操作码时，必须同步更新：
  - `common/.../IpcProtocol.java`（Java 端操作码）
  - `mod-neoforge/.../ipc/IpcProtocol.kt`（Kotlin 端操作码）
  - Rust 侧 `ipc/server.rs` 的 dispatch 表（在 obsidian-backup_server 仓库）

## 测试

- `./gradlew :common:test` — common 共享库
- 各加载器构建：`./gradlew :fabric:build :forge:build :bukkit:build`

## 分支模型

- `master` — 主开发分支，保持可构建状态。
- `feat/*` / `fix/*` — 功能与修复分支。
