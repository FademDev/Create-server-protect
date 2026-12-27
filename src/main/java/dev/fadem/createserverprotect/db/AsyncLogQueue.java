package dev.fadem.createserverprotect.db;

import dev.fadem.createserverprotect.config.ProtectConfig;
import dev.fadem.createserverprotect.db.LogRecords.BlockLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.ContainerSnapshotRecord;
import dev.fadem.createserverprotect.db.LogRecords.ItemAction;
import dev.fadem.createserverprotect.db.LogRecords.ItemLogRecord;
import dev.fadem.createserverprotect.db.LogRecords.SublevelRecord;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class AsyncLogQueue implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(AsyncLogQueue.class);

    private final DatabaseManager db;
    private final ConcurrentLinkedQueue<BlockLogRecord> blockQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ItemLogRecord> itemQueue = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<ContainerSnapshotRecord> containerSnapshotQueue = new ConcurrentLinkedQueue<>();
    private final Map<String, SublevelRecord> pendingSublevels = new ConcurrentHashMap<>();
    private final Map<AggKey, AggBucket> aggregatedItems = new ConcurrentHashMap<>();
    private final ScheduledExecutorService executor;
    private volatile @Nullable Runnable periodicHook;

    private record AggKey(
            String dimension,
            int worldX,
            int worldY,
            int worldZ,
            @Nullable String sublevelId,
            @Nullable Integer localX,
            @Nullable Integer localY,
            @Nullable Integer localZ,
            String actorUuid,
            String actorName,
            ItemAction action,
            String itemId,
            @Nullable String extraData
    ) {}

    private static final class AggBucket {
        final long firstSeen;
        int count;

        AggBucket(long firstSeen, int count) {
            this.firstSeen = firstSeen;
            this.count = count;
        }
    }

    public AsyncLogQueue(DatabaseManager db) {
        this.db = db;
        this.executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "CSP-Async-DB-Writer");
            t.setDaemon(true);
            return t;
        });
        this.executor.scheduleAtFixedRate(this::flushSafe, 1, 2, TimeUnit.SECONDS);
    }

    public void setPeriodicHook(@Nullable Runnable hook) {
        this.periodicHook = hook;
    }

    public void enqueueBlock(BlockLogRecord record) {
        blockQueue.add(record);
    }

    public void enqueueItem(ItemLogRecord record) {
        itemQueue.add(record);
    }

    public void enqueueContainerSnapshot(ContainerSnapshotRecord record) {
        containerSnapshotQueue.add(record);
    }

    /**
     * Aggregates rapid automated item transfers (hoppers, funnels, chutes, belts)
     * within {@code hopperAggregationMs} to avoid flooding SQLite.
     */
    public void enqueueAggregatedItem(ItemLogRecord record) {
        int windowMs = ProtectConfig.HOPPER_AGGREGATION_MS.get();
        if (windowMs <= 0) {
            enqueueItem(record);
            return;
        }
        AggKey key = new AggKey(
                record.dimension(),
                record.worldX(), record.worldY(), record.worldZ(),
                record.sublevelId(),
                record.localX(), record.localY(), record.localZ(),
                record.actorUuid(), record.actorName(),
                record.action(), record.itemId(), record.extraData()
        );
        aggregatedItems.compute(key, (k, existing) -> {
            if (existing == null) {
                return new AggBucket(record.timestamp(), record.count());
            }
            existing.count += record.count();
            return existing;
        });
    }

    public void enqueueSublevel(SublevelRecord record) {
        pendingSublevels.put(record.sublevelId(), record);
    }

    private void flushSafe() {
        try {
            Runnable hook = this.periodicHook;
            if (hook != null) {
                hook.run();
            }
            flush(false);
        } catch (Throwable t) {
            LOGGER.error("Error while flushing async log queue", t);
        }
    }

    public synchronized void flush() {
        flush(true);
    }

    public synchronized void flush(boolean forceAggregated) {
        int batchSize = ProtectConfig.FLUSH_BATCH_SIZE.get();
        int windowMs = ProtectConfig.HOPPER_AGGREGATION_MS.get();
        long now = System.currentTimeMillis();

        // Drain expired aggregated item buckets
        for (Map.Entry<AggKey, AggBucket> entry : aggregatedItems.entrySet()) {
            AggBucket bucket = entry.getValue();
            if (forceAggregated || now - bucket.firstSeen >= windowMs) {
                if (aggregatedItems.remove(entry.getKey(), bucket)) {
                    AggKey k = entry.getKey();
                    itemQueue.add(new ItemLogRecord(
                            bucket.firstSeen,
                            k.dimension(),
                            k.worldX(), k.worldY(), k.worldZ(),
                            k.sublevelId(),
                            k.localX(), k.localY(), k.localZ(),
                            k.actorUuid(), k.actorName(),
                            k.action(), k.itemId(), bucket.count, k.extraData()
                    ));
                }
            }
        }

        List<BlockLogRecord> blocks = drain(blockQueue, batchSize);
        if (!blocks.isEmpty()) {
            db.insertBlocksBatch(blocks);
        }

        List<ItemLogRecord> items = drain(itemQueue, batchSize);
        if (!items.isEmpty()) {
            db.insertItemsBatch(items);
        }

        List<ContainerSnapshotRecord> snapshots = drain(containerSnapshotQueue, batchSize);
        if (!snapshots.isEmpty()) {
            db.insertContainerSnapshotsBatch(snapshots);
        }

        if (!pendingSublevels.isEmpty()) {
            List<SublevelRecord> subs = new ArrayList<>();
            for (String key : new ArrayList<>(pendingSublevels.keySet())) {
                SublevelRecord removed = pendingSublevels.remove(key);
                if (removed != null) {
                    subs.add(removed);
                }
            }
            if (!subs.isEmpty()) {
                db.upsertSublevelsBatch(subs);
            }
        }
    }

    private <T> List<T> drain(ConcurrentLinkedQueue<T> queue, int max) {
        List<T> batch = new ArrayList<>();
        for (int i = 0; i < max; i++) {
            T item = queue.poll();
            if (item == null) break;
            batch.add(item);
        }
        return batch;
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        Runnable hook = this.periodicHook;
        if (hook != null) {
            try {
                hook.run();
            } catch (Throwable ignored) {}
        }
        while (!blockQueue.isEmpty() || !itemQueue.isEmpty() || !containerSnapshotQueue.isEmpty() || !pendingSublevels.isEmpty() || !aggregatedItems.isEmpty()) {
            flush(true);
        }
    }
}
