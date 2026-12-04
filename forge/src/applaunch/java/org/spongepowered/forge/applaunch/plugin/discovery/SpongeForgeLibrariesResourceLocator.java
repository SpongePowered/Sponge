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
package org.spongepowered.forge.applaunch.plugin.discovery;

import net.minecraftforge.fml.loading.FMLEnvironment;
import org.apache.logging.log4j.LogManager;
import org.spongepowered.common.applaunch.AppLaunch;
import org.spongepowered.common.applaunch.plugin.PluginPlatform;
import org.spongepowered.forge.applaunch.mod.discovery.library.Log4JLogger;
import org.spongepowered.libs.LibraryManager;
import org.spongepowered.plugin.Environment;
import org.spongepowered.plugin.builtin.jvm.JVMPluginResource;
import org.spongepowered.plugin.discovery.PluginResourceLocator;
import org.spongepowered.plugin.discovery.UnknownResourceStrategy;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;

public final class SpongeForgeLibrariesResourceLocator implements PluginResourceLocator {

    @Override
    public String name() {
        return "spongeforge_libraries";
    }

    @Override
    public Collection<Result> locatePluginResources(final Environment environment) throws Exception {
        final List<Result> resources = new LinkedList<>();
        if (!FMLEnvironment.production) {
            return resources;
        }

        final PluginPlatform platform = AppLaunch.pluginPlatform();
        final LibraryManager libraryManager = new LibraryManager(
            new Log4JLogger(LogManager.getLogger(LibraryManager.class)),
            platform.config().checkLibraryHashes(),
            Path.of(platform.tokens().replace(platform.config().librariesDirectory())),
            SpongeForgeLibrariesResourceLocator.class.getResource("/sponge-libraries.json")
        );

        libraryManager.validate();
        libraryManager.finishedProcessing();

        final UnknownResourceStrategy strategy = new UnknownResourceStrategy(false, true);
        for (final LibraryManager.Library library : libraryManager.getAll("main")) {
            resources.add(new Result(JVMPluginResource.create(environment, library.file()), strategy));
        }

        return resources;
    }
}
