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
    private static final float SLASH_HALF = 14;      // половина длины летящего разреза
    private static final float DAMAGE = 30;
    private static final float MINI_DAMAGE = 8;
    private static final float ARROW_POWER = 9;      // TNT = 4
    private static final int CHARGE = 5;             // замах перед разрезом, тики
    public static final double SPEED = 3;            // блоков за тик
    public static final double RANGE = 72;           // дальность полёта

    private static final class Slash {
        ServerPlayer owner; ServerLevel level;
        Vec3 origin, look, dir, side;
        int age, delay; double done = 2;
        final Set<BlockPos> queued = new HashSet<>();
        final ArrayDeque<BlockPos> blocks = new ArrayDeque<>();
        final Set<UUID> hit = new HashSet<>();
    }
    private static final class Arrow {
        ServerPlayer owner; ServerLevel level; Vec3 pos, step; int life = 60;
    }

    private static final double WEB_RADIUS = 24;
    private static final int WEB_GROW = 14;          // за сколько тиков паутина расползается

    private record Cell(BlockPos pos, double r) {}
    private static final class Web {
        ServerLevel level; List<Cell> cells; int age, next;
    }
    private static final List<Web> WEBS = new ArrayList<>();
    private static final Set<UUID> AIR_DASH_USED = new HashSet<>();
    private static final List<Slash> SLASHES = new ArrayList<>();
    private static final List<Arrow> ARROWS = new ArrayList<>();
    private static final Map<UUID, Long> CHARGING = new HashMap<>();
    private static final Map<String, Long> COOLDOWN = new HashMap<>();
    private static final Map<UUID, Long> NO_FALL = new HashMap<>();

    /** 0 разрез, 1 крест, 2 рывок, 3 стрела, 4 мелкий разрез, 5 выпустить стрелу. */
    public static void use(ServerPlayer p, int ability) {
        if (ability < 0 || ability > 6) return;
        if (ability == 5) { release(p); return; }
        long now = p.serverLevel().getGameTime();
        String key = p.getUUID() + ":" + ability;
        if (now < COOLDOWN.getOrDefault(key, 0L)) return;
        int[] delay = {10, 30, 12, 60, 5, 0, 50};
        if (ability == 2 && AIR_DASH_USED.contains(p.getUUID())) return;   // в воздухе только один рывок
        COOLDOWN.put(key, now + delay[ability]);

        switch (ability) {
            case 0 -> slash(p, p.getRandom().nextBoolean() ? 40 : -40, 0);
            case 1 -> { slash(p, 45, 0); slash(p, -45, 5); }
            case 2 -> dash(p, now);
            case 3 -> {
                CHARGING.put(p.getUUID(), now + 300);
                Net.send(p, new Net.Fx(Net.CHARGE, p.getId(), Vec3.ZERO, Vec3.ZERO, 0, 0));
                sound(p, SoundEvents.FIRECHARGE_USE, 0.6F);
            }
            case 4 -> mini(p);
            case 6 -> web(p);
        }
    }

    /** Разрез вылетает из игрока и летит вперёд. */
    private static void slash(ServerPlayer p, double degrees, int extraDelay) {
        Vec3 look = p.getLookAngle();
        double yaw = Math.toRadians(p.getYRot());
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(look).normalize();
        double a = Math.toRadians(degrees);
        Slash s = new Slash();
        s.owner = p;
        s.level = p.serverLevel();
        s.origin = p.getEyePosition();
        s.look = look;
        s.dir = right.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
        s.side = look.cross(s.dir).normalize();
        s.delay = CHARGE + extraDelay;
        SLASHES.add(s);
        Net.send(p, new Net.Fx(Net.SLASH, p.getId(), s.origin, look, s.dir, SLASH_HALF, s.delay));
        p.swing(InteractionHand.MAIN_HAND, true);
        sound(p, SoundEvents.TRIDENT_RIPTIDE_3, 1.5F);
    }

    /** Двигает разрез вперёд и режет всё на пути. Возвращает true, когда всё сделано. */
    private static boolean advance(Slash s, int[] budget) {
        if (++s.age < s.delay) return false;
        if (s.age == s.delay) sound(s.owner, SoundEvents.PLAYER_ATTACK_SWEEP, 0.5F);
        double front = Math.min(RANGE, 2 + SPEED * (s.age - s.delay));
        if (front > s.done) {
            for (double d = s.done; d <= front; d += 0.6)
                for (double t = -SLASH_HALF; t <= SLASH_HALF; t += 0.6) {
                    // та же дуга, что и на экране: концы отстают от середины
                    double k = t / SLASH_HALF, back = d - 3 * k * k;
                    for (double w = -0.6; w <= 0.6; w += 0.6) {
                        BlockPos pos = BlockPos.containing(s.origin.add(s.look.scale(back))
                                .add(s.dir.scale(t)).add(s.side.scale(w)));
                        if (s.level.isLoaded(pos) && !s.level.getBlockState(pos).isAir() && s.queued.add(pos))
                            s.blocks.add(pos);
                    }
                }
            AABB area = new AABB(s.origin, s.origin.add(s.look.scale(front))).inflate(SLASH_HALF);
            for (LivingEntity e : s.level.getEntitiesOfClass(LivingEntity.class, area,
                    m -> m != s.owner && m.isAlive() && !s.hit.contains(m.getUUID()))) {
                Vec3 rel = e.getBoundingBox().getCenter().subtract(s.origin);
                double d = rel.dot(s.look);
                if (d > 0 && d <= front + 1 && Math.abs(rel.dot(s.dir)) < SLASH_HALF && Math.abs(rel.dot(s.side)) < 2) {
                    s.hit.add(e.getUUID());
                    e.hurt(s.owner.damageSources().playerAttack(s.owner), DAMAGE);
                }
            }
            s.done = front;
        }
        int count = 0;
        while (!s.blocks.isEmpty() && budget[0] > 0) {
            BlockPos pos = s.blocks.poll();
            budget[0]--;
            BlockState state = s.level.getBlockState(pos);
            // не трогаем бедрок и блоки с содержимым (сундуки, печи)
            if (state.isAir() || state.getDestroySpeed(s.level, pos) < 0 || state.hasBlockEntity()) continue;
            s.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            if (count++ % 30 == 0 && !state.getFluidState().isSource())
                particles(s.level, new BlockParticleOption(ParticleTypes.BLOCK, state), Vec3.atCenterOf(pos), 10, 0.8);
        }
        return front >= RANGE && s.blocks.isEmpty();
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
        // вверх рывок слабый, чтобы нельзя было улетать в небо
        p.setDeltaMovement(look.x * 2.6, Math.max(-2.0, Math.min(0.45, look.y * 1.2 + 0.2)), look.z * 2.6);
        AIR_DASH_USED.add(p.getUUID());
        p.hurtMarked = true;
        p.resetFallDistance();
        NO_FALL.put(p.getUUID(), now + 200);
        Vec3 from = p.position().add(0, 1, 0);
        Net.send(p, new Net.Fx(Net.DASH, p.getId(), from, from.add(look.scale(12)), 0, 0));
        sound(p, SoundEvents.ENDER_DRAGON_FLAP, 1.6F);
    }

    /** Паутина разрезов по поверхности, на которую смотришь. */
    private static void web(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(48)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        if (hit.getType() == HitResult.Type.MISS)          // смотришь в небо: паутина под ногами
            hit = level.clip(new ClipContext(eye, eye.add(0, -16, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        if (hit.getType() == HitResult.Type.MISS) return;

        Vec3 origin = hit.getLocation();
        Vec3 normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
        long seed = p.getRandom().nextLong();
        Map<BlockPos, Double> found = new HashMap<>();
        for (Vec3[] line : WebShape.lines(origin, normal, WEB_RADIUS, seed)) {
            double length = line[0].distanceTo(line[1]);
            for (double d = 0; d <= length; d += 0.5) {
                Vec3 at = line[0].lerp(line[1], d / Math.max(0.01, length));
                double r = at.distanceTo(origin);
                for (double depth = -5; depth <= 6; depth += 0.6) {
                    BlockPos pos = BlockPos.containing(at.subtract(normal.scale(depth)));
                    if (level.isLoaded(pos) && !level.getBlockState(pos).isAir()) found.putIfAbsent(pos, r);
                }
            }
        }
        Web w = new Web();
        w.level = level;
        w.cells = new ArrayList<>(found.size());
        found.forEach((pos, r) -> w.cells.add(new Cell(pos, r)));
        w.cells.sort(Comparator.comparingDouble(Cell::r));
        WEBS.add(w);

        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class,
                new AABB(origin, origin).inflate(WEB_RADIUS), m -> m != p && m.isAlive())) {
            Vec3 rel = e.getBoundingBox().getCenter().subtract(origin);
            if (rel.length() < WEB_RADIUS && Math.abs(rel.dot(normal)) < 5)
                e.hurt(p.damageSources().playerAttack(p), DAMAGE);
        }
        Net.send(p, new Net.Fx(Net.WEB, p.getId(), origin, normal, new Vec3(Double.longBitsToDouble(seed), 0, 0),
                (float) WEB_RADIUS, CHARGE));
        p.swing(InteractionHand.MAIN_HAND, true);
        level.playSound(null, origin.x, origin.y, origin.z, SoundEvents.TRIDENT_THUNDER, SoundSource.PLAYERS, 1.5F, 1.6F);
        sound(p, SoundEvents.PLAYER_ATTACK_SWEEP, 0.5F);
    }

    private static boolean spread(Web w, int[] budget) {
        if (++w.age < CHARGE) return false;
        double front = WEB_RADIUS * Math.min(1.0, (w.age - CHARGE + 1) / (double) WEB_GROW) + 1;
        int count = 0;
        while (w.next < w.cells.size() && w.cells.get(w.next).r() <= front && budget[0] > 0) {
            BlockPos pos = w.cells.get(w.next++).pos();
            budget[0]--;
            BlockState state = w.level.getBlockState(pos);
            if (state.isAir() || state.getDestroySpeed(w.level, pos) < 0 || state.hasBlockEntity()) continue;
            w.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            if (count++ % 30 == 0 && !state.getFluidState().isSource())
                particles(w.level, new BlockParticleOption(ParticleTypes.BLOCK, state), Vec3.atCenterOf(pos), 10, 0.8);
        }
        return w.next >= w.cells.size() && w.age >= CHARGE + WEB_GROW;
    }

    @SubscribeEvent
    public static void landed(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        Long until = NO_FALL.get(p.getUUID());
        // сразу после рывка сервер ещё считает, что игрок на земле, поэтому ждём полсекунды
        boolean fresh = until != null && until - p.level().getGameTime() > 190;
        if (!fresh && (p.onGround() || p.isInWater() || p.getAbilities().flying))
            AIR_DASH_USED.remove(p.getUUID());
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
        WEBS.removeIf(w -> spread(w, budget));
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
        WEBS.clear();
        AIR_DASH_USED.clear();
        ARROWS.clear();
        CHARGING.clear();
        COOLDOWN.clear();
        NO_FALL.clear();
    }
}
