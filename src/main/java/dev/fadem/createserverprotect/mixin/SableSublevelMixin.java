package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/**
 * Server-side Mixin scaffold for Sable / Create: Aeronautics sub-levels.
 * Safely gated by {@link ProtectMixinPlugin} until exact Sable 2.0.x method
 * signatures are pinned from {@code sable-neoforge-1.21.1-2.0.x.jar} in {@code libs/}.
 *
 * <p>Live coordinate resolution for block/container events already works via
 * reflective {@code SableCompanion.INSTANCE.getContaining(level, pos)} calls inside
 * {@link SublevelTracker#resolveSublevelContext}.</p>
 */
@Pseudo
@Mixin(targets = "dev.ryanhcode.sable.sublevel.ServerSubLevel", remap = false)
public abstract class SableSublevelMixin {

    @Unique
    protected static void csp$onAssembled(
            String sublevelId,
            String dimension,
            String creatorUuid,
            String creatorName,
            double originX, double originY, double originZ
    ) {
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue != null) {
            SublevelTracker.onSublevelAssembled(queue, sublevelId, dimension, creatorUuid, creatorName, originX, originY, originZ);
        }
    }

    @Unique
    protected static void csp$onMoved(
            String sublevelId,
            String dimension,
            double currentX, double currentY, double currentZ
    ) {
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue != null) {
            SublevelTracker.updateCurrentPosition(queue, sublevelId, dimension, currentX, currentY, currentZ, true);
        }
    }

    @Unique
    protected static void csp$onDisassembled(
            String sublevelId,
            String dimension,
            double lastX, double lastY, double lastZ,
            String actorUuid,
            String actorName
    ) {
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue != null) {
            SublevelTracker.onSublevelDisassembled(queue, sublevelId, dimension, lastX, lastY, lastZ, actorUuid, actorName);
        }
    }
}
