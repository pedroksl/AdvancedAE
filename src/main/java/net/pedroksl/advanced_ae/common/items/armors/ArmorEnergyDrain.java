package net.pedroksl.advanced_ae.common.items.armors;

import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import appeng.api.config.Actionable;

/**
 * Batches the per-tick energy drain of quantum armor.
 *
 * <p>Writing the stored-energy component every tick made each worn piece differ from its last snapshot every tick,
 * so vanilla re-applied all attribute modifiers, posted equipment-change events and broadcast equipment and attribute
 * packets to every tracking player each tick. The drain is now summed in memory and written every
 * {@link #FLUSH_INTERVAL} ticks, or at once when it would use up the stored energy.
 *
 * <p>Keyed by stack identity (ItemStack has no equals override). Server thread only. If the stack object is replaced
 * before a flush, less than one interval of drain is lost.
 */
final class ArmorEnergyDrain {

    static final int FLUSH_INTERVAL = 20;

    private static final Map<ItemStack, double[]> PENDING = new WeakHashMap<>();

    private ArmorEnergyDrain() {}

    static void consume(Player player, ItemStack stack, PoweredItem item, double amount) {
        if (amount <= 0) {
            return;
        }

        var pending = PENDING.computeIfAbsent(stack, s -> new double[1]);
        pending[0] += amount;

        if (player.level().getGameTime() % FLUSH_INTERVAL == 0 || pending[0] >= item.getAECurrentPower(stack)) {
            item.extractAEPower(stack, pending[0], Actionable.MODULATE);
            pending[0] = 0;
        }
    }
}
