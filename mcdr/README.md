# Obsidian Backup · MCDReforged 插件

MCDR 使用 `!!obackup`，简写为 `!!ob`。如果你装的是 Fabric、Forge、NeoForge 或 Paper 插件，请使用 [游戏内命令 `/ob`](../README.md)。

**先了解恢复限制。** MCDR 需要 Rust Sidecar。当前版本恢复旧快照时可能取到较新的文件。如果你需要可靠的历史回滚，建议使用 Java 内置引擎。

## 第一次使用

1. 按 [Sidecar 部署说明](../examples/sidecar/README.md) 启动守护进程。记下套接字路径和随机令牌。
2. 把本仓库的整个 `mcdr/` 目录复制到 MCDR 的 `plugins/` 下。确认 `plugins/mcdr/mcdreforged.plugin.json` 和 `plugins/mcdr/mcdr_backup/__init__.py` 同时存在。如果使用打包好的 `.mcdr` 文件，直接放进 `plugins/`，两种方式选一种。
3. 将下方配置保存到 MCDR 的 `config/mcdr_backup/config.json`。把 `sidecar_token` 换成与守护进程一致的随机值。若两个程序的工作目录不同，请用绝对路径填写 `sidecar_socket`。
4. 重启 MCDR 或运行 `!!MCDR reload plugin mcdr_backup`。
5. 输入 `!!ob` 查看帮助，再用 `!!ob status` 测试连接。确认成功后执行 `!!ob backup`，保存返回的快照 ID。

## 配置（config.json）

```json
{
    "sidecar_socket": ".obsidian/ipc/obsidian.sock",
    "sidecar_token": "REPLACE_WITH_RANDOM_TOKEN",
    "request_timeout_seconds": 60,
    "auto_backup_enabled": true,
    "auto_backup_interval_minutes": 30,
    "auto_backup_tag_prefix": "auto",
    "auto_backup_keep": 10,
    "notify_ops_only": false
}
```

- `auto_backup_*`：定时自动备份与保留策略（保留最近 N 个自动备份）。
- 保留超出的候选快照会打印到日志；Sidecar 无远程 GC 时请人工清理。

## 命令速查

完整写法 `!!obackup backup` 和简写 `!!ob backup` 执行同一操作。旧版的 `!!backup`、`!!status` 等仍可继续使用。

| 指令 | 说明 |
|------|------|
| `!!ob backup [--tag <t>\|--full\|--cancel]` | 手动备份 / 全量 / 取消 |
| `!!ob help` | 帮助 |
| `!!ob status` | 查看备份状态 |
| `!!ob restore <id> [--file <p>\|--chunk <c>]` | 恢复快照（文件 / 区块 / 全量） |
| `!!ob verify [repair]` | 检查完整性，repair 请求修复 |
| `!!ob top [limit]` | 存储热力图 |
| `!!ob diff <a> <b>` | 快照差异 |
| `!!ob forecast` | 容量预测 |
| `!!ob pin <id> --days <n>` | 按天保护快照 |
| `!!ob clone <id> <name>` | 世界克隆 |
| `!!ob rollback --duration <d>` | 近线回滚 |
| `!!ob snapshot export\|import <p>` | 归档导出 / 导入 |
| `!!ob remote-sync push\|pull <id> \| serve` | 远程同步（有公网 IP 一方 serve） |

所有破坏性操作（备份 / 恢复 / 回滚 / 克隆 / 同步）需要 OP 权限（`has_permission(2)`）。
