package com.bergerkiller.bukkit.tc.attachments.control;

import com.bergerkiller.bukkit.common.events.PacketReceiveEvent;
import com.bergerkiller.bukkit.common.events.PacketSendEvent;
import com.bergerkiller.bukkit.common.protocol.CommonPacket;
import com.bergerkiller.bukkit.common.protocol.PacketListener;
import com.bergerkiller.bukkit.common.protocol.PacketType;
import com.bergerkiller.bukkit.common.wrappers.DataWatcher;
import com.bergerkiller.bukkit.common.wrappers.IntHashMap;
import com.bergerkiller.generated.net.minecraft.network.protocol.game.ClientboundMoveEntityPacketHandle;
import com.bergerkiller.generated.net.minecraft.network.protocol.game.ClientboundRotateHeadPacketHandle;
import com.bergerkiller.generated.net.minecraft.network.protocol.game.ClientboundSetEntityDataPacketHandle;
import com.bergerkiller.generated.net.minecraft.world.entity.EntityHandle;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

/**
 * Simple map, mapping passenger entity Id's to the seat attachment
 * they are occupying. Is used to intercept and handle rotation packets
 * for the passengers.
 */
public class SeatAttachmentMap implements PacketListener {
    public static PacketType[] LISTENED_TYPES = {
            PacketType.OUT_ENTITY_MOVE_LOOK,
            PacketType.OUT_ENTITY_LOOK,
            PacketType.OUT_ENTITY_HEAD_ROTATION,
            PacketType.OUT_ENTITY_METADATA
    };
    private final IntHashMap<CartAttachmentSeat> _map = new IntHashMap<CartAttachmentSeat>();

    public void set(int passengerEntityId, CartAttachmentSeat seat) {
        this._map.put(passengerEntityId, seat);
    }

    public void remove(int passengerEntityId, CartAttachmentSeat seat) {
        CartAttachmentSeat removed = this._map.remove(passengerEntityId);
        if (removed != seat) {
            this._map.put(passengerEntityId, removed); // undo
        }
    }

    public CartAttachmentSeat get(int passengerEntityId) {
        CartAttachmentSeat seat = this._map.get(passengerEntityId);
        if (seat != null && (seat.getEntity() == null || seat.getEntity().getEntityId() != passengerEntityId)) {
            this._map.remove(passengerEntityId);
            seat = null;
        }
        return seat;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getType() == PacketType.OUT_ENTITY_MOVE_LOOK) {
            ClientboundMoveEntityPacketHandle packet = ClientboundMoveEntityPacketHandle.createHandle(event.getPacket().getHandle());
            CartAttachmentSeat seat = get(packet.getEntityId());
            if (seat != null && seat.isRotationLocked()) {
                packet.setYaw(seat.getPassengerYaw());
                packet.setPitch(seat.getPassengerPitch());
            }
        } else if (event.getType() == PacketType.OUT_ENTITY_LOOK) {
            ClientboundMoveEntityPacketHandle packet = ClientboundMoveEntityPacketHandle.createHandle(event.getPacket().getHandle());
            CartAttachmentSeat seat = get(packet.getEntityId());
            if (seat != null && seat.isRotationLocked()) {
                packet.setYaw(seat.getPassengerYaw());
                packet.setPitch(seat.getPassengerPitch());
            }
        } else if (event.getType() == PacketType.OUT_ENTITY_METADATA) {
            ClientboundSetEntityDataPacketHandle packet = ClientboundSetEntityDataPacketHandle.createHandle(event.getPacket().getHandle());
            if (packet.getEntityId() == event.getPlayer().getEntityId()) {
                CartAttachmentSeat seat = get(packet.getEntityId());
                if (seat != null && seat.isRealPlayerHiddenFromSelf()) {
                    CommonPacket invisible = withInvisibleFlag(event.getPacket());
                    if (invisible != null) {
                        event.setPacket(invisible);
                    }
                }
            }
        } else if (event.getType() == PacketType.OUT_ENTITY_HEAD_ROTATION) {
            ClientboundRotateHeadPacketHandle packet = ClientboundRotateHeadPacketHandle.createHandle(event.getPacket().getHandle());
            CartAttachmentSeat seat = get(packet.getEntityId());
            if (seat != null && seat.isRotationLocked()) {
                packet.setHeadYaw(seat.getPassengerHeadYaw());
            }
        }
    }

    // The server resends the flags of a player to itself whenever they change, which would make the hidden player visible again.
    // The same packet instance can also be broadcast to other players, so a modified copy is sent instead.
    // The packet is a record with final fields, so the copy is made with its constructor rather than by cloning
    private static CommonPacket withInvisibleFlag(CommonPacket original) {
        Object originalHandle = original.getHandle();
        ClientboundSetEntityDataPacketHandle packet = ClientboundSetEntityDataPacketHandle.createHandle(originalHandle);
        List<Object> rawItems = new ArrayList<>();
        boolean changed = false;
        for (DataWatcher.PackedItem<Object> item : packet.getMetadataItems()) {
            DataWatcher.PackedItem<Byte> flags = item.translate(EntityHandle.DATA_FLAGS);
            if (flags != null) {
                rawItems.add(flags.cloneWithValue((byte) (flags.value() | EntityHandle.DATA_FLAG_INVISIBLE)).getRawHandle());
                changed = true;
            } else {
                rawItems.add(item.getRawHandle());
            }
        }
        if (!changed) {
            return null;
        }
        try {
            if (packetConstructor == null) {
                packetConstructor = originalHandle.getClass().getConstructor(int.class, List.class);
            }
            return new CommonPacket(packetConstructor.newInstance(packet.getEntityId(), rawItems));
        } catch (ReflectiveOperationException ex) {
            return null;
        }
    }

    private static Constructor<?> packetConstructor = null;
}
