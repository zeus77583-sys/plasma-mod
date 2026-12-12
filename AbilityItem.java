package com.plasma;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

public class AbilityItem extends Item {
    private final Ability ability;

    public AbilityItem(Settings settings, Ability ability) {
        super(settings);
        this.ability = ability;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.pass(stack);

        if (!PlasmaMod.isPlasma(user)) {
            user.sendMessage(Text.literal("Solo Plasma puede usar esto"), true);
            return TypedActionResult.fail(stack);
        }
        boolean ok = Abilities.run(ability, (ServerPlayerEntity) user);
        if (ok) user.getItemCooldownManager().set(this, ability.cooldown);
        return ok ? TypedActionResult.success(stack) : TypedActionResult.fail(stack);
    }
}
