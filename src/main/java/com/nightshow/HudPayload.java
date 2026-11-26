package com.nightshow;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Что показать в HUD у игрока: заголовок, подробности и полоска (осталось секунд из total). */
public record HudPayload(String title, String detail, int left, int total) implements CustomPacketPayload {
	public static final Type<HudPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(NightShow.MOD_ID, "hud"));
	public static final StreamCodec<RegistryFriendlyByteBuf, HudPayload> CODEC = StreamCodec.composite(
		ByteBufCodecs.STRING_UTF8, HudPayload::title,
		ByteBufCodecs.STRING_UTF8, HudPayload::detail,
		ByteBufCodecs.VAR_INT, HudPayload::left,
		ByteBufCodecs.VAR_INT, HudPayload::total,
		HudPayload::new);

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
