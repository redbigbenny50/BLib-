package com.blib.api.client.blood.v1;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

import com.blib.api.common.blood.v1.BloodType;
import com.blib.api.common.blood.v1.BloodTypeRegistry;
import com.blib.mod.client.blood.BloodClient;

/**
 * Nov 26 - what other mods can ask of advanced blood on the player's side. Client only.
 */
public final class BLibBloodClient {

    private BLibBloodClient() {}

    /** Whether the server has the advancedBlood game rule on. */
    public static boolean isEnabled() {
        return BloodClient.isEnabled();
    }

    /** The blood type with this id, as the server's data packs define it, or null. */
    public static BloodType type(ResourceLocation id) {
        return BloodTypeRegistry.CLIENT.byId(id);
    }

    /**
     * Spreads a pool of this blood type under an entity that stands for a puddle (avp_alien's acid). One per entity; it
     * fades once the entity is gone. Does nothing while advanced blood is off or the type is unknown.
     *
     * @param radius roughly how far the pool spreads, in blocks
     */
    public static void poolUnder(Entity owner, ResourceLocation typeId, float radius) {
        var type = BloodTypeRegistry.CLIENT.byId(typeId);

        if (type != null) {
            BloodClient.poolUnder(owner, type, radius);
        }
    }
}
