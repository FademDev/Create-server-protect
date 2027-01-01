package dev.fadem.createserverprotect.mixin;

import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.AsyncLogQueue;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

/**
 * Logs item enchantments performed at an enchanting table (who, what item, which enchantments).
 */
@Mixin(EnchantmentMenu.class)
public abstract class EnchantmentMenuMixin {

    @Shadow
    @Final
    private Container enchantSlots;

    @Shadow
    @Final
    private ContainerLevelAccess access;

    @Unique
    private static final ThreadLocal<ItemStack> CSP_BEFORE_ENCHANT = new ThreadLocal<>();

    @Inject(method = "clickMenuButton", at = @At("HEAD"), require = 0)
    private void csp$beforeEnchant(Player player, int id, CallbackInfoReturnable<Boolean> cir) {
        if (player.level().isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) {
            CSP_BEFORE_ENCHANT.remove();
            return;
        }
        ItemStack stack = this.enchantSlots.getItem(0);
        CSP_BEFORE_ENCHANT.set(stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
    }

    @Inject(method = "clickMenuButton", at = @At("RETURN"), require = 0)
    private void csp$afterEnchant(Player player, int id, CallbackInfoReturnable<Boolean> cir) {
        ItemStack before = CSP_BEFORE_ENCHANT.get();
        CSP_BEFORE_ENCHANT.remove();
        if (before == null || before.isEmpty() || !Boolean.TRUE.equals(cir.getReturnValue())) return;
        if (player.level().isClientSide() || !ProtectConfig.LOG_BLOCKS.get()) return;
        AsyncLogQueue queue = CreateServerProtect.getQueue();
        if (queue == null) return;

        ItemStack after = this.enchantSlots.getItem(0);
        if (after.isEmpty()) return;

        ItemEnchantments enchs = after.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        List<String> enchNames = new ArrayList<>();
        for (Holder<Enchantment> holder : enchs.keySet()) {
            int lvl = enchs.getLevel(holder);
            String key = holder.unwrapKey().map(k -> k.location().getPath()).orElse("unknown");
            enchNames.add(key + " " + lvl);
        }
        String enchSummary = enchNames.isEmpty() ? "enchanted" : "enchant:" + String.join(",", enchNames);
        String itemId = BuiltInRegistries.ITEM.getKey(after.getItem()).toString();
        long now = System.currentTimeMillis();

        this.access.execute((level, pos) -> {
            if (level.isClientSide()) return;
            SublevelTracker.SublevelContext ctx = SublevelTracker.resolveSublevelContext(level, pos);
            int wx = ctx != null ? ctx.worldX() : pos.getX();
            int wy = ctx != null ? ctx.worldY() : pos.getY();
            int wz = ctx != null ? ctx.worldZ() : pos.getZ();
            String subId = ctx != null ? ctx.sublevelId() : null;
            Integer lx = ctx != null ? ctx.localX() : null;
            Integer ly = ctx != null ? ctx.localY() : null;
            Integer lz = ctx != null ? ctx.localZ() : null;
            String dim = level.dimension().location().toString();
            BlockState state = level.getBlockState(pos);
            String stateStr = BlockStateCodec.serialize(state);

            queue.enqueueItem(new ItemLogRecord(
                    now, dim, wx, wy, wz, subId, lx, ly, lz,
                    player.getUUID().toString(), player.getName().getString(),
                    ItemAction.PUT, itemId, after.getCount(), enchSummary
            ));
            queue.enqueueBlock(new BlockLogRecord(
                    now, dim, wx, wy, wz, subId, lx, ly, lz,
                    player.getUUID().toString(), player.getName().getString(),
                    BlockAction.INTERACT, stateStr, stateStr, false,
                    null, enchSummary
            ));
        });
    }
}
