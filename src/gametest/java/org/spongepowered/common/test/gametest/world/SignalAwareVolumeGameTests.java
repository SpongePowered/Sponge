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
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelReader;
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
import org.spongepowered.api.world.volume.game.Region;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.util.DirectionUtil;
import org.spongepowered.common.util.VecHelper;
import org.spongepowered.math.vector.Vector3i;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;


/**
 * Tests for {@link org.spongepowered.api.world.volume.game.SignalAwareVolume} against vanilla redstone. We test both
 * implementations: the native one that every world uses, and the {@link Region} defaults that a Region built against
 * an older API inherits. A proxy that implements nothing but {@link Region} stands in for such a Region, and it reads
 * the test's world for everything else.
 *
 * <p>Each test builds its layout in the empty 3x3x3 structure. After its own checks, every test also sweeps the box
 * and one block around it. For every position, type and direction, the sweep asserts that the world answers as vanilla
 * does and that the Region defaults answer as the world does.</p>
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

    // Tests that a plugin's Region gets the Region defaults and that Sponge's worlds use their own implementation.
    @GameTest
    void regionDefaultsAreInPlace(final GameTestHelper helper) {
        final Class<?>[] parameters = {SignalType.class, int.class, int.class, int.class, Direction.class};
        final Method compat;
        final Method nativeImpl;
        try {
            compat = Region.class.getMethod("signalFrom", parameters);
            nativeImpl = LevelReader.class.getMethod("signalFrom", parameters);
        } catch (final NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
        GameTestAssertions.assertTrue(
            helper,
            compat.isDefault() && compat.getDeclaringClass() == Region.class,
            "Region#signalFrom is not a Region default, so RegionMixin_API did not apply: " + compat
        );
        GameTestAssertions.assertTrue(
            helper,
            nativeImpl.getDeclaringClass() == LevelReader.class,
            "LevelReader#signalFrom comes from " + nativeImpl.getDeclaringClass() + " instead of LevelReaderMixin_API"
        );
        final Region<?> plugin = SignalAwareVolumeGameTests.pluginRegion(helper);
        GameTestAssertions.assertFalse(
            helper,
            plugin instanceof LevelReader,
            "The plugin region is a LevelReader and skips the defaults"
        );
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
        SignalAwareVolumeGameTests.assertMatchesVanillaAndCompat(helper);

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
        SignalAwareVolumeGameTests.assertMatchesVanillaAndCompat(helper);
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
        SignalAwareVolumeGameTests.assertMatchesVanillaAndCompat(helper);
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
        SignalAwareVolumeGameTests.assertMatchesVanillaAndCompat(helper);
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
        SignalAwareVolumeGameTests.assertMatchesVanillaAndCompat(helper);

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

    // Tests that the Region defaults give 0 analog signal where a block has none and refuse it where a block has some.
    // Vanilla only computes analog signal in a level, and a plugin's Region is not one.
    @GameTest
    void analogSignalNeedsAWorld(final GameTestHelper helper) {
        final BlockPos chest = new BlockPos(1, 1, 1);
        helper.setBlock(chest, Blocks.CHEST);
        final Region<?> plugin = SignalAwareVolumeGameTests.pluginRegion(helper);
        final Vector3i c = VecHelper.toVector3i(helper.absolutePos(chest));
        final Vector3i air = VecHelper.toVector3i(helper.absolutePos(new BlockPos(0, 2, 0)));
        final Vector3i beside = VecHelper.toVector3i(helper.absolutePos(new BlockPos(2, 1, 1)));

        GameTestAssertions.assertTrue(
            helper,
            plugin.canEmitSignal(SignalTypes.ANALOG, c),
            "the chest has analog output"
        );
        GameTestAssertions.assertValueEqual(
            helper,
            plugin.signalFrom(SignalTypes.ANALOG, air, Direction.UP),
            0,
            "analog output of air"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            UnsupportedOperationException.class,
            () -> plugin.signalFrom(SignalTypes.ANALOG, c, Direction.UP),
            "analog signal of a chest outside a level"
        );
        SignalAwareVolumeGameTests.expectThrows(
            helper,
            UnsupportedOperationException.class,
            () -> plugin.highestSignalAt(SignalTypes.ANALOG, beside),
            "analog signal beside a chest outside a level"
        );
        helper.succeed();
    }

    // Tests that both implementations reject bad arguments the same way.
    @GameTest
    void invalidArgumentsAreRejected(final GameTestHelper helper) {
        final Vector3i p = VecHelper.toVector3i(helper.absolutePos(new BlockPos(1, 1, 1)));
        final SignalType unregistered = new SignalType() {
        };
        final List<Region<?>> regions = List.of(
            (ServerWorld) helper.getLevel(),
            SignalAwareVolumeGameTests.pluginRegion(helper)
        );
        for (final Region<?> region : regions) {
            final String which = region instanceof LevelReader ? "world" : "Region defaults";
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.signalFrom(SignalTypes.DIRECT, p, Direction.NORTHEAST),
                which + ": a non-cardinal direction"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.signalFrom(SignalTypes.COMPOSITE, p, Direction.NONE),
                which + ": no direction"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                NullPointerException.class,
                () -> region.signalFrom(SignalTypes.INDIRECT.get(), p.x(), p.y(), p.z(), null),
                which + ": a null direction"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                NullPointerException.class,
                () -> region.highestSignalAt((SignalType) null, p.x(), p.y(), p.z()),
                which + ": a null type"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.canEmitSignal(unregistered, p),
                which + ": canEmitSignal of an unregistered type"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.signalFrom(unregistered, p, Direction.NORTH),
                which + ": signalFrom of an unregistered type"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.highestSignalAt(unregistered, p),
                which + ": highestSignalAt of an unregistered type"
            );
            SignalAwareVolumeGameTests.expectThrows(
                helper,
                IllegalArgumentException.class,
                () -> region.hasSignalAt(unregistered, p),
                which + ": hasSignalAt of an unregistered type"
            );
        }
        helper.succeed();
    }

    /**
     * Asserts that the world answers as vanilla's own SignalGetter does at every position in the test box and one block
     * around it. It also asserts that the Region defaults answer as the world does there, or refuse the analog signal
     * that they can't compute.
     */
    private static void assertMatchesVanillaAndCompat(final GameTestHelper helper) {
        final ServerLevel level = helper.getLevel();
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final Region<?> plugin = SignalAwareVolumeGameTests.pluginRegion(helper);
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
                        plugin.canConductSignal(px, py, pz),
                        world.canConductSignal(px, py, pz),
                        "Region defaults: conducts " + at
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
                        GameTestAssertions.assertValueEqual(
                            helper,
                            plugin.canEmitSignal(type, px, py, pz),
                            world.canEmitSignal(type, px, py, pz),
                            "Region defaults: " + name + " emits " + at
                        );
                        final int highest = world.highestSignalAt(type, px, py, pz);
                        GameTestAssertions.assertValueEqual(
                            helper,
                            world.hasSignalAt(type, px, py, pz),
                            highest > 0,
                            name + " has vs highest " + at
                        );
                        GameTestAssertions.assertValueEqual(
                            helper,
                            plugin.highestSignalAt(type, px, py, pz),
                            highest,
                            "Region defaults: " + name + " highest " + at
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
                            GameTestAssertions.assertValueEqual(
                                helper,
                                plugin.signalFrom(type, px, py, pz, direction),
                                signal,
                                "Region defaults: " + from
                            );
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
                        plugin.canEmitSignal(analog, px, py, pz),
                        state.hasAnalogOutputSignal(),
                        "Region defaults: analog emits " + at
                    );
                    GameTestAssertions.assertValueEqual(
                        helper,
                        world.signalFrom(analog, px, py, pz, Direction.UP),
                        state.hasAnalogOutputSignal()
                            ? state.getAnalogOutputSignal(level, pos)
                            : 0,
                        "analog " + at
                    );
                    if (state.hasAnalogOutputSignal()) {
                        SignalAwareVolumeGameTests.expectThrows(
                            helper,
                            UnsupportedOperationException.class,
                            () -> plugin.signalFrom(analog, px, py, pz, Direction.UP),
                            "Region defaults: analog " + at
                        );
                    } else {
                        GameTestAssertions.assertValueEqual(
                            helper,
                            plugin.signalFrom(analog, px, py, pz, Direction.UP),
                            0,
                            "Region defaults: analog " + at
                        );
                    }
                }
            }
        }
    }

    /**
     * Creates a Region like one that a plugin built against an API before 12.1 would implement. It is nothing but a
     * {@link Region}, so it gets the signal methods from the Region defaults. Other methods read the test's world.
     */
    private static Region<?> pluginRegion(final GameTestHelper helper) {
        final ServerWorld world = (ServerWorld) helper.getLevel();
        final InvocationHandler handler = (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "PluginRegion";
                };
            }
            final Method resolved = Region.class.getMethod(method.getName(), method.getParameterTypes());
            if (resolved.isDefault()) {
                return InvocationHandler.invokeDefault(proxy, resolved, args);
            }
            try {
                return method.invoke(world, args);
            } catch (final InvocationTargetException e) {
                throw e.getCause();
            }
        };
        return (Region<?>) Proxy.newProxyInstance(
            Region.class.getClassLoader(),
            new Class<?>[] {Region.class},
            handler
        );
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
        helper.fail(Component.literal(what + ": expected " + type.getSimpleName() + " but nothing was thrown"));
    }
}
