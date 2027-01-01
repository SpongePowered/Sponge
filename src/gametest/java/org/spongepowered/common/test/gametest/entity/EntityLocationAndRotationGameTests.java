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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.api.entity.Entity;
import org.spongepowered.api.event.entity.MoveEntityEvent;
import org.spongepowered.api.util.RelativePositions;
import org.spongepowered.api.world.server.ServerLocation;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.SpongeGameTests;
import org.spongepowered.math.vector.Vector3d;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/**
 * Covers the relative overload of
 * {@link Entity#setLocationAndRotation(ServerLocation, Vector3d, EnumSet)}.
 */
@GameTestGroup("entity")
public final class EntityLocationAndRotationGameTests {

    private static final double TOLERANCE = 1.0E-4;

    @GameTest(maxTicks = 20)
    void relativePositionsModifyPlayer(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final ServerPlayer minecraftPlayer = helper.makeMockServerPlayerInLevel();
        final org.spongepowered.api.entity.living.player.server.ServerPlayer player =
                (org.spongepowered.api.entity.living.player.server.ServerPlayer) (Object) minecraftPlayer;

        final ServerWorld world = (ServerWorld) (Object) level;
        final ServerLocation origin = ServerLocation.of(world, player.position());
        player.setLocationAndRotation(origin, new Vector3d(10.0, 20.0, 0.0));
        EntityLocationAndRotationGameTests.assertRotation(helper, player, 10.0, 20.0);

        // The position is absolute (the unchanged origin) while PITCH and YAW are offsets.
        final boolean rotated = player.setLocationAndRotation(origin, new Vector3d(5.0, 15.0, 0.0),
                EnumSet.of(RelativePositions.PITCH, RelativePositions.YAW));
        helper.assertTrue(rotated, "The relative rotation was rejected");
        EntityLocationAndRotationGameTests.assertClose(helper, "position", origin.position(), player.position());
        EntityLocationAndRotationGameTests.assertRotation(helper, player, 15.0, 35.0);

        // X and Z are offsets, Y is absolute (kept) and the unmarked rotation axes are absolute zero.
        final ServerLocation beforeMove = ServerLocation.of(world, player.position());
        final boolean moved = player.setLocationAndRotation(
                ServerLocation.of((ServerWorld) (Object) level, new Vector3d(2.0, beforeMove.y(), -3.0)),
                Vector3d.ZERO,
                EnumSet.of(RelativePositions.X, RelativePositions.Z));
        helper.assertTrue(moved, "The relative movement was rejected");
        EntityLocationAndRotationGameTests.assertClose(helper, "position",
                beforeMove.position().add(2.0, 0.0, -3.0), player.position());
        EntityLocationAndRotationGameTests.assertRotation(helper, player, 0.0, 0.0);

        // Every axis is an offset.
        final ServerLocation beforeAll = ServerLocation.of(world, player.position());
        final boolean movedAll = player.setLocationAndRotation(
                ServerLocation.of((ServerWorld) (Object) level, new Vector3d(1.0, 2.0, 3.0)),
                new Vector3d(7.0, -11.0, 0.0),
                EnumSet.allOf(RelativePositions.class));
        helper.assertTrue(movedAll, "The fully relative teleport was rejected");
        EntityLocationAndRotationGameTests.assertClose(helper, "position",
                beforeAll.position().add(1.0, 2.0, 3.0), player.position());
        EntityLocationAndRotationGameTests.assertRotation(helper, player, 7.0, -11.0);

        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    void nonPlayerEntitiesKeepAbsoluteSemantics(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final ArmorStand stand = EntityType.ARMOR_STAND.create(level);
        helper.assertTrue(stand != null, "Could not create an armor stand");
        final Vec3 spawn = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
        stand.moveTo(spawn.x, spawn.y, spawn.z);
        helper.assertTrue(level.addFreshEntity(stand), "Could not add the armor stand to the level");

        final Entity entity = (Entity) (Object) stand;
        final ServerLocation target = ServerLocation.of((ServerWorld) (Object) level, 4.5, 2.0, 6.5);
        final Vector3d rotation = new Vector3d(12.0, 34.0, 0.0);
        final boolean result = entity.setLocationAndRotation(target, rotation,
                EnumSet.of(RelativePositions.X, RelativePositions.YAW));
        helper.assertTrue(result, "setLocationAndRotation returned false for a non-player entity");
        EntityLocationAndRotationGameTests.assertClose(helper, "position", target.position(), entity.position());
        EntityLocationAndRotationGameTests.assertClose(helper, "rotation", rotation, entity.rotation());
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    void relativeTeleportFiresMoveEntityEventForPlayer(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final ServerPlayer minecraftPlayer = helper.makeMockServerPlayerInLevel();
        final org.spongepowered.api.entity.living.player.server.ServerPlayer player =
                (org.spongepowered.api.entity.living.player.server.ServerPlayer) (Object) minecraftPlayer;
        final ServerWorld world = (ServerWorld) (Object) level;
        final List<MoveEntityEvent> events = new ArrayList<>();
        SpongeGameTests.listen(MoveEntityEvent.class, events::add);

        final ServerLocation origin = ServerLocation.of(world, player.position());
        final boolean moved = player.setLocationAndRotation(origin, new Vector3d(0.0, 5.0, 0.0),
                EnumSet.of(RelativePositions.YAW));

        helper.assertTrue(moved, "The relative rotation was rejected");
        helper.assertTrue(events.stream().anyMatch(event -> event.entity().uniqueId().equals(player.uniqueId())),
                "No MoveEntityEvent was fired for the ServerPlayer");
        helper.succeed();
    }

    @GameTest(maxTicks = 20)
    void teleportFiresMoveEntityEventForPig(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final Pig pig = EntityType.PIG.create(level);
        helper.assertTrue(pig != null, "Could not create a pig");
        final Vec3 spawn = helper.absoluteVec(new Vec3(0.5, 1.0, 0.5));
        pig.moveTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        helper.assertTrue(level.addFreshEntity(pig), "Could not add the pig to the level");

        final Entity pigEntity = (Entity) (Object) pig;
        final ServerWorld world = (ServerWorld) (Object) level;
        final List<MoveEntityEvent> events = new ArrayList<>();
        SpongeGameTests.listen(MoveEntityEvent.class, events::add);
        final Vector3d before = pigEntity.position();

        final boolean moved = pigEntity.setLocationAndRotation(
                ServerLocation.of(world, new Vector3d(before.x() + 2.0, before.y(), before.z())),
                Vector3d.ZERO, EnumSet.of(RelativePositions.X));

        helper.assertTrue(moved, "The pig's move was rejected");
        helper.assertTrue(events.stream().anyMatch(event -> event.entity().uniqueId().equals(pigEntity.uniqueId())),
                "No MoveEntityEvent was fired for the pig");
        helper.succeed();
    }

    private static void assertRotation(final GameTestHelper helper,
            final org.spongepowered.api.entity.living.player.server.ServerPlayer player,
            final double pitch, final double yaw) {
        final Vector3d rotation = player.rotation();
        helper.assertTrue(Math.abs(rotation.x() - pitch) < TOLERANCE && Math.abs(rotation.y() - yaw) < TOLERANCE,
                "Expected rotation (" + pitch + ", " + yaw + ", ...) but got " + rotation);
    }

    private static void assertClose(final GameTestHelper helper, final String label,
            final Vector3d expected, final Vector3d actual) {
        helper.assertTrue(Math.abs(expected.x() - actual.x()) < TOLERANCE
                        && Math.abs(expected.y() - actual.y()) < TOLERANCE
                        && Math.abs(expected.z() - actual.z()) < TOLERANCE,
                "Expected " + label + " " + expected + " but got " + actual);
    }
}
