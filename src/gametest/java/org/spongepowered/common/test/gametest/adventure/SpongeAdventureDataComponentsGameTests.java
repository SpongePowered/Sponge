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
package org.spongepowered.common.test.gametest.adventure;

import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.event.DataComponentValue;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.gson.GsonDataComponentValue;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.common.adventure.SpongeAdventure;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.util.Map;
import java.util.Optional;

/**
 * Regression test for #4352: public {@link DataComponentValue} implementations must survive the
 * conversion of an Adventure item hover event to vanilla.
 */
@GameTestGroup("adventure")
public final class SpongeAdventureDataComponentsGameTests {

    @GameTest
    public void gsonDataComponentsAreConverted(final GameTestHelper helper) {
        final Map<Key, DataComponentValue> components = Map.of(
            Key.key("minecraft:damage"), GsonDataComponentValue.gsonDataComponentValue(new JsonPrimitive(7)),
            Key.key("minecraft:enchantments"), GsonDataComponentValue.gsonDataComponentValue(
                JsonParser.parseString("{\"minecraft:sharpness\":3,\"minecraft:unbreaking\":2}")),
            Key.key("minecraft:item_name"), DataComponentValue.removed()
        );

        final DataComponentPatch patch = SpongeAdventure.asVanilla(components);

        helper.assertTrue(
            patch.get(DataComponents.DAMAGE).filter(value -> value == 7).isPresent(),
            "damage should decode to 7"
        );
        helper.assertTrue(
            patch.get(DataComponents.ENCHANTMENTS).map(enchantments -> enchantments.size() == 2).orElse(false),
            "enchantments should decode with registry access"
        );
        final Optional<?> removed = patch.entrySet().stream()
            .filter(entry -> entry.getKey() == DataComponents.ITEM_NAME)
            .map(Map.Entry::getValue)
            .findFirst()
            .orElse(null);
        helper.assertTrue(removed != null && removed.isEmpty(), "item_name should be explicitly removed");
        helper.succeed();
    }

    @GameTest
    public void itemHoverUsesPublicDataComponents(final GameTestHelper helper) {
        final HoverEvent<HoverEvent.ShowItem> hover = HoverEvent.showItem(
            Key.key("minecraft:iron_sword"),
            1,
            Map.of(Key.key("minecraft:damage"), GsonDataComponentValue.gsonDataComponentValue(new JsonPrimitive(9)))
        );

        final net.minecraft.network.chat.HoverEvent vanilla = SpongeAdventure.asVanillaNullable(hover);
        final net.minecraft.network.chat.HoverEvent.ItemStackInfo info =
            vanilla.getValue(net.minecraft.network.chat.HoverEvent.Action.SHOW_ITEM);
        final ItemStack stack = info.getItemStack();
        final Integer damage = stack.get(DataComponents.DAMAGE);

        helper.assertTrue(damage != null && damage == 9, "damage should be present on the hovered item");
        helper.succeed();
    }
}
