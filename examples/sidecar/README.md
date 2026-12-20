# 接入 Rust Sidecar

默认本地备份与 SSH 拉取使用 Java 内置引擎。需要独立守护进程、MCDR 或 Rust 端的同步协议时，可选用这里的 Sidecar。游戏服仍须安装对应版本的模组或插件。

## 两种引擎的边界

| 项目 | Java 内置 | Rust Sidecar |
| --- | --- | --- |
| 数据 | `.obsidian/snapshots` 和 `.obsidian/objects` | `.obsidian/store` 和 `.obsidian/rocksdb` |
| 签名密钥 | PKCS#8 私钥及 X.509 公钥 | 原始 32 字节密钥 |
| 远程备份 | Java CLI 通过 SSH 从游戏服拉取 | 两端均运行 Sidecar，另行配置其远程同步 |
| 恢复 | 从指定清单读取并校验数据块 | 当前 Rust 版本会按文件路径查询当前块索引 |

**两种格式不能互读。** 切换引擎前保留旧仓库、密钥和对应的恢复工具。旧版 Rust 和 Java 默认私钥路径相同。下方示例为新 Rust 仓库指定独立的 `.obsidian/keys/sidecar/sign.key`。已有 Rust 仓库应继续使用原来的私钥路径，切换到 Java 时把 `obsidian.storage_root` 指向独立目录。不要删除、覆盖或转换已有密钥。

当前固定的 Rust 版本在恢复时使用按路径索引的块，多个历史快照中同名文件的内容可能来自较新的备份。**需要按时间点回滚的生产服请继续使用 Java 内置引擎。** 单次备份恢复成功不能证明历史回滚正确。Rust 模板关闭了自动替换世界和远程监听。

## 在 Linux 上部署新仓库

1. 从 Java 仓库根目录检出固定版本的子模块，在游戏目录之外构建。需要 Rust stable、C/C++ 编译器和 libclang。使用发布构建，首次编译 RocksDB 可能较慢。

   ```bash
   git submodule update --init -- server
   cargo build --locked --release --manifest-path server/sidecar/Cargo.toml --bin obsidian-sidecar
   ```

2. 用游戏服用户创建权限为 700 的 `.obsidian/config` 目录，把本目录的 `obsidian.yml` 复制到游戏服的 `.obsidian/config/obsidian.yml`。用 `openssl rand -hex 32` 生成随机令牌，替换模板中的 `REPLACE_WITH_RANDOM_TOKEN`。把相同令牌填入下面的游戏配置。两个配置文件都限制为仅服务用户可读写。

   Fabric、Forge、NeoForge 使用 `config/obsidian.properties`，Paper 使用 `plugins/ObsidianBackup/config.properties`。在已有文件中更新对应项。

   ```properties
   obsidian.engine=sidecar
   obsidian.socket=.obsidian/ipc/obsidian.sock
   obsidian.token=REPLACE_WITH_RANDOM_TOKEN
   obsidian.connect_timeout=5000
   obsidian.request_timeout=1800000
   ```

3. 先以相同用户运行 Sidecar。把示例路径换为实际路径。在游戏目录中通过 **绝对路径** 指定 `--server-root`。此版本使用相对路径时可能跳过尚不存在的沙箱文件。不要使用默认令牌或向公网暴露本地套接字。

   ```bash
   cd /srv/minecraft
   umask 077
   /opt/obsidian-backup/server/sidecar/target/release/obsidian-sidecar \
     --server-root "$(pwd -P)" --config .obsidian/config/obsidian.yml \
     --socket .obsidian/ipc/obsidian.sock
   ```

4. 启动测试服，执行 `/obsidian status` 和 `/obsidian backup`。用独立的测试世界验证恢复，逐文件检查 `.obsidian/sandbox/restore_*`。发生超时先查看服务日志。客户端断线后会重连，未自动重发先前的命令。

## 可重复的联调测试

在源码根目录运行以下命令。测试在临时目录启动真实进程，检查错误令牌、状态、中文标签、两套签名密钥隔离和单次沙箱恢复。无需游戏服务器。

```bash
export OBSIDIAN_SIDECAR_BIN="$PWD/server/sidecar/target/release/obsidian-sidecar"
./gradlew :common:test --configure-on-demand --rerun-tasks
```

未设置该变量时只跳过真实进程测试，仍运行本地套接字、超时和旧密钥保护测试。
