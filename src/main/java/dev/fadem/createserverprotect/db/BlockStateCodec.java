package dev.fadem.createserverprotect.db;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Serializes and deserializes full {@link BlockState} (including facing, waterlogged,
 * Create mechanical/pipe properties, etc.) using SNBT via {@link NbtUtils}.
 */
public final class BlockStateCodec {
    private BlockStateCodec() {}

    public static String serialize(BlockState state) {
        CompoundTag tag = NbtUtils.writeBlockState(state);
        return tag.toString();
    }

    public static BlockState deserialize(Level level, @Nullable String serialized) {
        if (serialized == null || serialized.isBlank()) {
            return Blocks.AIR.defaultBlockState();
        }
        String trimmed = serialized.trim();
        if (trimmed.startsWith("{")) {
            try {
                CompoundTag tag = TagParser.parseTag(trimmed);
                return NbtUtils.readBlockState(level.holderLookup(Registries.BLOCK), tag);
            } catch (Exception ignored) {
                // Fall back to plain block ID parsing below
            }
        }
        ResourceLocation id = ResourceLocation.tryParse(trimmed);
        if (id != null) {
            Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(id);
            if (block.isPresent()) {
                return block.get().defaultBlockState();
            }
        }
        return Blocks.AIR.defaultBlockState();
    }

    public static String shortName(@Nullable String serialized) {
        if (serialized == null || serialized.isBlank()) {
            return "minecraft:air";
        }
        String trimmed = serialized.trim();
        if (trimmed.startsWith("{")) {
            try {
                CompoundTag tag = TagParser.parseTag(trimmed);
                if (tag.contains("Name")) {
                    return tag.getString("Name");
                }
            } catch (Exception ignored) {
                // Fall back below
            }
        }
        return trimmed;
    }
}
