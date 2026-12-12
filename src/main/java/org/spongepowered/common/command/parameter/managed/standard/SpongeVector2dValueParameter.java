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

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.Coordinates;
import net.minecraft.commands.arguments.coordinates.Vec2Argument;
import net.minecraft.commands.arguments.coordinates.WorldCoordinate;
import net.minecraft.commands.arguments.coordinates.WorldCoordinates;
import net.minecraft.world.phys.Vec3;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.command.CommandCause;
import org.spongepowered.api.command.exception.ArgumentParseException;
import org.spongepowered.api.command.parameter.ArgumentReader;
import org.spongepowered.common.adventure.SpongeAdventure;
import org.spongepowered.common.command.brigadier.argument.ResourceKeyedArgumentValueParser;
import org.spongepowered.math.vector.Vector2d;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * A parameter for two coordinates that takes {@code x,y} as well as the {@code x y} that vanilla takes.
 *
 * <p>A client knows the parameter as vanilla's two coordinates, so it completes them, but it marks the comma as an
 * error while it still sends the command.</p>
 */
public final class SpongeVector2dValueParameter
    extends ResourceKeyedArgumentValueParser.ClientNativeCompletions<Vector2d> {

    private final ArgumentType<Coordinates> argument = Vec2Argument.vec2(false);

    public SpongeVector2dValueParameter(final ResourceKey key) {
        super(key);
    }

    @Override
    public CompletableFuture<Suggestions> listSuggestions(
        final com.mojang.brigadier.context.CommandContext<?> context,
        final SuggestionsBuilder builder
    ) {
        return this.argument.listSuggestions(context, builder);
    }

    @Override
    public @NonNull Optional<? extends Vector2d> parseValue(
        final @NonNull CommandCause cause,
        final ArgumentReader.@NonNull Mutable reader
    ) throws ArgumentParseException {
        final StringReader input = (StringReader) reader;
        try {
            final WorldCoordinate x;
            // Vanilla expects a number after a tilde unless a space follows, so we read a tilde before a comma here.
            if (input.canRead(2) && input.peek() == '~' && input.peek(1) == ',') {
                input.skip();
                x = new WorldCoordinate(true, 0.0);
            } else {
                x = WorldCoordinate.parseDouble(input, false);
            }
            if (!input.canRead() || (input.peek() != ' ' && input.peek() != ',')) {
                throw WorldCoordinates.ERROR_NOT_COMPLETE_2D.createWithContext(input);
            }
            input.skip();
            final WorldCoordinate z = WorldCoordinate.parseDouble(input, false);
            final Vec3 position = new WorldCoordinates(x, new WorldCoordinate(true, 0.0), z)
                .getPosition((CommandSourceStack) cause);
            return Optional.of(new Vector2d(position.x, position.z));
        } catch (final CommandSyntaxException e) {
            throw new ArgumentParseException(
                SpongeAdventure.asAdventure(e.getRawMessage()),
                e,
                e.getInput(),
                e.getCursor()
            );
        }
    }

    @Override
    public List<ArgumentType<?>> getClientCompletionArgumentType() {
        return Collections.singletonList(this.argument);
    }

}
