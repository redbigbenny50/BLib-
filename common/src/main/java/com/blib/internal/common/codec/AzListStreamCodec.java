package com.blib.internal.common.codec;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** A list, its length first. Unused at present. */
public class AzListStreamCodec<T> implements StreamCodec<FriendlyByteBuf, List<T>> {

    private final StreamCodec<FriendlyByteBuf, T> codec;

    public AzListStreamCodec(StreamCodec<FriendlyByteBuf, T> codec) {
        this.codec = codec;
    }

    @Override
    public @NotNull List<T> decode(FriendlyByteBuf buf) {
        // A VarInt, not a byte: a byte read back lists over 127 as negative and cut lists over 255 short.
        var size = buf.readVarInt();
        var list = new ArrayList<T>(size);

        for (int i = 0; i < size; i++) {
            list.add(codec.decode(buf));
        }

        return list;
    }

    @Override
    public void encode(FriendlyByteBuf buf, List<T> elements) {
        buf.writeVarInt(elements.size());
        elements.forEach(element -> codec.encode(buf, element));
    }
}
