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
            new ResourceLocation(SlashMod.ID, "main"), () -> "4", "4"::equals, "4"::equals);

    public static final int SLASH = 0, MINI = 1, DASH = 2, CHARGE = 3, FLY = 4, BOOM = 5, STOP = 6, WEB = 7;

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

    /** Сервер -> клиент: визуальный эффект. */
    public record Fx(int type, int entity, Vec3 a, Vec3 b, Vec3 c, float size, int delay) {
        public Fx(int type, int entity, Vec3 a, Vec3 b, float size, int delay) {
            this(type, entity, a, b, Vec3.ZERO, size, delay);
        }
        static void vec(FriendlyByteBuf buf, Vec3 v) {
            buf.writeDouble(v.x); buf.writeDouble(v.y); buf.writeDouble(v.z);
        }
        static Vec3 vec(FriendlyByteBuf buf) {
            return new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        }
        static void encode(Fx m, FriendlyByteBuf buf) {
            buf.writeByte(m.type); buf.writeInt(m.entity); vec(buf, m.a); vec(buf, m.b); vec(buf, m.c);
            buf.writeFloat(m.size); buf.writeInt(m.delay);
        }
        static Fx decode(FriendlyByteBuf buf) {
            return new Fx(buf.readByte(), buf.readInt(), vec(buf), vec(buf), vec(buf), buf.readFloat(), buf.readInt());
        }
        static void handle(Fx m, Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(() ->
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Effects.add(m)));
            ctx.get().setPacketHandled(true);
        }
    }

    public static void register() {
        CHANNEL.registerMessage(0, Use.class, Use::encode, Use::decode, Use::handle);
        CHANNEL.registerMessage(1, Fx.class, Fx::encode, Fx::decode, Fx::handle);
    }

    public static void sendUse(int ability) {
        CHANNEL.sendToServer(new Use(ability));
    }

    public static void send(ServerPlayer p, Fx fx) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), fx);
    }
}
