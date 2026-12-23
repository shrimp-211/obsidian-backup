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

- JDK 21 运行 Gradle 8，1.19.2 至 1.20.4 使用 JDK 17 工具链，26.x 在独立工程中用 JDK 25
- Gradle 8.x（建议使用仓库内 `./gradlew`）

## 自行构建

```bash
# 独立 CLI 和测试，默认 Java 21，产物 common/build/libs/obsidian-cli.jar
./gradlew :common:build :common:cliJar --configure-on-demand

# Gradle 8.14 在 JDK 21 上运行。构建 1.19.x 到 1.20.4 还需 JDK 17，可由 Gradle 自动获取。
# 选择所需版本，例子中的 1.20.4 可换成表中任意 1.x 目标
./gradlew :fabric:build :bukkit:build -Pmc=1.20.4 --configure-on-demand
./gradlew :fabric:build :bukkit:build -Pmc=1.21.8 --configure-on-demand

# 其他加载器按上表选择
./gradlew :forge:build -Pmc=1.20.1 --configure-on-demand
./gradlew :neoforge:build -Pmc=1.21.1 --configure-on-demand

# 26.x 使用 Gradle 9.9.4 和 Java 25。保留原目录名，不传 -Pmc 时默认 26.2
cd mc26.2
./gradlew :common:test :fabric:build :bukkit:build -Pmc=26.4.1
```

构建产物在对应模块的 `build/libs/` 下。NeoForge 的目录为 `mod-neoforge/`，26.x 的模块位于 `mc26.2/`。安装时跳过以 `-sources.jar` 结尾的源码包。

## 增加 Minecraft 版本

两个 Gradle 工程和 GitHub Actions 共用 [gradle/minecraft.json](gradle/minecraft.json)。每行包含 Java 版本、Fabric Loader 和不带 MC 后缀的 Fabric API 版本。仅对已适配的目标填写 `forge_version` 或 `neoforge_version`。权限接口默认复用 1.21.1 的 `McCompat`，遇到新 API 时指定 `compat` 并提供对应源码。

在仓库根目录运行以下命令检查实际产物。检查脚本需要 Python 3.11 或更高版本。

```bash
./gradlew :common:test :fabric:build :bukkit:build -Pmc=1.20.4 --configure-on-demand
python3 .github/scripts/verify_build.py 1.20.4 fabric
python3 .github/scripts/verify_build.py 1.20.4 bukkit
python3 .github/scripts/verify_build.py --matrix
```

26.x 在 `mc26.2/` 下运行 Gradle 9，版本表中还要填精确的 `paper_api` 坐标。保留 Gradle 8 构建旧版 Forge 与 NeoForge。Fabric 权限判断、服务器目录及存档调用集中在 `McCompat`。

同一 MC 的 Fabric 与 Bukkit 共用一个 CI 任务，独立检查和上传两个 JAR。出现 Maven Central 限流时，CI 退避后在第二次尝试使用 Google 托管的 Central 镜像，全程最多三次。编译和测试错误直接保留失败状态。

## 代码风格

- Java：遵循项目现有风格（4 空格缩进、无尾随空格）。
- Kotlin：遵循 Kotlin 官方风格指南。
- 新增指令 / IPC 操作码时，必须同步更新：
  - `common/.../IpcProtocol.java`（Java 和 Kotlin 共用）
  - Rust 仓库 `sidecar/src/ipc/server.rs` 的 dispatch 表。更新子模块后运行 [Sidecar 联调测试](examples/sidecar/README.md)。

## 测试

- `./gradlew :common:test` — common 共享库
- 各加载器构建：`./gradlew :fabric:build :forge:build :bukkit:build`

## 分支模型

- `main` — 主开发分支，保持可构建状态。
- `feat/*` / `fix/*` — 功能与修复分支。
