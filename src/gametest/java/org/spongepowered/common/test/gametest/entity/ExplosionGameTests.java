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

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.phys.AABB;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.entity.EntityTypes;
import org.spongepowered.api.entity.explosive.Explosive;
import org.spongepowered.api.entity.explosive.fused.PrimedTNT;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.world.ExplosionEvent;
import org.spongepowered.api.world.explosion.Explosion;
import org.spongepowered.api.world.explosion.ExplosionBlockInteractions;
import org.spongepowered.api.world.server.ServerLocation;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.math.vector.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a plugin reads from the {@link Explosion} of an {@link ExplosionEvent.Pre} and an
 * {@link ExplosionEvent.Detonate}, whichever way the explosion started: primed TNT, a creeper, or a plugin triggering
 * one it built. Every test explodes in the middle of {@code sponge:explosion/stone_ring}.
 */
@GameTestGroup("explosion")
public final class ExplosionGameTests {

    private static final BlockPos CENTER = new BlockPos(3, 1, 3);

    @GameTest(structure = CreeperExplosions.STONE_RING, maxTicks = CreeperExplosions.MAX_TICKS)
    void fromTnt(final GameTestHelper helper) {
        final Explosions explosions = Explosions.watch(helper);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final PrimedTNT tnt = world.createEntity(EntityTypes.TNT, ExplosionGameTests.center(helper));
        // The default fuse of four seconds would outlast the test
        ((PrimedTnt) tnt).setFuse(1);
        GameTestAssertions.assertTrue(helper, world.spawnEntity(tnt), "The TNT didn't spawn");

        helper.succeedWhen(() -> explosions.assertReadable(helper, tnt));
    }

    @GameTest(structure = CreeperExplosions.STONE_RING, maxTicks = CreeperExplosions.MAX_TICKS)
    void fromCreeper(final GameTestHelper helper) {
        final Explosions explosions = Explosions.watch(helper);
        final Creeper creeper = CreeperExplosions.spawn(helper);
        creeper.ignite();

        helper.succeedWhen(() -> explosions.assertReadable(helper, (Explosive) creeper));
    }

    @GameTest(structure = CreeperExplosions.STONE_RING)
    void fromPlugin(final GameTestHelper helper) {
        final Explosions explosions = Explosions.watch(helper);
        final EventRecorder recorder = EventRecorder.start(helper);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Explosion built = Explosion.builder()
            .location(ServerLocation.of(world, ExplosionGameTests.center(helper)))
            .radius(3)
            .build();
        world.triggerExplosion(built);
        recorder.stop();

        explosions.assertReadable(helper, null);
        for (final Seen seen : explosions.seen) {
            GameTestAssertions.assertTrue(
                helper,
                seen.explosion() == built,
                "The " + seen.event() + " explosion is not the one the plugin built"
            );
        }
        // The control for fromPluginKeepsBuiltValues: an explosion left to break blocks changes the stones
        GameTestAssertions.assertTrue(
            helper,
            recorder.events().contains("All"),
            "The explosion changed no block: " + recorder.entries()
        );
        helper.succeed();
    }

    @GameTest(structure = CreeperExplosions.STONE_RING)
    void fromPluginKeepsBuiltValues(final GameTestHelper helper) {
        final Explosions explosions = Explosions.watch(helper);
        final EventRecorder recorder = EventRecorder.start(helper);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Vector3d center = ExplosionGameTests.center(helper);
        world.triggerExplosion(
            Explosion.builder()
                .location(ServerLocation.of(world, center))
                .radius(2)
                .canCauseFire(false)
                .blockInteraction(ExplosionBlockInteractions.KEEP.get())
                .shouldDamageEntities(false)
                .shouldPlaySmoke(true)
                .resolution(8)
                .randomness(0.5F)
                .knockback(0.25)
                .build()
        );
        recorder.stop();

        explosions.assertReadable(helper, null);
        for (final Seen seen : explosions.seen) {
            final Explosion explosion = seen.explosion();
            final String of = " of the " + seen.event() + " explosion";
            GameTestAssertions.assertValueEqual(helper, explosion.location().position(), center, "position" + of);
            GameTestAssertions.assertValueEqual(
                helper,
                explosion.serverLocation(),
                explosion.location(),
                "serverLocation()" + of
            );
            GameTestAssertions.assertValueEqual(
                helper,
                explosion.blockPosition(),
                center.toInt(),
                "blockPosition()" + of
            );
            GameTestAssertions.assertValueEqual(helper, explosion.radius(), 2F, "radius()" + of);
            GameTestAssertions.assertValueEqual(helper, explosion.canCauseFire(), false, "canCauseFire()" + of);
            GameTestAssertions.assertValueEqual(
                helper,
                explosion.shouldBreakBlocks(),
                false,
                "shouldBreakBlocks()" + of
            );
            GameTestAssertions.assertValueEqual(
                helper,
                explosion.shouldDamageEntities(),
                false,
                "shouldDamageEntities()" + of
            );
            GameTestAssertions.assertValueEqual(helper, explosion.shouldPlaySmoke(), true, "shouldPlaySmoke()" + of);
            GameTestAssertions.assertValueEqual(helper, explosion.resolution(), 8, "resolution()" + of);
            GameTestAssertions.assertValueEqual(helper, explosion.randomness(), 0.5F, "randomness()" + of);
            GameTestAssertions.assertValueEqual(helper, explosion.knockback(), 0.25, "knockback()" + of);
        }
        GameTestAssertions.assertFalse(
            helper,
            recorder.events().contains("All"),
            "The explosion changed blocks: " + recorder.entries()
        );
        helper.succeed();
    }

    private static Vector3d center(final GameTestHelper helper) {
        final BlockPos center = helper.absolutePos(ExplosionGameTests.CENTER);
        return Vector3d.from(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
    }

    /** @param thrown what reading the explosion threw while its event was being handled, if anything */
    private record Seen(String event, Explosion explosion, ServerWorld eventWorld, @Nullable Throwable thrown) {
    }

    /** The explosion events thrown inside one test's structure, in order */
    private static final class Explosions {

        private final List<Seen> seen = new ArrayList<>();
        private final List<EventListener<?>> listeners = new ArrayList<>();
        private final AABB bounds;

        private Explosions(final AABB bounds) {
            this.bounds = bounds;
        }

        static Explosions watch(final GameTestHelper helper) {
            final Explosions explosions = new Explosions(helper.getBounds());
            final EventListener<ExplosionEvent.Pre> pre = event -> explosions.see(
                "Pre",
                event.explosion(),
                event.world()
            );
            final EventListener<ExplosionEvent.Detonate> detonate = event -> explosions.see(
                "Detonate",
                event.explosion(),
                event.world()
            );
            explosions.listeners.add(pre);
            explosions.listeners.add(detonate);
            SpongeGameTests.listen(ExplosionEvent.Pre.class, pre);
            SpongeGameTests.listen(ExplosionEvent.Detonate.class, detonate);
            return explosions;
        }

        private void see(final String event, final Explosion explosion, final ServerWorld eventWorld) {
            // Listeners are global and tests in a batch share ticks, so explosions of other tests are ignored
            final Vector3d position = explosion.location().position();
            if (!this.bounds.contains(position.x(), position.y(), position.z())) {
                return;
            }
            @Nullable Throwable thrown = null;
            // Read here as a plugin's listener would, and kept for the test to report: the event manager only logs
            // what a listener throws, and an error thrown later from the test's own tick would stop the server
            try {
                explosion.world();
                explosion.serverLocation();
                explosion.blockPosition();
                explosion.sourceExplosive();
                explosion.radius();
                explosion.canCauseFire();
                explosion.shouldPlaySmoke();
                explosion.shouldBreakBlocks();
                explosion.shouldDamageEntities();
                explosion.resolution();
                explosion.randomness();
                explosion.knockback();
            } catch (final RuntimeException | LinkageError e) {
                thrown = e;
            }
            this.seen.add(new Seen(event, explosion, eventWorld, thrown));
        }

        /**
         * Fails until one explosion has thrown both events, then checks that each event's explosion could be read, and
         * that it is in the test's world and came from {@code source}.
         */
        void assertReadable(final GameTestHelper helper, final @Nullable Explosive source) {
            GameTestAssertions.assertValueEqual(
                helper,
                this.seen.stream().map(Seen::event).toList(),
                List.of("Pre", "Detonate"),
                "explosion events"
            );
            this.listeners.forEach(Sponge.eventManager()::unregisterListeners);
            for (final Seen seen : this.seen) {
                final String of = " of the " + seen.event() + " explosion";
                GameTestAssertions.assertTrue(
                    helper,
                    seen.thrown() == null,
                    "A getter" + of + " threw " + seen.thrown()
                );
                final Explosion explosion = seen.explosion();
                GameTestAssertions.assertValueEqual(helper, explosion.world(), helper.getLevel(), "world()" + of);
                GameTestAssertions.assertValueEqual(
                    helper,
                    explosion.location().world(),
                    explosion.world(),
                    "location().world()" + of
                );
                GameTestAssertions.assertValueEqual(
                    helper,
                    seen.eventWorld(),
                    explosion.world(),
                    "the event's world()" + of
                );
                GameTestAssertions.assertValueEqual(
                    helper,
                    explosion.sourceExplosive(),
                    Optional.ofNullable(source),
                    "sourceExplosive()" + of
                );
            }
        }
    }
}
