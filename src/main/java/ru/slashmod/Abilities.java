package ru.slashmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.*;

@Mod.EventBusSubscriber(modid = SlashMod.ID)
public class Abilities {
    // Настройки: уменьшай, если лагает
    private static final int BLOCKS_PER_TICK = 1500;
    private static final float SLASH_HALF = 32;      // половина длины разреза
    private static final int SLASH_DEPTH = 12;       // насколько глубоко режет
    private static final float DAMAGE = 30;
    private static final float MINI_DAMAGE = 8;
    private static final float ARROW_POWER = 9;      // TNT = 4
    private static final int CHARGE = 14;            // замах перед разрезом, тики
    public static final int SWEEP = 12;              // за сколько тиков разрез проходит всю длину

    private record Cell(BlockPos pos, double s) {}
    private static final class Slash {
        ServerPlayer owner; ServerLevel level;
        Vec3 origin, dir, inward, normal;
        int age, next; List<Cell> cells;
    }
    private static final class Arrow {
        ServerPlayer owner; ServerLevel level; Vec3 pos, step; int life = 60;
    }

    private static final List<Slash> SLASHES = new ArrayList<>();
    private static final List<Arrow> ARROWS = new ArrayList<>();
    private static final Map<UUID, Long> CHARGING = new HashMap<>();
    private static final Map<String, Long> COOLDOWN = new HashMap<>();
    private static final Map<UUID, Long> NO_FALL = new HashMap<>();

    /** 0 разрез, 1 крест, 2 рывок, 3 стрела, 4 мелкий разрез, 5 выпустить стрелу. */
    public static void use(ServerPlayer p, int ability) {
        if (ability < 0 || ability > 5) return;
        if (ability == 5) { release(p); return; }
        long now = p.serverLevel().getGameTime();
        String key = p.getUUID() + ":" + ability;
        if (now < COOLDOWN.getOrDefault(key, 0L)) return;
        int[] delay = {20, 40, 12, 60, 5};
        COOLDOWN.put(key, now + delay[ability]);

        switch (ability) {
            case 0 -> slash(p, p.getRandom().nextBoolean() ? 40 : -40, 0);
            case 1 -> { slash(p, 45, 0); slash(p, -45, 9); }
            case 2 -> dash(p, now);
            case 3 -> {
                CHARGING.put(p.getUUID(), now + 300);
                Net.send(p, new Net.Fx(Net.CHARGE, p.getId(), Vec3.ZERO, Vec3.ZERO, 0, 0));
                sound(p, SoundEvents.FIRECHARGE_USE, 0.6F);
            }
            case 4 -> mini(p);
        }
    }

    private static void slash(ServerPlayer p, double degrees, int extraDelay) {
        ServerLevel level = p.serverLevel();
        Vec3 look = p.getLookAngle();
        Vec3 eye = p.getEyePosition();
        double yaw = Math.toRadians(p.getYRot());
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(look).normalize();
        double a = Math.toRadians(degrees);
        Vec3 dir = right.scale(Math.cos(a)).add(up.scale(Math.sin(a)));

        // разрез ложится на ту поверхность, куда смотришь: на стену или на землю
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(64)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        Slash s = new Slash();
        s.owner = p;
        s.level = level;
        if (hit.getType() == HitResult.Type.MISS) {
            s.origin = eye.add(look.scale(20));
            s.inward = look;
            s.normal = look.scale(-1);
            s.dir = dir;
        } else {
            s.normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            s.inward = s.normal.scale(-1);
            s.origin = hit.getLocation();
            Vec3 flat = dir.subtract(s.normal.scale(dir.dot(s.normal)));
            s.dir = flat.lengthSqr() < 0.01 ? right : flat.normalize();
        }
        s.age = -extraDelay;
        SLASHES.add(s);
        Net.send(p, new Net.Fx(Net.SLASH, p.getId(), s.origin.add(s.normal.scale(0.4)), s.dir,
                SLASH_HALF, CHARGE + extraDelay));
        p.swing(InteractionHand.MAIN_HAND, true);
        sound(p, SoundEvents.BEACON_POWER_SELECT, 1.8F);
    }

    /** Замах закончился: считаем, какие блоки попадают под разрез, и бьём мобов. */
    private static void prepare(Slash s) {
        Vec3 side = s.inward.cross(s.dir).normalize();
        Map<BlockPos, Double> found = new HashMap<>();
        for (double t = -SLASH_HALF; t <= SLASH_HALF; t += 0.6)
            for (double f = -5; f <= SLASH_DEPTH; f += 0.6) {
                // сверху широко, в глубину сужается, как настоящий порез
                double width = f < SLASH_DEPTH / 2.0 ? 1.0 : 0.3;
                for (double n = -width; n <= width; n += 0.6) {
                    BlockPos pos = BlockPos.containing(s.origin.add(s.dir.scale(t)).add(s.inward.scale(f)).add(side.scale(n)));
                    if (s.level.isLoaded(pos) && !s.level.getBlockState(pos).isAir()) found.putIfAbsent(pos, t);
                }
            }
        s.cells = new ArrayList<>(found.size());
        found.forEach((pos, t) -> s.cells.add(new Cell(pos, t)));
        s.cells.sort(Comparator.comparingDouble(Cell::s));

        AABB area = new AABB(s.origin, s.origin).inflate(SLASH_HALF + 4);
        for (LivingEntity e : s.level.getEntitiesOfClass(LivingEntity.class, area, m -> m != s.owner && m.isAlive())) {
            Vec3 rel = e.getBoundingBox().getCenter().subtract(s.origin);
            double f = rel.dot(s.inward);
            if (f > -6 && f < SLASH_DEPTH && Math.abs(rel.dot(s.dir)) < SLASH_HALF && Math.abs(rel.dot(side)) < 3)
                e.hurt(s.owner.damageSources().playerAttack(s.owner), DAMAGE);
        }
        sound(s.owner, SoundEvents.PLAYER_ATTACK_SWEEP, 0.5F);
        sound(s.owner, SoundEvents.TRIDENT_RIPTIDE_3, 1.4F);
    }

    /** Ломает блоки вслед за фронтом разреза. Возвращает true, когда всё сделано. */
    private static boolean advance(Slash s, int[] budget) {
        if (++s.age < CHARGE) return false;
        if (s.cells == null) prepare(s);
        double front = -SLASH_HALF + 2 * SLASH_HALF * Math.min(1.0, (s.age - CHARGE + 1) / (double) SWEEP);
        while (s.next < s.cells.size() && s.cells.get(s.next).s() <= front && budget[0] > 0) {
            BlockPos pos = s.cells.get(s.next++).pos();
            budget[0]--;
            if (!s.level.isLoaded(pos)) continue;
            BlockState state = s.level.getBlockState(pos);
            // не трогаем бедрок и блоки с содержимым (сундуки, печи)
            if (state.isAir() || state.getDestroySpeed(s.level, pos) < 0 || state.hasBlockEntity()) continue;
            s.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            if (s.next % 30 == 0 && !state.getFluidState().isSource()) {
                particles(s.level, new BlockParticleOption(ParticleTypes.BLOCK, state), Vec3.atCenterOf(pos), 12, 0.8);
                particles(s.level, ParticleTypes.LARGE_SMOKE, Vec3.atCenterOf(pos), 1, 0.5);
            }
        }
        return s.next >= s.cells.size() && s.age >= CHARGE + SWEEP;
    }

    /** Обычный мелкий разрез по тому, на кого смотришь. */
    private static void mini(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(32)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 end = hit.getType() == HitResult.Type.MISS ? eye.add(look.scale(32)) : hit.getLocation();

        LivingEntity target = null;
        double best = Double.MAX_VALUE;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, new AABB(eye, end).inflate(2),
                m -> m != p && m.isAlive())) {
            if (e.getBoundingBox().inflate(0.8).clip(eye, end).isPresent() && e.distanceToSqr(p) < best) {
                best = e.distanceToSqr(p);
                target = e;
            }
        }
        if (target != null) {
            end = target.getBoundingBox().getCenter();
            target.invulnerableTime = 0;
            target.hurt(p.damageSources().playerAttack(p), MINI_DAMAGE);
        } else if (hit.getType() != HitResult.Type.MISS) {
            // небольшая царапина на блоках
            for (int i = -1; i <= 1; i++) {
                BlockPos pos = BlockPos.containing(end.add(look.scale(0.1)).add(0, i, 0));
                BlockState state = level.getBlockState(pos);
                if (!state.isAir() && state.getDestroySpeed(level, pos) >= 0 && !state.hasBlockEntity())
                    level.destroyBlock(pos, false);
            }
        }
        Net.send(p, new Net.Fx(Net.MINI, p.getId(), eye.add(look).add(0, -0.4, 0), end, 0, 0));
        p.swing(InteractionHand.MAIN_HAND, true);
        sound(p, SoundEvents.PLAYER_ATTACK_SWEEP, 1.6F);
    }

    private static void dash(ServerPlayer p, long now) {
        Vec3 look = p.getLookAngle();
        p.setDeltaMovement(look.scale(2.6).add(0, 0.2, 0));
        p.hurtMarked = true;
        p.resetFallDistance();
        NO_FALL.put(p.getUUID(), now + 200);
        Vec3 from = p.position().add(0, 1, 0);
        Net.send(p, new Net.Fx(Net.DASH, p.getId(), from, from.add(look.scale(12)), 0, 0));
        sound(p, SoundEvents.ENDER_DRAGON_FLAP, 1.6F);
    }

    private static void release(ServerPlayer p) {
        Long until = CHARGING.remove(p.getUUID());
        if (until == null) return;
        Arrow a = new Arrow();
        a.owner = p;
        a.level = p.serverLevel();
        a.pos = p.getEyePosition().add(p.getLookAngle());
        a.step = p.getLookAngle().scale(1.8);
        ARROWS.add(a);
        Net.send(p, new Net.Fx(Net.FLY, p.getId(), a.pos, a.step, 0, a.life));
        p.swing(InteractionHand.MAIN_HAND, true);
        sound(p, SoundEvents.BLAZE_SHOOT, 0.5F);
    }

    /** Возвращает true, когда стрела закончила полёт. */
    private static boolean fly(Arrow a) {
        Vec3 next = a.pos.add(a.step);
        boolean gone = !a.level.isLoaded(BlockPos.containing(next));
        HitResult hit = gone ? null : a.level.clip(new ClipContext(a.pos, next,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, a.owner));
        Vec3 end = gone || hit.getType() == HitResult.Type.MISS ? next : hit.getLocation();
        boolean mob = !gone && !a.level.getEntitiesOfClass(LivingEntity.class, new AABB(a.pos, end).inflate(0.5),
                e -> e != a.owner && e.isAlive()).isEmpty();
        a.pos = end;
        if (gone || mob || hit.getType() != HitResult.Type.MISS || --a.life <= 0) {
            if (!gone) {
                a.level.explode(a.owner, end.x, end.y, end.z, ARROW_POWER, true, Level.ExplosionInteraction.TNT);
                particles(a.level, ParticleTypes.LARGE_SMOKE, end, 80, 3);
                particles(a.level, ParticleTypes.LAVA, end, 40, 3);
            }
            Net.send(a.owner, new Net.Fx(Net.BOOM, a.owner.getId(), end, Vec3.ZERO, ARROW_POWER, 0));
            return true;
        }
        return false;
    }

    private static void particles(ServerLevel level, ParticleOptions type, Vec3 at, int count, double spread) {
        for (ServerPlayer viewer : level.players())
            level.sendParticles(viewer, type, true, at.x, at.y, at.z, count, spread, spread, spread, 0.02);
    }

    private static void sound(ServerPlayer p, SoundEvent s, float pitch) {
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), s, SoundSource.PLAYERS, 1.5F, pitch);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        int[] budget = {BLOCKS_PER_TICK};
        SLASHES.removeIf(s -> advance(s, budget));
        ARROWS.removeIf(Abilities::fly);
        CHARGING.entrySet().removeIf(e -> {
            ServerPlayer p = event.getServer().getPlayerList().getPlayer(e.getKey());
            if (p == null) return true;
            if (p.isAlive() && p.serverLevel().getGameTime() < e.getValue()) return false;
            Net.send(p, new Net.Fx(Net.STOP, p.getId(), Vec3.ZERO, Vec3.ZERO, 0, 0));
            return true;
        });
    }

    @SubscribeEvent
    public static void fall(LivingFallEvent event) {
        Long until = NO_FALL.remove(event.getEntity().getUUID());
        if (until != null && event.getEntity().level().getGameTime() < until) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        SLASHES.clear();
        ARROWS.clear();
        CHARGING.clear();
        COOLDOWN.clear();
        NO_FALL.clear();
    }
}
