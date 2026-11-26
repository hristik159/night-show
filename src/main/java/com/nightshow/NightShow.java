package com.nightshow;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class NightShow implements ModInitializer {
	public static final String MOD_ID = "nightshow";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry.clientboundPlay().register(HudPayload.TYPE, HudPayload.CODEC);
		Journal.register();
		Anomalies.register();
		CommandRegistrationCallback.EVENT.register((dispatcher, ctx, selection) -> Commands.register(dispatcher));
		ServerTickEvents.END_SERVER_TICK.register(Game::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(Game::stop); // выключение сервера: вернуть всех из сна
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> Game.onJoin(handler.getPlayer()));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> Game.onLeave(server, handler.getPlayer()));
		EntitySleepEvents.START_SLEEPING.register((e, pos) -> {
			if (e instanceof ServerPlayer p) {
				Game.onSleep(p, true);
			}
		});
		EntitySleepEvents.STOP_SLEEPING.register((e, pos) -> {
			if (e instanceof ServerPlayer p) {
				Game.onSleep(p, false);
			}
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((e, source, amount) -> Game.allowDeath(e));
		ServerLivingEntityEvents.ALLOW_DAMAGE.register((e, source, amount) -> Game.allowDamage(e, source));
		LOGGER.info("Ночной сеанс загружен");
	}
}
