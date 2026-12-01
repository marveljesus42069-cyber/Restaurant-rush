package dev.mythlings.client;

import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.resources.Identifier;

public final class MythlingModelLayers {
    public static final ModelLayerLocation CHATGPT_COMPANION =
            new ModelLayerLocation(Identifier.fromNamespaceAndPath("mythlings", "chatgpt_companion"), "main");
    private MythlingModelLayers() {}
}