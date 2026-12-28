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
    private static final int HOLD = 90;   // сколько тиков разрез висит после прохода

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
            case Net.SLASH -> fx.delay() + Abilities.SWEEP + HOLD;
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

    // ---------- экран: затемнение перед разрезом и красная вспышка ----------

    @SubscribeEvent
    public static void overlay(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        GuiGraphics g = event.getGuiGraphics();
        int w = g.guiWidth(), h = g.guiHeight();
        for (Active a : ACTIVE) {
            if (a.fx.type() != Net.SLASH || a.fx.entity() != mc.player.getId()) continue;
            float t = a.age + event.getPartialTick() - a.fx.delay();
            if (t > -12 && t < 0) {
                g.fill(0, 0, w, h, argb((int) (110 * (t + 12) / 12), 10, 0, 8));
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
                case Net.SLASH -> slash(buf, m, cam, a, t, partial);
                case Net.MINI -> mini(buf, m, cam, a, t);
                case Net.DASH -> dash(buf, m, cam, a, t);
                case Net.CHARGE -> {
                    Entity e = entity(a);
                    if (e != null) circle(buf, m, e.getPosition(partial).add(0, 0.05, 0), 2.2, t, 220);
                }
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
                Vec3 right = look.cross(new Vec3(0, 1, 0)).normalize();
                Vec3 tip = e.getEyePosition(partial).add(look.scale(2.4)).add(0, -0.55, 0).add(right.scale(-0.4));
                float grow = Math.min(1, t / 20F);
                arrow(buf, m, cam, tip, look.scale(0.6).subtract(right.scale(0.8)).normalize(),
                        2.6 * grow, 0.8 * grow, t);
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

    private static void slash(BufferBuilder buf, Matrix4f m, Vec3 cam, Active a, float t, float partial) {
        float s = t - a.fx.delay();
        if (s < 0) {                                           // замах: круг под ногами и искра в руке
            Entity e = entity(a);
            if (e == null || s < -20) return;
            circle(buf, m, e.getPosition(partial).add(0, 0.05, 0), 2.0, t, 230);
            Vec3 hand = e.getEyePosition(partial).add(e.getViewVector(partial).scale(1.2)).add(0, -0.3, 0);
            Random r = new Random(a.seed + (int) t);
            for (int i = 0; i < 9; i++)
                ribbon(buf, m, cam, hand, hand.add(rand(r).scale(1.2)), 0.05, 0.4, 255, 40, 60, 255);
            return;
        }
        float grow = Math.min(1, s / Abilities.SWEEP);
        float left = a.life - t;
        float fade = Math.max(0, Math.min(1, left / 15F));
        boolean white = left < 30;                              // перед исчезновением белеет
        Vec3 dir = a.fx.b();
        Vec3 from = a.fx.a().subtract(dir.scale(a.fx.size()));
        Vec3 head = from.add(dir.scale(2 * a.fx.size() * grow));
        Vec3 across = dir.cross(cam.subtract(a.fx.a())).normalize();

        if (white) {
            ribbon(buf, m, cam, from, head, 0.7, 0.35, 255, 255, 255, (int) (220 * fade));
        } else {
            ribbon(buf, m, cam, from, head, 2.6, 0.5, 255, 0, 25, (int) (55 * fade));      // свечение
            ribbon(buf, m, cam, from, head, 1.25, 0.35, 120, 0, 8, (int) (235 * fade));    // тёмно-красное тело
            ribbon(buf, m, cam, from, head, 0.5, 0.35, 8, 0, 0, (int) (255 * fade));       // чёрная сердцевина
            for (int side = -1; side <= 1; side += 2) {                                    // яркие кромки
                Vec3 off = across.scale(side * 0.55);
                ribbon(buf, m, cam, from.add(off), head.add(off), 0.14, 0.3, 255, 35, 55, (int) (255 * fade));
            }
        }
        Random r = new Random(a.seed);                          // рваные края и осколки
        for (int i = 0; i < 90; i++) {
            double k = r.nextDouble();
            Vec3 off = across.scale((r.nextDouble() - 0.5) * 2.4).add(rand(r).scale(0.4));
            double len = 0.5 + r.nextDouble() * 3;
            double drift = r.nextDouble() < 0.3 ? s * 0.03 : 0;  // часть осколков разлетается
            if (k > grow) continue;
            Vec3 p = from.add(dir.scale(2 * a.fx.size() * k)).add(off.scale(1 + drift));
            int red = white ? 255 : 90 + r.nextInt(165);
            ribbon(buf, m, cam, p, p.add(dir.scale(len)).add(off.scale(0.15)), 0.12, 0.5,
                    red, white ? 255 : 0, white ? 255 : 15, (int) (230 * fade));
        }
        if (grow < 1) {                                          // горящий кончик, пока разрез идёт
            for (int i = 0; i < 12; i++) {
                Vec3 v = rand(r).scale(3);
                ribbon(buf, m, cam, head, head.add(v), 0.18, 0.4, 255, 150, 160, 255);
            }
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
            double size = 0.3 * fade;
            ribbon(buf, m, cam, p.add(0, -size, 0), p.add(0, size, 0), 0.09, 1, 255, 255, 255, 255);
            Vec3 across = new Vec3(0, 1, 0).cross(cam.subtract(p)).normalize().scale(size);
            ribbon(buf, m, cam, p.subtract(across), p.add(across), 0.09, 1, 255, 255, 255, 255);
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

    /** Свой магический круг под ногами: два кольца, спицы и звезда. */
    private static void circle(BufferBuilder buf, Matrix4f m, Vec3 c, double radius, float t, int alpha) {
        double grow = Math.min(1, 0.3 + t / 10);
        double r = radius * grow, spin = t * 0.08;
        ring(buf, m, c, r, 0.14, alpha);
        ring(buf, m, c, r * 0.72, 0.07, alpha);
        for (int i = 0; i < 12; i++) {
            double a = spin + i * Math.PI / 6;
            line(buf, m, ringPoint(c, r * 0.72, a), ringPoint(c, r, a), 0.07, alpha);
        }
        for (int i = 0; i < 6; i++) {
            double a = -spin + i * Math.PI / 3;
            line(buf, m, ringPoint(c, r * 0.72, a), ringPoint(c, r * 0.72, a + 2 * Math.PI / 3), 0.05, alpha);
        }
    }

    private static Vec3 ringPoint(Vec3 c, double r, double a) {
        return c.add(Math.cos(a) * r, 0, Math.sin(a) * r);
    }

    private static void ring(BufferBuilder buf, Matrix4f m, Vec3 c, double r, double width, int alpha) {
        for (int i = 0; i < 40; i++)
            line(buf, m, ringPoint(c, r, i * Math.PI / 20), ringPoint(c, r, (i + 1) * Math.PI / 20), width, alpha);
    }

    private static void line(BufferBuilder buf, Matrix4f m, Vec3 a, Vec3 b, double width, int alpha) {
        Vec3 side = b.subtract(a).cross(new Vec3(0, 1, 0)).normalize().scale(width / 2);
        vertex(buf, m, a.add(side), 255, 20, 50, alpha);
        vertex(buf, m, b.add(side), 255, 20, 50, alpha);
        vertex(buf, m, b.subtract(side), 255, 20, 50, alpha);
        vertex(buf, m, a.subtract(side), 255, 20, 50, alpha);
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
