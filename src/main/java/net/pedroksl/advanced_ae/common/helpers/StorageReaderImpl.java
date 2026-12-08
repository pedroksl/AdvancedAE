package net.pedroksl.advanced_ae.common.helpers;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.BlockCapability;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;

import appeng.api.AECapabilities;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.parts.automation.HandlerStrategy;

public class StorageReaderImpl<T, S> implements StorageReader {

    private final BlockCapabilityCache<T, Direction> cache;
    private final BlockCapabilityCache<MEStorage, Direction> meCache;
    private final HandlerStrategy<T, S> conversion;

    public StorageReaderImpl(
            BlockCapability<T, Direction> capability,
            HandlerStrategy<T, S> conversion,
            ServerLevel level,
            BlockPos fromPos,
            Direction fromSide) {
        this.cache = BlockCapabilityCache.create(capability, level, fromPos, fromSide);
        this.meCache = BlockCapabilityCache.create(AECapabilities.ME_STORAGE, level, fromPos, fromSide);
        this.conversion = conversion;
    }

    // Snapshots of the two possible sources, read at most once per bus tick instead of once per config slot.
    // Listing a large container (or a whole subnet behind an interface) once per slot stalled ticks.
    @Nullable
    private KeyCounter meSnapshot;

    @Nullable
    private KeyCounter adjacentSnapshot;

    private boolean adjacentMissing;

    @Override
    public void invalidate() {
        this.meSnapshot = null;
        this.adjacentSnapshot = null;
        this.adjacentMissing = false;
    }

    @Override
    public void onExported(AEKey what, long amount) {
        if (amount <= 0 || what.getType() != conversion.getKeyType()) {
            return;
        }
        if (this.meSnapshot != null) {
            this.meSnapshot.add(what, amount);
        }
        if (this.adjacentSnapshot != null) {
            this.adjacentSnapshot.add(what, amount);
        }
    }

    public long getCurrentStock(AEKey what) {
        if (what.getType() != conversion.getKeyType()) {
            return 0;
        }

        // Try internal capability first
        if (this.meSnapshot == null) {
            var meHandler = meCache.getCapability();
            this.meSnapshot = meHandler != null ? meHandler.getAvailableStacks() : new KeyCounter();
        }
        var meAmount = this.meSnapshot.get(what);
        if (meAmount > 0) {
            return meAmount;
        }

        if (this.adjacentSnapshot == null && !this.adjacentMissing) {
            var adjacentHandler = cache.getCapability();
            if (adjacentHandler == null) {
                this.adjacentMissing = true;
            } else {
                this.adjacentSnapshot = conversion.getFacade(adjacentHandler).getAvailableStacks();
            }
        }
        if (this.adjacentSnapshot == null) {
            return 0;
        }
        return Math.max(0, this.adjacentSnapshot.get(what));
    }

    public static StorageReader item(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return new StorageReaderImpl<>(Capabilities.ItemHandler.BLOCK, HandlerStrategy.ITEMS, level, fromPos, fromSide);
    }

    public static StorageReader fluid(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return new StorageReaderImpl<>(
                Capabilities.FluidHandler.BLOCK, HandlerStrategy.FLUIDS, level, fromPos, fromSide);
    }
}
