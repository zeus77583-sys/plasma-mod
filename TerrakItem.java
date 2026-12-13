package com.plasma;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public class TerrakItem extends Item {
    private final TerrakAbility ability;

    public TerrakItem(Settings settings, TerrakAbility ability) {
        super(settings);
        this.ability = ability;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.pass(stack);

        if (!Terrak.isTerrak(user)) {
            user.sendMessage(Text.literal("Solo Terrak puede usar esto"), true);
            return TypedActionResult.fail(stack);
        }
        boolean ok = Terrak.run(ability, (ServerPlayerEntity) user);
        if (ok) user.getItemCooldownManager().set(this, ability.cooldown);
        return ok ? TypedActionResult.success(stack) : TypedActionResult.fail(stack);
    }
}
