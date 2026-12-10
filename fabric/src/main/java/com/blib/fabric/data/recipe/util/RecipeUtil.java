package com.blib.fabric.data.recipe.util;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import com.blib.fabric.data.recipe.RecipeTemplates;
import com.blib.fabric.data.recipe.builder.RecipeBuilder;

public class RecipeUtil {

    /**
     * Which (block, shape) pairs already have a crafting recipe, per builder. One block can feed several slabs (its own
     * and a polished or brick one): each gets a stonecutter recipe, but only the first gets the crafting-table one. The
     * crafting grids were identical, so the table only ever gave the first result and the others could never be made by
     * hand, while the recipe viewers listed them as craftable.
     */
    private static final java.util.Map<RecipeBuilder, java.util.Set<String>> SHAPED_SOURCES = new java.util.WeakHashMap<>();

    private static synchronized boolean firstShapedFrom(RecipeBuilder builder, Block block, String shape) {
        return SHAPED_SOURCES
            .computeIfAbsent(builder, $ -> new java.util.HashSet<>())
            .add(BuiltInRegistries.BLOCK.getKey(block) + "/" + shape);
    }

    public static void createSlabBlockManualAndStonecutterRecipes(RecipeBuilder builder, Block block, Block slabBlock) {
        if (firstShapedFrom(builder, block, "slab")) {
            builder.shaped()
                .withCategory(RecipeCategory.BUILDING_BLOCKS)
                .apply(RecipeTemplates.SLAB_BLOCK.apply(block))
                .withCustomName(outputItem -> outputItem + "_from_" + BuiltInRegistries.BLOCK.getKey(block).getPath())
                .into(6, slabBlock);
        }

        builder.stonecut(block)
            .withCategory(RecipeCategory.BUILDING_BLOCKS)
            .into(2, slabBlock);
    }

    public static void createStairBlockManualAndStonecutterRecipes(RecipeBuilder builder, Block block, Block stairBlock) {
        if (firstShapedFrom(builder, block, "stair")) {
            builder.shaped()
                .withCategory(RecipeCategory.BUILDING_BLOCKS)
                .apply(RecipeTemplates.STAIR_BLOCK.apply(block))
                .withCustomName(outputItem -> outputItem + "_from_" + BuiltInRegistries.BLOCK.getKey(block).getPath())
                .into(4, stairBlock);
        }

        builder.stonecut(block)
            .withCategory(RecipeCategory.BUILDING_BLOCKS)
            .into(1, stairBlock);
    }

    public static void createWallBlockManualAndStonecutterRecipes(RecipeBuilder builder, Block block, Block wallBlock) {
        if (firstShapedFrom(builder, block, "wall")) {
            builder.shaped()
                .withCategory(RecipeCategory.BUILDING_BLOCKS)
                .apply(RecipeTemplates.WALL_BLOCK.apply(block))
                .withCustomName(outputItem -> outputItem + "_from_" + BuiltInRegistries.BLOCK.getKey(block).getPath())
                .into(6, wallBlock);
        }

        builder.stonecut(block)
            .withCategory(RecipeCategory.BUILDING_BLOCKS)
            .into(1, wallBlock);
    }

    public static void createCompressedBlockRecipes2x2(RecipeBuilder builder, Item item, Block block) {
        builder.shaped()
            .withCategory(RecipeCategory.BUILDING_BLOCKS)
            .apply(RecipeTemplates.COMPRESSED_BLOCK_2x2.apply(item))
            .into(1, block);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, block)
            .withCustomName(name -> name + "_from_block")
            .into(4, item);
    }

    public static void createCompressedBlockRecipes3x3TagFriendlyWithDiscriminator(
        RecipeBuilder builder,
        Item item,
        TagKey<Item> itemTagKey,
        Block block
    ) {
        builder.shaped()
            .withCategory(RecipeCategory.BUILDING_BLOCKS)
            .apply(RecipeTemplates.COMPRESSED_BLOCK_3x3_TAG_FRIENDLY.apply(item, itemTagKey))
            .into(1, block);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, block)
            .withCustomName(name -> name + "_from_block")
            .into(9, item);
    }
}
