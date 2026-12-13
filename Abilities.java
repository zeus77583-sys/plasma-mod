package com.plasma;

import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class Abilities {
    private record Spy(LivingEntity target, int endTick) {}
    private record Stolen(UUID thief, UUID victim, ItemStack stack, int returnTick) {}

    private static final Map<UUID, Spy> SPY = new HashMap<>();
    private static final List<Stolen> STOLEN = new ArrayList<>();
    private static final Map<UUID, int[]> READY = new HashMap<>();

    public static boolean isSpying(UUID id) { return SPY.containsKey(id); }

    /** Ticks que le faltan a una habilidad para recargarse. */
    public static int remaining(ServerPlayerEntity p, Ability a) {
        int[] r = READY.get(p.getUuid());
        if (r == null) return 0;
        return Math.max(0, r[a.ordinal()] - p.getServer().getTicks());
    }

    public static boolean run(Ability a, ServerPlayerEntity p) {
        boolean ok = switch (a) {
            case HORN -> horn(p);
            case SPYGLASS -> spyglass(p);
            case ROD -> rod(p);
            case ELYTRA -> elytra(p);
            case BELL -> bell(p);
        };
        if (ok) {
            READY.computeIfAbsent(p.getUuid(), k -> new int[Ability.values().length])[a.ordinal()] =
                    p.getServer().getTicks() + a.cooldown;
        }
        return ok;
    }

    // Cuerno de cabra: empuja a todos los cercanos
    private static boolean horn(ServerPlayerEntity p) {
        ServerWorld w = p.getServerWorld();
        for (LivingEntity t : w.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(7),
                x -> x != p && x.isAlive())) {
            Vec3d d = new Vec3d(t.getX() - p.getX(), 0, t.getZ() - p.getZ());
            if (d.lengthSquared() < 1.0E-4) d = p.getRotationVec(1f).multiply(1, 0, 1);
            d = d.normalize();
            t.setVelocity(d.x * 1.8, 0.5, d.z * 1.8);
            t.velocityModified = true;
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(),
                SoundEvents.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS, 1f, 0.6f);
        w.spawnParticles(PlasmaMod.DUST, p.getX(), p.getY() + 0.3, p.getZ(), 25, 1.5, 0.2, 1.5, 0.05);
        return true;
    }

    private static EntityHitResult lookingAt(ServerPlayerEntity p, double range, boolean playersOnly) {
        Vec3d eye = p.getEyePos();
        Vec3d look = p.getRotationVec(1f);
        Vec3d end = eye.add(look.multiply(range));
        Box box = p.getBoundingBox().stretch(look.multiply(range)).expand(1.0);
        return ProjectileUtil.raycast(p, eye, end, box,
                x -> x != p && !x.isSpectator() && (playersOnly ? x instanceof ServerPlayerEntity : x instanceof LivingEntity),
                range * range);
    }

    // Catalejo: ves la vida del enemigo que miras durante 10 s
    private static boolean spyglass(ServerPlayerEntity p) {
        EntityHitResult hit = lookingAt(p, 60, false);
        if (hit == null) {
            p.sendMessage(Text.literal("No estás mirando a nadie"), true);
            return false;
        }
        LivingEntity t = (LivingEntity) hit.getEntity();
        t.addStatusEffect(new StatusEffectInstance(StatusEffects.GLOWING, 200, 0, false, false, false));
        SPY.put(p.getUuid(), new Spy(t, p.getServer().getTicks() + 200));
        return true;
    }

    // Caña: roba un ítem al azar de un jugador por 8 segundos
    private static boolean rod(ServerPlayerEntity p) {
        EntityHitResult hit = lookingAt(p, 25, true);
        if (hit == null) {
            p.sendMessage(Text.literal("No estás mirando a ningún jugador"), true);
            return false;
        }
        ServerPlayerEntity t = (ServerPlayerEntity) hit.getEntity();
        int free = p.getInventory().getEmptySlot();
        if (free < 0) {
            p.sendMessage(Text.literal("Necesitas un espacio libre en el inventario"), true);
            return false;
        }
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < t.getInventory().size(); i++) {
            ItemStack s = t.getInventory().getStack(i);
            if (!s.isEmpty() && !PlasmaMod.isModItem(s) && !Terrak.isTerrakItem(s)) slots.add(i);
        }
        if (slots.isEmpty()) {
            p.sendMessage(Text.literal("No tiene nada que robar"), true);
            return false;
        }
        int slot = slots.get(p.getRandom().nextInt(slots.size()));
        ItemStack taken = t.getInventory().getStack(slot).copy();
        t.getInventory().setStack(slot, ItemStack.EMPTY);
        p.getInventory().setStack(free, taken.copy());
        STOLEN.add(new Stolen(p.getUuid(), t.getUuid(), taken, p.getServer().getTicks() + 160));
        t.sendMessage(Text.literal("§c¡Plasma te robó " + taken.getName().getString() + "!"), true);
        p.sendMessage(Text.literal("§aRobaste " + taken.getName().getString() + " (8 s)"), true);
        return true;
    }

    private static boolean returnStolen(MinecraftServer server, Stolen s) {
        ServerPlayerEntity thief = server.getPlayerManager().getPlayer(s.thief());
        ServerPlayerEntity victim = server.getPlayerManager().getPlayer(s.victim());
        if (thief == null || victim == null) return false; // se reintenta cuando estén conectados
        int removed = thief.getInventory().remove(
                x -> ItemStack.areItemsAndComponentsEqual(x, s.stack()), s.stack().getCount(), thief.getInventory());
        if (removed > 0) victim.getInventory().offerOrDrop(s.stack().copyWithCount(removed));
        victim.sendMessage(Text.literal("§aRecuperaste tu ítem"), true);
        return true;
    }

    // Elytra: caída lenta 10 s
    private static boolean elytra(ServerPlayerEntity p) {
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOW_FALLING, 200, 0, true, false, true));
        p.fallDistance = 0;
        p.getServerWorld().spawnParticles(PlasmaMod.DUST, p.getX(), p.getY(), p.getZ(), 10, 0.4, 0.1, 0.4, 0.01);
        return true;
    }

    // Campana: resalta a todos los enemigos cercanos 10 s
    private static boolean bell(ServerPlayerEntity p) {
        ServerWorld w = p.getServerWorld();
        int n = 0;
        for (LivingEntity t : w.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(32),
                x -> x != p && x.isAlive() && (x instanceof PlayerEntity || x instanceof Monster))) {
            t.addStatusEffect(new StatusEffectInstance(StatusEffects.GLOWING, 200, 0, false, false, false));
            n++;
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.BLOCK_BELL_USE, SoundCategory.PLAYERS, 1.5f, 1f);
        p.sendMessage(Text.literal("§6Enemigos detectados: " + n), true);
        return true;
    }

    public static void tick(MinecraftServer server) {
        int now = server.getTicks();
        SPY.entrySet().removeIf(en -> {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(en.getKey());
            Spy s = en.getValue();
            if (p == null || now >= s.endTick() || !s.target().isAlive()) return true;
            if (now % 5 == 0) {
                p.sendMessage(Text.literal("§e" + s.target().getName().getString() + " §c"
                        + String.format("%.1f", s.target().getHealth()) + "§7/§c"
                        + String.format("%.0f", s.target().getMaxHealth()) + " ♥"), true);
            }
            return false;
        });
        STOLEN.removeIf(s -> now >= s.returnTick() && returnStolen(server, s));
    }

    /** Al cerrar el mundo, todo lo robado vuelve a su dueño. */
    public static void onStop(MinecraftServer server) {
        STOLEN.removeIf(s -> returnStolen(server, s));
    }
}
