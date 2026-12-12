package com.plasma;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public class PlasmaBottleItem extends Item {
    public static final int HEAL = 10;          // 5 corazones
    public static final int COOLDOWN = 20 * 60; // 1 minuto

    public PlasmaBottleItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.pass(stack);

        if (!PlasmaMod.isPlasma(user)) {
            user.sendMessage(Text.literal("Solo Plasma puede usar esto"), true);
            return TypedActionResult.fail(stack);
        }
        if (user.getHealth() >= user.getMaxHealth()) {
            user.sendMessage(Text.literal("Ya tienes la vida completa"), true);
            return TypedActionResult.fail(stack);
        }
        user.heal(HEAL);
        user.getItemCooldownManager().set(this, COOLDOWN); // se "recarga" en 1 minuto
        world.playSound(null, user.getX(), user.getY(), user.getZ(),
                SoundEvents.ENTITY_GENERIC_DRINK, SoundCategory.PLAYERS, 1f, 1f);
        ((ServerWorld) world).spawnParticles(ParticleTypes.HEART,
                user.getX(), user.getY() + 1, user.getZ(), 8, 0.4, 0.4, 0.4, 0);
        return TypedActionResult.success(stack);
    }
}
