package ru.slashmod;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Форма паутины. Одинаково считается на сервере (что ломать) и на клиенте (что рисовать). */
public final class WebShape {
    private static final int SPOKES = 10;
    private static final double[] RINGS = {0.22, 0.45, 0.7, 0.95};

    public static List<Vec3[]> lines(Vec3 origin, Vec3 normal, double radius, long seed) {
        Random r = new Random(seed);
        Vec3 u = normal.cross(Math.abs(normal.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0)).normalize();
        Vec3 v = normal.cross(u).normalize();
        double[] angle = new double[SPOKES];
        for (int i = 0; i < SPOKES; i++)
            angle[i] = (i + 0.6 * (r.nextDouble() - 0.5)) * 2 * Math.PI / SPOKES;

        List<Vec3[]> out = new ArrayList<>();
        for (int i = 0; i < SPOKES; i++)
            out.add(new Vec3[]{origin, at(origin, u, v, angle[i], radius * (0.9 + 0.2 * r.nextDouble()))});
        for (double ring : RINGS)
            for (int i = 0; i < SPOKES; i++)
                out.add(new Vec3[]{at(origin, u, v, angle[i], radius * ring),
                        at(origin, u, v, angle[(i + 1) % SPOKES], radius * ring)});
        return out;
    }

    private static Vec3 at(Vec3 origin, Vec3 u, Vec3 v, double a, double r) {
        return origin.add(u.scale(Math.cos(a) * r)).add(v.scale(Math.sin(a) * r));
    }
}
