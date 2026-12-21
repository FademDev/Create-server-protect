package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.integration.CreateMechanismHook;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

/**
 * Server-side Mixin scaffold for Create contraption actors (Drill, Deployer, Harvester).
 * Safely gated by {@link ProtectMixinPlugin} until exact Create 6.0.x MovementContext
 * signatures are pinned from local jars in {@code libs/}.
 */
@Pseudo
@Mixin(targets = {
        "com.simibubi.create.content.kinetics.base.BlockBreakingMovementBehaviour",
        "com.simibubi.create.content.kinetics.deployer.DeployerMovementBehaviour",
        "com.simibubi.create.content.contraptions.actors.harvester.HarvesterMovementBehaviour"
}, remap = false)
public abstract class CreateContraptionMixin {

    @Unique
    protected static void csp$forwardContraptionChange(
            Level level,
            BlockPos pos,
            String mechanismName,
            @Nullable String ownerUuid,
            @Nullable String ownerName,
            BlockState oldState,
            @Nullable BlockState newState,
            boolean isBreak
    ) {
        if (level.isClientSide()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;
        CreateMechanismHook.recordContraptionBlockChange(
                queue, level, pos, mechanismName, ownerUuid, ownerName, oldState, newState, isBreak
        );
    }
}
