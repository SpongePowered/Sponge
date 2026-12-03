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

/**
 * The side effect of a transaction that the transactions logged while it runs are children of. Vanilla runs the side
 * effects itself, so each one only labels its children, and a side effect resumes the last one of its transaction
 * when it has the same label.
 */
public enum ProcessingSideEffect {

    // The new state's onPlace after a block change
    BLOCK_ADDED,
    // A player's inventory changes being sent to the player
    BROADCAST_INVENTORY_CHANGES,
    // The items that an entity drops
    ENTITY_PERFORMING_DROPS,
    // What an exploded block does while it explodes, such as priming TNT
    EXPLODE_BLOCK,
    // A player using a block without an item, or using an item without a block
    INTERACTION_ITEM,
    // A player using an item on a block, as the block handles it
    INTERACTION_USE_ITEM_ON_BLOCK,
    // A player's inventory changing
    INVENTORY,
    // The neighbor and comparator updates after a block change
    NOTIFY_NEIGHBOR,
    // The old state's onRemove after a block change
    OLD_BLOCK_ON_REPLACE,
    // The drops that a block prepares before it is destroyed
    PREPARE_BLOCK_DROPS,
    // The drops that an explosion pops after it has destroyed its blocks
    SPAWN_DESTRUCT_BLOCKS,
    // The shape updates of the blocks around a block change
    UPDATE_CONNECTING_BLOCKS,
    // A player using the item in their hand
    USE_ITEM,
    // A player using an item on a block, as the item handles it
    USE_ITEM_AT,
    // Forge's and NeoForge's block state change hook, the last side effect of a block change
    WORLD_BLOCK_CHANGE_COMPLETE;

    /**
     * The arguments of a player's interaction that an
     * {@link org.spongepowered.common.event.tracking.context.transaction.pipeline.InteractionPipeline} runs.
     */
    public sealed interface Args permits InteractionAtArgs, UseItemArgs, UseItemAtArgs, UseItemOnArgs {}
}
