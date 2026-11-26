package com.nightshow.client;

import com.nightshow.HudPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Клиентская часть: рисует панель «Ночного сеанса» по данным от сервера. */
public class NightShowClient implements ClientModInitializer {
	private static HudPayload last;
	private static long lastAt;

	@Override
	public void onInitializeClient() {
		ClientPlayNetworking.registerGlobalReceiver(HudPayload.TYPE, (payload, context) -> {
			last = payload;
			lastAt = System.currentTimeMillis();
		});
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("nightshow", "panel"), NightShowClient::draw);
	}

	private static void draw(GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
		HudPayload h = last;
		if (h == null || System.currentTimeMillis() - lastAt > 3000) {
			return; // сеанс не идёт: панель прячется
		}
		Font font = Minecraft.getInstance().font;
		int x = 6, y = 6, w = Math.max(150, Math.max(font.width(h.title()), font.width(h.detail())) + 12), hgt = 38;
		g.fill(x, y, x + w, y + hgt, 0xAA000000);
		g.fill(x, y, x + 2, y + hgt, 0xFFE8B84A); // золотая полоска слева, как киноплёнка
		g.text(font, h.title(), x + 7, y + 5, 0xFFFFD866, true);
		g.text(font, h.detail(), x + 7, y + 16, 0xFFFFFFFF, true);
		float f = h.total() <= 0 ? 0f : Math.max(0f, Math.min(1f, (float) h.left() / h.total()));
		int bx = x + 7, bw = w - 14, by = y + 29;
		g.fill(bx, by, bx + bw, by + 4, 0xFF333333);
		int color = f > 0.5f ? 0xFF55CC55 : f > 0.2f ? 0xFFE8B84A : 0xFFDD4444;
		g.fill(bx, by, bx + (int) (bw * f), by + 4, color);
	}
}
