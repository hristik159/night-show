package com.nightshow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Цикл «Ночного сеанса»: день → отбой → сон → утро. */
public final class Game {
	private Game() {}

	public enum Phase {
		OFF("выключено"), DAY("день"), BEDTIME("отбой"), DREAM("сон");

		public final String ru;

		Phase(String ru) {
			this.ru = ru;
		}
	}

	public static final int DAY_TICKS = 5 * 60 * 20;
	/** После стольких ночей следующий сон — финал. */
	public static final int FINAL_NIGHT = 5;
	public static final int BED_TICKS = 60 * 20;

	private static Phase phase = Phase.OFF;
	private static int ticks;
	private static int night;
	private static boolean testRun; // отдельный пробный сон (test/scene), без наград и без цикла
	private static Dream dream;
	private static final List<UUID> team = new ArrayList<>(); // shortcut: играют первые двое онлайн, остальные не участвуют
	private static final Set<UUID> sleeping = new HashSet<>();
	private static final Map<UUID, UUID> nightmares = new HashMap<>(); // моб-кошмар -> за кем ходит
	private static final ServerBossEvent bar = new ServerBossEvent(UUID.randomUUID(), Component.literal("Ночной сеанс"), BossEvent.BossBarColor.YELLOW, BossEvent.BossBarOverlay.PROGRESS);

	public static Phase phase() {
		return phase;
	}

	public static int nightmareCount() {
		return nightmares.size();
	}

	public static Dream dream() {
		return dream;
	}

	// ---------- команды ----------

	/** @return текст ошибки или null, если всё хорошо */
	public static String start(MinecraftServer server) {
		if (phase != Phase.OFF) {
			return "Сеанс уже идёт: " + phase.ru + ". Остановить: /nightshow stop";
		}
		List<ServerPlayer> online = server.getPlayerList().getPlayers();
		if (online.isEmpty()) {
			return "На сервере нет игроков.";
		}
		team.clear();
		for (ServerPlayer p : online.subList(0, Math.min(2, online.size()))) {
			team.add(p.getUUID());
		}
		night = 0;
		testRun = false;
		beginDay(server);
		return null;
	}

	public static void stop(MinecraftServer server) {
		if (dream != null) {
			dream.abort();
			endDream(server);
		}
		discardNightmares(server);
		Anomalies.clear();
		bar.removeAllPlayers();
		Journal.TODAY.recording = false;
		sleeping.clear();
		phase = Phase.OFF;
		testRun = false;
	}

	/** Перемотка: из дня в отбой, из отбоя сразу в сон. */
	public static String sleepNow(MinecraftServer server) {
		if (phase == Phase.DAY) {
			beginBedtime(server);
		} else if (phase == Phase.BEDTIME) {
			beginDream(server);
		} else {
			return phase == Phase.OFF ? "Сеанс не идёт. Начать: /nightshow start" : "Сон уже идёт.";
		}
		return null;
	}

	/** Пробный сон для одного игрока, без цикла, наград и кошмаров. */
	public static String test(MinecraftServer server, ServerPlayer player, Dream.Genre genre, Journal journal, int night) {
		if (phase != Phase.OFF) {
			return "Сначала остановите сеанс: /nightshow stop";
		}
		testRun = true;
		return launch(server, genre, List.of(player), journal, night);
	}

	public static String status() {
		return switch (phase) {
			case OFF -> "Сеанс не идёт.";
			case DAY -> "День, ночь №" + (night + 1) + ", до отбоя " + mmss(ticks);
			case BEDTIME -> "Отбой! Ложитесь спать, принудительно через " + mmss(ticks);
			case DREAM -> (testRun ? "Пробный сон: " : "Сон: ") + dream.status();
		};
	}

	// ---------- переходы ----------

	private static void beginDay(MinecraftServer server) {
		phase = Phase.DAY;
		ticks = DAY_TICKS;
		sleeping.clear();
		Journal.TODAY.clear();
		Journal.TODAY.recording = true;
		Anomalies.reset(server.overworld().getRandom());
		time(server, ClockTimeMarkers.DAY);
		for (ServerPlayer p : teamOnline(server)) {
			bar.addPlayer(p);
			p.sendSystemMessage(Component.literal("Наступил день. До отбоя 5 минут. Выживайте!"));
		}
	}

	private static void beginBedtime(MinecraftServer server) {
		phase = Phase.BEDTIME;
		ticks = BED_TICKS;
		Journal.TODAY.recording = false;
		Anomalies.clear();
		discardNightmares(server);
		time(server, ClockTimeMarkers.NIGHT);
		for (ServerPlayer p : teamOnline(server)) {
			p.sendSystemMessage(Component.literal("Отбой! Найдите кровать и ложитесь. Через минуту сон начнётся сам."));
		}
	}

	private static void beginDream(MinecraftServer server) {
		List<ServerPlayer> online = teamOnline(server);
		if (online.isEmpty()) {
			beginDay(server);
			return;
		}
		if (online.size() == 2 && night % 2 == 1) { // герой и злодей меняются каждую ночь
			online = List.of(online.get(1), online.get(0));
		}
		String err = launch(server, night >= FINAL_NIGHT ? Dream.Genre.FINALE : direct(Journal.TODAY, night), online, Journal.TODAY, night);
		if (err != null) {
			for (ServerPlayer p : online) {
				p.sendSystemMessage(Component.literal(err));
			}
			beginDay(server);
		}
	}

	private static String launch(MinecraftServer server, Dream.Genre genre, List<ServerPlayer> players, Journal journal, int night) {
		try {
			dream = Dream.start(server, genre, players, journal, testRun, night);
		} catch (IOException e) {
			NightShow.LOGGER.error("Не удалось сохранить игроков перед сном", e);
			testRun = false;
			return "Не удалось сохранить ваши вещи на диск, сон отменён (ничего не потеряно).";
		}
		phase = Phase.DREAM;
		bar.removeAllPlayers();
		for (ServerPlayer p : players) {
			bar.addPlayer(p);
		}
		return null;
	}

	/** Режиссёр: животные и лабиринты → хоррор или побег, падения и чужие сундуки → вестерн или волны (по очереди); пустой день → все жанры по кругу. */
	private static final Dream.Genre[] ROTATION = {Dream.Genre.HORROR, Dream.Genre.WESTERN, Dream.Genre.ESCAPE, Dream.Genre.WAVES};

	public static Dream.Genre direct(Journal j, int night) {
		int horror = j.animals.size() + j.broken.size();
		int western = (j.hasFall() ? 1 : 0) + j.peepers.size();
		if (horror > western) {
			return night % 2 == 0 ? Dream.Genre.HORROR : Dream.Genre.ESCAPE;
		}
		if (western > horror) {
			return night % 2 == 0 ? Dream.Genre.WESTERN : Dream.Genre.WAVES;
		}
		return ROTATION[night % ROTATION.length];
	}

	private static void endDream(MinecraftServer server) {
		Dream d = dream;
		dream = null;
		if (!d.cleanup()) {
			NightShow.LOGGER.error("Не всех игроков удалось вернуть из сна! Файлы снимков остались в папке мира nightshow/snapshots");
			for (ServerPlayer p : d.players) {
				p.sendSystemMessage(Component.literal("Не удалось вернуть ваши вещи. Не выходите из игры и сообщите хозяину мира: снимок сохранён на диске."));
			}
		}
		bar.removeAllPlayers();
	}

	private static void finishDream(MinecraftServer server) {
		Dream d = dream;
		endDream(server);
		if (testRun) {
			phase = Phase.OFF;
			testRun = false;
			return;
		}
		if (d.genre == Dream.Genre.FINALE) {
			finale(server, d);
			return;
		}
		night++;
		time(server, ClockTimeMarkers.DAY);
		for (ServerPlayer p : d.players) {
			if (p.hasDisconnected()) {
				continue;
			}
			give(p, film());
			if (d.winner != null) {
				if (d.roleOf(p) == d.winner) {
					give(p, new ItemStack(Items.DIAMOND, 2));
					give(p, new ItemStack(Items.GOLDEN_APPLE, 2));
					p.sendSystemMessage(Component.literal("Вы победили во сне! Награда: 2 алмаза и 2 золотых яблока. А ещё киноплёнка."));
				} else {
					nightmare(server, p);
				}
			} else {
				p.sendSystemMessage(Component.literal("Ничья. Награда только киноплёнка."));
			}
		}
		beginDay(server);
	}

	/** Финал: победа заканчивает сеанс, поражение — день отдыха и новая попытка. */
	private static void finale(MinecraftServer server, Dream d) {
		boolean won = d.winner == Dream.Role.HERO;
		time(server, ClockTimeMarkers.DAY);
		for (ServerPlayer p : d.players) {
			if (p.hasDisconnected()) {
				continue;
			}
			if (won) {
				give(p, new ItemStack(Items.DIAMOND, 5));
				give(p, new ItemStack(Items.DRAGON_HEAD));
				give(p, film());
				p.sendSystemMessage(Component.literal("Финал пройден! Вы победили Хозяина Энда. Сеанс окончен, спасибо за игру!"));
			} else {
				p.sendSystemMessage(Component.literal("Хозяин Энда победил. Отдохните день и попробуйте снова."));
			}
		}
		if (won) {
			stop(server);
		} else {
			beginDay(server);
		}
	}

	// ---------- каждый тик и события ----------

	public static void tick(MinecraftServer server) {
		Journal.TODAY.tick();
		tickNightmares(server);
		if (server.getTickCount() % 20 == 0) {
			hud(server);
		}
		switch (phase) {
			case DAY -> {
				Anomalies.tick(server, teamOnline(server), ticks);
				if (--ticks <= 0) {
					beginBedtime(server);
				} else {
					bar(ticks, DAY_TICKS, "День: до отбоя " + mmss(ticks));
				}
			}
			case BEDTIME -> {
				List<ServerPlayer> online = teamOnline(server);
				boolean allInBed = !online.isEmpty() && online.stream().allMatch(p -> sleeping.contains(p.getUUID()));
				if (--ticks <= 0 || allInBed) {
					beginDream(server);
				} else {
					bar(ticks, BED_TICKS, "Отбой: ложитесь спать (" + mmss(ticks) + ")");
				}
			}
			case DREAM -> {
				dream.tick();
				bar(dream.limit - dream.tick, dream.limit, dream.status());
				if (dream.finished) {
					finishDream(server);
				}
			}
			default -> { }
		}
	}

	/** HUD раз в секунду: панель, если у игрока стоит мод, иначе строка над панелью предметов. */
	private static void hud(MinecraftServer server) {
		switch (phase) {
			case DAY, BEDTIME -> {
				String title = "Ночь " + (night + 1) + ": " + (phase == Phase.DAY ? "день" : "отбой, ложитесь спать!");
				String detail = (phase == Phase.DAY ? "до отбоя " : "сон начнётся через ") + mmss(ticks) + (night >= FINAL_NIGHT ? " | сегодня финал" : " | до финала ночей: " + (FINAL_NIGHT - night));
				for (ServerPlayer p : teamOnline(server)) {
					show(p, title, detail, ticks / 20, (phase == Phase.DAY ? DAY_TICKS : BED_TICKS) / 20);
				}
			}
			case DREAM -> {
				for (ServerPlayer p : dream.players) {
					String[] parts = dream.hud(p).split(" [|] ", 2);
					show(p, "Сон: " + parts[0], parts.length > 1 ? parts[1] : "", Math.max(0, dream.limit - dream.tick) / 20, dream.limit / 20);
				}
			}
			default -> { }
		}
	}

	private static void show(ServerPlayer p, String title, String detail, int left, int total) {
		if (net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(p, HudPayload.TYPE)) {
			net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new HudPayload(title, detail, left, total));
		} else {
			p.sendOverlayMessage(Component.literal(title + " | " + detail));
		}
	}

	public static void onSleep(ServerPlayer p, boolean start) {
		if (start && phase == Phase.BEDTIME) {
			sleeping.add(p.getUUID());
		} else {
			sleeping.remove(p.getUUID());
		}
	}

	/** false = смерть отменить. */
	public static boolean allowDeath(net.minecraft.world.entity.LivingEntity e) {
		return dream == null || dream.allowDeath(e);
	}

	public static boolean allowDamage(net.minecraft.world.entity.LivingEntity e, net.minecraft.world.damagesource.DamageSource s) {
		return dream == null || dream.allowDamage(e, s);
	}

	/** Игрок зашёл: если он застрял «во сне» (сбой, выключение), возвращаем его вещи и место. */
	public static void onJoin(ServerPlayer p) {
		if (dream != null && dream.has(p)) {
			return;
		}
		if (Snapshot.restore(p)) {
			p.sendSystemMessage(Component.literal("Ваши вещи и место возвращены после сна."));
		}
		if (team.contains(p.getUUID()) && (phase == Phase.DAY || phase == Phase.BEDTIME)) {
			bar.addPlayer(p);
		}
	}

	/** Игрок выходит: если шёл сон, то сон прерывается, а вещи возвращаются прямо сейчас. */
	public static void onLeave(MinecraftServer server, ServerPlayer p) {
		bar.removePlayer(p);
		sleeping.remove(p.getUUID());
		if (dream != null && dream.has(p)) {
			dream.abort();
			endDream(server);
			if (testRun) {
				phase = Phase.OFF;
				testRun = false;
			} else {
				beginDay(server);
			}
		}
	}

	// ---------- награды и кошмар ----------

	private static ItemStack film() {
		ItemStack s = new ItemStack(Items.PAPER);
		s.set(DataComponents.CUSTOM_NAME, Component.literal("Киноплёнка, ночь " + night));
		return s;
	}

	private static void give(ServerPlayer p, ItemStack s) {
		if (!p.getInventory().add(s)) {
			p.spawnAtLocation(p.level(), s);
		}
	}

	private static void nightmare(MinecraftServer server, ServerPlayer loser) {
		ServerLevel level = loser.level();
		Husk m = EntityTypes.HUSK.spawn(level, BlockPos.containing(loser.position().add(3, 0, 0)), EntitySpawnReason.EVENT);
		if (m == null) {
			return;
		}
		m.setCustomName(Component.literal("Кошмар: " + loser.getPlainTextName()));
		m.setPersistenceRequired();
		m.setTarget(loser);
		nightmares.put(m.getUUID(), loser.getUUID());
		loser.sendSystemMessage(Component.literal("Вы проиграли. Кошмар из сна пришёл за вами в реальность, его можно убить!"));
	}

	private static void tickNightmares(MinecraftServer server) {
		if (nightmares.isEmpty() || server.getTickCount() % 20 != 0) {
			return;
		}
		nightmares.entrySet().removeIf(en -> {
			for (ServerLevel l : server.getAllLevels()) {
				if (l.getEntity(en.getKey()) instanceof Husk m && !m.isRemoved()) {
					ServerPlayer target = server.getPlayerList().getPlayer(en.getValue());
					if (target != null && m.getTarget() == null) {
						m.setTarget(target);
					}
					return false;
				}
			}
			return true;
		});
	}

	private static void discardNightmares(MinecraftServer server) {
		for (UUID id : nightmares.keySet()) {
			for (ServerLevel l : server.getAllLevels()) {
				if (l.getEntity(id) != null) {
					l.getEntity(id).discard();
				}
			}
		}
		nightmares.clear();
	}

	// ---------- мелочи ----------

	private static List<ServerPlayer> teamOnline(MinecraftServer server) {
		List<ServerPlayer> r = new ArrayList<>();
		for (UUID id : team) {
			ServerPlayer p = server.getPlayerList().getPlayer(id);
			if (p != null) {
				r.add(p);
			}
		}
		return r;
	}

	private static void time(MinecraftServer server, ResourceKey<ClockTimeMarker> marker) {
		ServerLevel l = server.overworld();
		l.dimensionType().defaultClock().ifPresent(c -> server.clockManager().moveToTimeMarker(c, marker));
	}

	private static void bar(int left, int total, String text) {
		bar.setProgress(Math.max(0f, Math.min(1f, (float) left / total)));
		bar.setName(Component.literal(text));
	}

	private static String mmss(int ticks) {
		int s = Math.max(0, ticks) / 20;
		return s / 60 + ":" + String.format("%02d", s % 60);
	}
}
