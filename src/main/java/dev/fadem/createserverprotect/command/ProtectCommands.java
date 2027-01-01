package dev.fadem.createserverprotect.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.fadem.createserverprotect.CreateServerProtect;
import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.BlockStateCodec;
import dev.fadem.createserverprotect.db.LogRecords.BlockAction;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ContainerSnapshotRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.LookupQuery;
import dev.fadem.createserverprotect.db.LogRecords.SublevelRecord;
import dev.fadem.createserverprotect.event.ProtectionEvents;
import dev.fadem.createserverprotect.integration.SublevelTracker;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ProtectCommands {
    private static final SimpleDateFormat TIME_FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
    private static final Pattern DURATION_PATTERN = Pattern.compile("(\\d+)([smhd])", Pattern.CASE_INSENSITIVE);

    private ProtectCommands() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("protect")
                .requires(src -> src.hasPermission(ProtectConfig.COMMAND_PERMISSION_LEVEL.get()))
                .then(Commands.literal("inspect")
                        .executes(ProtectCommands::cmdInspect))
                .then(Commands.literal("inspectpos")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                                        .executes(ProtectCommands::cmdInspectPos))))))
                .then(Commands.literal("lookup")
                        .executes(ctx -> executeLookup(ctx, ""))
                        .then(Commands.argument("params", StringArgumentType.greedyString())
                                .executes(ctx -> executeLookup(ctx, StringArgumentType.getString(ctx, "params")))))
                .then(Commands.literal("sublevel")
                        .executes(ctx -> executeSublevelList(ctx, 1))
                        .then(Commands.literal("list")
                                .executes(ctx -> executeSublevelList(ctx, 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> executeSublevelList(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(ctx -> executeSublevelInfo(ctx, StringArgumentType.getString(ctx, "id")))))
                .then(Commands.literal("rollback")
                        .then(Commands.argument("params", StringArgumentType.greedyString())
                                .executes(ctx -> executeRollback(ctx, StringArgumentType.getString(ctx, "params")))))
                .then(Commands.literal("flush")
                        .executes(ProtectCommands::cmdFlush))
                .executes(ProtectCommands::cmdHelp));
    }

    private static int cmdHelp(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack src = ctx.getSource();
        src.sendSuccess(() -> Component.literal("§6[Protect] §eДоступные команды:"), false);
        src.sendSuccess(() -> Component.literal("§e/protect inspect §7— вкл/выкл режим проверки блока кликом"), false);
        src.sendSuccess(() -> Component.literal("§e/protect lookup [u:ник] [r:радиус] [t:1h] [sub:id] [i:предмет] [a:действие] [type:blocks|items|fluids|all] [p:стр]"), false);
        src.sendSuccess(() -> Component.literal("§e/protect sublevel list [стр] §7— список физ. объектов и их текущие координаты"), false);
        src.sendSuccess(() -> Component.literal("§e/protect sublevel <id> §7— кто зафизичил, разобрал и где объект сейчас"), false);
        src.sendSuccess(() -> Component.literal("§e/protect rollback r:<рад> t:<время> [u:ник] [preview] §7— откат только обычных блоков"), false);
        src.sendSuccess(() -> Component.literal("§e/protect flush §7— сбросить буфер очереди в SQLite"), false);
        return 1;
    }

    private static int cmdInspect(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("§cКоманда доступна только игроку."));
            return 0;
        }
        boolean enabled = ProtectionEvents.toggleInspectMode(player.getUUID());
        player.sendSystemMessage(Component.literal(enabled
                ? "§6[Protect] §aРежим инспектора ВКЛЮЧЁН. Кликните по блоку или сундуку."
                : "§6[Protect] §cРежим инспектора ВЫКЛЮЧЕН."));
        return 1;
    }

    private static int cmdInspectPos(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("§cКоманда доступна только игроку."));
            return 0;
        }
        BlockPos pos = new BlockPos(
                IntegerArgumentType.getInteger(ctx, "x"),
                IntegerArgumentType.getInteger(ctx, "y"),
                IntegerArgumentType.getInteger(ctx, "z")
        );
        int page = IntegerArgumentType.getInteger(ctx, "page");
        ProtectionEvents.sendInspectReport(player, player.level(), pos, page);
        return 1;
    }

    private static int cmdFlush(CommandContext<CommandSourceStack> ctx) {
        var queue = CreateServerProtect.getQueue();
        if (queue == null) {
            ctx.getSource().sendFailure(Component.literal("§c[Protect] Очередь ещё не инициализирована."));
            return 0;
        }
        SublevelTracker.flushAllPositionsOnShutdown(queue);
        queue.flush(true);
        ctx.getSource().sendSuccess(() -> Component.literal("§6[Protect] §aОчередь успешно сброшена в SQLite."), false);
        return 1;
    }

    private static int executeLookup(CommandContext<CommandSourceStack> ctx, String rawParams) {
        CommandSourceStack src = ctx.getSource();
        var db = CreateServerProtect.getDatabase();
        if (db == null) {
            src.sendFailure(Component.literal("§c[Protect] База данных ещё не инициализирована."));
            return 0;
        }
        String actor = null;
        Integer radius = null;
        Long sinceMillis = null;
        String sublevelId = null;
        String itemFilter = null;
        String actionFilter = null;
        String type = "all";
        int page = 1;

        for (String token : rawParams.trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            int colon = token.indexOf(':');
            if (colon <= 0) continue;
            String key = token.substring(0, colon).toLowerCase(Locale.ROOT);
            String val = token.substring(colon + 1);
            switch (key) {
                case "u", "user" -> actor = val;
                case "r", "radius" -> radius = parsePositiveInt(val, null);
                case "t", "time" -> {
                    Long dur = parseDurationMs(val);
                    if (dur != null) sinceMillis = System.currentTimeMillis() - dur;
                }
                case "sub", "sublevel" -> sublevelId = val;
                case "i", "item" -> itemFilter = val;
                case "a", "action" -> actionFilter = val;
                case "type" -> type = val.toLowerCase(Locale.ROOT);
                case "p", "page" -> {
                    Integer p = parsePositiveInt(val, 1);
                    page = p != null ? p : 1;
                }
                default -> {}
            }
        }

        BlockPos center = BlockPos.containing(src.getPosition());
        String dim = src.getLevel().dimension().location().toString();
        int limit = ProtectConfig.DEFAULT_LOOKUP_LIMIT.get();
        int offset = Math.max(0, page - 1) * limit;

        LookupQuery query = new LookupQuery(
                dim, center.getX(), center.getY(), center.getZ(),
                radius, actor, sublevelId, itemFilter, sinceMillis, actionFilter, limit, offset
        );
        final String finalType = type;
        final int finalPage = page;
        final String baseParams = stripPageToken(rawParams);

        // Flush pending logs before querying asynchronously so UI isn't blocked on disk I/O
        CompletableFuture.runAsync(() -> {
            var queue = CreateServerProtect.getQueue();
            if (queue != null) {
                queue.flush(false);
            }
            List<BlockLogRecord> blocks = ("items".equals(finalType))
                    ? List.of()
                    : db.lookupBlocks(query);
            List<ItemLogRecord> items = ("blocks".equals(finalType))
                    ? List.of()
                    : db.lookupItems(query);
            if ("fluids".equals(finalType)) {
                blocks = blocks.stream()
                        .filter(b -> b.action() == BlockAction.FLUID_PLACE || b.action() == BlockAction.FLUID_PICKUP)
                        .toList();
                items = items.stream()
                        .filter(i -> i.action() == dev.fadem.createserverprotect.db.LogRecords.ItemAction.FLUID_FILL
                                || i.action() == dev.fadem.createserverprotect.db.LogRecords.ItemAction.FLUID_DRAIN)
                        .toList();
            }

            final List<BlockLogRecord> finalBlocks = blocks;
            final List<ItemLogRecord> finalItems = items;
            src.getServer().execute(() -> {
                src.sendSuccess(() -> Component.literal("§6[Protect] §eРезультаты поиска §7(стр. " + finalPage + ")"), false);
                if (finalBlocks.isEmpty() && finalItems.isEmpty()) {
                    src.sendSuccess(() -> Component.literal("§7Ничего не найдено."), false);
                    return;
                }
                record TimelineEntry(long ts, long id, MutableComponent line) {}
                List<TimelineEntry> timeline = new ArrayList<>(finalBlocks.size() + finalItems.size());
                for (BlockLogRecord r : finalBlocks) {
                    timeline.add(new TimelineEntry(r.timestamp(), r.id(), ProtectionEvents.formatBlockRecord(r)));
                }
                for (ItemLogRecord r : finalItems) {
                    timeline.add(new TimelineEntry(r.timestamp(), r.id(), ProtectionEvents.formatItemRecord(r)));
                }
                timeline.sort(java.util.Comparator.comparingLong(TimelineEntry::ts).reversed()
                        .thenComparing(java.util.Comparator.comparingLong(TimelineEntry::id).reversed()));
                for (TimelineEntry entry : timeline) {
                    src.sendSuccess(entry::line, false);
                }

                MutableComponent nav = Component.empty();
                boolean hasNav = false;
                if (finalPage > 1) {
                    String prevCmd = "/protect lookup " + (baseParams.isEmpty() ? "" : baseParams + " ") + "p:" + (finalPage - 1);
                    nav.append(Component.literal("§e[◀ Пред.] ")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, prevCmd))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Страница " + (finalPage - 1))))));
                    hasNav = true;
                }
                if (finalBlocks.size() == limit || finalItems.size() == limit) {
                    String nextCmd = "/protect lookup " + (baseParams.isEmpty() ? "" : baseParams + " ") + "p:" + (finalPage + 1);
                    nav.append(Component.literal("§e[След. ▶]")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, nextCmd))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Страница " + (finalPage + 1))))));
                    hasNav = true;
                }
                if (hasNav) {
                    src.sendSuccess(() -> nav, false);
                }
            });
        });

        return 1;
    }

    private static int executeSublevelList(CommandContext<CommandSourceStack> ctx, int page) {
        CommandSourceStack src = ctx.getSource();
        int limit = ProtectConfig.DEFAULT_LOOKUP_LIMIT.get();
        int offset = Math.max(0, page - 1) * limit;

        CompletableFuture.runAsync(() -> {
            CreateServerProtect.getQueue().flush(false);
            List<SublevelRecord> list = CreateServerProtect.getDatabase().listRecentSublevels(limit, offset);
            src.getServer().execute(() -> {
                src.sendSuccess(() -> Component.literal("§6[Protect] §eФиз. объекты / саблевелы §7(стр. " + page + ")"), false);
                if (list.isEmpty()) {
                    src.sendSuccess(() -> Component.literal("§7Записей о саблевелах пока нет."), false);
                    return;
                }
                for (SublevelRecord stored : list) {
                    SublevelRecord r = SublevelTracker.getCached(stored.sublevelId()).orElse(stored);
                    String status = r.active() ? "§aактивен" : "§cразобран";
                    String tpCmd = String.format(Locale.ROOT, "/execute in %s run tp @s %.1f %.1f %.1f",
                            r.dimension(), r.currentX(), r.currentY(), r.currentZ());

                    MutableComponent line = Component.literal(String.format(Locale.ROOT,
                            "§b%s §7[%s§7] §f%s §8| сейчас: §e%.1f, %.1f, %.1f ",
                            r.sublevelId(), status, r.creatorName(), r.currentX(), r.currentY(), r.currentZ()));
                    line.append(Component.literal("§6[Инфо] ")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect sublevel " + r.sublevelId()))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Подробности о саблевеле")))));
                    line.append(Component.literal("§a[ТП]")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, tpCmd))
                                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Телепортироваться к текущим координатам")))));
                    src.sendSuccess(() -> line, false);
                }

                MutableComponent nav = Component.empty();
                boolean hasNav = false;
                if (page > 1) {
                    nav.append(Component.literal("§e[◀ Пред.] ")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect sublevel list " + (page - 1)))));
                    hasNav = true;
                }
                if (list.size() == limit) {
                    nav.append(Component.literal("§e[След. ▶]")
                            .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect sublevel list " + (page + 1)))));
                    hasNav = true;
                }
                if (hasNav) {
                    src.sendSuccess(() -> nav, false);
                }
            });
        });
        return 1;
    }

    private static int executeSublevelInfo(CommandContext<CommandSourceStack> ctx, String id) {
        CommandSourceStack src = ctx.getSource();
        CompletableFuture.runAsync(() -> {
            Optional<SublevelRecord> opt = SublevelTracker.getCached(id)
                    .or(() -> CreateServerProtect.getDatabase().findSublevel(id));
            src.getServer().execute(() -> {
                if (opt.isEmpty()) {
                    src.sendFailure(Component.literal("§cСаблевел §f" + id + " §cне найден."));
                    return;
                }
                SublevelRecord r = opt.get();
                src.sendSuccess(() -> Component.literal("§6[Protect] §eСаблевел: §b" + r.sublevelId()), false);
                src.sendSuccess(() -> Component.literal("§7Статус: " + (r.active() ? "§aАКТИВЕН" : "§cРАЗОБРАН")), false);
                src.sendSuccess(() -> Component.literal("§7Зафизичил: §f" + r.creatorName() + " §8(" + r.creatorUuid() + ")"), false);
                src.sendSuccess(() -> Component.literal("§7Измерение: §f" + r.dimension()), false);
                src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                        "§7Точка сборки: §f%.1f, %.1f, %.1f §8(%s)",
                        r.originX(), r.originY(), r.originZ(), TIME_FMT.format(new Date(r.createdAt())))), false);
                src.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                        "§7Текущие координаты: §e%.1f, %.1f, %.1f §8(обновлено %s)",
                        r.currentX(), r.currentY(), r.currentZ(), TIME_FMT.format(new Date(r.updatedAt())))), false);
                if (r.disassembledByName() != null) {
                    String disTime = r.disassembledAt() != null ? TIME_FMT.format(new Date(r.disassembledAt())) : "?";
                    src.sendSuccess(() -> Component.literal(
                            "§7Разобрал: §f" + r.disassembledByName() + " §8(" + disTime + ")"), false);
                }

                String tpCmd = String.format(Locale.ROOT, "/execute in %s run tp @s %.1f %.1f %.1f",
                        r.dimension(), r.currentX(), r.currentY(), r.currentZ());
                MutableComponent actions = Component.empty()
                        .append(Component.literal("§a[Телепорт к текущим координатам] ")
                                .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, tpCmd))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(tpCmd)))))
                        .append(Component.literal("§e[Логи объекта]")
                                .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect lookup sub:" + r.sublevelId()))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Показать все действия внутри саблевела")))));
                src.sendSuccess(() -> actions, false);
            });
        });
        return 1;
    }

    private static int executeRollback(CommandContext<CommandSourceStack> ctx, String rawParams) {
        CommandSourceStack src = ctx.getSource();
        Integer radius = null;
        Long durationMs = null;
        String actor = null;
        boolean preview = false;

        for (String token : rawParams.trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            if (token.equalsIgnoreCase("preview") || token.equalsIgnoreCase("dryrun") || token.equalsIgnoreCase("dry-run")) {
                preview = true;
                continue;
            }
            int colon = token.indexOf(':');
            if (colon <= 0) continue;
            String key = token.substring(0, colon).toLowerCase(Locale.ROOT);
            String val = token.substring(colon + 1);
            switch (key) {
                case "r", "radius" -> radius = parsePositiveInt(val, null);
                case "t", "time" -> durationMs = parseDurationMs(val);
                case "u", "user" -> actor = val;
                default -> {}
            }
        }

        if (radius == null || durationMs == null) {
            src.sendFailure(Component.literal("§cУкажите радиус и время. Пример: §e/protect rollback r:10 t:1h [u:ник] [preview]"));
            return 0;
        }

        ServerLevel level = src.getLevel();
        String dim = level.dimension().location().toString();
        BlockPos center = BlockPos.containing(src.getPosition());
        long sinceMillis = System.currentTimeMillis() - durationMs;
        int maxBlocks = ProtectConfig.ROLLBACK_MAX_BLOCKS.get();
        final int finalRadius = radius;
        final String finalActor = actor;
        final boolean finalPreview = preview;
        final String confirmParams = rawParams.replaceAll("(?i)\\b(preview|dryrun|dry-run)\\b", "").trim().replaceAll("\\s+", " ");

        var db = CreateServerProtect.getDatabase();
        if (db == null) {
            src.sendFailure(Component.literal("§c[Protect] База данных ещё не инициализирована."));
            return 0;
        }
        CompletableFuture.runAsync(() -> {
            var queue = CreateServerProtect.getQueue();
            if (queue != null) {
                queue.flush(false);
            }
            if (finalPreview) {
                int total = db.countRollbackCandidates(
                        dim, center.getX(), center.getY(), center.getZ(), finalRadius, sinceMillis, finalActor);
                int capped = Math.min(total, maxBlocks);
                src.getServer().execute(() -> {
                    src.sendSuccess(() -> Component.literal(
                            "§6[Protect] §eDry-run отката (только обычные блоки): найдено §f" + total
                                    + "§e, будет откачено §f" + capped + "§e (лимит " + maxBlocks + ")."), false);
                    if (capped > 0) {
                        MutableComponent confirm = Component.literal("§a[Подтвердить откат]")
                                .withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/protect rollback " + confirmParams))
                                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Выполнить откат " + capped + " блоков"))));
                        src.sendSuccess(() -> confirm, false);
                    }
                });
                return;
            }

            List<BlockLogRecord> candidates = CreateServerProtect.getDatabase().queryRollbackCandidates(
                    dim, center.getX(), center.getY(), center.getZ(), finalRadius, sinceMillis, finalActor, maxBlocks);

            record RollbackEntry(
                    BlockLogRecord record,
                    @org.jetbrains.annotations.Nullable ContainerSnapshotRecord snapshot,
                    List<ItemLogRecord> fallbackItems
            ) {}

            List<RollbackEntry> entries = new ArrayList<>(candidates.size());
            for (BlockLogRecord r : candidates) {
                if (r.sublevelId() != null) continue;
                ContainerSnapshotRecord snap = null;
                List<ItemLogRecord> fallback = List.of();
                if (r.action() == BlockAction.BREAK
                        || r.action() == BlockAction.EXPLODE
                        || r.action() == BlockAction.FIRE_BURN
                        || r.action() == BlockAction.WRENCH_REMOVE
                        || r.action() == BlockAction.CONTRAPTION_BREAK) {
                    snap = CreateServerProtect.getDatabase()
                            .findContainerSnapshotForRollback(dim, r.worldX(), r.worldY(), r.worldZ(), r.timestamp())
                            .orElse(null);
                    if (snap == null) {
                        fallback = CreateServerProtect.getDatabase()
                                .findDropOnBreakItemsNearTimestamp(dim, r.worldX(), r.worldY(), r.worldZ(), r.timestamp());
                    }
                }
                entries.add(new RollbackEntry(r, snap, fallback));
            }

            src.getServer().execute(() -> {
                if (entries.isEmpty()) {
                    src.sendSuccess(() -> Component.literal("§6[Protect] §7Подходящих обычных блоков для отката не найдено."), false);
                    return;
                }
                record PlannedRollback(RollbackEntry entry, BlockPos pos, BlockState targetState, int phase) {}
                List<PlannedRollback> planned = new ArrayList<>(entries.size());
                for (RollbackEntry entry : entries) {
                    BlockLogRecord r = entry.record();
                    // Safety guard: never roll back sub-level blocks
                    if (r.sublevelId() != null) continue;
                    BlockPos pos = new BlockPos(r.worldX(), r.worldY(), r.worldZ());
                    BlockState targetState;
                    if (r.action() == BlockAction.BREAK
                            || r.action() == BlockAction.EXPLODE
                            || r.action() == BlockAction.FIRE_BURN
                            || r.action() == BlockAction.INTERACT
                            || r.action() == BlockAction.WRENCH_REMOVE
                            || r.action() == BlockAction.CONTRAPTION_BREAK
                            || r.action() == BlockAction.FLUID_PICKUP) {
                        targetState = BlockStateCodec.deserialize(level, r.oldBlockState());
                    } else if (r.action() == BlockAction.PLACE
                            || r.action() == BlockAction.FLUID_PLACE
                            || r.action() == BlockAction.CONTRAPTION_PLACE) {
                        targetState = (r.oldBlockState() != null && !r.oldBlockState().isBlank())
                                ? BlockStateCodec.deserialize(level, r.oldBlockState())
                                : Blocks.AIR.defaultBlockState();
                    } else {
                        continue;
                    }
                    int phase = computeRollbackPhase(level, pos, targetState);
                    planned.add(new PlannedRollback(entry, pos, targetState, phase));
                }

                // Restore solid support blocks first (0), then double blocks bottom-up (1), then carpets/plants/attachments (2)
                planned.sort(java.util.Comparator
                        .comparingInt(PlannedRollback::phase)
                        .thenComparingInt(p -> p.pos().getY()));

                int safeFlags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
                List<Long> revertedIds = new ArrayList<>(planned.size());
                List<Long> restoredSnapshotIds = new ArrayList<>();
                List<PlannedRollback> pendingSnapshots = new ArrayList<>();
                int applied = 0;
                int restoredContainers = 0;

                for (PlannedRollback p : planned) {
                    BlockLogRecord r = p.entry().record();
                    BlockPos pos = p.pos();
                    BlockState targetState = p.targetState();

                    if (targetState.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                        DoubleBlockHalf half = targetState.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF);
                        BlockPos otherPos = (half == DoubleBlockHalf.LOWER) ? pos.above() : pos.below();
                        DoubleBlockHalf otherHalf = (half == DoubleBlockHalf.LOWER) ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER;
                        level.setBlock(pos, targetState, safeFlags);
                        level.setBlock(otherPos, targetState.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, otherHalf), safeFlags);
                    } else if (targetState.isAir() && r.newBlockState() != null) {
                        BlockState prevPlaced = BlockStateCodec.deserialize(level, r.newBlockState());
                        if (prevPlaced.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                            DoubleBlockHalf half = prevPlaced.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF);
                            BlockPos otherPos = (half == DoubleBlockHalf.LOWER) ? pos.above() : pos.below();
                            level.setBlock(pos, targetState, safeFlags);
                            if (level.getBlockState(otherPos).hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                                level.setBlock(otherPos, Blocks.AIR.defaultBlockState(), safeFlags);
                            }
                        } else {
                            level.setBlock(pos, targetState, safeFlags);
                        }
                    } else {
                        level.setBlock(pos, targetState, p.phase() >= 2 ? safeFlags : Block.UPDATE_CLIENTS | Block.UPDATE_SUPPRESS_DROPS);
                    }

                    if (p.entry().snapshot() != null || !p.entry().fallbackItems().isEmpty()) {
                        pendingSnapshots.add(p);
                    }
                    revertedIds.add(r.id());
                    applied++;
                }

                // Restore BlockEntity NBT / Data Components after all blocks are in place
                for (PlannedRollback p : pendingSnapshots) {
                    if (p.entry().snapshot() != null) {
                        if (restoreContainerFromSnapshot(level, p.pos(), p.entry().snapshot())) {
                            restoredSnapshotIds.add(p.entry().snapshot().id());
                            restoredContainers++;
                        }
                    } else if (!p.entry().fallbackItems().isEmpty()) {
                        if (restoreContainerFromItemLogs(level, p.pos(), p.entry().fallbackItems())) {
                            restoredContainers++;
                        }
                    }
                }

                final int finalApplied = applied;
                final int finalRestoredContainers = restoredContainers;
                CompletableFuture.runAsync(() -> {
                    CreateServerProtect.getDatabase().markBlockIdsRolledBack(revertedIds);
                    for (Long snapId : restoredSnapshotIds) {
                        CreateServerProtect.getDatabase().markContainerSnapshotRestored(snapId);
                    }
                });
                String suffix = finalRestoredContainers > 0
                        ? " §a(контейнеров с вещами: §f" + finalRestoredContainers + "§a)"
                        : "";
                src.sendSuccess(() -> Component.literal(
                        "§6[Protect] §aОткачено §f" + finalApplied + " §aобычных блоков (с восстановлением BlockState)." + suffix), false);
            });
        });

        return 1;
    }

    private static int computeRollbackPhase(ServerLevel level, BlockPos pos, BlockState targetState) {
        if (targetState.isAir()) return 0;
        if (targetState.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                || targetState.getBlock() instanceof DoorBlock
                || targetState.getBlock() instanceof DoublePlantBlock) {
            return 1;
        }
        if (targetState.getBlock() instanceof CarpetBlock
                || targetState.getBlock() instanceof BushBlock
                || !targetState.isCollisionShapeFullBlock(level, pos)) {
            return 2;
        }
        return 0;
    }

    private static boolean restoreContainerFromSnapshot(ServerLevel level, BlockPos pos, ContainerSnapshotRecord snapshot) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return false;
        try {
            CompoundTag nbt = TagParser.parseTag(snapshot.blockEntityNbt());
            nbt.putInt("x", pos.getX());
            nbt.putInt("y", pos.getY());
            nbt.putInt("z", pos.getZ());
            be.loadWithComponents(nbt, level.registryAccess());
            be.setChanged();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean restoreContainerFromItemLogs(ServerLevel level, BlockPos pos, List<ItemLogRecord> items) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return false;

        List<ItemStack> stacks = new ArrayList<>();
        for (ItemLogRecord rec : items) {
            ResourceLocation id = ResourceLocation.tryParse(rec.itemId());
            if (id == null) continue;
            Optional<Item> optItem = BuiltInRegistries.ITEM.getOptional(id);
            if (optItem.isEmpty()) continue;
            Item item = optItem.get();
            int remaining = rec.count();
            int maxStack = Math.max(1, item.getDefaultInstance().getMaxStackSize());
            while (remaining > 0) {
                int take = Math.min(remaining, maxStack);
                stacks.add(new ItemStack(item, take));
                remaining -= take;
            }
        }
        if (stacks.isEmpty()) return false;

        boolean placedAny = false;
        if (be instanceof Container container) {
            int slot = 0;
            for (ItemStack stack : stacks) {
                while (slot < container.getContainerSize() && !container.getItem(slot).isEmpty()) {
                    slot++;
                }
                if (slot >= container.getContainerSize()) break;
                container.setItem(slot++, stack);
                placedAny = true;
            }
        } else {
            IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            if (handler != null) {
                for (ItemStack stack : stacks) {
                    ItemStack rem = stack;
                    for (int slot = 0; slot < handler.getSlots() && !rem.isEmpty(); slot++) {
                        rem = handler.insertItem(slot, rem, false);
                    }
                    if (rem.getCount() < stack.getCount()) {
                        placedAny = true;
                    }
                }
            }
        }

        if (placedAny) {
            be.setChanged();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
        }
        return placedAny;
    }

    private static @org.jetbrains.annotations.Nullable Integer parsePositiveInt(String val, @org.jetbrains.annotations.Nullable Integer fallback) {
        try {
            int parsed = Integer.parseInt(val);
            return parsed > 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static @org.jetbrains.annotations.Nullable Long parseDurationMs(String raw) {
        Matcher m = DURATION_PATTERN.matcher(raw.trim());
        long total = 0;
        boolean matched = false;
        while (m.find()) {
            matched = true;
            long amount = Long.parseLong(m.group(1));
            char unit = Character.toLowerCase(m.group(2).charAt(0));
            total += switch (unit) {
                case 's' -> amount * 1000L;
                case 'm' -> amount * 60_000L;
                case 'h' -> amount * 3_600_000L;
                case 'd' -> amount * 86_400_000L;
                default -> 0L;
            };
        }
        return matched && total > 0 ? total : null;
    }

    private static String stripPageToken(String raw) {
        List<String> kept = new ArrayList<>();
        for (String token : raw.trim().split("\\s+")) {
            if (token.isEmpty()) continue;
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith("p:") || lower.startsWith("page:")) continue;
            kept.add(token);
        }
        return String.join(" ", kept);
    }
}
