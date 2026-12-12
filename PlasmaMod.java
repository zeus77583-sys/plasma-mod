package com.plasma;

import it.unimi.dsi.fastutil.ints.IntList;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FireworkExplosionComponent;
import net.minecraft.component.type.FireworksComponent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class PlasmaMod implements ModInitializer {
    public static final String MOD_ID = "plasma";

    // Estado de Plasma por jugador (se guarda en el mundo y sobrevive a la muerte)
    public static final AttachmentType<PlasmaData> DATA = AttachmentRegistry.<PlasmaData>builder()
            .persistent(PlasmaData.CODEC)
            .copyOnDeath()
            .initializer(() -> PlasmaData.DEFAULT)
            .buildAndRegister(Identifier.of(MOD_ID, "data"));

    public static Item PLASMA_CROSSBOW;
    public static Item PLASMA_BOTTLE;

    private static final Set<UUID> DOUBLE_JUMP_USED = new HashSet<>();
    private static final Map<UUID, Integer> DASH_READY_TICK = new HashMap<>();
    private static final List<Homing> HOMING = new ArrayList<>();
    private static final Map<UUID, List<ItemStack>> SAVED_ITEMS = new HashMap<>();

    private record Homing(FireworkRocketEntity rocket, Entity target) {}

    @Override
    public void onInitialize() {
        PLASMA_CROSSBOW = Registry.register(Registries.ITEM, Identifier.of(MOD_ID, "plasma_crossbow"),
                new PlasmaCrossbowItem(new Item.Settings().maxCount(1)));
        PLASMA_BOTTLE = Registry.register(Registries.ITEM, Identifier.of(MOD_ID, "plasma_bottle"),
                new PlasmaBottleItem(new Item.Settings().maxCount(1)));

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.COMBAT).register(e -> {
            e.add(PLASMA_CROSSBOW);
            e.add(PLASMA_BOTTLE);
        });

        // /plasma -> activar / desactivar
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(CommandManager.literal("plasma").executes(ctx -> {
                    toggle(ctx.getSource().getPlayerOrThrow());
                    return 1;
                })));

        // Habilidades que llegan desde el cliente
        PayloadTypeRegistry.playC2S().register(PlasmaPayload.ID, PlasmaPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(PlasmaPayload.ID, (payload, ctx) -> {
            ServerPlayerEntity p = ctx.player();
            if (!isPlasma(p)) return;
            if (payload.action() == 0) doubleJump(p);
            else if (payload.action() == 1) dash(p, payload.forward(), payload.side(), ctx.server().getTicks());
        });

        // Golpes que queman
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (!world.isClient && isPlasma(player) && entity instanceof LivingEntity target) {
                target.setOnFireFor(5);
            }
            return ActionResult.PASS;
        });

        // Tres vidas
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p) {
                PlasmaData d = p.getAttachedOrCreate(DATA);
                if (d.active()) {
                    if (d.lives() > 1) {
                        p.setAttached(DATA, new PlasmaData(true, d.lives() - 1));
                        revive(p);
                        return false; // cancela la muerte
                    }
                    // última vida: muere de verdad, pero conserva sus ítems
                    PlayerInventory inv = p.getInventory();
                    List<ItemStack> saved = new ArrayList<>();
                    for (int i = 0; i < inv.size(); i++) saved.add(inv.getStack(i).copy());
                    SAVED_ITEMS.put(p.getUuid(), saved);
                    inv.clear(); // así no se caen al suelo
                    p.setAttached(DATA, PlasmaData.DEFAULT);
                    DOUBLE_JUMP_USED.remove(p.getUuid());
                }
            }
            return true;
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            List<ItemStack> saved = SAVED_ITEMS.remove(newPlayer.getUuid());
            if (saved == null) return;
            for (int i = 0; i < saved.size() && i < newPlayer.getInventory().size(); i++) {
                newPlayer.getInventory().setStack(i, saved.get(i));
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
                PlasmaData d = p.getAttachedOrCreate(DATA);
                if (!d.active()) continue;
                if (p.isOnGround()) DOUBLE_JUMP_USED.remove(p.getUuid());
                if (server.getTicks() % 20 == 0) {
                    // un poco más de velocidad (Velocidad I)
                    p.addStatusEffect(new StatusEffectInstance(StatusEffects.SPEED, 60, 0, true, false, false));
                    p.sendMessage(Text.literal("§6Plasma §c" + "♥".repeat(d.lives())), true);
                }
            }
            // Cohetes teledirigidos
            HOMING.removeIf(h -> {
                if (h.rocket().isRemoved() || !h.target().isAlive()
                        || h.target().getWorld() != h.rocket().getWorld()) return true;
                Vec3d to = aim(h.target()).subtract(h.rocket().getPos());
                h.rocket().setVelocity(to.normalize().multiply(1.1));
                h.rocket().velocityModified = true;
                return false;
            });
        });
    }

    public static boolean isPlasma(PlayerEntity p) {
        return p.getAttachedOrCreate(DATA).active();
    }

    private static Vec3d aim(Entity e) {
        return e.getPos().add(0, e.getHeight() / 2.0, 0);
    }

    private static void toggle(ServerPlayerEntity p) {
        PlasmaData d = p.getAttachedOrCreate(DATA);
        if (d.active()) {
            p.setAttached(DATA, PlasmaData.DEFAULT);
            p.getInventory().remove(s -> s.isOf(PLASMA_CROSSBOW) || s.isOf(PLASMA_BOTTLE),
                    Integer.MAX_VALUE, p.getInventory());
            p.sendMessage(Text.literal("Ya no eres Plasma"), true);
        } else {
            p.setAttached(DATA, new PlasmaData(true, PlasmaData.MAX_LIVES));
            if (!p.getInventory().contains(new ItemStack(PLASMA_CROSSBOW))) p.giveItemStack(new ItemStack(PLASMA_CROSSBOW));
            if (!p.getInventory().contains(new ItemStack(PLASMA_BOTTLE))) p.giveItemStack(new ItemStack(PLASMA_BOTTLE));
            p.sendMessage(Text.literal("§6¡Eres Plasma!"), true);
        }
    }

    private static void revive(ServerPlayerEntity p) {
        p.setHealth(p.getMaxHealth());
        p.getHungerManager().setFoodLevel(20);
        p.getHungerManager().setSaturationLevel(20f);
        p.clearStatusEffects();
        p.extinguish();
        p.fallDistance = 0;
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, 100, 4));
        p.getServerWorld().sendEntityStatus(p, (byte) 35); // animación del tótem
    }

    private static void doubleJump(ServerPlayerEntity p) {
        UUID id = p.getUuid();
        if (p.isOnGround() || DOUBLE_JUMP_USED.contains(id) || p.getAbilities().flying
                || p.isClimbing() || p.isTouchingWater() || p.hasVehicle()) return;
        DOUBLE_JUMP_USED.add(id);
        Vec3d v = p.getVelocity();
        p.setVelocity(v.x, 0.75, v.z);
        p.velocityModified = true;
        p.fallDistance = 0;
        p.getServerWorld().spawnParticles(ParticleTypes.FLAME, p.getX(), p.getY(), p.getZ(), 12, 0.3, 0.1, 0.3, 0.02);
    }

    private static void dash(ServerPlayerEntity p, int f, int s, int nowTick) {
        if (nowTick < DASH_READY_TICK.getOrDefault(p.getUuid(), 0)) return;
        DASH_READY_TICK.put(p.getUuid(), nowTick + 30); // cooldown 1.5 s
        f = Math.max(-1, Math.min(1, f));
        s = Math.max(-1, Math.min(1, s));
        if (f == 0 && s == 0) f = 1; // sin tecla: hacia adelante
        double yaw = Math.toRadians(p.getYaw());
        double dx = -Math.sin(yaw) * f - Math.cos(yaw) * s;
        double dz = Math.cos(yaw) * f - Math.sin(yaw) * s;
        double len = Math.sqrt(dx * dx + dz * dz);
        dx /= len;
        dz /= len;
        p.setVelocity(dx * 1.5, 0.2, dz * 1.5);
        p.velocityModified = true;
        p.fallDistance = 0;
        p.getServerWorld().spawnParticles(ParticleTypes.FLAME, p.getX(), p.getY() + 0.5, p.getZ(), 15, 0.3, 0.3, 0.3, 0.02);
    }

    public static void fireHomingRocket(ServerPlayerEntity p) {
        ServerWorld w = p.getServerWorld();

        // jugador más cercano (máx. 100 bloques)
        ServerPlayerEntity target = null;
        double best = 100 * 100;
        for (ServerPlayerEntity o : w.getPlayers()) {
            if (o == p || o.isSpectator() || !o.isAlive()) continue;
            double d = o.squaredDistanceTo(p);
            if (d < best) { best = d; target = o; }
        }

        ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET);
        rocket.set(DataComponentTypes.FIREWORKS, new FireworksComponent(6, List.of(
                new FireworkExplosionComponent(FireworkExplosionComponent.Type.LARGE_BALL,
                        IntList.of(0xFF5500), IntList.of(0xFFAA00), true, false))));

        Vec3d start = p.getEyePos().add(p.getRotationVec(1f).multiply(1.0));
        FireworkRocketEntity r = new FireworkRocketEntity(w, rocket, p, start.x, start.y - 0.15, start.z, true);
        Vec3d dir = target != null ? aim(target).subtract(start).normalize() : p.getRotationVec(1f);
        r.setVelocity(dir.multiply(1.1));
        w.spawnEntity(r);
        if (target != null) HOMING.add(new Homing(r, target));
    }
}
