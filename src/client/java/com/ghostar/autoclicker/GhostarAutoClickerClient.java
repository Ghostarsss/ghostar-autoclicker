package com.ghostar.autoclicker;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.components.inventory.SlotGroup;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

/**
 * Ghostar Auto Clicker：在容器界面（背包、箱子、商店/AH 等）里把鼠标指着
 * 一个格子，按 C 锁定这个格子并开始连点（左键）；再按一次 C 取消，
 * 关闭或切换界面也自动取消。Shift+C 循环切换连点速度
 * （每秒 10 / 20 / 5 次）。C 可在按键设置里重绑。
 *
 * <p>界面打开时原版不会把按键计入 KeyMapping 的点击队列，所以这里用
 * Fabric 的界面按键事件检测，再用 KeyMapping.matches 判断是不是绑定的键，
 * 这样重绑后依然有效。连点本身在客户端 tick 里按间隔发送容器点击。
 */
public class GhostarAutoClickerClient implements ClientModInitializer {

    public static KeyMapping toggleKey;

    /** 连点间隔（tick）：2 = 每秒 10 次，1 = 每秒 20 次，4 = 每秒 5 次。 */
    private static final int[] INTERVALS = {2, 1, 4};

    private int intervalIndex = 0;
    private boolean active = false;
    private Screen lockedScreen;
    private int lockedContainerId = -1;
    private int lockedSlot = -1;
    private int timer = 0;

    @Override
    public void onInitializeClient() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.ghostar-autoclicker.toggle",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_C,
                KeyMapping.Category.MISC));

        // 每个界面打开时挂上按键监听；只处理容器界面
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen) {
                ScreenKeyboardEvents.beforeKeyPress(screen).register(
                        (s, event) -> onKeyPress(client, s, event));
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void onKeyPress(Minecraft client, Screen screen, KeyEvent event) {
        if (event.repeat() || !toggleKey.matches(event)) {
            return;
        }
        if (client.player == null) {
            return;
        }
        // 正在搜索框/改名框里打字时不触发，C 就只是打字
        if (screen.getFocused() instanceof EditBox) {
            return;
        }
        if (event.hasShiftDown()) {
            intervalIndex = (intervalIndex + 1) % INTERVALS.length;
            client.player.sendOverlayMessage(Component.translatable(
                    "ghostar-autoclicker.speed", clicksPerSecond()));
            return;
        }
        if (active) {
            stop();
            client.player.sendOverlayMessage(Component.translatable(
                    "ghostar-autoclicker.stopped"));
            return;
        }
        SlotWidget hovered = hoveredSlot(client, screen);
        if (hovered == null) {
            client.player.sendOverlayMessage(Component.translatable(
                    "ghostar-autoclicker.no_slot"));
            return;
        }
        lockedScreen = screen;
        lockedContainerId = client.player.containerMenu.containerId;
        lockedSlot = hovered.slot().index;
        active = true;
        timer = INTERVALS[intervalIndex];
        ItemStack stack = hovered.slot().getItem();
        Component what = stack.isEmpty()
                ? Component.translatable("ghostar-autoclicker.slot", lockedSlot)
                : stack.getHoverName();
        client.player.sendOverlayMessage(Component.translatable(
                "ghostar-autoclicker.started", what, clicksPerSecond()));
        click(client);
    }

    private void tick(Minecraft client) {
        if (!active) {
            return;
        }
        // 退出界面、切换界面、容器换了或离开世界：一律取消
        if (client.player == null
                || client.gui.screen() != lockedScreen
                || client.player.containerMenu.containerId != lockedContainerId
                || lockedSlot < 0
                || lockedSlot >= client.player.containerMenu.slots.size()) {
            stop();
            return;
        }
        if (--timer <= 0) {
            timer = INTERVALS[intervalIndex];
            click(client);
        }
    }

    private void click(Minecraft client) {
        client.gameMode.handleContainerInput(
                lockedContainerId, lockedSlot, 0, ContainerInput.PICKUP, client.player);
    }

    private void stop() {
        active = false;
        lockedScreen = null;
        lockedContainerId = -1;
        lockedSlot = -1;
    }

    private int clicksPerSecond() {
        return 20 / INTERVALS[intervalIndex];
    }

    /** 鼠标当前指着的格子；格子控件嵌在 SlotGroup 里，递归找。 */
    private SlotWidget hoveredSlot(Minecraft client, Screen screen) {
        double mouseX = client.mouseHandler.getScaledXPos(client.getWindow());
        double mouseY = client.mouseHandler.getScaledYPos(client.getWindow());
        return findHovered(screen.children(), mouseX, mouseY);
    }

    private SlotWidget findHovered(List<? extends GuiEventListener> children,
                                   double mouseX, double mouseY) {
        for (GuiEventListener child : children) {
            if (child instanceof SlotGroup group) {
                SlotWidget hovered = group.getHoveredSlot();
                if (hovered != null) {
                    return hovered;
                }
            } else if (child instanceof SlotWidget slot) {
                if (slot.isMouseOver(mouseX, mouseY)) {
                    return slot;
                }
            } else if (child instanceof net.minecraft.client.gui.components.events.ContainerEventHandler container) {
                SlotWidget hovered = findHovered(container.children(), mouseX, mouseY);
                if (hovered != null) {
                    return hovered;
                }
            }
        }
        return null;
    }
}
