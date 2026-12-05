package dev.herebynamed.client;

import dev.herebynamed.platform.PlatformHelper;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class MissingMapModScreen extends Screen {
    private final String requirementLine;
    private final String englishLine;

    public MissingMapModScreen(boolean ignoredLegacyFlag) {
        super(Component.literal("此地名曰 (Hereby Named) — 缺少地图模组"));
        this.requirementLine = "当前环境需安装 Xaero's World Map 或 Diorama 之一";
        this.englishLine = "Missing required map mod: " + String.join(" or ", MapDependencyGate.requiredMapModNames(true));
    }

    public static void enforce(net.minecraft.client.Minecraft client, boolean fabric1211) {
        if (client.isRunning() && !(client.screen instanceof MissingMapModScreen)) {
            client.setScreen(new MissingMapModScreen(fabric1211));
        }
    }

    @Override
    protected void init() {
        int buttonWidth = 200;
        int buttonY = Math.min(height - 36, height / 2 + 34);
        addRenderableWidget(Button.builder(Component.literal("退出游戏 / Quit Game"), b -> {
            if (minecraft != null) minecraft.stop();
        }).bounds(width / 2 - buttonWidth / 2, buttonY, buttonWidth, 20).build());
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void onClose() {
        // Blocking gate: refuse entry to the main menu until a supported map mod is installed.
    }

    @Override
    public void render(GuiGraphics context, int mouseX, int mouseY, float delta) {
        PlatformHelper.get().renderBackground(this, context, mouseX, mouseY, delta);
        super.render(context, mouseX, mouseY, delta);
        int centerY = height / 2 - 42;
        context.drawCenteredString(font, title, width / 2, centerY, 0xff5555);
        context.drawCenteredString(font, "未检测到受支持的地图模组，无法进入主菜单。", width / 2, centerY + 20, 0xffffff);
        context.drawCenteredString(font, requirementLine, width / 2, centerY + 36, 0xdddddd);
        context.drawCenteredString(font, englishLine, width / 2, centerY + 52, 0xaaaaaa);
    }
}
