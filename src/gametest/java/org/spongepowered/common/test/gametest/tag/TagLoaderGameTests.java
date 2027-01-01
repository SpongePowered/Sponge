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
package org.spongepowered.common.test.gametest.tag;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagLoader;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;

/**
 * Mods can load tags from their own resource manager. JEI does this on the client to read the vanilla recipes.
 * Sponge only gives the plugin tags to the server's resource manager, so these have none.
 */
@GameTestGroup("tag_loader")
public final class TagLoaderGameTests {

    @GameTest
    void tagsLoadWithoutPluginTags(final GameTestHelper helper) {
        // We don't close this manager. That would close the packs the server is still using.
        final List<PackResources> packs = helper.getLevel().getServer().getResourceManager().listPacks().toList();
        TagLoaderGameTests.assertLoads(helper, new MultiPackResourceManager(PackType.SERVER_DATA, packs));
        helper.succeed();
    }

    @GameTest
    void tagsLoadFromAnyResourceManager(final GameTestHelper helper) {
        final ResourceManager server = helper.getLevel().getServer().getResourceManager();
        final ResourceManager other = (ResourceManager) Proxy.newProxyInstance(
            ResourceManager.class.getClassLoader(),
            new Class<?>[] {ResourceManager.class},
            (proxy, method, args) -> method.invoke(server, args)
        );
        TagLoaderGameTests.assertLoads(helper, other);
        helper.succeed();
    }

    private static void assertLoads(final GameTestHelper helper, final ResourceManager resources) {
        final Map<ResourceLocation, List<TagLoader.EntryWithSource>> tags =
            new TagLoader<>(
                TagLoader.ElementLookup.fromFrozenRegistry(BuiltInRegistries.BLOCK),
                Registries.tagsDirPath(Registries.BLOCK)
            ).load(resources);
        GameTestAssertions.assertTrue(
            helper,
            tags.containsKey(BlockTags.FLOWER_POTS.location()),
            "The vanilla block tags are not loaded"
        );
    }
}
