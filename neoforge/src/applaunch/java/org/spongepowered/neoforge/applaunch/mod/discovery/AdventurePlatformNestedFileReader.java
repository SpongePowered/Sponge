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
package org.spongepowered.neoforge.applaunch.mod.discovery;

import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.fml.loading.moddiscovery.readers.JarModsDotTomlModFileReader;
import net.neoforged.neoforgespi.locating.IModFile;
import net.neoforged.neoforgespi.locating.IModFileReader;
import net.neoforged.neoforgespi.locating.ModFileDiscoveryAttributes;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Collections;

/**
 * We force adventure API and related jars to be in the game layer, so we can mixin into.
 */
public class AdventurePlatformNestedFileReader implements IModFileReader {
    @Override
    public @Nullable IModFile read(JarContents jar, final ModFileDiscoveryAttributes attributes) {
        if (attributes.parent() != null && attributes.parent().getId().equals("adventure_platform_neoforge")) {
            /*
             * adventure-platform-mod-shared was already on the GAME layer and provides the same services.
             * So we must disable adventure-platform-neoforge-services to avoid conflicts.
             */
            if (jar.getPrimaryPath().getFileName().toString().startsWith("net.kyori.adventure-platform-neoforge-services-")) {
                try {
                    jar = JarContents.ofFilteredPaths(Collections.singletonList(new JarContents.FilteredPath(jar.getPrimaryPath(), path -> !path.startsWith("META-INF/services"))));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }

            return IModFile.create(jar, JarModsDotTomlModFileReader::manifestParser, IModFile.Type.GAMELIBRARY, attributes);
        }
        return null;
    }
}
