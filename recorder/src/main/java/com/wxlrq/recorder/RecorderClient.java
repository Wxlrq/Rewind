package com.wxlrq.recorder;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public final class RecorderClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        RecorderEngine.initialize();

        KeyBinding toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.recorder.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_H, "category.recorder"));
        KeyBinding replay = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.recorder.replay", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, "category.recorder"));

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> RecorderEngine.shutdown());

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggle.wasPressed()) RecorderEngine.toggleNormalRecording();
            while (replay.wasPressed()) RecorderEngine.saveInstantReplay();
        });
    }
}
