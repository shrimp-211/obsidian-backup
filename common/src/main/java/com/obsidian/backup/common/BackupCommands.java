package com.obsidian.backup.common;

import java.util.List;

/** Help for the operations that are available on every Minecraft loader. */
public final class BackupCommands {
    public static final String NAME = "obackup";
    public static final String ALIAS = "ob";

    private BackupCommands() {}

    public static List<String> help(boolean embedded) {
        return List.of(
            "Obsidian Backup  |  /obackup 可简写为 /ob",
            "/ob backup  立即备份，完成后记下快照 ID",
            "/ob backup --tag before-update  给备份加标签",
            "/ob backup --cancel  请求取消正在进行的备份",
            "/ob status  查看备份状态",
            embedded ? "/ob list  查看最近 10 份备份的 ID 和时间" : "Sidecar 模式请使用备份完成时返回的 ID",
            "/ob verify  检查备份是否损坏",
            embedded ? "/ob restore <ID>  导出到新目录，核对后停服替换"
                     : "Sidecar 恢复旧快照可能得到较新文件，请先在测试服核对",
            "/ob top  查看占用空间较大的文件",
            "/ob forecast  估算剩余存储空间"
        );
    }
}
