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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.EventContextKeys;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.world.ExplosionEvent;
import org.spongepowered.api.projectile.source.ProjectileSource;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;

/**
 * A ghast fireball or a wither skull that flies more than 30 blocks above the height limit explodes and is
 * removed. We check that the explosion names the shooter as its projectile source, both up there and when the
 * projectile hits a block.
 *
 * <p>Every test cancels the {@link ExplosionEvent.Pre} it listens for, so nothing is damaged.</p>
 *
 * <p>{@code sponge:fireball_height/floor}: a 3x3 bedrock floor with air above it. The shooter stands in the corner
 * at (0,1,0). The projectile for the hit tests starts just above the middle of the floor and flies down into it.</p>
 */
@GameTestGroup("fireball_height")
public final class FireballHeightLimitGameTests {

    private static final String FLOOR = "sponge:fireball_height/floor";
    private static final Vec3 SHOOTER = new Vec3(0.5, 1, 0.5);
    private static final Vec3 ABOVE_FLOOR = new Vec3(1.5, 1.5, 1.5);
    private static final Vec3 DOWN = new Vec3(0, -1, 0);

    @GameTest(structure = FireballHeightLimitGameTests.FLOOR, maxTicks = 40)
    void largeFireballAboveHeightLimitExplodes(final GameTestHelper helper) {
        FireballHeightLimitGameTests.explodes(helper, true, (level, shooter) -> new LargeFireball(level, shooter, FireballHeightLimitGameTests.DOWN, 1));
    }

    @GameTest(structure = FireballHeightLimitGameTests.FLOOR, maxTicks = 40)
    void witherSkullAboveHeightLimitExplodes(final GameTestHelper helper) {
        FireballHeightLimitGameTests.explodes(helper, true, (level, shooter) -> new WitherSkull(level, shooter, FireballHeightLimitGameTests.DOWN));
    }

    @GameTest(structure = FireballHeightLimitGameTests.FLOOR, maxTicks = 40)
    void largeFireballHitExplodes(final GameTestHelper helper) {
        FireballHeightLimitGameTests.explodes(helper, false, (level, shooter) -> new LargeFireball(level, shooter, FireballHeightLimitGameTests.DOWN, 1));
    }

    @GameTest(structure = FireballHeightLimitGameTests.FLOOR, maxTicks = 40)
    void witherSkullHitExplodes(final GameTestHelper helper) {
        FireballHeightLimitGameTests.explodes(helper, false, (level, shooter) -> new WitherSkull(level, shooter, FireballHeightLimitGameTests.DOWN));
    }

    /**
     * Spawns the projectile, either above the height limit or just above the floor, and waits for it to explode and
     * be removed. The explosion must have the shooter as its projectile source.
     */
    private static void explodes(final GameTestHelper helper, final boolean aboveHeightLimit,
            final BiFunction<ServerLevel, LivingEntity, AbstractHurtingProjectile> factory) {
        final ServerLevel level = helper.getLevel();
        final ServerPlayer shooter = helper.makeMockServerPlayerInLevel();
        final Vec3 shooterPos = helper.absoluteVec(FireballHeightLimitGameTests.SHOOTER);
        shooter.snapTo(shooterPos.x, shooterPos.y, shooterPos.z, 0, 0);

        final AbstractHurtingProjectile projectile = factory.apply(level, shooter);
        final Vec3 floor = helper.absoluteVec(FireballHeightLimitGameTests.ABOVE_FLOOR);
        // Vanilla removes the projectile once its block position is more than 30 above the highest block.
        projectile.setPos(floor.x, aboveHeightLimit ? level.getMaxY() + 32 : floor.y, floor.z);

        final List<Optional<ProjectileSource>> sources = new CopyOnWriteArrayList<>();
        final EventListener<ExplosionEvent.Pre> listener = event -> {
            if (event.cause().contains(projectile)) {
                sources.add(event.context().get(EventContextKeys.PROJECTILE_SOURCE));
                event.setCancelled(true);
            }
        };
        SpongeGameTests.listen(ExplosionEvent.Pre.class, listener);
        level.addFreshEntity(projectile);

        helper.startSequence()
            .thenWaitUntil(() -> GameTestAssertions.assertTrue(helper, projectile.isRemoved(), "The projectile is still flying at " + projectile.position()))
            .thenExecute(() -> {
                Sponge.eventManager().unregisterListeners(listener);
                GameTestAssertions.assertValueEqual(helper, sources.size(), 1, "explosions caused by the projectile");
                GameTestAssertions.assertTrue(helper, sources.get(0).filter(source -> source == shooter).isPresent(),
                    "The explosion's projectile source is " + sources.get(0) + ", not the shooter");
            })
            .thenSucceed();
    }
}
