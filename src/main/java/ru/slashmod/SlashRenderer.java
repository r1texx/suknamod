package ru.slashmod;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = SlashMod.ID, value = Dist.CLIENT)
public class SlashRenderer {
    private static final int LIFE = 70;   // сколько тиков висит разрез

    private static final class Active {
        Net.Slash slash; int age; long seed = new Random().nextLong();
    }

    private static final List<Active> ACTIVE = new ArrayList<>();

    public static void add(Net.Slash slash) {
        Active a = new Active();
        a.slash = slash;
        ACTIVE.add(a);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (Minecraft.getInstance().level == null) { ACTIVE.clear(); return; }
        if (!Minecraft.getInstance().isPaused()) ACTIVE.removeIf(a -> ++a.age >= LIFE);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ACTIVE.isEmpty()) return;
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f m = pose.last().pose();

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        for (Active a : ACTIVE) {
            float t = a.age + event.getPartialTick();
            float grow = Math.min(1, t / 3F);                          // быстро прочерчивается
            float fade = Math.max(0, Math.min(1, (LIFE - t) / 20F));   // плавно гаснет
            Vec3 half = a.slash.dir().scale(a.slash.half());
            Vec3 from = a.slash.center().subtract(half);
            Vec3 to = from.add(half.scale(2 * grow));

            ribbon(buf, m, cam, from, to, 1.8, 255, 0, 20, (int) (60 * fade));    // свечение
            ribbon(buf, m, cam, from, to, 0.9, 220, 0, 25, (int) (200 * fade));   // красный
            ribbon(buf, m, cam, from, to, 0.38, 10, 0, 0, (int) (255 * fade));    // чёрная сердцевина
            ribbon(buf, m, cam, from, to, 0.06, 255, 120, 130, (int) (255 * fade));

            Random r = new Random(a.seed);                              // осколки вдоль разреза
            for (int i = 0; i < 40; i++) {
                double s = r.nextDouble() * grow;
                Vec3 off = new Vec3(r.nextDouble() - 0.5, r.nextDouble() - 0.5, r.nextDouble() - 0.5).scale(2.5);
                Vec3 p = from.add(half.scale(2 * s)).add(off);
                Vec3 q = p.add(a.slash.dir().scale(0.6 + r.nextDouble() * 2));
                ribbon(buf, m, cam, p, q, 0.08, 200, 0, 20, (int) (220 * fade));
            }
        }

        Tesselator.getInstance().end();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        pose.popPose();
    }

    /** Заострённая на концах лента, всегда повёрнутая к камере. */
    private static void ribbon(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 from, Vec3 to,
                               double width, int red, int green, int blue, int alpha) {
        int parts = 16;
        Vec3 axis = to.subtract(from);
        for (int i = 0; i < parts; i++) {
            Vec3 a = from.add(axis.scale((double) i / parts));
            Vec3 b = from.add(axis.scale((double) (i + 1) / parts));
            Vec3 sa = side(axis, a, cam, width * Math.sin(Math.PI * i / parts));
            Vec3 sb = side(axis, b, cam, width * Math.sin(Math.PI * (i + 1) / parts));
            vertex(buf, m, a.add(sa), red, green, blue, alpha);
            vertex(buf, m, b.add(sb), red, green, blue, alpha);
            vertex(buf, m, b.subtract(sb), red, green, blue, alpha);
            vertex(buf, m, a.subtract(sa), red, green, blue, alpha);
        }
    }

    private static Vec3 side(Vec3 axis, Vec3 point, Vec3 cam, double width) {
        return axis.cross(cam.subtract(point)).normalize().scale(width / 2);
    }

    private static void vertex(BufferBuilder buf, Matrix4f m, Vec3 v, int r, int g, int b, int a) {
        buf.vertex(m, (float) v.x, (float) v.y, (float) v.z).color(r, g, b, a).endVertex();
    }
}
