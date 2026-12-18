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
package org.spongepowered.common.mixin.core.world.entity.player;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Cancellable;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalFloatRef;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.spongepowered.api.event.cause.entity.damage.DamageStepTypes;
import org.spongepowered.api.event.entity.AttackEntityEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.common.bridge.world.entity.TrackedAttackBridge;
import org.spongepowered.common.event.cause.entity.damage.SpongeAttackTracker;
import org.spongepowered.common.event.cause.entity.damage.SpongeDamageStep;
import org.spongepowered.common.event.tracking.PhaseTracker;
import org.spongepowered.common.event.tracking.context.transaction.inventory.PlayerInventoryTransaction;
import org.spongepowered.common.mixin.core.world.entity.LivingEntityMixin_Damage;

import java.util.Deque;
import java.util.LinkedList;

@SuppressWarnings("ConstantConditions")
@Mixin(value = Player.class, priority = 900)
public abstract class PlayerMixin_Attack extends LivingEntityMixin_Damage implements TrackedAttackBridge {

    //@formatter:off
    @Shadow protected abstract float shadow$getEnchantedDamage(final Entity target, final float damage, final DamageSource source);
    @Shadow @Final public InventoryMenu inventoryMenu;
    //@formatter:on

    private final Deque<SpongeAttackTracker> attack$trackers = new LinkedList<>();

    @Override
    public final @Nullable SpongeAttackTracker attack$tracker() {
        return this.attack$trackers.peekLast();
    }

    @Definition(id = "getEnchantedDamage", method = "Lnet/minecraft/world/entity/player/Player;getEnchantedDamage(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F")
    @Expression("? = ? * (this.getEnchantedDamage(?, @(?), ?) - ?)")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"))
    private float attack$firePreEvent(
        final float damage,
        @Local(argsOnly = true) final Entity target,
        @Local final DamageSource source,
        @Local final ItemStack weapon,
        @Share("attackStrength") final LocalFloatRef attackStrength,
        final @Cancellable CallbackInfo ci
    ) {
        final SpongeAttackTracker tracker = SpongeAttackTracker.callAttackPreEvent((org.spongepowered.api.entity.Entity) target, source, damage, weapon);
        if (tracker == null) {
            ci.cancel();
            return damage;
        }

        tracker.setAttackStrength(attackStrength.get());
        this.attack$trackers.addLast(tracker);
        return tracker.applyStartStep();
    }

    @ModifyExpressionValue(method = "attack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getAttackStrengthScale(F)F"))
    private float attack$captureAttackStrength(
        final float value,
        @Share("attackStrength") final LocalFloatRef attackStrength
    ) {
        // The attack reads its strength before the Pre event makes the tracker, so the tracker takes it from here.
        attackStrength.set(value);
        return value;
    }

    @Definition(id = "baseDamageScaleFactor", method = "Lnet/minecraft/world/entity/player/Player;baseDamageScaleFactor()F")
    @Expression("? = @(?) * this.baseDamageScaleFactor()")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"))
    private float attack$modifyBeforeBaseCooldown(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.startStep(DamageStepTypes.BASE_COOLDOWN, damage, this);
    }

    @Definition(id = "baseDamageScaleFactor", method = "Lnet/minecraft/world/entity/player/Player;baseDamageScaleFactor()F")
    @Expression("? = @(? * this.baseDamageScaleFactor())")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"))
    private float attack$modifyAfterBaseCooldown(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.endStep(DamageStepTypes.BASE_COOLDOWN, damage);
    }

    @Definition(id = "getEnchantedDamage", method = "Lnet/minecraft/world/entity/player/Player;getEnchantedDamage(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F")
    @Expression("? = ? * @(this.getEnchantedDamage(?, ?, ?) - ?)")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"))
    private float attack$modifyBeforeEnchantmentCooldown(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.startStep(DamageStepTypes.ENCHANTMENT_COOLDOWN, damage, tracker.weaponSnapshot());
    }

    @Definition(id = "getEnchantedDamage", method = "Lnet/minecraft/world/entity/player/Player;getEnchantedDamage(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F")
    @Expression("? = @(? * (this.getEnchantedDamage(?, ?, ?) - ?))")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"))
    private float attack$modifyAfterEnchantmentCooldown(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.endStep(DamageStepTypes.ENCHANTMENT_COOLDOWN, damage);
    }

    @Inject(method = "attack",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;playServerSideSound(Lnet/minecraft/sounds/SoundEvent;)V"), slice = @Slice(
        from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isSprinting()Z", ordinal = 0),
        to = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/Item;getAttackDamageBonus(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F")))
    private void attack$captureStrongSprint(final Entity target, final CallbackInfo ci) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        if (tracker != null) {
            tracker.setStrongSprint(true);
        }
    }

    @WrapOperation(method = "attack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/Item;getAttackDamageBonus(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F"))
    private float attack$modifyBeforeAndAfterWeaponBonus(final Item item, final Entity target, final float originalDamage, final DamageSource source, final Operation<Float> operation) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        if (tracker == null) {
            return operation.call(item, target, originalDamage, source);
        }

        final SpongeDamageStep step = tracker.newStep(DamageStepTypes.WEAPON_BONUS, tracker.weaponSnapshot());
        float damage = (float) step.applyChildrenBefore(originalDamage);
        if (!step.isSkipped()) {
            damage += operation.call(item, target, damage, source);
        }
        return (float) step.applyChildrenAfter(damage) - originalDamage;
    }

    @Expression("? = @(?) * ?")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"), slice = @Slice(
        from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;canCriticalAttack(Lnet/minecraft/world/entity/Entity;)Z"),
        to = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isSweepAttack(ZZZ)Z")
    ))
    private float attack$modifyBeforeCriticalHit(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.startStep(DamageStepTypes.CRITICAL_HIT, damage, this);
    }

    @Expression("? = @(? * ?)")
    @ModifyExpressionValue(method = "attack", at = @At("MIXINEXTRAS:EXPRESSION"), slice = @Slice(
        from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;canCriticalAttack(Lnet/minecraft/world/entity/Entity;)Z"),
        to = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isSweepAttack(ZZZ)Z")
    ))
    private float attack$modifyAfterCriticalHit(final float damage) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? damage : tracker.endStep(DamageStepTypes.CRITICAL_HIT, damage);
    }

    @WrapOperation(method = "attack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;hurtOrSimulate(Lnet/minecraft/world/damagesource/DamageSource;F)Z"), slice = @Slice(
        from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"),
        to = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getKnockback(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)F")
    ))
    private boolean attack$firePostEvent(final Entity target, final DamageSource source, float damage, final Operation<Boolean> operation) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        if (tracker != null) {
            final float knockbackModifier = this.shadow$getKnockback(target, source) + (tracker.isStrongSprint() ? 1.0F : 0.0F);
            if (tracker.callAttackPostEvent((org.spongepowered.api.entity.Entity) target, source, damage, knockbackModifier)) {
                return false;
            }
            damage = (float) tracker.postEvent().finalDamage();
        }
        return operation.call(target, source, damage);
    }

    @WrapOperation(method = "attack", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getKnockback(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)F"))
    private float attack$knockbackModifier(final Player self, final Entity target, final DamageSource source, final Operation<Float> operation) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null ? operation.call(self, target, source) : ((float) tracker.postEvent().knockbackModifier() - (tracker.isStrongSprint() ? 1.0F : 0.0F));
    }

    @WrapWithCondition(method = "attack",
        slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;causeFoodExhaustion(F)V")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;playServerSideSound(Lnet/minecraft/sounds/SoundEvent;)V"))
    private boolean attack$preventSound(Player instance, SoundEvent soundEvent) {
        final SpongeAttackTracker tracker = this.attack$tracker();
        return tracker == null || !tracker.postEvent().isCancelled();
    }

    @WrapMethod(method = "attack")
    private void attack$removeTrackers(final Entity target, final Operation<Void> original) {
        final int depth = this.attack$trackers.size();
        try {
            original.call(target);
        } finally {
            // Forge and NeoForge merge the returns before and after the push, so we remove back to the depth at entry.
            while (this.attack$trackers.size() > depth) {
                this.attack$trackers.removeLast();
            }
        }
    }

    @WrapOperation(method = {
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;F)V",
        // NeoForge changes where this gets invoked in a new method, so we add it as a target
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;FLnet/minecraft/world/phys/AABB;)V"
    },
        slice = @Slice(from = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"
        )),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;distanceToSqr(Lnet/minecraft/world/entity/Entity;)D"),
        require = 1
    )
    private double sweepAttack$fireEvents(final Player self, final Entity sweepTarget, final Operation<Double> operation) {
        final double distanceSquared = operation.call(self, sweepTarget);
        if (!(distanceSquared < this.attack$interactionRangeSquared())) {
            return distanceSquared;
        }

        final SpongeAttackTracker mainTracker = this.attack$tracker();
        if (mainTracker == null) {
            return distanceSquared;
        }

        final AttackEntityEvent.Post mainEvent = mainTracker.postEvent();
        DamageSource source = (DamageSource) mainEvent.source();
        float damage = (float) (mainEvent.finalDamage() - mainTracker.damageAfter(DamageStepTypes.ENCHANTMENT_COOLDOWN));

        final SpongeAttackTracker sweepTracker = SpongeAttackTracker.callAttackPreEvent((org.spongepowered.api.entity.Entity) sweepTarget, source, damage, mainTracker.weapon());
        if (sweepTracker == null) {
            return Double.MAX_VALUE;
        }

        this.attack$trackers.addLast(sweepTracker);
        damage = sweepTracker.applyStartStep();

        // In vanilla, this step is outside the loop, but we move it to here so it can be modified per target
        SpongeDamageStep step = sweepTracker.newStep(DamageStepTypes.SWEEPING, sweepTracker.weaponSnapshot());
        damage = (float) step.applyChildrenBefore(damage);
        if (!step.isSkipped()) {
            damage = 1.0F + (float) this.shadow$getAttributeValue(Attributes.SWEEPING_DAMAGE_RATIO) * damage;
        }
        damage = (float) step.applyChildrenAfter(damage);

        damage = this.shadow$getEnchantedDamage(sweepTarget, damage, source);

        step = sweepTracker.newStep(DamageStepTypes.ENCHANTMENT_COOLDOWN, sweepTracker.weaponSnapshot());
        damage = (float) step.applyChildrenBefore(damage);
        if (!step.isSkipped()) {
            damage *= mainTracker.attackStrength();
        }
        damage = (float) step.applyChildrenAfter(damage);

        if (sweepTracker.callAttackPostEvent((org.spongepowered.api.entity.Entity) sweepTarget, source, damage, 0.4F)) {
            this.attack$trackers.removeLast();
            return Double.MAX_VALUE;
        }

        return distanceSquared;
    }

    @WrapOperation(method = {
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;F)V",
        // NeoForge changes where this gets invoked in a new method, so we add it as a target
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;FLnet/minecraft/world/phys/AABB;)V"
    },
        require = 1,
        slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getEnchantedDamage(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;)F"))
    private float sweepAttack$cancelEnchantedDamage(final Player self, final Entity sweepTarget, final float damage, final DamageSource source, final Operation<Float> operation) {
        return damage; // We already did it above
    }

    @WrapOperation(method = {
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;F)V",
        // NeoForge changes where this gets invoked in a new method, so we add it as a target
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;FLnet/minecraft/world/phys/AABB;)V"
    }, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;knockback(DDDLnet/minecraft/world/damagesource/DamageSource;F)V"), slice = @Slice(
        from = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"),
        to = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;doPostAttackEffects(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;)V")),
        require = 1
    )
    private void sweepAttack$knockbackModifier(
        final LivingEntity sweepTarget, double modifier, final double dirX, final double dirZ, final DamageSource source, final float damage, final Operation<Void> operation) {
        final SpongeAttackTracker sweepTracker = this.attack$tracker();
        if (sweepTracker != null) {
            modifier = sweepTracker.postEvent().knockbackModifier();
        }
        operation.call(sweepTarget, modifier, dirX, dirZ, source, damage);
    }

    @WrapOperation(method = {
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;F)V",
        // NeoForge changes where this gets invoked in a new method, so we add it as a target
        "doSweepAttack(Lnet/minecraft/world/entity/Entity;FLnet/minecraft/world/damagesource/DamageSource;FLnet/minecraft/world/phys/AABB;)V"
    }, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/LivingEntity;hurtServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"
    ),
        slice = @Slice(from = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"
        )),
        require = 1
    )
    private boolean sweepAttack$finalDamage(
        final LivingEntity sweepTarget, final ServerLevel level, final DamageSource source, float damage,
        final Operation<Boolean> operation) {
        final SpongeAttackTracker sweepTracker = this.attack$tracker();
        if (sweepTracker != null) {
            damage = (float) sweepTracker.postEvent().finalDamage();
        }
        final var result = operation.call(sweepTarget, level, source, damage);
        this.attack$trackers.removeLast();
        return result;
    }

    @Inject(method = "itemAttackInteraction", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setItemInHand(Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/item/ItemStack;)V", shift = At.Shift.AFTER))
    private void attack$captureInventoryChange(final CallbackInfo ci) {
        PhaseTracker.getWorldInstance(this.shadow$level()).getPhaseContext().getTransactor().logPlayerInventoryChange((Player) (Object) this, PlayerInventoryTransaction.EventCreator.STANDARD);
        this.inventoryMenu.broadcastChanges();
    }
}
