package com.obsidian.backup

import com.obsidian.backup.command.ObsidianCommandRoot
import com.obsidian.backup.common.BackupScheduler
import com.obsidian.backup.common.ObsidianConfig
import com.obsidian.backup.common.EmbeddedBackupEngine
import com.obsidian.backup.hook.BackupHooks
import com.obsidian.backup.common.IpcClient
import com.obsidian.backup.ui.BossBarIndicator
import com.obsidian.backup.ui.ChatRenderer
import com.mojang.logging.LogUtils
import net.neoforged.api.distmarker.Dist
import net.neoforged.bus.api.IEventBus
import net.neoforged.fml.ModContainer
import net.neoforged.fml.common.Mod
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent
import net.neoforged.fml.event.lifecycle.FMLDedicatedServerSetupEvent
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.RegisterCommandsEvent
import net.neoforged.neoforge.event.server.ServerStartedEvent
import net.neoforged.neoforge.event.server.ServerStoppedEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import org.slf4j.Logger

@Mod(ObsidianBackupMod.MOD_ID)
class ObsidianBackupMod(
    private val modEventBus: IEventBus,
    private val modContainer: ModContainer
) {
    companion object {
        const val MOD_ID = "obsidian_backup"
        val LOGGER: Logger = LogUtils.getLogger()

        lateinit var instance: ObsidianBackupMod
            private set

    }

    val config: ObsidianConfig = ObsidianConfig.load()
    val ipcClient = IpcClient(config.sidecarSocketPath(), config.authToken(), object : IpcClient.Logger {
        override fun info(msg: String, vararg args: Any?) { LOGGER.info(msg, *args) }
        override fun warn(msg: String, vararg args: Any?) { LOGGER.warn(msg, *args) }
        override fun error(msg: String, vararg args: Any?) { LOGGER.error(msg, *args) }
    }, config.connectTimeoutMs(), config.requestTimeoutMs())
    var embeddedEngine: EmbeddedBackupEngine? = null
    private var scheduler: BackupScheduler? = null
    val chatRenderer: ChatRenderer = ChatRenderer()
    val bossBarIndicator: BossBarIndicator = BossBarIndicator()
    val hooks: BackupHooks = BackupHooks()

    init {
        instance = this
        modEventBus.addListener(this::commonSetup)
        modEventBus.addListener(this::serverSetup)
    }

    private fun commonSetup(event: FMLCommonSetupEvent) {
        LOGGER.info("[Obsidian Backup] Initializing Sidecar Bridge on UDS: {}", config.sidecarSocketPath())
    }

    private fun serverSetup(event: FMLDedicatedServerSetupEvent) {
        // Register forge-level event listeners
        val forgeBus = NeoForge.EVENT_BUS
        forgeBus.addListener(this::onRegisterCommands)
        forgeBus.addListener(this::onServerStarted)
        forgeBus.addListener(this::onServerStopping)
        forgeBus.addListener(this::onServerStopped)
        forgeBus.addListener(this::onServerTick)
    }

    private fun onRegisterCommands(event: RegisterCommandsEvent) {
        ObsidianCommandRoot.register(event.dispatcher)
        LOGGER.info("[Obsidian Backup] Brigadier command tree registered (/obsidian ...)")
    }

    private fun onServerStarted(event: ServerStartedEvent) {
        if (config.isEmbedded) {
            LOGGER.info("[Obsidian Backup] Embedded engine — no external process")
            val engine = EmbeddedBackupEngine.open(event.server.serverDirectory, config)
            embeddedEngine = engine
            scheduler = BackupScheduler(engine, config, {
                event.server.saveEverything(true, true, true)
            }, { LOGGER.info(it) })
        } else {
            LOGGER.info("[Obsidian Backup] Connecting to Sidecar daemon...")
            ipcClient.connectAsync()
        }
        hooks.onServerStart(event.server)
    }

    private fun onServerStopping(event: ServerStoppingEvent) {
        LOGGER.info("[Obsidian Backup] Server stopping — draining pending transactions...")
        scheduler?.close()
        scheduler = null
        ipcClient.close()
    }

    private fun onServerStopped(event: ServerStoppedEvent) {
        hooks.onServerStop(event.server)
    }

    private fun onServerTick(event: ServerTickEvent) {
        if (event is ServerTickEvent.Pre) return
        // Process IPC responses on each tick (non-blocking poll)
        scheduler?.tick()
        ipcClient.pollResponses()
    }
}
