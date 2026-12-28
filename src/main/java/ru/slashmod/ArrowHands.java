package ru.slashmod;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Обе руки натягивают стрелу. Всё в координатах экрана: x вправо, y вверх, -z вперёд. */
@Mod.EventBusSubscriber(modid = SlashMod.ID, value = Dist.CLIENT)
public class ArrowHands {

    @SubscribeEvent
    public static void hands(RenderHandEvent event) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.isInvisible()) return;
        float partial = event.getPartialTick();
        float draw = Effects.chargeAge(p.getId(), partial);
        float shot = draw < 0 ? Effects.releaseAge(p.getId(), partial) : -1;
        if (draw < 0 && shot < 0) return;
        event.setCanceled(true);
        if (event.getHand() != InteractionHand.MAIN_HAND) return;

        // натяжение: правая рука отходит назад, после выстрела дёргается ещё дальше
        double pull = draw >= 0 ? smooth(Math.min(1, draw / 20.0)) : 1;
        double kick = shot >= 0 ? Math.sin(Math.min(1, shot / 8.0) * Math.PI) : 0;
        double shake = draw > 20 ? Math.sin(draw * 2.7) * 0.004 : 0;
        Vec3 left = new Vec3(-0.22 - 0.08 * kick, -0.30 + shake, -1.25 - 0.18 * kick);
        Vec3 right = new Vec3(0.05 + 0.45 * pull + 0.2 * kick, -0.33 - shake, -1.15 + 0.4 * pull + 0.15 * kick);

        PoseStack pose = event.getPoseStack();
        PlayerRenderer renderer = (PlayerRenderer) Minecraft.getInstance().getEntityRenderDispatcher()
                .<net.minecraft.client.player.AbstractClientPlayer>getRenderer(p);
        arm(event, pose, renderer, p, left, new Vector3f(0.45F, 0.35F, -0.82F), false);
        arm(event, pose, renderer, p, right, new Vector3f(-0.35F, 0.4F, -0.85F), true);
        if (event.getMultiBufferSource() instanceof MultiBufferSource.BufferSource source) source.endBatch();

        if (draw >= 0) arrow(pose.last().pose(), left, right, draw);
    }

    private static double smooth(double x) {
        return x * x * (3 - 2 * x);
    }

    private static void arm(RenderHandEvent event, PoseStack pose, PlayerRenderer renderer, LocalPlayer p,
                            Vec3 hand, Vector3f along, boolean isRight) {
        pose.pushPose();
        pose.translate(hand.x, hand.y, hand.z);
        pose.mulPose(new Quaternionf().rotationTo(new Vector3f(0, 1, 0), along.normalize()));
        pose.translate(isRight ? 0.375 : -0.375, -0.72, 0);       // конец руки попадает в точку hand
        if (isRight) renderer.renderRightHand(pose, event.getMultiBufferSource(), event.getPackedLight(), p);
        else renderer.renderLeftHand(pose, event.getMultiBufferSource(), event.getPackedLight(), p);
        pose.popPose();
    }

    private static void arrow(Matrix4f m, Vec3 left, Vec3 right, float t) {
        RenderSystem.enableBlend();
        RenderSystem.blendFunc(GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        Vec3 eye = Vec3.ZERO;
        Vec3 middle = left.add(right).scale(0.5);
        if (t < 12) {                                             // пламя закручивается между ладонями
            for (int s = 0; s < 4; s++) {
                Vec3 prev = null;
                for (int i = 0; i <= 14; i++) {
                    double k = i / 14.0, a = t * 0.8 + s * Math.PI / 2 + k * 4;
                    double r = 0.28 * k * (1 - t / 16.0);
                    Vec3 q = middle.add(Math.cos(a) * r, Math.sin(a) * r, 0);
                    if (prev != null)
                        Effects.ribbon(buf, m, eye, prev, q, 0.035, 0.05, 255, (int) (200 - 150 * k), 0, 230);
                    prev = q;
                }
            }
        }
        if (t > 6) {
            double grow = Math.min(1, (t - 6) / 12.0);
            Vec3 dir = left.subtract(right).normalize();
            Vec3 tip = left.add(dir.scale(0.28));
            double length = (tip.distanceTo(right)) * grow;
            FireArrow.draw(buf, m, eye, tip, dir, length, 0.3, t, 5L);
        }
        Tesselator.getInstance().end();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableBlend();
    }

    /** От третьего лица персонаж встаёт в позу натянутого лука. */
    @SubscribeEvent
    public static void pose(RenderPlayerEvent.Pre event) {
        if (Effects.chargeAge(event.getEntity().getId(), 0) < 0) return;
        event.getRenderer().getModel().rightArmPose = HumanoidModel.ArmPose.BOW_AND_ARROW;
        event.getRenderer().getModel().leftArmPose = HumanoidModel.ArmPose.BOW_AND_ARROW;
    }
}
