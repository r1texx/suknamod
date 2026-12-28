package ru.slashmod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

public class Net {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(SlashMod.ID, "main"), () -> "1", "1"::equals, "1"::equals);

    /** Клиент -> сервер: какая способность нажата. */
    public record Use(int ability) {
        static void encode(Use m, FriendlyByteBuf b) { b.writeByte(m.ability); }
        static Use decode(FriendlyByteBuf b) { return new Use(b.readByte()); }
        static void handle(Use m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() -> {
                ServerPlayer p = ctx.get().getSender();
                if (p != null && p.isAlive() && !p.isSpectator()) Abilities.use(p, m.ability);
            });
            ctx.get().setPacketHandled(true);
        }
    }

    /** Сервер -> клиент: нарисовать разрез. */
    public record Slash(Vec3 center, Vec3 dir, float half) {
        static void encode(Slash m, FriendlyByteBuf b) {
            b.writeDouble(m.center.x); b.writeDouble(m.center.y); b.writeDouble(m.center.z);
            b.writeDouble(m.dir.x); b.writeDouble(m.dir.y); b.writeDouble(m.dir.z);
            b.writeFloat(m.half);
        }
        static Slash decode(FriendlyByteBuf b) {
            return new Slash(new Vec3(b.readDouble(), b.readDouble(), b.readDouble()),
                    new Vec3(b.readDouble(), b.readDouble(), b.readDouble()), b.readFloat());
        }
        static void handle(Slash m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() ->
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> SlashRenderer.add(m)));
            ctx.get().setPacketHandled(true);
        }
    }

    public static void register() {
        CHANNEL.registerMessage(0, Use.class, Use::encode, Use::decode, Use::handle);
        CHANNEL.registerMessage(1, Slash.class, Slash::encode, Slash::decode, Slash::handle);
    }

    public static void sendUse(int ability) {
        CHANNEL.sendToServer(new Use(ability));
    }

    public static void sendSlash(ServerPlayer p, Slash s) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), s);
    }
}
