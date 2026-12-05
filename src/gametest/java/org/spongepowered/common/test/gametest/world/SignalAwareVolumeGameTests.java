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
package org.spongepowered.common.test.gametest.world;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.spongepowered.api.ResourceKey;
import org.spongepowered.api.registry.RegistryTypes;
import org.spongepowered.api.util.Direction;
import org.spongepowered.api.world.SignalType;
import org.spongepowered.api.world.SignalTypes;
import org.spongepowered.api.world.server.ServerWorld;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.util.DirectionUtil;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.util.List;
import java.util.Optional;


/**
 * Tests for {@link org.spongepowered.api.world.volume.game.SignalAwareVolume} against vanilla redstone, through the
 * implementation that every world uses.
 *
 * <p>Each test builds its layout in the empty 3x3x3 structure. After its own checks, every test also sweeps the box
 * and one block around it. For every position, type and direction, the sweep asserts that the world answers as vanilla
 * does.</p>
 *
 * <p>An API direction is the one a signal travels in as it leaves its emitter, which is the opposite of vanilla's.</p>
 */
@GameTestGroup("signal_aware_volume")
public final class SignalAwareVolumeGameTests {

    private static final List<Direction> CARDINALS = List.of(
        Direction.NORTH,
        Direction.EAST,
        Direction.SOUTH,
        Direction.WEST,
        Direction.UP,
        Direction.DOWN
    );

    // Tests that the registry holds exactly the four types under their sponge keys.
    @GameTest
    void registryHasTheFourSignalTypes(final GameTestHelper helper) {
        GameTestAssertions.assertValueEqual(
            helper,
            SignalTypes.registry().stream().count(),
            4L,
            "registered signal types"
        );
        final Optional<SignalType> direct = SignalTypes.registry().findValue(ResourceKey.sponge("direct"));
        GameTestAssertions.assertTrue(helper, direct.isPresent(), "sponge:direct is registered");
        GameTestAssertions.assertValueEqual(helper, direct.get(), SignalTypes.DIRECT.get(), "sponge:direct");
        final Optional<SignalType> indirect = SignalTypes.registry().findValue(ResourceKey.sponge("indirect"));
        GameTestAssertions.assertTrue(helper, indirect.isPresent(), "sponge:indirect is registered");
        GameTestAssertions.assertValueEqual(helper, indirect.get(), SignalTypes.INDIRECT.get(), "sponge:indirect");
        final Optional<SignalType> composite = SignalTypes.registry().findValue(ResourceKey.sponge("composite"));
        GameTestAssertions.assertTrue(helper, composite.isPresent(), "sponge:composite is registered");
        GameTestAssertions.assertValueEqual(helper, composite.get(), SignalTypes.COMPOSITE.get(), "sponge:composite");
        final Optional<SignalType> analog = SignalTypes.registry().findValue(ResourceKey.sponge("analog"));
        GameTestAssertions.assertTrue(helper, analog.isPresent(), "sponge:analog is registered");
        GameTestAssertions.assertValueEqual(helper, analog.get(), SignalTypes.ANALOG.get(), "sponge:analog");
        helper.succeed();
    }

    // Tests that a powered lever weakly powers its neighbours and strongly powers the stone that it sits on.
    @GameTest
    void leverStronglyPowersTheBlockItIsOn(final GameTestHelper helper) {
        final BlockPos stone = new BlockPos(1, 1, 1);
        final BlockPos lever = new BlockPos(1, 2, 1);
        final BlockPos beside = new BlockPos(0, 1, 1);
        helper.setBlock(stone, Blocks.STONE);
        final BlockState on = Blocks.LEVER.defaultBlockState()
            .setValue(BlockStateProperties.ATTACH_FACE, AttachFace.FLOOR)
            .setValue(BlockStateProperties.POWERED, true);
        helper.setBlock(lever, on);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Vector3i l = VecHelper.toVector3i(helper.absolutePos(lever));
        final Vector3i s = VecHelper.toVector3i(helper.absolutePos(stone));
        final Vector3i b = VecHelper.toVector3i(helper.absolutePos(beside));

        GameTestAssertions.assertTrue(helper, world.canConductSignal(s), "stone conducts");
        GameTestAssertions.assertFalse(helper, world.canConductSignal(l), "a lever doesn't conduct");
        GameTestAssertions.assertTrue(helper, world.canEmitSignal(SignalTypes.DIRECT, l), "a lever emits");
        GameTestAssertions.assertFalse(helper, world.canEmitSignal(SignalTypes.DIRECT, s), "stone doesn't emit");
        GameTestAssertions.assertFalse(
            helper,
            world.canEmitSignal(SignalTypes.ANALOG, l),
            "a lever has no analog output"
        );

        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, l, Direction.NORTH),
            15,
            "lever weak, north"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, l, Direction.DOWN),
            15,
            "lever weak, down"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, l, Direction.DOWN),
            15,
            "lever strong, down"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, l, Direction.NORTH),
            0,
            "lever strong, north"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.INDIRECT, s),
            15,
            "strong power at the stone"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.COMPOSITE, s, Direction.WEST),
            15,
            "stone relays west"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, s, Direction.WEST),
            0,
            "stone's own signal"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.COMPOSITE, b),
            15,
            "power beside the stone"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.DIRECT, b),
            0,
            "emitters beside the stone"
        );
        GameTestAssertions.assertTrue(
            helper,
            world.hasSignalAt(SignalTypes.COMPOSITE, b),
            "has signal beside the stone"
        );
        SignalAwareVolumeGameTests.assertMatchesVanilla(helper);

        helper.setBlock(lever, on.setValue(BlockStateProperties.POWERED, false));
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, l, Direction.NORTH),
            0,
            "lever off, weak"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.COMPOSITE, b),
            0,
            "lever off, beside the stone"
        );
        GameTestAssertions.assertFalse(
            helper,
            world.hasSignalAt(SignalTypes.INDIRECT, s),
            "lever off, strong power at the stone"
        );
        SignalAwareVolumeGameTests.assertMatchesVanilla(helper);
        helper.succeed();
    }

    // Tests that a lit torch powers every side but its base and strongly powers the block above it.
    @GameTest
    void torchPowersEverySideButItsBase(final GameTestHelper helper) {
        final BlockPos base = new BlockPos(1, 0, 1);
        final BlockPos torch = new BlockPos(1, 1, 1);
        final BlockPos above = new BlockPos(1, 2, 1);
        helper.setBlock(base, Blocks.STONE);
        helper.setBlock(torch, Blocks.REDSTONE_TORCH);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Vector3i t = VecHelper.toVector3i(helper.absolutePos(torch));

        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, t, Direction.DOWN),
            0,
            "torch into its base"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, t, Direction.EAST),
            15,
            "torch east"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, t, Direction.UP),
            15,
            "torch up"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, t, Direction.UP),
            15,
            "torch strong, up"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, t, Direction.EAST),
            0,
            "torch strong, east"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.DIRECT, VecHelper.toVector3i(helper.absolutePos(base))),
            0,
            "weak power at the base"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.INDIRECT, VecHelper.toVector3i(helper.absolutePos(above))),
            15,
            "strong power above"
        );
        SignalAwareVolumeGameTests.assertMatchesVanilla(helper);
        helper.succeed();
    }

    // Tests that a powered repeater strongly powers forward only and that its block of redstone input powers weakly.
    @GameTest
    void repeaterOutputsOnlyForward(final GameTestHelper helper) {
        final BlockPos input = new BlockPos(0, 1, 1);
        final BlockPos repeater = new BlockPos(1, 1, 1);
        final BlockPos output = new BlockPos(2, 1, 1);
        helper.setBlock(new BlockPos(1, 0, 1), Blocks.STONE);
        helper.setBlock(input, Blocks.REDSTONE_BLOCK);
        // A repeater faces its input, so this one outputs to the east.
        helper.setBlock(
            repeater,
            Blocks.REPEATER.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.WEST)
                .setValue(BlockStateProperties.POWERED, true)
        );
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Vector3i r = VecHelper.toVector3i(helper.absolutePos(repeater));
        final Vector3i i = VecHelper.toVector3i(helper.absolutePos(input));

        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, r, Direction.EAST),
            15,
            "repeater forward"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, r, Direction.WEST),
            0,
            "repeater backward"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, r, Direction.NORTH),
            0,
            "repeater sideways"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, r, Direction.EAST),
            15,
            "repeater strong"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.DIRECT, VecHelper.toVector3i(helper.absolutePos(output))),
            15,
            "weak power in front"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.DIRECT, i, Direction.UP),
            15,
            "redstone block weak"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.INDIRECT, i, Direction.UP),
            0,
            "redstone block strong"
        );
        GameTestAssertions.assertFalse(helper, world.canConductSignal(i), "a block of redstone doesn't conduct");
        SignalAwareVolumeGameTests.assertMatchesVanilla(helper);
        helper.succeed();
    }

    // Tests that a comparator reads the chest's analog signal and that a block without analog output has none.
    @GameTest
    void comparatorReadsTheAnalogSignal(final GameTestHelper helper) {
        final BlockPos chest = new BlockPos(1, 1, 1);
        final BlockPos comparator = new BlockPos(2, 1, 1);
        final BlockPos floor = new BlockPos(2, 0, 1);
        helper.setBlock(floor, Blocks.STONE);
        // A comparator faces the block it reads from.
        helper.setBlock(
            comparator,
            Blocks.COMPARATOR.defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.WEST)
        );
        helper.setBlock(chest, Blocks.CHEST);
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Vector3i c = VecHelper.toVector3i(helper.absolutePos(chest));
        final Vector3i reader = VecHelper.toVector3i(helper.absolutePos(comparator));

        GameTestAssertions.assertTrue(helper, world.canEmitSignal(SignalTypes.ANALOG, c), "a chest has analog output");
        GameTestAssertions.assertFalse(
            helper,
            world.canEmitSignal(SignalTypes.DIRECT, c),
            "a chest is no signal source"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.ANALOG, c, Direction.EAST),
            0,
            "empty chest"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.ANALOG, VecHelper.toVector3i(helper.absolutePos(floor)), Direction.UP),
            0,
            "stone has no analog output"
        );

        final BlockEntity entity = helper.getLevel().getBlockEntity(helper.absolutePos(chest));
        GameTestAssertions.assertTrue(helper, entity instanceof Container, "no chest block entity");
        for (int slot = 0; slot < 5; slot++) {
            ((Container) entity).setItem(slot, new ItemStack(Items.STONE, 64));
        }
        entity.setChanged();
        final int expected = AbstractContainerMenu.getRedstoneSignalFromBlockEntity(entity);
        GameTestAssertions.assertTrue(
            helper,
            expected > 0 && expected < 15,
            "five stacks should give a partial signal, got " + expected
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.signalFrom(SignalTypes.ANALOG, c, Direction.EAST),
            expected,
            "filled chest"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            world.highestSignalAt(SignalTypes.ANALOG, reader),
            expected,
            "analog beside the chest"
        );
        GameTestAssertions.assertTrue(
            helper,
            world.hasSignalAt(SignalTypes.ANALOG, reader),
            "has analog signal beside the chest"
        );
        SignalAwareVolumeGameTests.assertMatchesVanilla(helper);

        // The comparator only reads the chest once it has updated, so we wait for its output.
        helper.succeedWhen(() -> {
            final BlockEntity output = helper.getLevel().getBlockEntity(helper.absolutePos(comparator));
            GameTestAssertions.assertTrue(
                helper,
                output instanceof ComparatorBlockEntity,
                "no comparator block entity"
            );
            GameTestAssertions.assertValueEqual(
                helper,
                ((ComparatorBlockEntity) output).getOutputSignal(),
                world.signalFrom(SignalTypes.ANALOG, c, Direction.EAST),
                "the comparator's reading"
            );
        });
    }

    // Tests that the world rejects bad arguments.
    @GameTest
    void invalidArgumentsAreRejected(final GameTestHelper helper) {
        final Vector3i p = VecHelper.toVector3i(helper.absolutePos(new BlockPos(1, 1, 1)));
        final SignalType unregistered = new SignalType() {
        };
        final ServerWorld world = (ServerWorld) helper.getLevel();
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.signalFrom(SignalTypes.DIRECT, p, Direction.NORTHEAST),
            "a non-cardinal direction"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.signalFrom(SignalTypes.COMPOSITE, p, Direction.NONE),
            "no direction"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            NullPointerException.class,
            () -> world.signalFrom(SignalTypes.INDIRECT.get(), p.x(), p.y(), p.z(), null),
            "a null direction"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            NullPointerException.class,
            () -> world.highestSignalAt((SignalType) null, p.x(), p.y(), p.z()),
            "a null type"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.canEmitSignal(unregistered, p),
            "canEmitSignal of an unregistered type"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.signalFrom(unregistered, p, Direction.NORTH),
            "signalFrom of an unregistered type"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.highestSignalAt(unregistered, p),
            "highestSignalAt of an unregistered type"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            IllegalArgumentException.class,
            () -> world.hasSignalAt(unregistered, p),
            "hasSignalAt of an unregistered type"
        );
        helper.succeed();
    }

    /**
     * Asserts that the world answers as vanilla's own SignalGetter does at every position in the test box and one block
     * around it.
     */
    private static void assertMatchesVanilla(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final List<SignalType> directional = List.of(
            SignalTypes.DIRECT.get(),
            SignalTypes.INDIRECT.get(),
            SignalTypes.COMPOSITE.get()
        );
        for (int x = -1; x <= 3; x++) {
            for (int y = -1; y <= 3; y++) {
                for (int z = -1; z <= 3; z++) {
                    final BlockPos pos = helper.absolutePos(new BlockPos(x, y, z));
                    final BlockState state = level.getBlockState(pos);
                    final int px = pos.getX();
                    final int py = pos.getY();
                    final int pz = pos.getZ();
                    final String at = "at " + x + "," + y + "," + z + " (" + state + ")";

                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.canConductSignal(px, py, pz),
                        state.isRedstoneConductor(level, pos),
                        "conducts " + at
                    );
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.highestSignalAt(SignalTypes.COMPOSITE.get(), px, py, pz),
                        level.getBestNeighborSignal(pos),
                        "composite highest " + at
                    );
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.hasSignalAt(SignalTypes.COMPOSITE.get(), px, py, pz),
                        level.hasNeighborSignal(pos),
                        "composite has " + at
                    );
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.highestSignalAt(SignalTypes.INDIRECT.get(), px, py, pz),
                        level.getDirectSignalTo(pos),
                        "indirect highest " + at
                    );

                    for (final SignalType type : directional) {
                        final String name = type.key(RegistryTypes.SIGNAL_TYPE).value();
                        final int highest = world.highestSignalAt(type, px, py, pz);
                        GameTestAssertions.assertValueEqual(
                            helper,
                            world.hasSignalAt(type, px, py, pz),
                            highest > 0,
                            name + " has vs highest " + at
                        );
                        for (final Direction direction : SignalAwareVolumeGameTests.CARDINALS) {
                            final net.minecraft.core.Direction toward = DirectionUtil.getFor(direction).getOpposite();
                            final int signal = world.signalFrom(type, px, py, pz, direction);
                            final String from = name + " from " + at + " going " + direction;
                            final int vanilla;
                            if (type == SignalTypes.DIRECT.get()) {
                                vanilla = state.getSignal(level, pos, toward);
                            } else if (type == SignalTypes.INDIRECT.get()) {
                                vanilla = level.getDirectSignal(pos, toward);
                            } else {
                                vanilla = level.getSignal(pos, toward);
                            }
                            GameTestAssertions.assertValueEqual(helper, signal, vanilla, from);
                        }
                    }

                    final SignalType analog = SignalTypes.ANALOG.get();
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.canEmitSignal(analog, px, py, pz),
                        state.hasAnalogOutputSignal(),
                        "analog emits " + at
                    );
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.signalFrom(analog, px, py, pz, Direction.UP),
                        state.hasAnalogOutputSignal()
                            ? state.getAnalogOutputSignal(level, pos, net.minecraft.core.Direction.UP)
                            : 0,
                        "analog " + at
                    );
                }
            }
        }
    }

    // Asserts that the action throws the given type of exception.
    private static void expectThrows(
        final GameTestHelper helper,
        final Class<? extends Throwable> type,
        final Runnable action,
        final String what
    ) {
        try {
            action.run();
        } catch (final Throwable thrown) {
            GameTestAssertions.assertTrue(
                helper,
                type.isInstance(thrown),
                what + ": expected " + type.getSimpleName() + " but got " + thrown
            );
            return;
        }
        helper.fail(what + ": expected " + type.getSimpleName() + " but nothing was thrown");
    }
}
