package ru.slashmod;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = SlashMod.ID, value = Dist.CLIENT)
public class Effects {
    private static final ResourceLocation ARROW = new ResourceLocation(SlashMod.ID, "textures/arrow.png");
    private static final ResourceLocation BOOM = new ResourceLocation(SlashMod.ID, "textures/boom.png");

    private static final class Active {
        Net.Fx fx; int age, life; long seed = new Random().nextLong();
    }

    private static final List<Active> ACTIVE = new ArrayList<>();

    public static void add(Net.Fx fx) {
        if (fx.type() == Net.FLY || fx.type() == Net.STOP)
            ACTIVE.removeIf(a -> a.fx.type() == Net.CHARGE && a.fx.entity() == fx.entity());
        if (fx.type() == Net.BOOM) {
            for (Active a : ACTIVE)
                if (a.fx.type() == Net.FLY && a.fx.entity() == fx.entity()) { a.age = a.life; break; }
        }
        if (fx.type() == Net.STOP) return;
        Active a = new Active();
        a.fx = fx;
        a.life = switch (fx.type()) {
            case Net.SLASH -> fx.delay() + (int) (Abilities.RANGE / Abilities.SPEED) + 10;
            case Net.MINI -> 12;
            case Net.DASH -> 9;
            case Net.CHARGE -> 300;
            case Net.FLY -> fx.delay();
            default -> 22;
        };
        ACTIVE.add(a);
    }

    public static boolean charging() {
        Entity me = Minecraft.getInstance().player;
        return me != null && ACTIVE.stream().anyMatch(a -> a.fx.type() == Net.CHARGE && a.fx.entity() == me.getId());
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (Minecraft.getInstance().level == null) { ACTIVE.clear(); return; }
        if (!Minecraft.getInstance().isPaused()) ACTIVE.removeIf(a -> ++a.age >= a.life);
    }

    // ---------- экран: затемнение и красная вспышка ----------

    @SubscribeEvent
    public static void overlay(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        GuiGraphics g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        for (Active a : ACTIVE) {
            if (a.fx.type() != Net.SLASH || a.fx.entity() != mc.player.getId()) continue;
            float t = a.age + event.getPartialTick() - a.fx.delay();
            if (t > -5 && t < 0) {
                g.fill(0, 0, w, h, argb((int) (110 * (t + 5) / 5), 10, 0, 8));
            } else if (t >= 0 && t < 5) {
                int alpha = (int) (170 * (1 - t / 5));
                g.fill(0, 0, w, h, argb(alpha, 190, 0, 10));
                g.pose().pushPose();
                g.pose().translate(w / 2F, h / 2F, 0);
                g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees((a.seed & 1) == 0 ? 35 : -35));
                g.fill(-w, -9, w, 9, argb(alpha + 60, 0, 0, 0));
                g.fill(-w, -2, w, 1, argb(alpha + 70, 255, 235, 235));
                g.pose().popPose();
            }
        }
        if (charging())
            g.drawCenteredString(mc.font, "ПКМ — выпустить стрелу", w / 2, h - 60, 0xFFFFB347);
    }

    private static int argb(int a, int r, int g, int b) {
        return Math.min(255, Math.max(0, a)) << 24 | r << 16 | g << 8 | b;
    }

    // ---------- мир ----------

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ACTIVE.isEmpty()) return;
        Vec3 cam = event.getCamera().getPosition();
        float partial = event.getPartialTick();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f m = pose.last().pose();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);

        // 1) цветные фигуры
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (Active a : ACTIVE) {
            float t = a.age + partial;
            switch (a.fx.type()) {
                case Net.SLASH -> slash(buf, m, cam, a, t);
                case Net.MINI -> mini(buf, m, cam, a, t);
                case Net.DASH -> dash(buf, m, cam, a, t);
                default -> {}
            }
        }
        Tesselator.getInstance().end();

        // 2) текстуры: стрела светится, взрыв обычный
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.setShaderTexture(0, ARROW);
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (Active a : ACTIVE) {
            float t = a.age + partial;
            if (a.fx.type() == Net.FLY) {
                Vec3 pos = a.fx.a().add(a.fx.b().scale(t));
                arrow(buf, m, cam, pos, a.fx.b().normalize(), 7, 2.2, t);
            } else if (a.fx.type() == Net.CHARGE) {
                Entity e = entity(a);
                if (e == null) continue;
                Vec3 look = e.getViewVector(partial);
                double yaw = Math.toRadians(e.getViewYRot(partial));
                Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
                Vec3 up = right.cross(look).normalize();
                Vec3 eye = e.getEyePosition(partial);
                Vec3 tail = eye.add(look.scale(0.9)).add(right.scale(0.62)).add(up.scale(-0.46));
                Vec3 tip = eye.add(look.scale(2.7)).add(right.scale(0.28)).add(up.scale(-0.3));
                double grow = Math.min(1, 0.3 + t / 12);
                Vec3 axis = tip.subtract(tail);
                arrow(buf, m, cam, tail.add(axis.scale(grow)), axis.normalize(), axis.length() * grow, 0.42, t);
            }
        }
        Tesselator.getInstance().end();

        RenderSystem.setShaderTexture(0, BOOM);
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (Active a : ACTIVE)
            if (a.fx.type() == Net.BOOM) boom(buf, m, event, a, a.age + partial);
        Tesselator.getInstance().end();

        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        pose.popPose();
    }

    private static Entity entity(Active a) {
        return Minecraft.getInstance().level.getEntity(a.fx.entity());
    }

    /** Летящий разрез: дуга с чёрной серединой и красными кромками, за ней след. */
    private static void slash(BufferBuilder buf, Matrix4f m, Vec3 cam, Active a, float t) {
        float s = t - a.fx.delay();
        if (s < 0) return;
        double front = Math.min(Abilities.RANGE, 2 + Abilities.SPEED * s);
        float fade = Math.max(0, Math.min(1, (a.life - t) / 10F));
        Vec3 origin = a.fx.a(), look = a.fx.b(), dir = a.fx.c();
        double half = a.fx.size() * Math.min(1, 0.25 + s / 4);       // раскрывается на лету

        blade(buf, m, cam, origin, look, dir, front, half, 3.4, 255, 0, 25, (int) (60 * fade));
        blade(buf, m, cam, origin, look, dir, front, half, 2.0, 225, 0, 25, (int) (240 * fade));
        blade(buf, m, cam, origin, look, dir, front - 0.15, half, 1.0, 10, 0, 0, (int) (255 * fade));
        blade(buf, m, cam, origin, look, dir, front + 0.35, half, 0.18, 255, 190, 195, (int) (255 * fade));
        for (int i = 1; i <= 3; i++) {                               // остаточные следы
            double d = front - i * 1.8;
            if (d > 2) blade(buf, m, cam, origin, look, dir, d, half, 0.7, 150, 0, 15, (int) ((150 - 40 * i) * fade));
        }
        Random r = new Random(a.seed);
        for (int i = 0; i < 46; i++) {                               // штрихи, тянущиеся за разрезом
            double k = r.nextDouble() * 2 - 1;
            double len = 2 + r.nextDouble() * 9;
            Vec3 p = point(origin, look, dir, front, half, k).add(rand(r).scale(1.2));
            double length = Math.min(len, Math.max(0, front - 2));
            ribbon(buf, m, cam, p.subtract(look.scale(length)), p, 0.1, 0.6,
                    90 + r.nextInt(165), 0, 15, (int) (210 * fade));
        }
    }

    private static Vec3 point(Vec3 origin, Vec3 look, Vec3 dir, double front, double half, double k) {
        return origin.add(look.scale(front - 3 * k * k)).add(dir.scale(half * k));
    }

    private static void blade(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 origin, Vec3 look, Vec3 dir,
                              double front, double half, double width, int red, int green, int blue, int alpha) {
        int parts = 32;
        Vec3 prevA = null, prevB = null;
        for (int i = 0; i <= parts; i++) {
            double k = -1 + 2.0 * i / parts;
            Vec3 p = point(origin, look, dir, front, half, k);
            Vec3 next = point(origin, look, dir, front, half, k + 0.02);
            double w = width * Math.pow(Math.max(0, 1 - k * k), 0.6) / 2;
            Vec3 side = next.subtract(p).cross(cam.subtract(p)).normalize().scale(w);
            Vec3 qa = p.add(side), qb = p.subtract(side);
            if (prevA != null) {
                vertex(buf, m, prevA, red, green, blue, alpha);
                vertex(buf, m, qa, red, green, blue, alpha);
                vertex(buf, m, qb, red, green, blue, alpha);
                vertex(buf, m, prevB, red, green, blue, alpha);
            }
            prevA = qa;
            prevB = qb;
        }
    }

    private static void mini(BufferBuilder buf, Matrix4f m, Vec3 cam, Active a, float t) {
        Vec3 from = a.fx.a(), to = a.fx.b(), axis = to.subtract(from);
        float go = Math.min(1, t / 3F);
        float fade = Math.max(0, 1 - t / a.life);
        Vec3 tip = from.add(axis.scale(go));
        ribbon(buf, m, cam, from, tip, 0.16, 0.5, 255, 40, 60, (int) (220 * fade));
        Random r = new Random(a.seed);
        for (int i = 0; i < 3; i++) {                            // короткие порезы на цели
            if (t < 2 + i) break;
            Vec3 d = rand(r).normalize().scale(1.3);
            ribbon(buf, m, cam, to.subtract(d), to.add(d), 0.28, 0.6, 130, 0, 10, (int) (255 * fade));
            ribbon(buf, m, cam, to.subtract(d), to.add(d), 0.07, 0.6, 255, 230, 230, (int) (255 * fade));
        }
        for (int i = 1; i < 8; i++) {                            // белые звёздочки по пути
            Vec3 p = from.add(axis.scale(go * i / 8.0)).add(rand(r).scale(0.5));
            double size = 0.16 * fade;
            ribbon(buf, m, cam, p.add(0, -size, 0), p.add(0, size, 0), 0.05, 1, 255, 255, 255, 255);
            Vec3 across = new Vec3(0, 1, 0).cross(cam.subtract(p)).normalize().scale(size);
            ribbon(buf, m, cam, p.subtract(across), p.add(across), 0.05, 1, 255, 255, 255, 255);
        }
    }

    private static void dash(BufferBuilder buf, Matrix4f m, Vec3 cam, Active a, float t) {
        Vec3 from = a.fx.a(), axis = a.fx.b().subtract(from);
        float fade = Math.max(0, 1 - t / a.life);
        Random r = new Random(a.seed);
        for (int i = 0; i < 22; i++) {
            Vec3 off = rand(r).scale(1.6);
            double start = r.nextDouble() * 0.4;
            boolean light = i % 4 == 0;
            ribbon(buf, m, cam, from.add(off).add(axis.scale(start)), from.add(off).add(axis.scale(start + 0.6)),
                    0.09, 0.4, light ? 255 : 0, light ? 255 : 0, light ? 255 : 0, (int) (230 * fade));
        }
    }

    private static Vec3 rand(Random r) {
        return new Vec3(r.nextDouble() - 0.5, r.nextDouble() - 0.5, r.nextDouble() - 0.5);
    }

    /** Лента, повёрнутая к камере. sharp: чем меньше, тем длиннее ровная часть. */
    private static void ribbon(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 from, Vec3 to,
                               double width, double sharp, int red, int green, int blue, int alpha) {
        int parts = 24;
        Vec3 axis = to.subtract(from);
        for (int i = 0; i < parts; i++) {
            Vec3 a = from.add(axis.scale((double) i / parts));
            Vec3 b = from.add(axis.scale((double) (i + 1) / parts));
            double wa = width * Math.pow(Math.max(0, Math.sin(Math.PI * i / parts)), sharp);
            double wb = width * Math.pow(Math.max(0, Math.sin(Math.PI * (i + 1) / parts)), sharp);
            Vec3 sa = axis.cross(cam.subtract(a)).normalize().scale(wa / 2);
            Vec3 sb = axis.cross(cam.subtract(b)).normalize().scale(wb / 2);
            vertex(buf, m, a.add(sa), red, green, blue, alpha);
            vertex(buf, m, b.add(sb), red, green, blue, alpha);
            vertex(buf, m, b.subtract(sb), red, green, blue, alpha);
            vertex(buf, m, a.subtract(sa), red, green, blue, alpha);
        }
    }

    private static void vertex(BufferBuilder buf, Matrix4f m, Vec3 v, int r, int g, int b, int a) {
        buf.vertex(m, (float) v.x, (float) v.y, (float) v.z).color(r, g, b, a).endVertex();
    }

    /** Стрела из двух скрещенных плоскостей с анимированной текстурой; tip — остриё. */
    private static void arrow(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 tip, Vec3 dir,
                              double length, double width, float t) {
        float v0 = ((int) (t / 2) % 4) * 0.25F, v1 = v0 + 0.25F;
        Vec3 tail = tip.subtract(dir.scale(length));
        Vec3 s1 = dir.cross(cam.subtract(tip)).normalize().scale(width / 2);
        Vec3 s2 = dir.cross(s1).normalize().scale(width / 2);
        for (Vec3 s : new Vec3[]{s1, s2}) {
            texture(buf, m, tail.add(s), 0, v0, 255);
            texture(buf, m, tip.add(s), 1, v0, 255);
            texture(buf, m, tip.subtract(s), 1, v1, 255);
            texture(buf, m, tail.subtract(s), 0, v1, 255);
        }
    }

    private static void boom(BufferBuilder buf, Matrix4f m, RenderLevelStageEvent event, Active a, float t) {
        int frame = Math.min(7, (int) (t / a.life * 8));
        float u = (frame % 4) * 0.25F, v = (frame / 4) * 0.5F;
        double size = a.fx.size() * (0.8 + 0.5 * Math.min(1, t / 8));
        var left = event.getCamera().getLeftVector();
        var up = event.getCamera().getUpVector();
        Vec3 l = new Vec3(left.x(), left.y(), left.z()).scale(size);
        Vec3 h = new Vec3(up.x(), up.y(), up.z()).scale(size);
        Vec3 c = a.fx.a();
        texture(buf, m, c.add(l).add(h), u, v, 255);
        texture(buf, m, c.subtract(l).add(h), u + 0.25F, v, 255);
        texture(buf, m, c.subtract(l).subtract(h), u + 0.25F, v + 0.5F, 255);
        texture(buf, m, c.add(l).subtract(h), u, v + 0.5F, 255);
    }

    private static void texture(BufferBuilder buf, Matrix4f m, Vec3 p, float u, float v, int alpha) {
        buf.vertex(m, (float) p.x, (float) p.y, (float) p.z).uv(u, v).color(255, 255, 255, alpha).endVertex();
    }
}
