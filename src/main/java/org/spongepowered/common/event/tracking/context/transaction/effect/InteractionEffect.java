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
package org.spongepowered.common.event.tracking.context.transaction.effect;

import net.minecraft.world.InteractionResult;
import org.spongepowered.common.event.tracking.context.transaction.pipeline.InteractionPipeline;

/**
 * A player's interaction that an {@link InteractionPipeline} runs as a side effect, so that what the interaction
 * changes is logged as its children.
 *
 * @param <A> The arguments of the interaction
 */
public interface InteractionEffect<A extends InteractionEffect.Args> {

    /**
     * Gets the side effect that the interaction runs as.
     *
     * @return The label of the side effect
     */
    ProcessingSideEffect label();

    /**
     * Runs the interaction.
     *
     * @param pipeline The pipeline that runs the interaction
     * @param args The arguments of the interaction
     * @return The result of the interaction
     */
    InteractionResult interact(InteractionPipeline<A> pipeline, A args);

    sealed interface Args permits InteractionAtArgs, UseItemOnArgs, UseItemAtArgs, UseItemArgs {}
}
