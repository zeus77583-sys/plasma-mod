package com.plasma;

import it.unimi.dsi.fastutil.ints.IntList;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.particle.SimpleParticleType;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.entity.damage.DamageTypes;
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
import net.minecraft.text.MutableText;
import net.minecraft.text.Style;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.EnumMap;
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
    public static Item PLASMA_BUNDLE;
    public static final Map<Ability, Item> ABILITY_ITEMS = new EnumMap<>(Ability.class);
    public static final SimpleParticleType DUST = FabricParticleTypes.simple();

    private static final Map<UUID, Integer> FLAT_UNTIL = new HashMap<>();
    private static final float FLAT_FALL_DAMAGE = 8f; // ~11 bloques de caída
    private static final int FLAT_TICKS = 80;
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

        PLASMA_BUNDLE = Registry.register(Registries.ITEM, Identifier.of(MOD_ID, "plasma_bundle"),
                new PlasmaBundleItem(new Item.Settings().maxCount(1)));
        for (Ability a : Ability.values()) {
            ABILITY_ITEMS.put(a, Registry.register(Registries.ITEM, Identifier.of(MOD_ID, a.id),
                    new AbilityItem(new Item.Settings().maxCount(1), a)));
        }
        Registry.register(Registries.PARTICLE_TYPE, Identifier.of(MOD_ID, "dust"), DUST);

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.COMBAT).register(e -> {
            e.add(PLASMA_CROSSBOW);
            e.add(PLASMA_BOTTLE);
            e.add(PLASMA_BUNDLE);
            ABILITY_ITEMS.values().forEach(e::add);
        });

        // /plasma -> activar / desactivar
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(CommandManager.literal("plasma").executes(ctx -> {
                    toggle(ctx.getSource().getPlayerOrThrow());
                    return 1;
                })));

        // Habilidades que llegan desde el cliente
        PayloadTypeRegistry.playC2S().register(PlasmaPayload.ID, PlasmaPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(FlatPayload.ID, FlatPayload.CODEC);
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

        // Aplastado: caída muy alta o bloque con gravedad (yunque, arena...)
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p && amount > 0 && isPlasma(p)) {
                boolean bigFall = source.isOf(DamageTypes.FALL) && amount >= FLAT_FALL_DAMAGE;
                boolean block = source.isOf(DamageTypes.FALLING_ANVIL) || source.isOf(DamageTypes.FALLING_BLOCK);
                if (bigFall || block) flatten(p);
            }
            return true;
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

        ServerLifecycleEvents.SERVER_STOPPING.register(Abilities::onStop);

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
                    if (!Abilities.isSpying(p.getUuid())) {
                        p.sendMessage(livesText(d.lives()), true);
                    }
                }
            }
            Abilities.tick(server);
            FLAT_UNTIL.entrySet().removeIf(en -> {
                if (server.getTicks() < en.getValue()) return false;
                ServerPlayerEntity fp = server.getPlayerManager().getPlayer(en.getKey());
                if (fp != null) sendFlat(fp, false);
                return true;
            });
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

    // Corazones con la textura propia (fuente "plasma:hearts")
    private static final Style HEART_STYLE =
            Style.EMPTY.withFont(Identifier.of(MOD_ID, "hearts")).withColor(Formatting.WHITE);

    private static Text livesText(int lives) {
        MutableText t = Text.literal("Plasma ").formatted(Formatting.GOLD);
        for (int i = 0; i < lives; i++) {
            t.append(Text.literal("\uE000").setStyle(HEART_STYLE));
        }
        return t;
    }

    private static void flatten(ServerPlayerEntity p) {
        FLAT_UNTIL.put(p.getUuid(), p.getServer().getTicks() + FLAT_TICKS);
        sendFlat(p, true);
        p.getServerWorld().spawnParticles(DUST, p.getX(), p.getY() + 0.1, p.getZ(), 15, 0.6, 0.05, 0.6, 0.05);
    }

    private static void sendFlat(ServerPlayerEntity p, boolean flat) {
        FlatPayload payload = new FlatPayload(p.getId(), flat);
        ServerPlayNetworking.send(p, payload);
        for (ServerPlayerEntity o : PlayerLookup.tracking(p)) ServerPlayNetworking.send(o, payload);
    }

    public static boolean isModItem(ItemStack s) {
        if (s.isOf(PLASMA_CROSSBOW) || s.isOf(PLASMA_BOTTLE) || s.isOf(PLASMA_BUNDLE)) return true;
        for (Item it : ABILITY_ITEMS.values()) {
            if (s.isOf(it)) return true;
        }
        return false;
    }

    private static void giveIfMissing(ServerPlayerEntity p, Item item) {
        if (!p.getInventory().contains(new ItemStack(item))) p.giveItemStack(new ItemStack(item));
    }

    private static Vec3d aim(Entity e) {
        return e.getPos().add(0, e.getHeight() / 2.0, 0);
    }

    private static void toggle(ServerPlayerEntity p) {
        PlasmaData d = p.getAttachedOrCreate(DATA);
        if (d.active()) {
            p.setAttached(DATA, PlasmaData.DEFAULT);
            p.getInventory().remove(PlasmaMod::isModItem, Integer.MAX_VALUE, p.getInventory());
            p.sendMessage(Text.literal("Ya no eres Plasma"), true);
        } else {
            p.setAttached(DATA, new PlasmaData(true, PlasmaData.MAX_LIVES));
            giveIfMissing(p, PLASMA_CROSSBOW);
            giveIfMissing(p, PLASMA_BOTTLE);
            giveIfMissing(p, PLASMA_BUNDLE);
            boolean hasAbility = false;
            for (Item it : ABILITY_ITEMS.values()) {
                if (p.getInventory().contains(new ItemStack(it))) hasAbility = true;
            }
            if (!hasAbility) p.giveItemStack(new ItemStack(ABILITY_ITEMS.get(Ability.HORN)));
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
        p.getServerWorld().spawnParticles(DUST, p.getX(), p.getY(), p.getZ(), 8, 0.3, 0.1, 0.3, 0.01);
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
