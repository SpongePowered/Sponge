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
package org.spongepowered.common.command.parameter.managed.standard;

import com.google.common.collect.ImmutableList;
import com.mojang.brigadier.arguments.ArgumentType;
import net.kyori.adventure.text.Component;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.CommandCompletion;
import org.spongepowered.api.command.exception.ArgumentParseException;
import org.spongepowered.api.command.parameter.ArgumentReader;
import org.spongepowered.api.data.persistence.DataContainer;
import org.spongepowered.api.data.persistence.DataFormats;
import org.spongepowered.api.data.persistence.InvalidDataException;
import org.spongepowered.api.data.persistence.InvalidDataFormatException;
import org.spongepowered.common.command.brigadier.argument.ResourceKeyedArgumentValueParser;
import org.spongepowered.common.util.Constants;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

public final class SpongeDataContainerValueParameter extends ResourceKeyedArgumentValueParser<DataContainer> {

    public SpongeDataContainerValueParameter(final ResourceKey key) {
        super(key);
    }

    @Override
    public List<CommandCompletion> complete(final @NonNull CommandCause context, final @NonNull String currentInput) {
        return ImmutableList.of();
    }

    @Override
    public List<ArgumentType<?>> getClientCompletionArgumentType() {
        return Collections.singletonList(Constants.Command.NBT_ARGUMENT_TYPE);
    }

    @Override
    public @NonNull Optional<? extends DataContainer> parseValue(
            final @NonNull CommandCause cause, final ArgumentReader.@NonNull Mutable reader) throws ArgumentParseException {
        final ArgumentReader.Immutable state = reader.immutable();
        final ArgumentParseException notSnbt;
        try {
            return Optional.of(reader.parseDataContainer());
        } catch (final ArgumentParseException e) {
            notSnbt = e;
        }
        reader.setState(state);
        // HOCON has no end of its own, and JSON is HOCON as well, so the rest of the input is read as one document.
        final String rest = reader.remaining();
        try {
            final DataContainer container = DataFormats.HOCON.get().read(rest);
            while (reader.canRead()) {
                reader.skipChar();
            }
            return Optional.of(container);
        } catch (final InvalidDataException | InvalidDataFormatException | IOException notHocon) {
            throw reader.createException(
                Component.text()
                    .append(Component.text("The data is neither SNBT nor HOCON."))
                    .append(Component.newline())
                    .append(Component.text("SNBT: "))
                    .append(notSnbt.superText())
                    .append(Component.newline())
                    .append(Component.text("HOCON: " + notHocon.getMessage()))
                    .build()
            );
        }
    }
}
