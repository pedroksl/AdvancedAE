package net.pedroksl.advanced_ae.network.packet;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.pedroksl.advanced_ae.events.AAEPlayerEvents;

import appeng.core.network.CustomAppEngPayload;
import appeng.core.network.ServerboundPacket;

public record KeysPressedPacket(String data, boolean noKey) implements ServerboundPacket {

    public static final StreamCodec<RegistryFriendlyByteBuf, KeysPressedPacket> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8,
            KeysPressedPacket::data,
            ByteBufCodecs.BOOL,
            KeysPressedPacket::noKey,
            KeysPressedPacket::new);

    public static Type<KeysPressedPacket> TYPE = CustomAppEngPayload.createType("aae_keys_pressed_packet");

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    @Override
    public void handleOnServer(ServerPlayer player) {
        // Only the three known keys may be written. Any other string from the client would add a new entry to the
        // saved player data, so a modified client could grow it without limit.
        if (!AAEPlayerEvents.NO_KEY_DATA.equals(data)
                && !AAEPlayerEvents.UP_KEY_DATA.equals(data)
                && !AAEPlayerEvents.DOWN_KEY_DATA.equals(data)) {
            return;
        }
        player.getPersistentData().putBoolean(data, noKey);
    }
}
