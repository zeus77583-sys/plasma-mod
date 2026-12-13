package com.plasma;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.particle.v1.FabricParticleTypes;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.item.ItemStack;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.particle.SimpleParticleType;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Segundo personaje: Terrak. Sin dash ni doble salto. */
public class Terrak {
    public record TerrakData(boolean active, List<String> immune, boolean level3Used) {
        public static final TerrakData DEFAULT = new TerrakData(false, List.of(), false);
        public static final Codec<TerrakData> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.fieldOf("active").forGetter(TerrakData::active),
                Codec.STRING.listOf().optionalFieldOf("immune", List.of()).forGetter(TerrakData::immune),
                Codec.BOOL.optionalFieldOf("level3_used", false).forGetter(TerrakData::level3Used)
        ).apply(i, TerrakData::new));

        public TerrakData withActive(boolean v) { return new TerrakData(v, immune, level3Used); }
        public TerrakData withImmune(List<String> v) { return new TerrakData(active, v, level3Used); }
        public TerrakData withLevel3Used(boolean v) { return new TerrakData(active, immune, v); }
    }

    public static final AttachmentType<TerrakData> DATA = AttachmentRegistry.<TerrakData>builder()
            .persistent(TerrakData.CODEC)
            .copyOnDeath()
            .initializer(() -> TerrakData.DEFAULT)
            .buildAndRegister(Identifier.of(PlasmaMod.MOD_ID, "terrak"));

    public static final Map<TerrakAbility, Item> ITEMS = new EnumMap<>(TerrakAbility.class);

    public static final SimpleParticleType DUST_SMALL = FabricParticleTypes.simple();
    public static final SimpleParticleType DUST_MEDIUM = FabricParticleTypes.simple();
    public static final SimpleParticleType BREATH = FabricParticleTypes.simple();
    public static final SimpleParticleType STUNNED = FabricParticleTypes.simple();

    private static final Identifier ID_POWER_DMG = Identifier.of(PlasmaMod.MOD_ID, "terrak_power_damage");
    private static final Identifier ID_POWER_SLOW = Identifier.of(PlasmaMod.MOD_ID, "terrak_power_slow");
    private static final Identifier ID_SPEED_BOOST = Identifier.of(PlasmaMod.MOD_ID, "terrak_speed_boost");
    private static final Identifier ID_EXCALIBUR = Identifier.of(PlasmaMod.MOD_ID, "terrak_excalibur");

    private static final class State {
        int power;          // 0..3
        int speedUntil;     // 0 = inactivo
        int excaliburUntil; // 0 = inactivo
    }

    private record Sunk(LivingEntity target, double x, double y, double z, int depth, int endTick) {}
    private record Tele(UUID who, Vec3d dest, int atTick) {}
    private record Charge(UUID who, Vec3d dir, int endTick, float damage, Set<UUID> hit) {}

    /** Cuánto daño reduce la adaptación de Terrak (25%). */
    private static final float ADAPT_REDUCTION = 0.25f;
    private static boolean ADAPTING = false;

    private static final Map<UUID, State> STATE = new HashMap<>();
    private static final List<Sunk> SUNK = new ArrayList<>();
    private static final List<Tele> TELE = new ArrayList<>();
    private static final List<Charge> CHARGES = new ArrayList<>();

    public static boolean isTerrak(PlayerEntity p) {
        return p.getAttachedOrCreate(DATA).active();
    }

    public static boolean isTerrakItem(ItemStack s) {
        for (Item it : ITEMS.values()) {
            if (s.isOf(it)) return true;
        }
        return false;
    }

    private static State st(ServerPlayerEntity p) {
        return STATE.computeIfAbsent(p.getUuid(), k -> new State());
    }

    public static void init() {
        for (TerrakAbility a : TerrakAbility.values()) {
            ITEMS.put(a, Registry.register(Registries.ITEM, Identifier.of(PlasmaMod.MOD_ID, a.id),
                    new TerrakItem(new Item.Settings().maxCount(1), a)));
        }
        Registry.register(Registries.PARTICLE_TYPE, Identifier.of(PlasmaMod.MOD_ID, "dust_small"), DUST_SMALL);
        Registry.register(Registries.PARTICLE_TYPE, Identifier.of(PlasmaMod.MOD_ID, "dust_medium"), DUST_MEDIUM);
        Registry.register(Registries.PARTICLE_TYPE, Identifier.of(PlasmaMod.MOD_ID, "breath"), BREATH);
        Registry.register(Registries.PARTICLE_TYPE, Identifier.of(PlasmaMod.MOD_ID, "stunned"), STUNNED);

        ItemGroupEvents.modifyEntriesEvent(ItemGroups.COMBAT).register(e -> ITEMS.values().forEach(e::add));

        // /terrak (alterna) · /terrak on · /terrak off — lo puede usar cualquier jugador
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, env) ->
                dispatcher.register(CommandManager.literal("terrak")
                        .requires(src -> true)
                        .executes(ctx -> runCommand(ctx.getSource(), 0))
                        .then(CommandManager.literal("on").executes(ctx -> runCommand(ctx.getSource(), 1)))
                        .then(CommandManager.literal("off").executes(ctx -> runCommand(ctx.getSource(), 2)))));

        // Venganza adaptativa: SOLO Terrak se adapta, y solo un 25% (recibe 25% menos de daño)
        // frente a quien ya lo derrotó. Plasma y cualquier otro jugador no tienen esta adaptación.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (ADAPTING) return true; // reaplicando el daño reducido
            if (amount > 0 && entity instanceof ServerPlayerEntity p && isTerrak(p)) {
                String key = keyOf(source.getAttacker());
                if (key != null) {
                    for (String s : p.getAttachedOrCreate(DATA).immune()) {
                        if (s.startsWith(key + "|")) {
                            ADAPTING = true;
                            try {
                                p.damage(source, amount * (1f - ADAPT_REDUCTION));
                            } finally {
                                ADAPTING = false;
                            }
                            return false; // se cancela el golpe original; ya se aplicó el reducido
                        }
                    }
                }
            }
            return true;
        });

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayerEntity p && isTerrak(p)) {
                Entity atk = source.getAttacker();
                String key = keyOf(atk);
                TerrakData d = p.getAttachedOrCreate(DATA);
                if (key != null && atk != p && d.immune().stream().noneMatch(s -> s.startsWith(key + "|"))) {
                    List<String> list = new ArrayList<>(d.immune());
                    list.add(key + "|" + atk.getName().getString());
                    p.setAttached(DATA, d.withImmune(list));
                    p.getServer().getPlayerManager().broadcast(
                            Text.literal("§6Terrak se adaptó (25%) contra " + atk.getName().getString()), false);
                }
                // los ítems de habilidad no se caen: se devuelven al reaparecer
                p.getInventory().remove(Terrak::isTerrakItem, Integer.MAX_VALUE, p.getInventory());
            }
            return true;
        });

        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            STATE.remove(newPlayer.getUuid());
            TerrakData nd = newPlayer.getAttachedOrCreate(DATA);
            if (nd.level3Used()) newPlayer.setAttached(DATA, nd.withLevel3Used(false));
            if (isTerrak(newPlayer)) giveKit(newPlayer);
        });

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                STATE.remove(handler.getPlayer().getUuid()));

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            for (Sunk sk : SUNK) sk.target().requestTeleport(sk.x(), sk.y(), sk.z());
            SUNK.clear();
        });

        ServerTickEvents.END_SERVER_TICK.register(Terrak::tick);
    }

    // ---------- activar / desactivar ----------

    /** mode: 0 = alternar, 1 = activar, 2 = desactivar. Siempre responde en el chat. */
    private static int runCommand(net.minecraft.server.command.ServerCommandSource src, int mode) {
        ServerPlayerEntity p = src.getPlayer();
        if (p == null) {
            src.sendError(Text.literal("Solo un jugador puede usar /terrak"));
            return 0;
        }
        try {
            boolean on = isTerrak(p);
            if (mode == 1 && on) { p.sendMessage(Text.literal("§6Ya eres Terrak")); return 1; }
            if (mode == 2 && !on) { p.sendMessage(Text.literal("§7No eres Terrak")); return 1; }
            toggle(p);
            p.sendMessage(Text.literal(isTerrak(p) ? "§6¡Ahora eres Terrak!" : "§7Ya no eres Terrak"));
            return 1;
        } catch (Throwable t) {
            PlasmaMod.LOGGER.error("[Plasma] error en /terrak", t);
            src.sendError(Text.literal("Error en /terrak: " + t));
            return 0;
        }
    }

    private static void toggle(ServerPlayerEntity p) {
        if (isTerrak(p)) {
            deactivate(p);
            p.sendMessage(Text.literal("Ya no eres Terrak"), true);
        } else {
            if (PlasmaMod.isPlasma(p)) PlasmaMod.deactivatePlasma(p);
            TerrakData d = p.getAttachedOrCreate(DATA);
            p.setAttached(DATA, d.withActive(true));
            giveKit(p);
            p.sendMessage(Text.literal("§6¡Eres Terrak!"), true);
        }
    }

    public static void deactivate(ServerPlayerEntity p) {
        TerrakData d = p.getAttachedOrCreate(DATA);
        if (!d.active()) return;
        State s = st(p);
        s.power = 0;
        s.speedUntil = 0;
        s.excaliburUntil = 0;
        applyStats(p);
        STATE.remove(p.getUuid());
        p.setAttached(DATA, d.withActive(false)); // conserva sus inmunidades
        p.getInventory().remove(Terrak::isTerrakItem, Integer.MAX_VALUE, p.getInventory());
    }

    private static void giveKit(ServerPlayerEntity p) {
        for (Item it : ITEMS.values()) {
            if (!p.getInventory().contains(new ItemStack(it))) p.giveItemStack(new ItemStack(it));
        }
    }

    // ---------- tick ----------

    private static void tick(MinecraftServer server) {
        int now = server.getTicks();

        for (ServerPlayerEntity p : server.getPlayerManager().getPlayerList()) {
            if (!isTerrak(p)) continue;
            State s = STATE.get(p.getUuid());
            if (s != null) {
                boolean changed = false;
                if (s.speedUntil != 0 && now >= s.speedUntil) { s.speedUntil = 0; changed = true; }
                if (s.excaliburUntil != 0 && now >= s.excaliburUntil) {
                    s.excaliburUntil = 0;
                    changed = true;
                    p.sendMessage(Text.literal("§7Excalibur se apagó"), true);
                }
                if (changed) applyStats(p);
                if (s.excaliburUntil != 0 && now % 10 == 0) {
                    p.getServerWorld().spawnParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1, p.getZ(),
                            3, 0.4, 0.6, 0.4, 0.01);
                }
            }
            if (now % 20 == 0) p.sendMessage(statusText(p, s, now), true);
        }

        SUNK.removeIf(sk -> {
            LivingEntity t = sk.target();
            if (t.isRemoved() || !t.isAlive()) return true;
            if (now >= sk.endTick()) {
                t.requestTeleport(sk.x(), sk.y(), sk.z());
                t.fallDistance = 0;
                return true;
            }
            t.requestTeleport(sk.x(), sk.y() - sk.depth(), sk.z());
            t.setVelocity(Vec3d.ZERO);
            t.velocityModified = true;
            if (now % 10 == 0 && t.getWorld() instanceof ServerWorld sw) {
                sw.spawnParticles(STUNNED, sk.x(), sk.y() + t.getHeight() + 0.4, sk.z(), 1, 0, 0, 0, 0);
            }
            return false;
        });

        TELE.removeIf(tp -> {
            if (now < tp.atTick()) return false;
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(tp.who());
            if (p != null) {
                p.removeStatusEffect(StatusEffects.INVISIBILITY);
                p.requestTeleport(tp.dest().x, tp.dest().y, tp.dest().z);
                p.fallDistance = 0;
                earthBurst(p.getServerWorld(), tp.dest().x, tp.dest().y, tp.dest().z);
                p.getServerWorld().spawnParticles(DUST_MEDIUM, tp.dest().x, tp.dest().y + 0.5, tp.dest().z,
                        12, 0.4, 0.4, 0.4, 0.02);
            }
            return true;
        });

        CHARGES.removeIf(ch -> {
            ServerPlayerEntity p = server.getPlayerManager().getPlayer(ch.who());
            if (p == null || now >= ch.endTick()) return true;
            p.setVelocity(ch.dir().x * 1.9, p.getVelocity().y, ch.dir().z * 1.9);
            p.velocityModified = true;
            ServerWorld w = p.getServerWorld();
            for (LivingEntity t : w.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(1.0),
                    x -> x != p && x.isAlive())) {
                if (!ch.hit().add(t.getUuid())) continue;
                t.damage(w.getDamageSources().playerAttack(p), ch.damage());
                t.setVelocity(ch.dir().x * 1.5, 0.4, ch.dir().z * 1.5);
                t.velocityModified = true;
            }
            w.spawnParticles(BREATH, p.getX(), p.getY() + 0.5, p.getZ(), 3, 0.3, 0.3, 0.3, 0.02);
            return false;
        });
    }

    private static Text statusText(ServerPlayerEntity p, State s, int now) {
        StringBuilder sb = new StringBuilder("§6Terrak");
        if (s != null) {
            if (s.power > 0) sb.append(" §7| §fPotenciación ").append(s.power);
            if (s.excaliburUntil != 0) sb.append(" §7| §eExcalibur ").append((s.excaliburUntil - now) / 20).append("s");
            if (s.speedUntil != 0) sb.append(" §7| §bVelocidad ").append((s.speedUntil - now) / 20).append("s");
        }
        return Text.literal(sb.toString());
    }

    // ---------- atributos ----------

    private static void applyStats(ServerPlayerEntity p) {
        State s = st(p);
        double dmg = switch (s.power) { case 1 -> 4.0; case 2 -> 8.0; case 3 -> 18.0; default -> 0.0; };
        double slow = switch (s.power) { case 1 -> 0.2; case 2 -> 0.4; case 3 -> 0.95; default -> 0.0; };
        boolean boost = s.speedUntil != 0 && (s.power == 1 || s.power == 2);
        double excal = s.excaliburUntil != 0 ? 8.0 : 0.0;
        setMod(p, EntityAttributes.GENERIC_ATTACK_DAMAGE, ID_POWER_DMG, dmg, EntityAttributeModifier.Operation.ADD_VALUE);
        setMod(p, EntityAttributes.GENERIC_ATTACK_DAMAGE, ID_EXCALIBUR, excal, EntityAttributeModifier.Operation.ADD_VALUE);
        setMod(p, EntityAttributes.GENERIC_MOVEMENT_SPEED, ID_POWER_SLOW, -slow, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        // la Potencia de velocidad cancela exactamente la lentitud de la Potenciación
        setMod(p, EntityAttributes.GENERIC_MOVEMENT_SPEED, ID_SPEED_BOOST,
                boost ? (1.0 / (1.0 - slow) - 1.0) : 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    }

    private static void setMod(ServerPlayerEntity p, RegistryEntry<EntityAttribute> attr, Identifier id,
                               double value, EntityAttributeModifier.Operation op) {
        EntityAttributeInstance inst = p.getAttributeInstance(attr);
        if (inst == null) return;
        inst.removeModifier(id);
        if (value != 0.0) inst.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
    }

    // ---------- habilidades ----------

    public static boolean run(TerrakAbility a, ServerPlayerEntity p) {
        return switch (a) {
            case HAND -> hand(p);
            case TRANSLATE -> translate(p);
            case POWER -> power(p);
            case EXCALIBUR -> excalibur(p);
            case SPEED -> speed(p);
            case SHOCKWAVE -> shockwave(p);
            case CHARGE -> charge(p);
            case VENGEANCE -> vengeance(p);
        };
    }

    private static boolean isEnemy(ServerPlayerEntity p, LivingEntity x) {
        if (x == p || !x.isAlive()) return false;
        if (x instanceof PlayerEntity o) return !o.isSpectator();
        return x instanceof Monster;
    }

    private static void earthBurst(ServerWorld w, double x, double y, double z) {
        BlockState ground = w.getBlockState(BlockPos.ofFloored(x, y - 0.5, z));
        if (ground.isAir()) ground = Blocks.DIRT.getDefaultState();
        w.spawnParticles(new BlockStateParticleEffect(ParticleTypes.BLOCK, ground), x, y + 0.2, z, 50, 0.5, 0.3, 0.5, 0.1);
    }

    // 1. Mano subterránea
    private static boolean hand(ServerPlayerEntity p) {
        ServerWorld w = p.getServerWorld();
        List<LivingEntity> c = w.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(25), x -> isEnemy(p, x));
        if (c.isEmpty()) {
            p.sendMessage(Text.literal("No hay enemigos cerca"), true);
            return false;
        }
        LivingEntity t = c.get(p.getRandom().nextInt(c.size()));

        BlockPos below = t.getBlockPos().down();
        int depth = 0;
        while (depth < 2 && w.getBlockState(below.down(depth)).isSolidBlock(w, below.down(depth))) depth++;

        earthBurst(w, t.getX(), t.getY(), t.getZ());
        w.spawnParticles(DUST_SMALL, t.getX(), t.getY() + 0.5, t.getZ(), 15, 0.5, 0.5, 0.5, 0.02);
        w.playSound(null, t.getX(), t.getY(), t.getZ(), SoundEvents.BLOCK_GRAVEL_BREAK, SoundCategory.PLAYERS, 1.5f, 0.6f);
        t.damage(w.getDamageSources().playerAttack(p), 6f);
        t.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 60, 6, false, false, false));
        SUNK.add(new Sunk(t, t.getX(), t.getY(), t.getZ(), depth, p.getServer().getTicks() + 60));

        // roba una o varias piezas de la armadura que lleva puesta el enemigo
        EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        List<EquipmentSlot> worn = new ArrayList<>();
        for (EquipmentSlot sl : slots) {
            if (!t.getEquippedStack(sl).isEmpty()) worn.add(sl);
        }
        int taken = 0;
        if (!worn.isEmpty()) {
            java.util.Collections.shuffle(worn);
            int n = 1 + p.getRandom().nextInt(worn.size());
            for (int k = 0; k < n; k++) {
                EquipmentSlot sl = worn.get(k);
                ItemStack piece = t.getEquippedStack(sl).copy();
                t.equipStack(sl, ItemStack.EMPTY);
                p.getInventory().offerOrDrop(piece);
                taken++;
            }
        }
        p.sendMessage(Text.literal("§6Mano subterránea: §f" + t.getName().getString()
                + (taken > 0 ? " §7(robaste " + taken + " pieza(s) de armadura)" : " §7(sin armadura)")), true);
        return true;
    }

    // 2. Traslado: miras un bloque lejano (hasta 50) y reapareces ahí
    private static boolean translate(ServerPlayerEntity p) {
        HitResult hit = p.raycast(50.0, 1.0f, false);
        if (hit.getType() != HitResult.Type.BLOCK) {
            p.sendMessage(Text.literal("Mira un bloque para trasladarte"), true);
            return false;
        }
        BlockHitResult bh = (BlockHitResult) hit;
        ServerWorld w = p.getServerWorld();
        BlockPos dp = bh.getBlockPos().offset(bh.getSide());
        if (!w.getBlockState(dp).getCollisionShape(w, dp).isEmpty()
                || !w.getBlockState(dp.up()).getCollisionShape(w, dp.up()).isEmpty()) {
            p.sendMessage(Text.literal("No hay espacio ahí"), true);
            return false;
        }
        Vec3d dest = Vec3d.ofBottomCenter(dp);
        earthBurst(w, p.getX(), p.getY(), p.getZ());
        w.spawnParticles(DUST_MEDIUM, p.getX(), p.getY() + 0.5, p.getZ(), 12, 0.4, 0.4, 0.4, 0.02);
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.BLOCK_GRAVEL_BREAK, SoundCategory.PLAYERS, 1.2f, 0.8f);
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.INVISIBILITY, 20, 0, false, false, false));
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.RESISTANCE, 20, 4, false, false, false));
        p.addStatusEffect(new StatusEffectInstance(StatusEffects.SLOWNESS, 20, 6, false, false, false));
        TELE.add(new Tele(p.getUuid(), dest, p.getServer().getTicks() + 15));
        return true;
    }

    // 3. Potenciación: cada uso sube un nivel (1, 2, 3) y luego se apaga
    private static boolean power(ServerPlayerEntity p) {
        State s = st(p);
        TerrakData d = p.getAttachedOrCreate(DATA);
        int next = (s.power + 1) % 4;
        boolean blocked = false;
        if (next == 3) {
            if (d.level3Used()) {
                blocked = true;
                p.sendMessage(Text.literal("§cEl nivel 3 solo se puede usar una vez por vida"), true);
                next = 0;
            } else {
                p.setAttached(DATA, d.withLevel3Used(true));
            }
        }
        s.power = next;
        applyStats(p);
        p.getServerWorld().spawnParticles(DUST_MEDIUM, p.getX(), p.getY() + 1, p.getZ(), 10, 0.5, 0.6, 0.5, 0.02);
        p.getServerWorld().playSound(null, p.getX(), p.getY(), p.getZ(),
                SoundEvents.ENTITY_IRON_GOLEM_REPAIR, SoundCategory.PLAYERS, 1f, 0.7f);
        if (!blocked) {
            p.sendMessage(Text.literal(s.power == 0 ? "§7Potenciación desactivada"
                    : "§6Potenciación nivel " + s.power), true);
        }
        return true;
    }

    // 4. Excalibur: +8 de daño durante 30 s
    private static boolean excalibur(ServerPlayerEntity p) {
        State s = st(p);
        s.excaliburUntil = p.getServer().getTicks() + 600;
        applyStats(p);
        p.getServerWorld().spawnParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1, p.getZ(), 30, 0.5, 0.8, 0.5, 0.05);
        p.getServerWorld().playSound(null, p.getX(), p.getY(), p.getZ(),
                SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 1f, 0.8f);
        p.sendMessage(Text.literal("§e¡Excalibur activa (30 s)!"), true);
        return true;
    }

    // 5. Potencia de velocidad
    private static boolean speed(ServerPlayerEntity p) {
        State s = st(p);
        int now = p.getServer().getTicks();
        if (s.power == 0) {
            p.sendMessage(Text.literal("Primero usa la Potenciación"), true);
            return false;
        }
        if (s.power == 3) {
            // nivel 3: se queda sin comida, recibe hambre y cancela la Potenciación 3
            p.getHungerManager().setFoodLevel(0);
            p.getHungerManager().setSaturationLevel(0f);
            int dur = 200 + p.getRandom().nextInt(600);
            p.addStatusEffect(new StatusEffectInstance(StatusEffects.HUNGER, dur, 1));
            s.power = 0;
            s.speedUntil = 0;
            applyStats(p);
            p.sendMessage(Text.literal("§cPotenciación 3 cancelada: sin comida y con hambre"), true);
            return true;
        }
        int cost = s.power == 1 ? 6 : 10;
        if (p.getHungerManager().getFoodLevel() < cost) {
            p.sendMessage(Text.literal("Necesitas más comida (" + cost + " puntos)"), true);
            return false;
        }
        p.getHungerManager().setFoodLevel(p.getHungerManager().getFoodLevel() - cost);
        s.speedUntil = now + 400;
        applyStats(p);
        p.getServerWorld().spawnParticles(BREATH, p.getX(), p.getY() + 0.5, p.getZ(), 6, 0.4, 0.3, 0.4, 0.03);
        p.sendMessage(Text.literal("§bPotencia de velocidad nivel " + s.power + " (20 s)"), true);
        return true;
    }

    // 7. Onda de choque (necesita Excalibur activa)
    private static boolean shockwave(ServerPlayerEntity p) {
        State s = st(p);
        if (s.excaliburUntil == 0) {
            p.sendMessage(Text.literal("Necesitas Excalibur activa"), true);
            return false;
        }
        ServerWorld w = p.getServerWorld();
        Vec3d look = p.getRotationVec(1f);
        Vec3d flat = new Vec3d(look.x, 0, look.z).normalize();
        float dmg = 6f + (float) p.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        for (LivingEntity t : w.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(14),
                x -> x != p && x.isAlive())) {
            Vec3d d = new Vec3d(t.getX() - p.getX(), 0, t.getZ() - p.getZ());
            if (d.lengthSquared() > 14 * 14) continue;
            if (d.lengthSquared() > 1.0E-4 && d.normalize().dotProduct(flat) < 0.5) continue; // cono de ~60°
            t.damage(w.getDamageSources().playerAttack(p), dmg);
            t.setVelocity(flat.x * 3.0, 0.5, flat.z * 3.0);
            t.velocityModified = true;
        }
        for (int i = 1; i <= 14; i++) {
            w.spawnParticles(BREATH, p.getX() + flat.x * i, p.getY() + 1, p.getZ() + flat.z * i, 2, 0.3, 0.3, 0.3, 0.02);
        }
        w.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, 1f, 1.4f);
        return true;
    }

    // 8. Embestida en línea recta
    private static boolean charge(ServerPlayerEntity p) {
        Vec3d look = p.getRotationVec(1f);
        Vec3d dir = new Vec3d(look.x, 0, look.z).normalize();
        float dmg = 4f + (float) p.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE);
        CHARGES.add(new Charge(p.getUuid(), dir, p.getServer().getTicks() + 10, dmg, new HashSet<>()));
        p.getServerWorld().playSound(null, p.getX(), p.getY(), p.getZ(),
                SoundEvents.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS, 1f, 0.7f);
        return true;
    }

    // 6. Venganza adaptativa: pasiva (25%); este ítem muestra a quién te has adaptado
    private static boolean vengeance(ServerPlayerEntity p) {
        List<String> im = p.getAttachedOrCreate(DATA).immune();
        if (im.isEmpty()) {
            p.sendMessage(Text.literal("§7Aún no te adaptas a nadie"), true);
        } else {
            List<String> names = new ArrayList<>();
            for (String s : im) names.add(s.substring(s.indexOf('|') + 1));
            p.sendMessage(Text.literal("§6Adaptado (25%) a: §f" + String.join(", ", names)), true);
        }
        return true;
    }

    private static String keyOf(Entity e) {
        if (e == null) return null;
        if (e instanceof PlayerEntity pl) return "player:" + pl.getUuid();
        return "mob:" + Registries.ENTITY_TYPE.getId(e.getType());
    }
}
