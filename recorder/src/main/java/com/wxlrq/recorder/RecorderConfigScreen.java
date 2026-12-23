package com.wxlrq.recorder;

import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

public final class RecorderConfigScreen extends Screen {
    private final Screen parent;
    private int fps;
    private int quality;

    public RecorderConfigScreen(Screen parent) {
        super(Text.literal("Recorder Settings"));
        this.parent = parent;
        this.fps = RecorderEngine.getFpsIndex();
        this.quality = RecorderEngine.getQualityIndex();
    }

    @Override
    protected void init() {
        int center = this.width / 2;
        int y = this.height / 2 - 48;

        addDrawableChild(ButtonWidget.builder(fpsLabel(), button -> {
            fps = (fps + 1) % RecorderEngine.FPS_OPTIONS.length;
            button.setMessage(fpsLabel());
        }).dimensions(center - 100, y, 200, 20).build());

        addDrawableChild(ButtonWidget.builder(qualityLabel(), button -> {
            quality = (quality + 1) % RecorderEngine.QUALITY_NAMES.length;
            button.setMessage(qualityLabel());
        }).dimensions(center - 100, y + 28, 200, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.literal("Save"), button -> {
            RecorderEngine.applyVideoSettings(fps, quality);
            if (this.client != null) this.client.setScreen(parent);
        }).dimensions(center - 100, y + 64, 98, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.literal("Cancel"), button -> {
            if (this.client != null) this.client.setScreen(parent);
        }).dimensions(center + 2, y + 64, 98, 20).build());
    }

    private Text fpsLabel() {
        return Text.literal("FPS: " + RecorderEngine.FPS_OPTIONS[fps]);
    }

    private Text qualityLabel() {
        return Text.literal("Quality: " + RecorderEngine.QUALITY_NAMES[quality]);
    }

    @Override
    public void close() {
        if (this.client != null) this.client.setScreen(parent);
    }
}
