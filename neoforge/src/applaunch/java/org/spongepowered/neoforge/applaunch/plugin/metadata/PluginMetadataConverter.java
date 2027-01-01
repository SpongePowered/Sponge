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
package org.spongepowered.neoforge.applaunch.plugin.metadata;

import net.neoforged.fml.loading.moddiscovery.ModInfo;
import net.neoforged.neoforgespi.language.IModFileInfo;
import net.neoforged.neoforgespi.language.IModInfo;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.VersionRange;
import org.spongepowered.common.applaunch.plugin.PluginPlatform;
import org.spongepowered.plugin.metadata.PluginMetadata;
import org.spongepowered.plugin.metadata.builtin.InheritableMetadata;
import org.spongepowered.plugin.metadata.builtin.StandardPluginMetadata;
import org.spongepowered.plugin.metadata.model.PluginConflict;
import org.spongepowered.plugin.metadata.model.PluginContributor;
import org.spongepowered.plugin.metadata.model.PluginDependency;
import org.spongepowered.plugin.metadata.model.PluginLinks;
import org.spongepowered.plugin.metadata.model.PluginLoaderSpecification;

import java.net.URISyntaxException;
import java.net.URL;
import java.util.List;
import java.util.Optional;

public final class PluginMetadataConverter {
    private static final VersionRange ANY_VERSION;

    static {
        try {
            ANY_VERSION = VersionRange.createFromVersionSpec("*");
        } catch (InvalidVersionSpecificationException e) {
            throw new RuntimeException(e);
        }
    }

    public static PluginMetadata modToPlugin(final IModInfo info) {
        final List<IModFileInfo.LanguageSpec> loaders = info.getOwningFile().requiredLanguageLoaders();
        final PluginLoaderSpecification loaderSpec;
        if (loaders.isEmpty()) {
            loaderSpec = new PluginLoaderSpecification("neoforge", PluginMetadataConverter.ANY_VERSION);
        } else {
            final VersionRange loaderVersion = loaders.getFirst().acceptedVersions();
            loaderSpec = new PluginLoaderSpecification("neoforge:" + loaders.getFirst().languageName(), loaderVersion == null ? PluginMetadataConverter.ANY_VERSION : loaderVersion);
        }

        final InheritableMetadata.Builder builder = InheritableMetadata.builder();
        builder
            .name(info.getDisplayName())
            .version(info.getVersion())
            .loader(loaderSpec)
            .description(info.getDescription())
            .properties(info.getModProperties());

        if (info instanceof ModInfo modInfo) {
            builder.addContributor(new PluginContributor(modInfo.getConfigElement("authors").orElse("unknown").toString(), Optional.empty()));
            try {
                final URL issueURL = modInfo.getOwningFile().getIssueURL();
                builder.links(new PluginLinks(null, null, issueURL == null ? null : issueURL.toURI()));
            } catch (URISyntaxException ignored) {}
        }

        for (final IModInfo.ModVersion dependency : info.getDependencies()) {
            try {
                switch (dependency.getType()) {
                    case REQUIRED:
                    case OPTIONAL:
                        builder.addDependency(new PluginDependency(
                            dependency.getModId(),
                            dependency.getVersionRange(),
                            PluginMetadataConverter.orderingToLoad(dependency.getOrdering()),
                            dependency.getType() == IModInfo.DependencyType.OPTIONAL
                        ));
                        break;
                    case INCOMPATIBLE:
                    case DISCOURAGED:
                        builder.addConflict(new PluginConflict(
                            dependency.getModId(),
                            dependency.getVersionRange(),
                            dependency.getType() == IModInfo.DependencyType.INCOMPATIBLE,
                            dependency.getReason()
                        ));
                        break;
                }
            } catch (final Exception e) {
                PluginPlatform.LOGGER.warn("Cannot convert dependency {} from mod {}.", dependency.getModId(), info.getModId(), e);
            }
        }

        return StandardPluginMetadata.builder()
            .id(info.getModId())
            .override(builder.build())
            .build();
    }

    private static PluginDependency.LoadOrder orderingToLoad(final IModInfo.Ordering ordering) {
        return switch (ordering) {
            case BEFORE -> PluginDependency.LoadOrder.BEFORE;
            case AFTER -> PluginDependency.LoadOrder.AFTER;
            case NONE -> PluginDependency.LoadOrder.UNDEFINED;
        };
    }
}
