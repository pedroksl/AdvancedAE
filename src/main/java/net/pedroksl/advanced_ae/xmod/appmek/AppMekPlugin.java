package net.pedroksl.advanced_ae.xmod.appmek;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.pedroksl.advanced_ae.common.helpers.StorageReader;

import appeng.api.AECapabilities;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;

import me.ramidzkh.mekae2.ae2.MekanismKeyType;
import me.ramidzkh.mekae2.ae2.stack.MekanismExternalStorageStrategy;

public class AppMekPlugin {

    public static StorageReader chemicalStorageReader(ServerLevel level, BlockPos fromPos, Direction fromSide) {
        return new ChemicalStorageReaderImpl(level, fromPos, fromSide);
    }

    private static class ChemicalStorageReaderImpl implements StorageReader {

        private final MekanismExternalStorageStrategy strategy;
        private final BlockCapabilityCache<MEStorage, Direction> meCache;

        ChemicalStorageReaderImpl(ServerLevel level, BlockPos fromPos, Direction fromSide) {
            this.strategy = new MekanismExternalStorageStrategy(level, fromPos, fromSide);
            this.meCache = BlockCapabilityCache.create(AECapabilities.ME_STORAGE, level, fromPos, fromSide);
        }

        // Read at most once per bus tick; see StorageReaderImpl.
        private KeyCounter meSnapshot;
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
            if (amount <= 0 || what.getType() != MekanismKeyType.TYPE) {
                return;
            }
            if (this.meSnapshot != null) {
                this.meSnapshot.add(what, amount);
            }
            if (this.adjacentSnapshot != null) {
                this.adjacentSnapshot.add(what, amount);
            }
        }

        @Override
        public long getCurrentStock(AEKey what) {
            if (what.getType() != MekanismKeyType.TYPE) {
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
                var wrapper = strategy.createWrapper(false, () -> {});
                if (wrapper == null) {
                    this.adjacentMissing = true;
                } else {
                    this.adjacentSnapshot = wrapper.getAvailableStacks();
                }
            }
            if (this.adjacentSnapshot == null) {
                return 0;
            }
            return Math.max(0, this.adjacentSnapshot.get(what));
        }
    }
}
