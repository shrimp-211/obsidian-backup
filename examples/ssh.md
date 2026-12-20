# 异地备份和离线恢复

如果只想把备份放在本机，请先看 [本地备份三步教程](../README.md)。已经有备份，想取回文件时可直接跳到 [离线恢复](#离线恢复)。

## 准备两台机器

| 机器 | 做什么 | 本文示例 |
| --- | --- | --- |
| A · 有公网 IP 的游戏服 | 用 `/ob backup` 创建备份，允许 B 通过 SSH 只读拉取 | 游戏服和存储根目录均为 `/srv/minecraft` |
| B · 没有公网 IP 的备份机 | 主动连接 A，保留独立副本 | 备份放到 `/data/mc` |

以下命令按 Linux 编写。请把路径、账号和主机名换成自己的。**存储根目录填 `.obsidian` 的上一级**，例如 A 的备份在 `/mnt/backup/mc/.obsidian/`，下面 `serve` 后就填 `/mnt/backup/mc`。

备份机只需要出站访问游戏服的 SSH 端口。两端安装 Java 21 和相同版本的 `obsidian-cli.jar`（示例放在 `/opt/obsidian/`），备份机安装 OpenSSH 客户端。游戏服必须有可用的 SSH 服务和配置公钥的权限。仅开放 Minecraft 游戏端口无法使用此方式。

```text
游戏服 A（公网）     本地快照，SSH 按需启动只读 serve
                      ↑  B 发起 SSH 连接
                      ↓  签名清单和缺失的数据块
备份机 B（内网）     独立的历史快照和对象库，无需 Minecraft
```

## 1. 在 B 创建专用密钥

```bash
ssh-keygen -t ed25519 -f ~/.ssh/obsidian_pull
cat ~/.ssh/obsidian_pull.pub
```

将公钥交给 A 的管理员。定时任务采用非交互认证，需能访问已解锁的密钥或专用受限密钥。

## 2. 在 A 限制公钥只能读取备份

先在 A 上执行 `/ob backup`，等备份完成。假设服务端用户为 `minecraft`、存储根为 `/srv/minecraft`。将以下内容作为**一整行**加到该用户的 `~/.ssh/authorized_keys`，将末尾示例公钥替换为 B 生成的完整公钥。确保该用户能读取仓库，CLI 由管理员维护。不要给这把密钥额外的 shell 登录权限。

```text
restrict,command="/usr/bin/java -jar /opt/obsidian/obsidian-cli.jar serve /srv/minecraft" ssh-ed25519 AAAA... obsidian-pull
```

`serve` 只通过 SSH 标准输入输出传输，不启动常驻监听。接收方只能选择已签名的快照以及其中引用的数据块。签名私钥留在 A。限制此专用公钥非常重要，持有者可以读取快照中的全部内容。

## 3. 在 B 配置和测试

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

看到 `list` 列出刚创建的 ID，且 `verify` 显示 `corrupted=0`，表示 B 已保存可校验的副本。

- `latest` 为默认值，也可用 `all` 补齐 A 仍保留的全部快照，或给出单个 `snap_...`。每次会传清单并检查本地块，缺失或损坏的块才重新传输。单份清单最大 128 MiB。中断后重跑相同命令即可复用已验证的数据块。
- A 清理历史不会删除 B 的快照。B 默认不清理。可在 B 执行 `java -jar /opt/obsidian/obsidian-cli.jar pin /data/mc snap_1797720893589 30`，保护指定快照 30 天，保护标记只在本机生效。确认保留策略后可在 B 单独执行 `java -jar /opt/obsidian/obsidian-cli.jar prune /data/mc 90`，该操作将删除最近 90 份之外未固定的快照，**包括手动快照**，并回收无引用数据块。不要在拉取期间并发清理。

## 4. 在 B 自动拉取

以下两种方式选一种即可。

### 方式一　cron

B 的 Linux 定时任务示例（使用已配置 SSH 的同一用户运行 `crontab -e`）。每 10 分钟拉取最新快照，每天补拉一次。所有失败返回非零退出码，请监控日志、磁盘空间、最新快照时间和退出状态。备份机离线时间超过源端保留窗口时，已清理的快照无法补拉。

```cron
*/10 * * * * /usr/bin/java -jar /opt/obsidian/obsidian-cli.jar pull /data/mc mc-source latest
17 3 * * * /usr/bin/java -jar /opt/obsidian/obsidian-cli.jar pull /data/mc mc-source all
```

### 方式二　systemd 用户定时器

如果使用 systemd，可选择[定时器模板](systemd/)代替上面的 cron。默认每 10 分钟拉取最新快照。先用备份账户在 B 手动测试 `pull`，确认该账户能写入目标目录。若目录、SSH 别名或 Java 路径与示例不同，先修改 service 文件的 `ExecStart`。需要补齐历史时，把最后的 `latest` 改为 `all`。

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

## 离线备份

只在 A 停服后执行。以下命令假设 CLI 放在 `/opt/obsidian/`。离线备份读取 `config/obsidian.properties`，Paper 用户应特别核对存储位置与排除规则。

```bash
java -jar /opt/obsidian/obsidian-cli.jar backup /srv/minecraft before-upgrade
```

## 离线恢复

在 A 或 B 上执行。示例使用 B 的 `/data/mc`，从 A 恢复时换成 A 的存储根目录。输出目录必须尚不存在。先核对快照 ID 和校验结果，再从下面两条 `restore` 命令中选择一条。

```bash
java -jar /opt/obsidian/obsidian-cli.jar list /data/mc
java -jar /opt/obsidian/obsidian-cli.jar verify /data/mc
# 导出最新备份的全部文件
java -jar /opt/obsidian/obsidian-cli.jar restore /data/mc latest /data/recovered
# 从指定快照取回单个文件，请换成实际 ID
java -jar /opt/obsidian/obsidian-cli.jar restore /data/mc snap_1797720893589 /data/one-file world/level.dat
```

用文件内容检查恢复结果，停服、另存原世界后再替换。不要直接合并到损坏的旧世界。请另行保管排除的配置、外部数据库和必要的权限信息。缺签名、块损坏或目录已存在时恢复失败，未完成的临时目录在报错中给出。B 的副本只需公钥即可恢复；如 A 丢失，请把恢复结果作为新服务端、使用新的仓库开始备份，并保留旧副本。
