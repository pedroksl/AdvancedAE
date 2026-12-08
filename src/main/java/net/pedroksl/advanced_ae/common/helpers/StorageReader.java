package net.pedroksl.advanced_ae.common.helpers;

import appeng.api.stacks.AEKey;

public interface StorageReader {

    long getCurrentStock(AEKey what);

    /**
     * Drop any cached view of the target inventory. Call at the start of each bus tick and after anything other
     * than a tracked export may have changed the target.
     */
    default void invalidate() {}

    /**
     * Tell the reader that {@code amount} of {@code what} was just pushed into the target, so a cached view stays
     * correct without re-reading the whole inventory.
     */
    default void onExported(AEKey what, long amount) {}
}
