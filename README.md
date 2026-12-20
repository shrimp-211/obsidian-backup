# 💎 Obsidian Backup — Minecraft 服务端灾备

默认使用 Java 内置引擎，支持本地定时备份、内容去重、签名校验和离线恢复。游戏服有公网 IP 时，另一台没有公网 IP 的机器可通过 SSH 主动拉取快照。

- [本地备份与配置](#本地备份)
- [公网游戏服和内网备份机的部署步骤](#公网游戏服--无公网-ip-的备份机)
- [离线备份和灾难恢复](#离线备份和灾难恢复)

## 📦 支持矩阵

下载时按 **服务端的 Minecraft 版本和加载器** 选择一个 JAR。默认构建仍为 1.21.1。表中 Java 版本是游戏端的运行要求，独立备份机使用 Java 21 和 `obsidian-cli.jar`。

| Minecraft | Java | Fabric | Paper / Bukkit | Forge | NeoForge |
|---|---|:---:|:---:|:---:|:---:|
| 1.19.2、1.19.4 | 17 | ✅ | ✅ | — | — |
| 1.20.1 | 17 | ✅ | ✅ | ✅ | — |
| 1.20.4 | 17 | ✅ | ✅ | — | — |
| 1.20.6 | 21 | ✅ | ✅ | — | — |
| 1.21.1 | 21 | ✅ | ✅ | ✅ | ✅ |
| 1.21.4、1.21.8 | 21 | ✅ | ✅ | — | — |
| 1.21.11 | 21 | ✅ | ✅ | — | ✅ |
| 26.1.2、26.2、26.3 | 25 | ✅ | ✅ | — | — |
| 26.4、26.4.1 | 25 | ✅ | Alpha | — | — |

表格列出构建目标。26.x 使用 Java 25，Fabric Loader 至少为 0.20.1。所有 Fabric 版本都要安装匹配的 Fabric API。26.4 和 26.4.1 使用预发布的 Paper API，请先在测试服验证。MCDR 独立使用 Sidecar，安装和兼容性见 [MCDR 说明](mcdr/README.md)。

---

## 📥 下载（获取编译产物）

跨机备份另外需要 `obsidian-cli.jar`，可在包含该功能的构建中下载 `obsidian-cli`，或自行构建。CLI 放在 mods/plugins 目录之外。

### 方式一：GitHub Release（推荐，正式发布）

打 tag 后自动生成，永久保存：

- 打开 <https://github.com/shrimp-211/obsidian-backup/releases>
- 下载对应加载器的 jar（如 `obsidian-backup-fabric-1.21.1.jar`）

### 方式二：GitHub Actions Artifacts（日常构建）

主分支或开发分支推送，以及面向这些分支的 PR 构建成功后，在 Actions 中查看产物。

- 打开 <https://github.com/shrimp-211/obsidian-backup/actions>
- 点击最新一次成功的 run
- 底部 **Artifacts** 区下载（如 `obsidian-backup-fabric-1.21.1`）

### 方式三：自行构建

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

---

## 本地备份

1. 将对应版本的 mod 放到 `mods/`，或把 Bukkit/Paper 插件放到 `plugins/`。只安装一个加载器版本。Fabric 需要 Fabric API，NeoForge 需要匹配的 Kotlin 运行库（如 Kotlin for Forge 的 NeoForge 版）。纯本地备份无需 CLI、Sidecar 或开放端口。
2. 启动游戏服，用 OP 或控制台执行 `/obsidian backup --tag before-update`，完成后执行 `/obsidian list` 和 `/obsidian verify`。
3. 默认每 30 分钟自动保存世界并在后台备份，保留最近 10 份自动快照。**升级后原本未生效的定时选项会生效**。按需在启动前创建 UTF-8 配置文件，重启生效。

Fabric / Forge / NeoForge 使用 `config/obsidian.properties`，Bukkit/Paper 使用 `plugins/ObsidianBackup/config.properties`。同名 JVM 参数 `-Dobsidian.*` 优先。可从[配置模板](examples/obsidian.properties)开始，按需设置排除列表。

```properties
obsidian.engine=embedded
obsidian.auto_backup_minutes=30
obsidian.auto_backup_keep=10
obsidian.storage_root=.
obsidian.exclude=crash-reports,backups,private,server.properties
```

- 间隔设为 `0` 关闭定时。保留数设为 `0` 关闭自动清理。自动清理只处理自动创建的快照，保留手动和旧版快照。手动标签写成 `auto` 也不会被当作自动快照。
- 扫描根目录为服务端目录，Bukkit 为世界容器目录。默认在该目录的 `.obsidian/` 保存对象、清单、签名和密钥。可将 `storage_root` 改为另一块磁盘上的目录，例如 `/mnt/backup/mc`，仓库就位于 `/mnt/backup/mc/.obsidian/`。CLI 和 SSH 命令的存储根目录均填 **.obsidian 的父目录**。更改路径不会迁移旧仓库。
- 默认跳过根目录的日志、缓存、libraries、.git，跳过各层 .obsidian、session.lock 和符号链接。`exclude` 为逗号分隔的相对文件名或目录路径，使用 `/`，不支持通配符。示例额外排除了可能含 RCON 密码的 server.properties，按实际需要调整。Windows 路径可写为 `D:/mc-backups`。
- 快照记录完整的文件清单，增量和 `--full` 都会扫描文件并复用相同 SHA-256 数据块，不需要逐个回放旧快照。不要只复制清单。数据块未加密，请限制仓库访问权限。
- 保存世界在主线程完成，扫描和分块在后台进行。在线期间仍可能有写入，无法保证插件数据库和多文件的同一时刻一致性。大版本更新前建议停服后执行离线备份并试恢复。

### 内置引擎常用指令

```text
/obsidian backup
/obsidian backup --tag BeforeUpdate
/obsidian backup --cancel
/obsidian list
/obsidian status
/obsidian verify
/obsidian restore snap_1797720893589
```

`list` 显示最近 10 个快照。请换成实际 ID。游戏内 `restore` **只导出到 .obsidian/restores/ 下的新目录**，检查后停服替换，避免覆盖在线世界。单文件恢复可使用下面的 CLI。内置引擎不支持单区块回滚。不同加载器的扩展指令有差异。

## 公网游戏服 → 无公网 IP 的备份机

备份机只需要出站访问游戏服的 SSH 端口。两端安装 Java 21 和相同版本的 `obsidian-cli.jar`（示例放在 `/opt/obsidian/`），备份机安装 OpenSSH 客户端。游戏服必须有可用的 SSH 服务和配置公钥的权限。仅开放 Minecraft 游戏端口无法使用此方式。

```text
游戏服 A（公网）     本地快照，SSH 按需启动只读 serve
                      ↑  B 发起 SSH 连接
                      ↓  签名清单和缺失的数据块
备份机 B（内网）     独立的历史快照和对象库，无需 Minecraft
```

### 1. 在 B 创建专用密钥

```bash
ssh-keygen -t ed25519 -f ~/.ssh/obsidian_pull
cat ~/.ssh/obsidian_pull.pub
```

将公钥交给 A 的管理员。定时任务采用非交互认证，需能访问已解锁的密钥或专用受限密钥。

### 2. 在 A 限制公钥只能读取备份

先完成一次游戏内备份。假设服务端用户为 `minecraft`、存储根为 `/srv/minecraft`。将以下内容作为**一整行**加到该用户的 `~/.ssh/authorized_keys`，将末尾示例公钥替换为 B 生成的完整公钥。确保该用户能读取仓库，CLI 由管理员维护。不要给这把密钥额外的 shell 登录权限。

```text
restrict,command="/usr/bin/java -jar /opt/obsidian/obsidian-cli.jar serve /srv/minecraft" ssh-ed25519 AAAA... obsidian-pull
```

`serve` 只通过 SSH 标准输入输出传输，不启动常驻监听。接收方只能选择已签名的快照以及其中引用的数据块。签名私钥留在 A。限制此专用公钥非常重要，持有者可以读取快照中的全部内容。

### 3. 在 B 配置和测试

将以下内容加入 `~/.ssh/config`，替换域名、端口和用户。

```sshconfig
Host mc-source
    HostName mc.example.org
    Port 22
    User minecraft
    IdentityFile ~/.ssh/obsidian_pull
    IdentitiesOnly yes
```

首次从可信渠道核对 A 的 SSH 主机指纹，例如在 A 控制台运行 `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`。在 B 运行 `ssh -T mc-source < /dev/null`，核对后接受主机密钥。此命令没有发送备份协议，随后退出或报读流结束属正常。CLI 始终严格检查 known_hosts，首次拉取后还会固定快照签名公钥。每个源使用独立的目标目录。

```bash
java -jar /opt/obsidian/obsidian-cli.jar pull /data/mc mc-source latest
java -jar /opt/obsidian/obsidian-cli.jar list /data/mc
java -jar /opt/obsidian/obsidian-cli.jar verify /data/mc
```

- `latest` 为默认值，也可用 `all` 补齐 A 仍保留的全部快照，或给出单个 `snap_...`。每次会传清单并检查本地块，缺失或损坏的块才重新传输。单份清单最大 128 MiB。中断后重跑相同命令即可复用已验证的数据块。
- A 清理历史不会删除 B 的快照。B 默认不清理。可在 B 执行 `java -jar /opt/obsidian/obsidian-cli.jar pin /data/mc snap_1797720893589 30`，保护指定快照 30 天，保护标记只在本机生效。确认保留策略后可在 B 单独执行 `java -jar /opt/obsidian/obsidian-cli.jar prune /data/mc 90`，该操作将删除最近 90 份之外未固定的快照，**包括手动快照**，并回收无引用数据块。不要在拉取期间并发清理。
- B 的 Linux 定时任务示例（使用已配置 SSH 的同一用户运行 `crontab -e`）。每 10 分钟拉取最新快照，每天补拉一次。所有失败返回非零退出码，请监控日志、磁盘空间、最新快照时间和退出状态。备份机离线时间超过源端保留窗口时，已清理的快照无法补拉。

```cron
*/10 * * * * /usr/bin/java -jar /opt/obsidian/obsidian-cli.jar pull /data/mc mc-source latest
17 3 * * * /usr/bin/java -jar /opt/obsidian/obsidian-cli.jar pull /data/mc mc-source all
```

### Linux 备份机可选用 systemd 用户定时器

如果使用 systemd，可选择[定时器模板](examples/systemd/)代替上面的 cron。默认每 10 分钟拉取最新快照。先用备份账户在 B 手动测试 `pull`，确认该账户能写入目标目录。若目录、SSH 别名或 Java 路径与示例不同，先修改 service 文件的 `ExecStart`。需要补齐历史时，把最后的 `latest` 改为 `all`。

在项目或解压目录下执行以下命令，已存在同名服务时请先检查原配置。

```bash
mkdir -p ~/.config/systemd/user
cp examples/systemd/obsidian-pull.* ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable --now obsidian-pull.timer
systemctl --user start obsidian-pull.service
journalctl --user -u obsidian-pull.service -n 20
```

用户服务需要活跃的用户管理器。无人登录的长期备份机请由管理员为该账户启用 linger，或选用 cron。停止定时拉取用 `systemctl --user disable --now obsidian-pull.timer`，已保存的数据会保留。

### 离线备份和灾难恢复

```bash
# 在 A 停服后执行，读取服务端 config/obsidian.properties
java -jar obsidian-cli.jar backup /srv/minecraft before-upgrade

# 在 A 或 B 上执行，示例使用 B，恢复到尚不存在的目录
java -jar obsidian-cli.jar list /data/mc
java -jar obsidian-cli.jar verify /data/mc
java -jar obsidian-cli.jar restore /data/mc latest /data/recovered
java -jar obsidian-cli.jar restore /data/mc snap_1797720893589 /data/one-file world/level.dat
```

用文件内容检查恢复结果，停服、另存原世界后再替换。不要直接合并到损坏的旧世界。请另行保管排除的配置、外部数据库和必要的权限信息。缺签名、块损坏或目录已存在时恢复失败，未完成的临时目录在报错中给出。B 的副本只需公钥即可恢复；如 A 丢失，请把恢复结果作为新服务端、使用新的仓库开始备份，并保留旧副本。

## 可选 Sidecar 模式

可选的 [Rust 守护进程](https://github.com/shrimp-211/obsidian-backup_server) 固定在 `server/` 子模块。四种加载器共享同一个 UTF-8 客户端。MCDR 继续使用 Sidecar。本地定时、Java CLI 和 SSH 拉取使用内置引擎，无需初始化子模块。

两种引擎的密钥编码、快照和同步协议不同。当前 Rust 版本按文件路径查找最新块，恢复旧快照时可能得到较新内容。生产服需要历史回滚时建议保留 Java 引擎。详见 [Sidecar 部署、密钥隔离和恢复限制](examples/sidecar/README.md)。

## 📖 文档

- [TECHNICAL_SUMMARY.md](TECHNICAL_SUMMARY.md) — 技术实现总结
- [mainidea.md](mainidea.md) — 原始需求与设计文档
- [mcdr/README.md](mcdr/README.md) — MCDR 插件使用说明
- [obsidian-backup_server](https://github.com/shrimp-211/obsidian-backup_server) — Rust 备份引擎仓库

## 🤝 贡献

欢迎提交 Issue 与 Pull Request，请阅读 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 📄 许可证

[Mozilla Public License 2.0](LICENSE) (MPL-2.0)
