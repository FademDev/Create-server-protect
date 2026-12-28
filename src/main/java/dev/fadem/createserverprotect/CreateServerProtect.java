package dev.fadem.createserverprotect;

import dev.fadem.createserverprotect.command.ProtectCommands;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.DatabaseManager;
import dev.fadem.createserverprotect.event.EntityEvents;
import dev.fadem.createserverprotect.event.EnvironmentEvents;
import dev.fadem.createserverprotect.event.ProtectionEvents;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

@Mod(CreateServerProtect.MOD_ID)
public class CreateServerProtect {
    public static final String MOD_ID = "create_server_protect";
    private static final Logger LOGGER = LoggerFactory.getLogger(CreateServerProtect.class);

    private static volatile DatabaseManager database;
    private static volatile AsyncLogQueue queue;

    public CreateServerProtect(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, ProtectConfig.SPEC);

        NeoForge.EVENT_BUS.register(new ProtectionEvents());
        NeoForge.EVENT_BUS.register(new EnvironmentEvents());
        NeoForge.EVENT_BUS.register(new EntityEvents());
        NeoForge.EVENT_BUS.addListener(this::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(this::onServerStarting);
        NeoForge.EVENT_BUS.addListener(this::onServerStopping);

        LOGGER.info("Create Server Protect loaded (server-side only, SQLite backend).");
    }

    public static DatabaseManager getDatabase() {
        return database;
    }

    public static AsyncLogQueue getQueue() {
        return queue;
    }

    private void onRegisterCommands(RegisterCommandsEvent event) {
        ProtectCommands.register(event.getDispatcher());
    }

    private void onServerStarting(ServerStartingEvent event) {
        try {
            Path worldRoot = event.getServer().getWorldPath(LevelResource.ROOT);
            DatabaseManager db = new DatabaseManager(worldRoot);
            db.initialize();
            AsyncLogQueue q = new AsyncLogQueue(db);
            q.setPeriodicHook(() -> SublevelTracker.flushDirtyPositions(q));
            database = db;
            queue = q;
        } catch (Exception e) {
            LOGGER.error("Failed to initialize Create Server Protect SQLite database!", e);
        }
    }

    private void onServerStopping(ServerStoppingEvent event) {
        AsyncLogQueue q = queue;
        DatabaseManager db = database;
        if (q != null) {
            SublevelTracker.flushAllPositionsOnShutdown(q);
            q.close();
        }
        if (db != null) {
            db.close();
        }
        queue = null;
        database = null;
        LOGGER.info("Create Server Protect flushed queues and shut down cleanly.");
    }
}
