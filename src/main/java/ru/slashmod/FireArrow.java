package ru.slashmod;

import com.mojang.blaze3d.vertex.BufferBuilder;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Random;

/** Огненное копьё-стрела: раскалённый стержень, гранёный наконечник, витые языки пламени. */
public final class FireArrow {

    public static void draw(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 tip, Vec3 dir,
                            double length, double width, float t, long seed) {
        Vec3 u = dir.cross(Math.abs(dir.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
        Vec3 v = dir.cross(u).normalize();
        Vec3 tail = tip.subtract(dir.scale(length));

        // стержень: жар слоями
        line(buf, m, cam, tail, tip, width * 0.55, 0.25, 255, 40, 0, 45);
        line(buf, m, cam, tail, tip, width * 0.22, 0.2, 255, 110, 0, 170);
        line(buf, m, cam, tail, tip, width * 0.09, 0.2, 255, 215, 90, 255);
        line(buf, m, cam, tail, tip.add(dir.scale(length * 0.04)), width * 0.035, 0.15, 255, 255, 235, 255);

        // наконечник: четыре грани, сходящиеся в остриё
        Vec3 point = tip.add(dir.scale(length * 0.16));
        for (Vec3 side : new Vec3[]{u, u.scale(-1), v, v.scale(-1)}) {
            Vec3 barb = tip.subtract(dir.scale(length * 0.13)).add(side.scale(width * 0.3));
            line(buf, m, cam, barb, point, width * 0.12, 0.7, 255, 140, 10, 230);
            line(buf, m, cam, barb, point, width * 0.035, 0.7, 255, 245, 200, 255);
        }

        // три витых языка пламени вокруг стержня
        for (int strand = 0; strand < 3; strand++) {
            Vec3 prev = null;
            for (int i = 0; i <= 28; i++) {
                double k = i / 28.0;                      // 0 у наконечника, 1 у хвоста
                double a = k * 11 - t * 0.9 + strand * 2.094;
                double r = width * (0.07 + 0.22 * k);
                Vec3 p = tip.subtract(dir.scale(length * k)).add(u.scale(Math.cos(a) * r)).add(v.scale(Math.sin(a) * r));
                if (prev != null)
                    line(buf, m, cam, prev, p, width * 0.09 * (1 - 0.6 * k), 0.05,
                            255, (int) (170 * (1 - k)) + 30, 0, (int) (210 * (1 - 0.5 * k)));
                prev = p;
            }
        }

        // рваные языки, срывающиеся назад, и искры
        Random r = new Random(seed + (int) (t * 1.5F));
        for (int i = 0; i < 26; i++) {
            double k = r.nextDouble();
            Vec3 out = u.scale(r.nextDouble() - 0.5).add(v.scale(r.nextDouble() - 0.5)).normalize();
            Vec3 from = tip.subtract(dir.scale(length * k));
            Vec3 to = from.subtract(dir.scale(length * (0.12 + 0.2 * r.nextDouble())))
                    .add(out.scale(width * (0.15 + 0.3 * r.nextDouble())));
            line(buf, m, cam, from, to, width * 0.1, 0.8, 255, 60 + r.nextInt(120), 0, 170);
        }
        for (int i = 0; i < 14; i++) {
            Vec3 p = tail.add(dir.scale(length * r.nextDouble()))
                    .add(u.scale((r.nextDouble() - 0.5) * width)).add(v.scale((r.nextDouble() - 0.5) * width));
            line(buf, m, cam, p, p.subtract(dir.scale(width * 0.12)), width * 0.035, 1, 255, 220, 120, 255);
        }
    }

    /** Шлейф и кольца жара за летящей стрелой. */
    public static void trail(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 pos, Vec3 dir,
                             double length, float t, long seed) {
        if (length < 1) return;
        Vec3 u = dir.cross(Math.abs(dir.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
        Vec3 v = dir.cross(u).normalize();
        line(buf, m, cam, pos.subtract(dir.scale(length)), pos, 0.9, 0.8, 255, 70, 0, 90);
        for (int ring = 0; ring < 3; ring++) {
            double back = 2 + ring * 3.5;
            if (back > length) break;
            Vec3 c = pos.subtract(dir.scale(back));
            double r = 0.6 + ring * 0.35;
            for (int i = 0; i < 20; i++) {
                double a = i * Math.PI / 10, b = (i + 1) * Math.PI / 10;
                line(buf, m, cam, c.add(u.scale(Math.cos(a) * r)).add(v.scale(Math.sin(a) * r)),
                        c.add(u.scale(Math.cos(b) * r)).add(v.scale(Math.sin(b) * r)),
                        0.09, 0.05, 255, 130, 20, 150 - ring * 40);
            }
        }
    }

    private static void line(BufferBuilder buf, Matrix4f m, Vec3 cam, Vec3 a, Vec3 b,
                             double width, double sharp, int r, int g, int bl, int alpha) {
        Effects.ribbon(buf, m, cam, a, b, width, sharp, r, g, bl, alpha);
    }
}
