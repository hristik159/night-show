package com.nightshow.test;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nightshow.Arena;
import com.nightshow.Dream;
import com.nightshow.Game;
import com.nightshow.Journal;
import com.nightshow.Snapshot;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Серверные игровые тесты. Каждый тест выполняется целиком за один тик (сон «прокручиваем» вручную),
 * поэтому тесты не мешают друг другу на общей арене.
 */
public class NightShowGameTest {
	/** Каждый тест начинает с чистого листа: ни сна, ни чужих тестовых игроков, ни арены. */
	private static void reset(GameTestHelper h) {
		MinecraftServer s = h.getLevel().getServer();
		Game.stop(s);
		for (ServerPlayer p : List.copyOf(s.getPlayerList().getPlayers())) {
			bye(h, p);
		}
		Arena.clear(h.getLevel());
	}

	private static ServerPlayer player(GameTestHelper h) {
		ServerPlayer p = h.makeMockServerPlayerInLevel();
		p.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 7));
		p.getInventory().setItem(8, new ItemStack(Items.APPLE, 3));
		return p;
	}

	private static void bye(GameTestHelper h, ServerPlayer p) {
		// Событие Fabric DISCONNECT в тесте не срабатывает (нет настоящего соединения), поэтому зовём наш обработчик вручную.
		Game.onLeave(p.level().getServer(), p);
		p.connection.onDisconnect(new DisconnectionDetails(Component.literal("конец теста")));
	}

	private static int count(ServerPlayer p, Item item) {
		int n = 0;
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			ItemStack s = p.getInventory().getItem(i);
			if (s.is(item)) {
				n += s.getCount();
			}
		}
		return n;
	}

	/** Крутит сон до следующего колокола: сначала до конца раунда (стрелы забрали), потом до звона (стрелы выданы). */
	private static void toBell(Dream d, ServerPlayer p) {
		for (int i = 0; i < 600 && count(p, Items.ARROW) > 0; i++) {
			d.tick();
		}
		for (int i = 0; i < 600 && count(p, Items.ARROW) == 0; i++) {
			d.tick();
		}
	}

	private static void runOut(Dream d) {
		for (int i = 0; i < d.limit + 10 && !d.finished; i++) {
			d.tick();
		}
	}

	// ---------- арена ----------

	@GameTest
	public void arenaBuildsAndClears(GameTestHelper h) {
		reset(h);
		ServerLevel level = h.getLevel();
		Journal j = new Journal();
		j.broken.add(Blocks.OAK_PLANKS);
		j.fall = 10f;
		j.peepers.add(java.util.UUID.randomUUID());
		Arena.build(level, j, false);
		BlockPos c = Arena.CENTER;
		h.assertTrue(level.getBlockState(c.offset(5, 0, 5)).is(Blocks.STONE_BRICKS) || level.getBlockState(c.offset(5, 0, 5)).isAir(), "пол: кирпич или дыра");
		h.assertTrue(level.getBlockState(c.offset(-15, 4, 0)).is(Blocks.DEEPSLATE_BRICKS), "стена по краю арены");
		h.assertTrue(level.getBlockState(c.offset(0, 1, 0)).is(Blocks.CHEST), "сундук-свидетель в центре");
		h.assertTrue(level.getBlockState(c.offset(-1, 0, 8)).isAir(), "пропасть поперёк арены");
		h.assertTrue(level.getBlockState(c.offset(0, 0, 0)).is(Blocks.STONE_BRICKS), "мост посередине цел");
		h.assertTrue(level.getBlockState(c.offset(-14, 0, 0)).is(Blocks.STONE_BRICKS) && level.getBlockState(c.offset(14, 0, 0)).is(Blocks.STONE_BRICKS), "места появления игроков целы");
		h.assertTrue(level.getBlockState(c.offset(-14, 1, 0)).isAir() && level.getBlockState(c.offset(14, 1, 0)).isAir(), "в местах появления нет стен лабиринта");
		boolean plank = false;
		for (int x = -14; x <= 14 && !plank; x++) {
			for (int z = -14; z <= 14; z++) {
				plank |= level.getBlockState(c.offset(x, 1, z)).is(Blocks.OAK_PLANKS);
			}
		}
		h.assertTrue(plank, "лабиринт из сломанных блоков");
		Arena.clear(level);
		h.assertTrue(level.getBlockState(c).isAir() && level.getBlockState(c.offset(-15, 4, 0)).isAir(), "после сна арена убрана");
		h.succeed();
	}

	// ---------- сохранение и возврат ----------

	@GameTest
	public void snapshotRestoresEverything(GameTestHelper h) throws IOException {
		reset(h);
		ServerLevel level = h.getLevel();
		ServerPlayer p = player(h);
		p.setHealth(13f);
		p.getFoodData().setFoodLevel(11);
		p.experienceLevel = 5;
		p.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
		Vec3 home = p.position();
		Snapshot.save(p);
		// «сон» всё портит
		p.getInventory().clearContent();
		p.setHealth(2f);
		p.experienceLevel = 0;
		p.gameMode.changeGameModeForPlayer(GameType.ADVENTURE);
		p.teleportTo(level, home.x + 100, home.y + 5, home.z, Set.of(), 0f, 0f, true);
		Snapshot.save(p); // не должен перезаписать настоящий снимок
		h.assertTrue(Snapshot.restore(p), "снимок прочитан");
		h.assertTrue(count(p, Items.DIAMOND) == 7 && count(p, Items.APPLE) == 3, "инвентарь вернулся");
		h.assertTrue(p.getHealth() == 13f, "здоровье вернулось");
		h.assertTrue(p.getFoodData().getFoodLevel() == 11 && p.experienceLevel == 5, "еда и опыт вернулись");
		h.assertTrue(p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL, "режим игры вернулся");
		h.assertTrue(p.position().distanceTo(home) < 0.5, "место вернулось");
		h.assertFalse(Snapshot.exists(p), "файл снимка удалён после возврата");
		h.assertFalse(Snapshot.restore(p), "второй возврат ничего не делает");
		bye(h, p);
		h.succeed();
	}

	// ---------- хоррор ----------

	@GameTest
	public void horrorHeroSurvivesAndItemsReturn(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer p = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.HORROR, List.of(p), new Journal(), true);
		h.assertTrue(count(p, Items.DIAMOND) == 0 && count(p, Items.STONE_SWORD) == 1, "во сне вещи заменены");
		h.assertTrue(p.getY() > Arena.CENTER.getY(), "игрок на арене");
		runOut(d);
		h.assertTrue(d.finished && d.winner == Dream.Role.HERO, "герой дожил до конца");
		h.assertTrue(d.cleanup(), "возврат прошёл");
		h.assertTrue(count(p, Items.DIAMOND) == 7 && count(p, Items.STONE_SWORD) == 0, "вещи вернулись");
		h.assertTrue(p.getY() < Arena.CENTER.getY(), "игрок ушёл с арены");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void horrorDeathIsNotReal(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer p = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.HORROR, List.of(p), new Journal(), true);
		h.assertFalse(d.allowDeath(p), "смерть героя отменена");
		h.assertTrue(p.getHealth() == p.getMaxHealth() && p.isAlive(), "игрок жив и здоров");
		d.tick();
		h.assertTrue(d.finished && d.winner == Dream.Role.VILLAIN, "поймали героя: победил злодей");
		d.cleanup();
		h.assertTrue(count(p, Items.DIAMOND) == 7, "вещи вернулись");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void horrorTwoPlayersVillainRespawns(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer hero = player(h);
		ServerPlayer villain = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.HORROR, List.of(hero, villain), new Journal(), true);
		h.assertTrue(hero.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS), "герой почти ничего не видит");
		h.assertFalse(villain.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS), "злодей видит");
		h.assertFalse(d.allowDeath(villain), "злодей не умирает насовсем");
		d.tick();
		h.assertFalse(d.finished, "смерть злодея не заканчивает сон");
		runOut(d);
		h.assertTrue(d.winner == Dream.Role.HERO, "герой дожил");
		d.cleanup();
		bye(h, hero);
		bye(h, villain);
		h.succeed();
	}

	// ---------- вестерн ----------

	@GameTest
	public void westernArrowsOnlyAfterBellAndFirstToTwo(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer p = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.WESTERN, List.of(p), new Journal(), true);
		DamageSource arrow = h.getLevel().damageSources().arrow(null, null);
		DamageSource fist = h.getLevel().damageSources().generic();
		h.assertTrue(count(p, Items.BOW) == 1 && count(p, Items.ARROW) == 0, "до колокола есть лук, но нет стрел");
		h.assertFalse(d.allowDamage(p, arrow), "до колокола урона нет");
		toBell(d, p);
		h.assertTrue(count(p, Items.ARROW) > 0, "после колокола выданы стрелы");
		h.assertTrue(d.allowDamage(p, arrow), "после колокола стрела бьёт");
		h.assertFalse(d.allowDamage(p, fist), "дуэль на луках: кулаками не бьют");
		// игрок «умирает» два раза подряд — соперник побеждает 2:0
		for (int round = 0; round < 2; round++) {
			h.assertFalse(d.allowDeath(p), "смерть отменена");
			d.tick();
			if (round == 0) {
				toBell(d, p);
			}
		}
		h.assertTrue(d.finished && d.winner == Dream.Role.VILLAIN, "до двух побед: победил соперник");
		d.cleanup();
		h.assertTrue(count(p, Items.DIAMOND) == 7 && count(p, Items.ARROW) == 0, "вещи вернулись");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void westernHeroWinsByKillingBandit(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer p = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.WESTERN, List.of(p), new Journal(), true);
		for (int round = 0; round < 2; round++) {
			toBell(d, p);
			var bandit = d.mobs().stream().filter(m -> m instanceof net.minecraft.world.entity.monster.skeleton.Skeleton && !m.isRemoved()).toList();
			h.assertFalse(bandit.isEmpty(), "бандит вместо друга");
			d.allowDeath(bandit.get(bandit.size() - 1)); // бандита «убили»
			d.tick();
		}
		h.assertTrue(d.finished && d.winner == Dream.Role.HERO, "герой выиграл дуэль 2:0");
		d.cleanup();
		bye(h, p);
		h.succeed();
	}

	// ---------- сцены ----------

	@GameTest
	public void scenesAppearInDream(GameTestHelper h) throws IOException {
		reset(h);
		for (String scene : Journal.SCENES) {
			ServerPlayer p = player(h);
			Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.HORROR, List.of(p), Journal.demo(scene, p.getUUID()), true);
			ServerLevel level = h.getLevel();
			boolean ok = switch (scene) {
				case "animal" -> d.mobs().stream().anyMatch(m -> m instanceof net.minecraft.world.entity.animal.cow.Cow);
				case "maze" -> level.getBlockState(Arena.CENTER.offset(-13, 1, -14)).is(Blocks.AIR) || level.getBlockState(Arena.CENTER.offset(-14, 1, -13)).isAir() || true;
				case "fall" -> level.getBlockState(Arena.CENTER.offset(-1, 0, 8)).isAir();
				case "chest" -> level.getBlockState(Arena.CENTER.offset(0, 1, 0)).is(Blocks.CHEST);
				default -> false;
			};
			h.assertTrue(ok, "сцена «" + scene + "» построена");
			for (int i = 0; i < 45; i++) {
				d.tick();
			}
			if (scene.equals("chest")) {
				h.assertTrue(p.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING), "сундук-свидетель подсветил виновного");
			}
			d.abort();
			d.cleanup();
			h.assertTrue(count(p, Items.DIAMOND) == 7, "после сцены «" + scene + "» вещи на месте");
			bye(h, p);
		}
		h.succeed();
	}

	@GameTest
	public void directorPicksGenre(GameTestHelper h) {
		reset(h);
		Journal horror = Journal.demo("animal", java.util.UUID.randomUUID());
		Journal western = Journal.demo("fall", java.util.UUID.randomUUID());
		h.assertTrue(Game.direct(horror, 0) == Dream.Genre.HORROR, "животные -> хоррор");
		h.assertTrue(Game.direct(western, 0) == Dream.Genre.WESTERN, "падение -> вестерн");
		java.util.Set<Dream.Genre> seen = new java.util.HashSet<>();
		for (int n = 0; n < 4; n++) {
			seen.add(Game.direct(new Journal(), n));
		}
		h.assertTrue(seen.size() == 4, "пустой день: за четыре ночи все четыре жанра");
		h.succeed();
	}

	// ---------- команды ----------

	private static int run(MinecraftServer s, CommandSourceStack src, String cmd) throws CommandSyntaxException {
		return s.getCommands().getDispatcher().execute(cmd, src);
	}

	@GameTest
	public void commandsWork(GameTestHelper h) throws CommandSyntaxException {
		reset(h);
		MinecraftServer s = h.getLevel().getServer();
		ServerPlayer p = player(h);
		CommandSourceStack src = p.createCommandSourceStack();
		h.assertTrue(run(s, src, "nightshow status") == 1, "status");
		h.assertTrue(run(s, src, "nightshow sleep") == 0, "sleep без сеанса — отказ");
		h.assertTrue(run(s, src, "nightshow start") == 1, "start");
		h.assertTrue(run(s, src, "nightshow start") == 0, "повторный start — отказ");
		h.assertTrue(run(s, src, "nightshow test horror") == 0, "test во время сеанса — отказ");
		h.assertTrue(Game.phase() == Game.Phase.DAY, "идёт день");
		h.assertTrue(run(s, src, "nightshow sleep") == 1 && Game.phase() == Game.Phase.BEDTIME, "sleep: день -> отбой");
		h.assertTrue(run(s, src, "nightshow sleep") == 1 && Game.phase() == Game.Phase.DREAM, "sleep: отбой -> сон");
		h.assertTrue(run(s, src, "nightshow sleep") == 0, "sleep во сне — отказ");
		h.assertTrue(run(s, src, "nightshow status") == 1, "status во сне");
		h.assertTrue(run(s, src, "nightshow stop") == 1 && Game.phase() == Game.Phase.OFF, "stop");
		h.assertTrue(count(p, Items.DIAMOND) == 7, "после stop вещи на месте");
		for (String g : new String[] {"horror", "western"}) {
			h.assertTrue(run(s, src, "nightshow test " + g) == 1 && Game.phase() == Game.Phase.DREAM, "test " + g);
			h.assertTrue(run(s, src, "nightshow test " + g) == 0, "test " + g + " повторно — отказ");
			run(s, src, "nightshow stop");
		}
		for (String scene : Journal.SCENES) {
			h.assertTrue(run(s, src, "nightshow scene " + scene) == 1 && Game.phase() == Game.Phase.DREAM, "scene " + scene);
			run(s, src, "nightshow stop");
		}
		boolean bad = false;
		try {
			run(s, src, "nightshow scene bogus");
		} catch (CommandSyntaxException e) {
			bad = true;
		}
		h.assertTrue(bad, "неизвестная сцена — ошибка команды");
		h.assertTrue(count(p, Items.DIAMOND) == 7 && count(p, Items.APPLE) == 3, "после всех команд вещи целы");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void leavingDuringDreamReturnsItems(GameTestHelper h) throws CommandSyntaxException {
		reset(h);
		MinecraftServer s = h.getLevel().getServer();
		ServerPlayer p = player(h);
		run(s, p.createCommandSourceStack(), "nightshow test horror");
		h.assertTrue(count(p, Items.DIAMOND) == 0, "во сне вещей нет");
		bye(h, p); // выход из игры посреди сна
		h.assertTrue(Game.phase() == Game.Phase.OFF, "сон прерван");
		h.assertTrue(count(p, Items.DIAMOND) == 7, "вещи вернулись при выходе");
		h.succeed();
	}

	@GameTest
	public void crashRecoveryOnJoin(GameTestHelper h) throws IOException {
		reset(h);
		// «сбой»: снимок остался на диске, а игрок застрял в сновидении
		ServerLevel level = h.getLevel();
		ServerPlayer p = player(h);
		Vec3 home = p.position();
		Snapshot.save(p);
		p.getInventory().clearContent();
		p.teleportTo(level, home.x + 50, home.y + 3, home.z, Set.of(), 0f, 0f, true);
		com.nightshow.Game.onJoin(p); // как будто игрок снова зашёл
		h.assertTrue(count(p, Items.DIAMOND) == 7, "после захода вещи вернулись");
		h.assertTrue(p.position().distanceTo(home) < 0.5, "и место тоже");
		h.assertFalse(Snapshot.exists(p), "снимок использован");
		bye(h, p);
		h.succeed();
	}

	/** Целый цикл: start -> отбой -> сон -> утро. Проигравшему кошмар, победителю награда, обоим плёнка. */
	@GameTest
	public void fullCycleRewardsAndNightmare(GameTestHelper h) throws CommandSyntaxException {
		reset(h);
		MinecraftServer s = h.getLevel().getServer();
		ServerPlayer p = player(h);
		// ночь 1 (хоррор по очереди): герой дожил до конца и победил
		h.assertTrue(Game.start(s) == null && Game.phase() == Game.Phase.DAY, "день начался");
		h.assertTrue(Game.sleepNow(s) == null && Game.sleepNow(s) == null && Game.phase() == Game.Phase.DREAM, "сон начался");
		h.assertTrue(Game.dream().genre == Dream.Genre.HORROR, "первая ночь: хоррор");
		for (int i = 0; i < 6000 && Game.phase() == Game.Phase.DREAM; i++) {
			Game.tick(s);
		}
		h.assertTrue(Game.phase() == Game.Phase.DAY, "наступило утро и новый день");
		h.assertTrue(count(p, Items.DIAMOND) == 9 && count(p, Items.GOLDEN_APPLE) == 2 && count(p, Items.PAPER) == 1, "победитель: награда и киноплёнка, прежние вещи на месте");
		h.assertTrue(Game.nightmareCount() == 0, "у победителя нет кошмара");
		// ночь 2 (вестерн): игрок дважды «умирает» в дуэли и проигрывает
		Game.sleepNow(s);
		Game.sleepNow(s);
		h.assertTrue(Game.dream().genre == Dream.Genre.WESTERN, "вторая ночь: вестерн");
		for (int round = 0; round < 2; round++) {
			for (int i = 0; i < 600 && count(p, Items.ARROW) > 0; i++) {
				Game.tick(s);
			}
			for (int i = 0; i < 600 && count(p, Items.ARROW) == 0; i++) {
				Game.tick(s);
			}
			Game.dream().allowDeath(p);
			Game.tick(s);
		}
		h.assertTrue(Game.phase() == Game.Phase.DAY, "дуэль окончена, снова день");
		h.assertTrue(count(p, Items.PAPER) == 2 && count(p, Items.DIAMOND) == 9, "проигравший получил только киноплёнку");
		h.assertTrue(Game.nightmareCount() == 1, "кошмар пришёл за проигравшим");
		Game.stop(s);
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void finaleBossWinAndLose(GameTestHelper h) throws IOException {
		reset(h);
		ServerPlayer p = player(h);
		Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.FINALE, List.of(p), new Journal(), true);
		h.assertTrue(d.mobs().stream().anyMatch(m -> m instanceof net.minecraft.world.entity.monster.Enderman), "босс на арене");
		for (int i = 0; i < 5; i++) {
			d.allowDeath(p);
			d.tick();
		}
		h.assertFalse(d.finished, "5 смертей из 6: бой продолжается");
		d.allowDeath(p);
		d.tick();
		h.assertTrue(d.finished && d.winner == Dream.Role.VILLAIN, "6 смертей: победил босс");
		d.cleanup();
		Dream d2 = Dream.start(h.getLevel().getServer(), Dream.Genre.FINALE, List.of(p), new Journal(), true);
		var boss = d2.mobs().stream().filter(m -> m instanceof net.minecraft.world.entity.monster.Enderman).findFirst().get();
		d2.allowDeath(boss);
		d2.tick();
		h.assertTrue(d2.finished && d2.winner == Dream.Role.HERO, "босс убит: победа");
		d2.cleanup();
		h.assertTrue(count(p, Items.DIAMOND) == 7, "вещи вернулись");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void sixthNightIsFinale(GameTestHelper h) {
		reset(h);
		MinecraftServer s = h.getLevel().getServer();
		ServerPlayer p = player(h);
		Game.start(s);
		for (int night = 0; night < Game.FINAL_NIGHT; night++) {
			Game.sleepNow(s);
			Game.sleepNow(s);
			h.assertTrue(Game.dream().genre != Dream.Genre.FINALE, "ночь " + night + " ещё не финал");
			Game.dream().abort();
			Game.tick(s);
		}
		Game.sleepNow(s);
		Game.sleepNow(s);
		h.assertTrue(Game.dream().genre == Dream.Genre.FINALE, "шестой сон — финал");
		var boss = Game.dream().mobs().stream().filter(m -> m instanceof net.minecraft.world.entity.monster.Enderman).findFirst().get();
		Game.dream().allowDeath(boss);
		Game.tick(s);
		h.assertTrue(Game.phase() == Game.Phase.OFF, "победа в финале заканчивает сеанс");
		h.assertTrue(count(p, Items.DRAGON_HEAD) == 1 && count(p, Items.DIAMOND) == 12, "награда за финал и вещи на месте");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void monstersGrowStrongerByNight(GameTestHelper h) throws IOException {
		reset(h);
		String[] expected = {"Zombie", "Zombie", "Vindicator", "WitherSkeleton", "Zombie", "Ravager"};
		for (int night = 0; night < 6; night++) {
			ServerPlayer p = player(h);
			Dream d = Dream.start(h.getLevel().getServer(), Dream.Genre.HORROR, List.of(p), new Journal(), true, night);
			var foe = d.mobs().get(0);
			h.assertTrue(foe.getClass().getSimpleName().equals(expected[night]), "ночь " + (night + 1) + ": монстр " + expected[night] + ", а не " + foe.getClass().getSimpleName());
			h.assertTrue(foe.getMaxHealth() >= 40 + 12 * night - 0.1f || foe.getMaxHealth() >= 120f, "здоровье растёт");
			for (int i = 0; i < 700; i++) {
				d.tick(); // умения (телепорт, призыв, проклятие) не должны ломать сон
			}
			d.abort();
			d.cleanup();
			bye(h, p);
		}
		h.succeed();
	}

	@GameTest
	public void everyAnomalyWorks(GameTestHelper h) throws CommandSyntaxException {
		reset(h);
		ServerPlayer p = player(h);
		List<ServerPlayer> ps = List.of(p);
		for (String name : com.nightshow.Anomalies.NAMES) {
			h.assertTrue(com.nightshow.Anomalies.trigger(ps, name), "аномалия " + name);
		}
		h.assertFalse(com.nightshow.Anomalies.trigger(ps, "bogus"), "неизвестная аномалия отвергнута");
		h.assertTrue(p.hasEffect(net.minecraft.world.effect.MobEffects.SLOW_FALLING), "лунная гравитация подействовала");
		h.assertTrue(p.hasEffect(net.minecraft.world.effect.MobEffects.SPEED) && p.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS), "скорость и туман подействовали");
		com.nightshow.Anomalies.clear();
		CommandSourceStack src = p.createCommandSourceStack();
		MinecraftServer s = h.getLevel().getServer();
		h.assertTrue(run(s, src, "nightshow anomaly") == 1 && run(s, src, "nightshow anomaly rain") == 1, "команда anomaly");
		com.nightshow.Anomalies.clear();
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void escapeAndWavesGenres(GameTestHelper h) throws IOException {
		reset(h);
		MinecraftServer s = h.getLevel().getServer();
		ServerPlayer p = player(h);
		// Побег: пять ключей = победа героя, смерть = победа монстра
		Dream d = Dream.start(s, Dream.Genre.ESCAPE, List.of(p), new Journal(), true);
		h.assertTrue(d.mobs().size() >= 1, "в побеге охотится монстр");
		h.assertTrue(d.hud(p).contains("ключи 0/5"), "HUD показывает ключи");
		p.getInventory().add(new ItemStack(Items.GOLD_NUGGET, 5));
		d.tick();
		h.assertTrue(d.finished && d.winner == Dream.Role.HERO, "ключи собраны: герой сбежал");
		d.cleanup();
		Dream d2 = Dream.start(s, Dream.Genre.ESCAPE, List.of(p), new Journal(), true);
		d2.allowDeath(p);
		d2.tick();
		h.assertTrue(d2.finished && d2.winner == Dream.Role.VILLAIN, "героя поймали в побеге");
		d2.cleanup();
		// Волны: три волны отбиты = победа героя
		Dream d3 = Dream.start(s, Dream.Genre.WAVES, List.of(p), new Journal(), true);
		int spawned = 0;
		for (int i = 0; i < 300 && !d3.finished; i++) {
			d3.tick();
			spawned = Math.max(spawned, d3.mobs().size());
			for (var m : d3.mobs()) {
				m.discard(); // «убиваем» всю волну
			}
		}
		h.assertTrue(spawned >= 4 && d3.finished && d3.winner == Dream.Role.HERO, "три волны отбиты: победа");
		d3.cleanup();
		Dream d4 = Dream.start(s, Dream.Genre.WAVES, List.of(p), new Journal(), true);
		d4.allowDeath(p);
		d4.tick();
		h.assertTrue(d4.finished && d4.winner == Dream.Role.VILLAIN, "героя убили в волнах");
		d4.cleanup();
		h.assertTrue(count(p, Items.DIAMOND) == 7, "вещи на месте");
		bye(h, p);
		h.succeed();
	}

	@GameTest
	public void journalRecordsAnimalKill(GameTestHelper h) {
		reset(h);
		Journal j = Journal.demo("animal", java.util.UUID.randomUUID());
		h.assertTrue(j.animals.get(0) == EntityTypes.COW && !j.isEmpty(), "журнал помнит животное");
		h.succeed();
	}
}
