package com.guirec;

import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;

/**
 * v1.0.46: recipe book open / closed. The recipe book panel shifts the whole inventory window to the right. Its state lives in the
 * player's recipe book settings and was never recorded, so after one missed toggle the replay showed the inventory with the book open
 * (red "cannot craft" recipes at the side) while the recorded clicks / cursor were made with it closed: the cursor sat in the wrong place.
 * Everything here is reflection: if the game's names differ, nothing happens (the old behaviour).
 */
public final class RecipeBookSync {
    private static Method mOpen, mSet;
    private static Object crafting;
    private static boolean probed;

    private RecipeBookSync() {}

    private static Object book(Minecraft mc) throws Exception {
        if (mc.player == null) return null;
        Object rb = mc.player.getClass().getMethod("getRecipeBook").invoke(mc.player);
        if (rb != null && !probed) {
            probed = true;
            for (Method m : rb.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("isOpen") && p.length == 1 && p[0].isEnum() && m.getReturnType() == boolean.class) mOpen = m;
                if (m.getName().equals("setOpen") && p.length == 2 && p[0].isEnum() && p[1] == boolean.class) mSet = m;
            }
            Method m = mOpen != null ? mOpen : mSet;
            if (m != null) for (Object c : m.getParameterTypes()[0].getEnumConstants()) if (((Enum<?>) c).name().equals("CRAFTING")) crafting = c;
        }
        return rb;
    }

    /** 1 = the crafting recipe book is open, 0 = closed, -1 = unknown. */
    public static int isOpen(Minecraft mc) {
        try {
            Object rb = book(mc);
            if (rb == null || mOpen == null || crafting == null) return -1;
            return (Boolean) mOpen.invoke(rb, crafting) ? 1 : 0;
        } catch (Throwable t) { return -1; }
    }

    public static void set(Minecraft mc, boolean open) {
        try {
            Object rb = book(mc);
            if (rb == null || mSet == null || crafting == null) return;
            if (mOpen != null && (Boolean) mOpen.invoke(rb, crafting) == open) return;
            mSet.invoke(rb, crafting, open);
        } catch (Throwable ignored) {}
    }
}
