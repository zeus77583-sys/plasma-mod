package com.plasma;

import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/** El saco: cambia la habilidad que llevas (solo puedes llevar una a la vez). */
public class PlasmaBundleItem extends Item {
    public PlasmaBundleItem(Settings settings) { super(settings); }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.pass(stack);

        if (!PlasmaMod.isPlasma(user)) {
            user.sendMessage(Text.literal("Solo Plasma puede usar esto"), true);
            return TypedActionResult.fail(stack);
        }
        ServerPlayerEntity p = (ServerPlayerEntity) user;
        Ability[] all = Ability.values();
        PlayerInventory inv = p.getInventory();

        int slot = -1;
        int current = -1;
        outer:
        for (int i = 0; i < inv.size(); i++) {
            ItemStack s = inv.getStack(i);
            for (Ability a : all) {
                if (s.isOf(PlasmaMod.ABILITY_ITEMS.get(a))) {
                    slot = i;
                    current = a.ordinal();
                    break outer;
                }
            }
        }

        Ability next = all[(current + 1) % all.length];
        ItemStack ns = new ItemStack(PlasmaMod.ABILITY_ITEMS.get(next));
        if (slot >= 0) inv.setStack(slot, ns);
        else p.giveItemStack(ns);

        // cambiar de habilidad no borra su recarga
        int remaining = Abilities.remaining(p, next);
        if (remaining > 0) p.getItemCooldownManager().set(ns.getItem(), remaining);
        p.getItemCooldownManager().set(this, 10);

        p.sendMessage(Text.literal("§6Habilidad: §f" + next.label), true);
        return TypedActionResult.success(stack);
    }
}
