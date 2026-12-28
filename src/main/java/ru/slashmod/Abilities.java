package ru.slashmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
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
    private static final int BLOCKS_PER_TICK = 1200;
    private static final float SLASH_HALF = 24;      // половина длины разреза
    private static final int SLASH_DEPTH = 24;       // насколько глубоко режет
    private static final float DAMAGE = 30;
    private static final float ARROW_POWER = 7;      // TNT = 4

    private record Cut(ServerLevel level, BlockPos pos) {}
    private static final class Arrow {
        ServerPlayer owner; ServerLevel level; Vec3 pos, step; int life = 60;
    }

    private static final ArrayDeque<Cut> CUTS = new ArrayDeque<>();
    private static final List<Arrow> ARROWS = new ArrayList<>();
    private static final Map<String, Long> COOLDOWN = new HashMap<>();
    private static final Map<UUID, Long> NO_FALL = new HashMap<>();

    public static void use(ServerPlayer p, int ability) {
        if (ability < 0 || ability > 3) return;
        long now = p.serverLevel().getGameTime();
        String key = p.getUUID() + ":" + ability;
        if (now < COOLDOWN.getOrDefault(key, 0L)) return;
        int[] delay = {10, 30, 12, 60};
        COOLDOWN.put(key, now + delay[ability]);

        switch (ability) {
            case 0 -> slash(p, p.getRandom().nextBoolean() ? 45 : -45);
            case 1 -> { slash(p, 45); slash(p, -45); }
            case 2 -> dash(p, now);
            case 3 -> arrow(p);
        }
    }

    private static void slash(ServerPlayer p, double degrees) {
        ServerLevel level = p.serverLevel();
        Vec3 look = p.getLookAngle();
        double yaw = Math.toRadians(p.getYRot());
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(look).normalize();
        double a = Math.toRadians(degrees);
        Vec3 dir = right.scale(Math.cos(a)).add(up.scale(Math.sin(a)));
        Vec3 normal = look.cross(dir).normalize();
        Vec3 eye = p.getEyePosition();

        Set<BlockPos> found = new LinkedHashSet<>();
        for (double f = 4; f <= 4 + SLASH_DEPTH; f += 0.7)
            for (double s = -SLASH_HALF; s <= SLASH_HALF; s += 0.7)
                for (double n = -0.7; n <= 0.7; n += 0.7) {
                    BlockPos pos = BlockPos.containing(eye.add(look.scale(f)).add(dir.scale(s)).add(normal.scale(n)));
                    if (level.isLoaded(pos) && !level.getBlockState(pos).isAir()) found.add(pos);
                }
        for (BlockPos pos : found) CUTS.add(new Cut(level, pos));

        AABB area = new AABB(eye, eye).inflate(SLASH_HALF + SLASH_DEPTH);
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, area, e -> e != p && e.isAlive())) {
            Vec3 rel = e.getBoundingBox().getCenter().subtract(eye);
            double f = rel.dot(look);
            if (f > 0 && f < 4 + SLASH_DEPTH && Math.abs(rel.dot(dir)) < SLASH_HALF && Math.abs(rel.dot(normal)) < 2.5)
                e.hurt(p.damageSources().playerAttack(p), DAMAGE);
        }

        Net.sendSlash(p, new Net.Slash(eye.add(look.scale(10)), dir, SLASH_HALF));
        sound(p, SoundEvents.PLAYER_ATTACK_SWEEP, 0.5F);
        sound(p, SoundEvents.TRIDENT_THROW, 0.6F);
    }

    private static void dash(ServerPlayer p, long now) {
        Vec3 look = p.getLookAngle();
        p.setDeltaMovement(look.scale(2.6).add(0, 0.2, 0));
        p.hurtMarked = true;
        p.resetFallDistance();
        NO_FALL.put(p.getUUID(), now + 200);
        for (int i = 0; i < 16; i++) {
            Vec3 at = p.position().add(look.scale(i * 0.6)).add(0, 1, 0);
            particles(p.serverLevel(), ParticleTypes.SQUID_INK, at, 3, 0.25);
        }
        sound(p, SoundEvents.ENDER_DRAGON_FLAP, 1.6F);
    }

    private static void arrow(ServerPlayer p) {
        Arrow a = new Arrow();
        a.owner = p;
        a.level = p.serverLevel();
        a.pos = p.getEyePosition();
        a.step = p.getLookAngle().scale(2);
        ARROWS.add(a);
        sound(p, SoundEvents.BLAZE_SHOOT, 0.6F);
    }

    /** Возвращает true, когда стрела закончила полёт. */
    private static boolean fly(Arrow a) {
        Vec3 next = a.pos.add(a.step);
        if (!a.level.isLoaded(BlockPos.containing(next))) return true;
        HitResult hit = a.level.clip(new ClipContext(a.pos, next,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, a.owner));
        Vec3 end = hit.getType() == HitResult.Type.MISS ? next : hit.getLocation();
        boolean mob = !a.level.getEntitiesOfClass(LivingEntity.class, new AABB(a.pos, end).inflate(0.5),
                e -> e != a.owner && e.isAlive()).isEmpty();
        for (int i = 0; i < 4; i++) {
            Vec3 at = a.pos.lerp(end, i / 4.0);
            particles(a.level, ParticleTypes.FLAME, at, 8, 0.2);
            particles(a.level, ParticleTypes.LAVA, at, 1, 0.1);
        }
        a.pos = end;
        if (mob || hit.getType() != HitResult.Type.MISS || --a.life <= 0) {
            a.level.explode(a.owner, end.x, end.y, end.z, ARROW_POWER, true, Level.ExplosionInteraction.TNT);
            particles(a.level, ParticleTypes.EXPLOSION_EMITTER, end, 3, 2);
            particles(a.level, ParticleTypes.LARGE_SMOKE, end, 80, 3);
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
        for (int done = 0; done < BLOCKS_PER_TICK && !CUTS.isEmpty(); done++) {
            Cut cut = CUTS.poll();
            if (!cut.level.isLoaded(cut.pos)) continue;
            BlockState state = cut.level.getBlockState(cut.pos);
            // не трогаем бедрок и блоки с содержимым (сундуки, печи)
            if (state.isAir() || state.getDestroySpeed(cut.level, cut.pos) < 0 || state.hasBlockEntity()) continue;
            // без обновления соседей и без выпадения предметов: так меньше лагов
            cut.level.setBlock(cut.pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            if (done % 40 == 0) particles(cut.level, ParticleTypes.LARGE_SMOKE, Vec3.atCenterOf(cut.pos), 2, 0.5);
        }
        ARROWS.removeIf(Abilities::fly);
    }

    @SubscribeEvent
    public static void fall(LivingFallEvent event) {
        Long until = NO_FALL.remove(event.getEntity().getUUID());
        if (until != null && event.getEntity().level().getGameTime() < until) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void stop(ServerStoppingEvent event) {
        CUTS.clear();
        ARROWS.clear();
        COOLDOWN.clear();
        NO_FALL.clear();
    }
}
