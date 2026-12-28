package ru.slashmod;

import net.minecraftforge.fml.common.Mod;

@Mod(SlashMod.ID)
public class SlashMod {
    public static final String ID = "slashmod";

    public SlashMod() {
        Net.register();
    }
}
