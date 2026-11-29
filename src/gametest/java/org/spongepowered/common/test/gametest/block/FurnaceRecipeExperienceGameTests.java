/*
 * This file is part of Sponge, licensed under the MIT License (MIT).
 *
 * Copyright (c) SpongePowered <https://www.spongepowered.org>
 * Copyright (c) contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package org.spongepowered.common.test.gametest.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

/**
 * A furnace remembers the recipes it used and drops their experience when it is broken. It can also remember a
 * recipe that is not a cooking recipe, which has no experience to drop. We check that a player can break such a
 * furnace, and that the cooking recipe next to it drops its experience.
 *
 * <p>{@code sponge:furnace_experience/furnace}: a 3x3 bedrock floor with a furnace at (1,1,1).</p>
 */
@GameTestGroup("furnace_experience")
public final class FurnaceRecipeExperienceGameTests {

    private static final String FURNACE = "sponge:furnace_experience/furnace";
    private static final BlockPos POS = new BlockPos(1, 1, 1);

    @GameTest(structure = FurnaceRecipeExperienceGameTests.FURNACE)
    void breakingFurnaceWithCraftingRecipeDropsExperience(final GameTestHelper helper) {
        final AbstractFurnaceBlockEntity furnace = helper.getBlockEntity(FurnaceRecipeExperienceGameTests.POS, AbstractFurnaceBlockEntity.class);
        furnace.setRecipeUsed(FurnaceRecipeExperienceGameTests.recipe(helper, "stick"));
        // Smelting raw iron gives 0.7 experience, so ten of them always drop at least one orb.
        final RecipeHolder<?> smelting = FurnaceRecipeExperienceGameTests.recipe(helper, "iron_ingot_from_smelting_raw_iron");
        for (int i = 0; i < 10; i++) {
            furnace.setRecipeUsed(smelting);
        }

        final ServerPlayer player = helper.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        GameTestAssertions.assertTrue(helper, player.gameMode.destroyBlock(helper.absolutePos(FurnaceRecipeExperienceGameTests.POS)),
            "The player could not break the furnace");

        helper.assertBlockPresent(Blocks.AIR, FurnaceRecipeExperienceGameTests.POS);
        final int experience = helper.getEntities(EntityTypes.EXPERIENCE_ORB).stream().mapToInt(ExperienceOrb::getValue).sum();
        GameTestAssertions.assertValueEqual(helper, experience, 7, "experience dropped by the furnace");
        helper.succeed();
    }

    private static RecipeHolder<?> recipe(final GameTestHelper helper, final String name) {
        return helper.getLevel().recipeAccess().byKey(ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace(name))).orElseThrow();
    }
}
