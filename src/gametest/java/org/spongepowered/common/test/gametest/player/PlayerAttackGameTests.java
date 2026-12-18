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
package org.spongepowered.common.test.gametest.player;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.Sponge;
import org.spongepowered.api.event.Cancellable;
import org.spongepowered.api.event.Cause;
import org.spongepowered.api.event.Event;
import org.spongepowered.api.event.EventListener;
import org.spongepowered.api.event.entity.AttackEntityEvent;
import org.spongepowered.api.event.entity.DamageCalculationEvent;
import org.spongepowered.api.event.entity.DamageEntityEvent;
import org.spongepowered.api.event.entity.InteractEntityEvent;
import org.spongepowered.api.event.world.ExplosionEvent;
import org.spongepowered.common.bridge.world.entity.TrackedAttackBridge;
import org.spongepowered.common.event.cause.entity.damage.SpongeAttackTracker;
import org.spongepowered.common.event.tracking.PhaseContext;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.test.gametest.EventRecorder;
import org.spongepowered.common.test.gametest.GameTest;
import org.spongepowered.common.test.gametest.GameTestAssertions;
import org.spongepowered.common.test.gametest.GameTestGroup;
import org.spongepowered.common.test.gametest.MockPlayers;
import org.spongepowered.common.test.gametest.SpongeGameTests;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Tests for a player's attack packet on each kind of target. A mob is damaged by the attack itself. Other entities
 * take the hit in their own {@code hurt} or while the attack asks whether to skip them, and some cannot be attacked at
 * all. Forge and NeoForge compile these ways out of {@code Player#attack} differently from vanilla, so every one of
 * them has to leave the player's attack trackers, the cause stack and the phase as they were.
 */
@GameTestGroup("player_attack")
public final class PlayerAttackGameTests {

    // An empty 3x3x3 structure, since the one that vanilla ships holds a single block
    private static final String EMPTY = "sponge:empty_3x3x3";
    private static final Vec3 PLAYER = new Vec3(0.5, 1, 0.5);
    // The server ignores an attack on a target out of the player's reach, so the target stands one block away
    private static final Vec3 TARGET = new Vec3(0.5, 1, 1.5);

    // A sweep reaches the living entities within a block of the target, so the bystander stands beside it
    private static final Vec3 BYSTANDER = new Vec3(1.5, 1, 1.5);

    private static final List<String> NOT_ATTACKED = List.of("InteractEntityEvent.Primary");
    private static final List<String> PRE_ONLY = List.of("InteractEntityEvent.Primary", "AttackEntityEvent.Pre");
    // A hanging entity hurts itself while the attack asks whether to skip it, so the attack events never start
    private static final List<String> HURT_WHILE_SKIPPED = List.of(
        "InteractEntityEvent.Primary",
        "DamageEntityEvent.Pre",
        "DamageEntityEvent.Post"
    );
    private static final List<String> ATTACKED = List.of(
        "InteractEntityEvent.Primary",
        "AttackEntityEvent.Pre",
        "AttackEntityEvent.Post"
    );
    private static final List<String> DAMAGED = List.of(
        "InteractEntityEvent.Primary",
        "AttackEntityEvent.Pre",
        "AttackEntityEvent.Post",
        "DamageEntityEvent.Pre",
        "DamageEntityEvent.Post"
    );

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void pigIsDamaged(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.PIG,
            PlayerAttackGameTests.DAMAGED,
            pig -> GameTestAssertions.assertTrue(helper, pig.getHealth() < pig.getMaxHealth(), "The pig lost no health")
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void cancelledPreLeavesPigUnhurt(final GameTestHelper helper) {
        final EventListener<AttackEntityEvent.Pre> canceller = event -> event.setCancelled(true);
        final Consumer<Pig> unhurt = pig -> GameTestAssertions.assertValueEqual(
            helper,
            pig.getHealth(),
            pig.getMaxHealth(),
            "health after the attack"
        );
        SpongeGameTests.listen(AttackEntityEvent.Pre.class, canceller);
        try {
            PlayerAttackGameTests.assertHit(
                helper,
                MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
                EntityTypes.PIG,
                PlayerAttackGameTests.PRE_ONLY,
                unhurt
            );
        } finally {
            Sponge.eventManager().unregisterListeners(canceller);
        }
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void cancelledPostLeavesPigUnhurt(final GameTestHelper helper) {
        final EventListener<AttackEntityEvent.Post> canceller = event -> event.setCancelled(true);
        final Consumer<Pig> unhurt = pig -> GameTestAssertions.assertValueEqual(
            helper,
            pig.getHealth(),
            pig.getMaxHealth(),
            "health after the attack"
        );
        SpongeGameTests.listen(AttackEntityEvent.Post.class, canceller);
        try {
            PlayerAttackGameTests.assertHit(
                helper,
                MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
                EntityTypes.PIG,
                PlayerAttackGameTests.ATTACKED,
                unhurt
            );
        } finally {
            Sponge.eventManager().unregisterListeners(canceller);
        }
    }

    // A plugin may attack again from a listener, and the inner attack must not take the outer one's tracker with it
    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void hitFromAListenerKeepsTheOuterAttack(final GameTestHelper helper) {
        final Entity frame = helper.spawn(EntityTypes.ITEM_FRAME, PlayerAttackGameTests.TARGET);
        final AtomicBoolean keptTracker = new AtomicBoolean();
        final EventListener<AttackEntityEvent.Post> attacker = event -> {
            final ServerPlayer player = (ServerPlayer) ((DamageSource) event.source()).getEntity();
            final SpongeAttackTracker outer = ((TrackedAttackBridge) player).attack$tracker();
            player.attack(frame);
            keptTracker.set(outer != null && ((TrackedAttackBridge) player).attack$tracker() == outer);
        };
        SpongeGameTests.listen(AttackEntityEvent.Post.class, attacker);
        try {
            PlayerAttackGameTests.assertHit(
                helper,
                MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
                EntityTypes.PIG,
                PlayerAttackGameTests.DAMAGED,
                pig -> {
                    GameTestAssertions.assertTrue(helper, keptTracker.get(), "The outer attack lost its tracker");
                    GameTestAssertions.assertTrue(helper, pig.getHealth() < pig.getMaxHealth(), "The pig is unhurt");
                    GameTestAssertions.assertTrue(helper, frame.isRemoved(), "The item frame is still there");
                }
            );
        } finally {
            Sponge.eventManager().unregisterListeners(attacker);
        }
    }

    // A hit within five ticks of the last one breaks a stand, and a new stand counts from the first tick of the world
    @GameTest(structure = PlayerAttackGameTests.EMPTY, setupTicks = 6, skyAccess = true)
    void armorStandIsStruck(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.ARMOR_STAND,
            PlayerAttackGameTests.DAMAGED,
            stand -> GameTestAssertions.assertFalse(helper, stand.isRemoved(), "One hit broke the armor stand")
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void minecartIsStruck(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.MINECART,
            PlayerAttackGameTests.DAMAGED,
            minecart -> GameTestAssertions.assertTrue(helper, minecart.getDamage() > 0, "The minecart took no damage")
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void endCrystalIsDestroyed(final GameTestHelper helper) {
        // The blast would reach the tests around this one
        final EventListener<ExplosionEvent.Pre> defuser = event -> event.setCancelled(true);
        SpongeGameTests.listen(ExplosionEvent.Pre.class, defuser);
        try {
            PlayerAttackGameTests.assertHit(
                helper,
                MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
                EntityTypes.END_CRYSTAL,
                PlayerAttackGameTests.DAMAGED,
                crystal -> GameTestAssertions.assertTrue(helper, crystal.isRemoved(), "The end crystal is still there")
            );
        } finally {
            Sponge.eventManager().unregisterListeners(defuser);
        }
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void sweepDamagesTheBystander(final GameTestHelper helper) {
        PlayerAttackGameTests.assertSweep(
            helper,
            null,
            List.of(
                "AttackEntityEvent.Pre",
                "AttackEntityEvent.Post",
                "DamageEntityEvent.Pre",
                "DamageEntityEvent.Post"
            )
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void cancelledSweepPreLeavesBystanderUnhurt(final GameTestHelper helper) {
        PlayerAttackGameTests.assertSweep(helper, AttackEntityEvent.Pre.class, List.of("AttackEntityEvent.Pre"));
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void cancelledSweepPostLeavesBystanderUnhurt(final GameTestHelper helper) {
        PlayerAttackGameTests.assertSweep(
            helper,
            AttackEntityEvent.Post.class,
            List.of("AttackEntityEvent.Pre", "AttackEntityEvent.Post")
        );
    }

    // A deflected projectile ends the attack after the Pre event and before anything is hurt
    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void fireballIsDeflected(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.FIREBALL,
            PlayerAttackGameTests.PRE_ONLY,
            fireball -> GameTestAssertions.assertTrue(
                helper,
                fireball.getOwner() != null,
                "The fireball has no owner"
            )
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void itemFrameBreaks(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.ITEM_FRAME,
            PlayerAttackGameTests.HURT_WHILE_SKIPPED,
            frame -> {
                GameTestAssertions.assertTrue(helper, frame.isRemoved(), "The item frame is still there");
                helper.assertEntityPresent(EntityTypes.ITEM);
            }
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void paintingBreaks(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.PAINTING,
            PlayerAttackGameTests.HURT_WHILE_SKIPPED,
            painting -> {
                GameTestAssertions.assertTrue(helper, painting.isRemoved(), "The painting is still there");
                helper.assertEntityPresent(EntityTypes.ITEM);
            }
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void interactionRecordsTheAttack(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.INTERACTION,
            PlayerAttackGameTests.NOT_ATTACKED,
            target -> GameTestAssertions.assertTrue(
                helper,
                target.getLastAttacker() != null,
                "No attacker was recorded"
            )
        );
    }

    @GameTest(structure = PlayerAttackGameTests.EMPTY, skyAccess = true)
    void unattackableEntityIsLeftAlone(final GameTestHelper helper) {
        PlayerAttackGameTests.assertHit(
            helper,
            MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER),
            EntityTypes.EYE_OF_ENDER,
            PlayerAttackGameTests.NOT_ATTACKED,
            eye -> {
                GameTestAssertions.assertFalse(helper, eye.isAttackable(), "An eye of ender can be attacked");
                GameTestAssertions.assertFalse(helper, eye.isRemoved(), "The eye of ender is gone");
            }
        );
    }

    /**
     * Has a player sweep a sword at a pig with a second pig beside it, then fails unless the first pig was damaged as
     * by any attack, the sweep threw exactly the {@code expected} events for the bystander, and the bystander was hurt
     * only if none of its events was cancelled. The bystander's events of the {@code cancelled} type are cancelled.
     */
    private static void assertSweep(
        final GameTestHelper helper,
        final @Nullable Class<? extends AttackEntityEvent> cancelled,
        final List<String> expected
    ) {
        final ServerPlayer player = MockPlayers.survival(helper, PlayerAttackGameTests.PLAYER);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        // A mock player is not ticked, so it never recharges the attack strength that a sweep needs and never lands
        player.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(1024);
        player.setOnGround(true);
        final Pig bystander = helper.spawn(EntityTypes.PIG, PlayerAttackGameTests.BYSTANDER);

        final List<String> events = new ArrayList<>();
        final EventListener<DamageCalculationEvent> listener = event -> {
            if (event.entity() != bystander) {
                return;
            }
            events.add(EventRecorder.apiName(event));
            if (cancelled != null && cancelled.isInstance(event)) {
                ((Cancellable) event).setCancelled(true);
            }
        };
        SpongeGameTests.listen(AttackEntityEvent.class, listener);
        SpongeGameTests.listen(DamageEntityEvent.class, listener);
        try {
            PlayerAttackGameTests.assertHit(
                helper,
                player,
                EntityTypes.PIG,
                PlayerAttackGameTests.DAMAGED,
                pig -> {
                    GameTestAssertions.assertTrue(helper, pig.getHealth() < pig.getMaxHealth(), "The pig is unhurt");
                    GameTestAssertions.assertValueEqual(helper, events, expected, "events for the bystander");
                    GameTestAssertions.assertValueEqual(
                        helper,
                        bystander.getHealth() < bystander.getMaxHealth(),
                        cancelled == null,
                        "whether the bystander was hurt"
                    );
                }
            );
        } finally {
            Sponge.eventManager().unregisterListeners(listener);
        }
    }

    /**
     * Has the player send an attack packet for a new {@code type} entity, then fails unless the hit threw
     * nothing, threw exactly the {@code expected} events for the target, and left no attack tracker, cause or phase
     * behind. {@code after} checks the target itself.
     */
    private static <T extends Entity> void assertHit(
        final GameTestHelper helper,
        final ServerPlayer player,
        final EntityType<T> type,
        final List<String> expected,
        final Consumer<T> after
    ) {
        final T target = helper.spawn(type, PlayerAttackGameTests.TARGET);
        final PhaseTracker tracker = PhaseTracker.getInstance();
        final PhaseContext<?> phase = tracker.getPhaseContext();
        final Cause cause = tracker.currentCause();

        final List<String> events = new ArrayList<>();
        final EventListener<Event> listener = event -> {
            final boolean atTarget = event instanceof final InteractEntityEvent interact
                ? interact.entity() == target
                : ((DamageCalculationEvent) event).entity() == target;
            if (atTarget) {
                events.add(EventRecorder.apiName(event));
            }
        };
        SpongeGameTests.listen(InteractEntityEvent.Primary.class, listener);
        SpongeGameTests.listen(AttackEntityEvent.class, listener);
        SpongeGameTests.listen(DamageEntityEvent.class, listener);
        RuntimeException thrown = null;
        try {
            player.connection.handleAttack(new ServerboundAttackPacket(target.getId()));
        } catch (final RuntimeException e) {
            thrown = e;
        } finally {
            Sponge.eventManager().unregisterListeners(listener);
        }

        try {
            GameTestAssertions.assertTrue(helper, thrown == null, "The attack threw " + thrown);
            GameTestAssertions.assertValueEqual(helper, events, expected, "events for the target");
            GameTestAssertions.assertTrue(
                helper,
                ((TrackedAttackBridge) player).attack$tracker() == null,
                "The player still has an attack tracker"
            );
            GameTestAssertions.assertTrue(
                helper,
                tracker.getPhaseContext() == phase,
                "The phase is " + tracker.getPhaseContext() + ", was " + phase
            );
            GameTestAssertions.assertValueEqual(helper, tracker.currentCause(), cause, "cause after the attack");
            after.accept(target);
        } finally {
            // Killing a mob would leave its drops in the test area, so the target is discarded before the rest is
            target.discard();
            helper.killAllEntities();
        }
        helper.succeed();
    }
}
