package net.pedroksl.advanced_ae.common.inventory;

import java.util.HashSet;
import java.util.Set;

import net.pedroksl.advanced_ae.api.AAESettings;
import net.pedroksl.advanced_ae.common.logic.AdvPatternProviderLogic;

import appeng.api.config.YesNo;
import appeng.api.stacks.AEKey;
import appeng.helpers.patternprovider.PatternProviderReturnInventory;

public class AdvPatternProviderReturnInventory extends PatternProviderReturnInventory {
    public AdvPatternProviderReturnInventory(Runnable listener, AdvPatternProviderLogic logic) {
        super(listener);

        this.setFilter((slot, what) -> {
            var filter = logic.getConfigManager().getSetting(AAESettings.FILTERED_IMPORT);
            if (filter != YesNo.YES) return true;

            // Both are hash sets: look the key up instead of scanning them (this runs on every insert and every
            // simulated insert from pipes).
            Set<AEKey> tracked = logic.getTrackedCrafts();
            if (tracked.contains(what)) {
                return true;
            }

            HashSet<AEKey> cached = logic.getOutputCache();
            return cached.contains(what);
        });
    }
}
