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
package org.spongepowered.forge.applaunch.mod.discovery;

import net.minecraftforge.forgespi.locating.IDependencyLocator;
import net.minecraftforge.forgespi.locating.IModFile;
import org.spongepowered.common.applaunch.AppLaunch;
import org.spongepowered.forge.applaunch.plugin.metadata.PluginMetadataConverter;
import org.spongepowered.plugin.metadata.PluginMetadata;

import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * This is not used as a dependency locator.
 * This is the only place where we can get a list of all mod files before mods are actually loaded.
 */
public class SpongeForgeDependencyLocator extends AbstractModProvider implements IDependencyLocator {

    @Override
    public List<IModFile> scanMods(final Iterable<IModFile> loadedMods) {
        final Stream<PluginMetadata> allMetadata = StreamSupport.stream(loadedMods.spliterator(), false)
            .flatMap(file -> file.getModInfos().stream())
            .map(info -> info.getConfig().<PluginMetadata>getConfigElement("spongeMetadata").orElseGet(() -> PluginMetadataConverter.modToPlugin(info)));

        if (AppLaunch.pluginPlatform().discovery().checkConflicts(allMetadata)) {
            throw new IllegalStateException("Fatal plugin conflicts have been detected.");
        }

        return Collections.emptyList();
    }

    @Override
    public String name() {
        return "spongeforge";
    }
}
