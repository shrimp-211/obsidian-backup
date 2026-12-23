# Obsidian Backup

给 Minecraft Java 版服务器备份存档。默认每 **30 分钟**备份一次，保留最近 **10 份自动备份**。手动备份会一直保留，除非你主动清理。

- **只想在本机备份** → 按下面三步操作，无需额外进程或开放端口。
- **想把备份放到另一台机器** → 先完成本地备份，再按 [异地备份教程](examples/ssh.md) 设置。备份机可以没有公网 IP。
- **想找回旧存档** → 直接看 [恢复存档](#恢复存档)。

## 第一步　选对文件

先看服务器启动日志，确认 **Minecraft 版本** 和 **服务端类型**。例如，运行 Paper 1.21.1 就选 `obsidian-backup-bukkit-1.21.1`，运行 Fabric 1.21.1 就选 `obsidian-backup-fabric-1.21.1`。

从 [Releases](https://github.com/shrimp-211/obsidian-backup/releases) 下载，也可以登录 GitHub 后打开 [Actions](https://github.com/shrimp-211/obsidian-backup/actions/workflows/build.yml)，点击对应版本的绿色成功记录，在页面底部 **Artifacts** 下载。下载的是 ZIP 时请先解压。

| 服务端 | 文件名中应包含 | 放入游戏服目录 | 还需要 |
| --- | --- | --- | --- |
| Paper / Bukkit | `-bukkit-` | `plugins/` | 无 |
| Fabric | `-fabric-` | `mods/` | 对应版本的 Fabric API |
| Forge | `-forge-` | `mods/` | 对应版本的 Forge |
| NeoForge | `-neoforge-` | `mods/` | 对应的 Kotlin 运行库，如 Kotlin for Forge 的 NeoForge 版 |

**停服后只放一个对应的 JAR**，升级时移走旧版。不要安装 `-sources.jar` 或 `obsidian-cli.jar`。玩家客户端无需安装。可在下方查看 [支持的版本](#支持的版本)。

## 第二步　做一次备份

启动服务器，用 OP 账号在游戏聊天框逐条输入。第一条显示备份完成后，再执行后两条。**服务端控制台输入时去掉开头的 `/`。**

```text
/ob backup
/ob list
/ob verify
```

1. `backup` 保存世界并创建一份备份。完成后会显示一个以 `snap_` 开头的编号，叫做**快照 ID**。
2. `list` 显示最近 10 份备份。找到刚才的 ID，核对时间。
3. `verify` 检查备份文件。确认损坏数为 0。若有报错，请先保留现有存档和备份，暂时不要清理或覆盖。

## 第三步　找到备份

默认保存在游戏服目录的 **`.obsidian/`** 中。Paper / Bukkit 使用世界所在的根目录。Linux 下可用 `ls -a` 显示隐藏目录。

一份快照记录当时的文件和内容，没变的数据会被多份快照共用。**搬家时请复制整个 `.obsidian/` 目录**，单独复制 `snapshots/` 无法恢复。仓库包含密钥和未加密的存档，请限制访问。

到这里本地自动备份已经启用。要防止整块硬盘损坏，请再保留一份 [异地副本](examples/ssh.md)。

## 常用命令

主命令是 `/obackup`，简写为 `/ob`。例如 `/obackup backup` 和 `/ob backup` 执行相同操作。升级后请把旧脚本中的 `/obsidian` 改为 `/obackup`。原来的权限节点、配置文件和备份目录保持不变。

| 输入 | 用途 |
| --- | --- |
| `/ob` 或 `/ob help` | 查看帮助，不会创建备份 |
| `/ob backup` | 立即备份 |
| `/ob backup --tag before-update` | 备份并加上便于查找的标签 |
| `/ob status` | 查看是否正在备份 |
| `/ob backup --cancel` | 请求取消当前备份 |
| `/ob list` | 查看最近的快照 ID、时间和标签 |
| `/ob verify` | 检查备份完整性 |
| `/ob restore snap_1797720893589` | 导出指定备份。请换成自己的 ID |
| `/ob top` | 查看占用空间较大的文件 |
| `/ob forecast` | 估算存储空间还能用多久 |

以上按默认内置引擎说明。若 `/ob` 被其他插件占用，请用完整命令 `/obackup`。若看不到命令，先用控制台执行 `obackup help`，再检查 OP 权限、插件版本和启动日志。MCDR 用户请查看 [双叹号命令](mcdr/README.md)。

## 恢复存档

**游戏内恢复先把文件导出到新目录。只有停服替换后，玩家才会看到旧存档。**

1. 输入 `/ob list`，根据时间或标签选好备份。输入 `/ob verify` 确认备份可用。
2. 假设编号是 `snap_1797720893589`，输入 `/ob restore snap_1797720893589`。请使用自己的完整编号。
3. 打开命令返回的目录，通常位于 `.obsidian/restores/`。检查里面的世界目录和 `level.dat`，确认恢复的是你想要的版本。
4. **停服**，把当前世界目录移到安全位置留底。将导出的对应世界目录复制回原位置，再开服检查。需要一起回滚下界和末地时，请同时核对对应目录。

服已无法启动、只需恢复单个文件，或要从备份机取回存档时，请看 [离线恢复](examples/ssh.md#离线恢复)。内置引擎不支持单区块回滚。

## 修改时间和保存位置

默认设置能直接使用。需要调整时，复制 [配置模板](examples/obsidian.properties) 到下表位置，已有文件直接编辑。用 UTF-8 保存，重启游戏服生效。

| 服务端 | 配置文件 |
| --- | --- |
| Fabric / Forge / NeoForge | `config/obsidian.properties` |
| Paper / Bukkit | `plugins/ObsidianBackup/config.properties` |

例如，每小时备份一次，保留最近 24 份自动备份，放在另一块磁盘上。

```properties
obsidian.engine=embedded
obsidian.auto_backup_minutes=60
obsidian.auto_backup_keep=24
obsidian.storage_root=/mnt/backup/mc
obsidian.exclude=crash-reports,backups,private,server.properties
```

- `auto_backup_minutes=0` 关闭定时备份。`auto_backup_keep=0` 关闭自动清理。自动清理不会删除手动快照。
- `storage_root=.` 使用默认位置。示例会写到 `/mnt/backup/mc/.obsidian/`，Windows 可用 `D:/mc-backups`。游戏服账号要有读写权限。改路径不会迁移已有备份。
- `exclude` 填要跳过的相对路径，用英文逗号隔开，不支持通配符。示例排除了可能含密码的 `server.properties`，需要另行保管。默认跳过日志、缓存、依赖库、`.git`、`.obsidian`、`session.lock` 和符号链接。
- 在线备份会先保存世界，其他插件仍可能同时写入文件。大版本升级前建议停服后再做一次 [离线备份](examples/ssh.md#离线备份)，外部数据库需要单独备份。

## 支持的版本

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

## 其他用法

- [异地拉取、定时任务和离线恢复](examples/ssh.md)
- [自行构建和新增版本](CONTRIBUTING.md)
- [Rust Sidecar 安装与限制](examples/sidecar/README.md) 和 [MCDR 插件](mcdr/README.md)

**需要恢复历史版本时，请使用默认 Java 引擎。** 当前可选 Rust Sidecar 在同一文件备份两次后，恢复第一份可能取到第二份内容。两种引擎的快照与密钥格式不同，不能混用。

[更新日志](CHANGELOG.md) · [反馈问题](https://github.com/shrimp-211/obsidian-backup/issues) · [MPL-2.0 许可证](LICENSE)
