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
package org.spongepowered.common.test.gametest.entity;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.world.explosion.Explosion;
import org.spongepowered.api.world.explosion.ExplosionBlockInteractions;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.math.vector.Vector3d;

/**
 * Tests that an explosion pushes entities using the knockback set on its {@link Explosion}. We use a pig because
 * the server doesn't move a connected player itself, it only sends the push for the client to apply.
 *
 * <p>{@code sponge:explosion_knockback/floor}: a 3x6 bedrock floor with air above it. The pig is at (1,1,1) and
 * the explosion is two blocks away, with nothing in between to block it.</p>
 */
@GameTestGroup("explosion_knockback")
public final class ExplosionKnockbackGameTests {

    private static final String FLOOR = "sponge:explosion_knockback/floor";
    private static final Vec3 PIG = new Vec3(1.5, 1, 1.5);
    private static final Vec3 BLAST = new Vec3(1.5, 1, 3.5);

    @GameTest(structure = ExplosionKnockbackGameTests.FLOOR)
    void explosionPushesEntity(final GameTestHelper helper) {
        final Pig pig = ExplosionKnockbackGameTests.explodeNear(helper, 1);
        GameTestAssertions.assertTrue(helper, pig.getDeltaMovement().horizontalDistance() > 0.01, "The explosion did not push the pig: " + pig.getDeltaMovement());
        helper.succeed();
    }

    @GameTest(structure = ExplosionKnockbackGameTests.FLOOR)
    void explosionWithoutKnockbackLeavesEntityStill(final GameTestHelper helper) {
        final Pig pig = ExplosionKnockbackGameTests.explodeNear(helper, 0);
        GameTestAssertions.assertValueEqual(helper, pig.getDeltaMovement().horizontalDistance(), 0.0, "speed after an explosion with no knockback");
        helper.succeed();
    }

    /** Spawns a pig and sets off an explosion two blocks from it. The explosion is too weak to kill the pig and doesn't break blocks. */
    private static Pig explodeNear(final GameTestHelper helper, final double knockback) {
        final Pig pig = helper.spawn(EntityTypes.PIG, ExplosionKnockbackGameTests.PIG);
        pig.setNoAi(true);
        pig.setDeltaMovement(Vec3.ZERO);

        final Vec3 blast = helper.absoluteVec(ExplosionKnockbackGameTests.BLAST);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        world.triggerExplosion(Explosion.builder()
            .location(world.location(Vector3d.from(blast.x, blast.y, blast.z)))
            .radius(1.5F)
            .blockInteraction(ExplosionBlockInteractions.KEEP.get())
            .knockback(knockback)
            .build());
        GameTestAssertions.assertTrue(helper, pig.isAlive(), "The explosion killed the pig");
        return pig;
    }
}
