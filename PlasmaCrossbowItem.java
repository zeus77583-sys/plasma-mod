package com.plasma;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public class PlasmaCrossbowItem extends Item {
    public static final int COOLDOWN = 40; // 2 segundos

    public PlasmaCrossbowItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.pass(stack);

        if (!PlasmaMod.isPlasma(user)) {
            user.sendMessage(Text.literal("Solo Plasma puede usar esto"), true);
            return TypedActionResult.fail(stack);
        }
        PlasmaMod.fireHomingRocket((ServerPlayerEntity) user);
        user.getItemCooldownManager().set(this, COOLDOWN);
        world.playSound(null, user.getX(), user.getY(), user.getZ(),
                SoundEvents.ITEM_CROSSBOW_SHOOT, SoundCategory.PLAYERS, 1f, 1f);
        return TypedActionResult.success(stack);
    }
}
