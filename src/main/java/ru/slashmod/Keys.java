package ru.slashmod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

public class Keys {
    private static final KeyMapping[] KEYS = {
            key("slash", GLFW.GLFW_KEY_R),
            key("cross", GLFW.GLFW_KEY_G),
            key("dash", GLFW.GLFW_KEY_V),
            key("arrow", GLFW.GLFW_KEY_B),
            key("mini", GLFW.GLFW_KEY_C),
            key("web", GLFW.GLFW_KEY_Z)
    };

    private static KeyMapping key(String name, int code) {
        return new KeyMapping("key.slashmod." + name, InputConstants.Type.KEYSYM, code, "key.categories.slashmod");
    }

    @Mod.EventBusSubscriber(modid = SlashMod.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static class Register {
        @SubscribeEvent
        public static void register(RegisterKeyMappingsEvent event) {
            for (KeyMapping k : KEYS) event.register(k);
        }
    }

    @Mod.EventBusSubscriber(modid = SlashMod.ID, value = Dist.CLIENT)
    public static class Press {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END || Minecraft.getInstance().player == null) return;
            for (int i = 0; i < KEYS.length; i++)
                while (KEYS[i].consumeClick()) Net.sendUse(i == 5 ? 6 : i);   // 5 занято выпуском стрелы
        }

        /** ПКМ, пока стрела натянута, выпускает её. */
        @SubscribeEvent
        public static void click(InputEvent.InteractionKeyMappingTriggered event) {
            if (!event.isUseItem() || !Effects.charging()) return;
            event.setCanceled(true);
            event.setSwingHand(false);
            Net.sendUse(5);
        }
    }
}
