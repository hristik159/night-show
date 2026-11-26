package com.nightshow;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ClockTimeMarkers;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * Один сон на арене. players[0] — герой, players[1] (если есть) — злодей.
 * Если игрок один, роль второго играет моб.
 * Смерть во сне не настоящая: игрока лечим и засчитываем поражение.
 */
public final class Dream {
	public enum Genre {
		HORROR("Хоррор"), WESTERN("Вестерн"), ESCAPE("Побег"), WAVES("Волны"), FINALE("Финал");

		public final String ru;

		Genre(String ru) {
			this.ru = ru;
		}
	}

	public enum Role {
		HERO("герой"), VILLAIN("злодей");

		public final String ru;

		Role(String ru) {
			this.ru = ru;
		}
	}

	static final String TAG = "nightshow";
	static final int HORROR_TICKS = 4200; // 3,5 минуты
	static final int WESTERN_TICKS = 4800; // 4 минуты
	static final int WINS_NEEDED = 2;
	static final int KEYS = 5; // ключей для побега
	static final int WAVES_TOTAL = 3;
	static final int MAX_DEATHS = 6; // в финале столько смертей на всех, и босс побеждает

	public final Genre genre;
	public final List<ServerPlayer> players;
	public final boolean test;
	public boolean finished;
	public Role winner; // null = ничья
	public int tick;
	public final int limit;

	private final MinecraftServer server;
	private final ServerLevel level;
	private final Journal journal;
	private final int night; // номер ночи с нуля: чем больше, тем сильнее враги
	private final List<Mob> mobs = new ArrayList<>();
	private final Set<ServerPlayer> deaths = new HashSet<>();
	private Mob foe; // соперник вместо второго игрока
	private int foeRespawn = -1;
	private int deathCount;
	private int wave;
	private final List<Mob> waveMobs = new ArrayList<>();
	private boolean blink, summon; // умения монстра
	private int aura; // 1 — иссушение, 2 — замедление
	private boolean bossDead;
	// вестерн
	private enum Phase { COUNTDOWN, FIGHT, PAUSE }
	private Phase phase = Phase.COUNTDOWN;
	private int phaseTick, bellAt, round = 1, heroWins, villainWins;

	private Dream(MinecraftServer server, Genre genre, List<ServerPlayer> players, Journal journal, boolean test, int night) {
		this.night = night;
		this.server = server;
		this.level = server.overworld();
		this.genre = genre;
		this.players = List.copyOf(players);
		this.journal = journal;
		this.test = test;
		this.limit = genre == Genre.HORROR || genre == Genre.ESCAPE ? HORROR_TICKS : WESTERN_TICKS;
	}

	/**
	 * Начинает сон. Сначала сохраняет всех игроков на диск; если не вышло, никого не трогает.
	 * @param players первый — герой, второй (необязательно) — злодей
	 */
	public static Dream start(MinecraftServer server, Genre genre, List<ServerPlayer> players, Journal journal, boolean test) throws IOException {
		return start(server, genre, players, journal, test, 0);
	}

	/** @param night номер ночи с нуля: от него зависят сила и умения монстра */
	public static Dream start(MinecraftServer server, Genre genre, List<ServerPlayer> players, Journal journal, boolean test, int night) throws IOException {
		try {
			for (ServerPlayer p : players) {
				Snapshot.save(p);
			}
		} catch (IOException e) {
			for (ServerPlayer p : players) {
				Snapshot.restore(p); // игроков ещё не трогали, это просто чистит уже записанные файлы
			}
			throw e;
		}
		Dream d = new Dream(server, genre, players, journal, test, night);
		d.setup();
		return d;
	}

	private void setup() {
		time(genre == Genre.WESTERN ? ClockTimeMarkers.NOON : ClockTimeMarkers.MIDNIGHT);
		Arena.build(level, genre == Genre.ESCAPE ? withMaze(journal) : journal, genre == Genre.WESTERN);
		for (int i = 0; i < players.size(); i++) {
			prepare(players.get(i), i == 0 ? Role.HERO : Role.VILLAIN);
		}
		if (genre == Genre.FINALE) {
			spawnBoss();
		} else if (players.size() == 1 && genre != Genre.WAVES) {
			spawnFoe();
		}
		if (genre == Genre.ESCAPE) {
			spawnKeys();
		}
		if (!journal.animals.isEmpty()) {
			spawnGiant();
		}
		if (genre == Genre.WESTERN) {
			bellAt = 60 + level.getRandom().nextInt(80);
			say("Вестерн. Дуэль на луках до двух побед. Стрелы выдадут после колокола!");
		} else if (genre == Genre.ESCAPE) {
			say("Побег. Герой должен найти в лабиринте " + KEYS + " ключей (светящиеся золотые самородки), пока монстр охотится.");
		} else if (genre == Genre.WAVES) {
			say("Волны. Герой должен отбить " + WAVES_TOTAL + " волны монстров.");
		} else if (genre == Genre.FINALE) {
			say("ФИНАЛ! Вы вместе против Хозяина Энда. Победите его, пока вас не одолели.");
		} else {
			say("Хоррор. Герой почти ничего не видит и должен продержаться " + limit / 1200.0 + " мин.");
		}
	}

	private void time(ResourceKey<ClockTimeMarker> marker) {
		level.dimensionType().defaultClock().ifPresent(c -> server.clockManager().moveToTimeMarker(c, marker));
	}

	public Role roleOf(ServerPlayer p) {
		return players.get(0) == p ? Role.HERO : Role.VILLAIN;
	}

	private Vec3 spawnOf(Role r) {
		return r == Role.HERO ? Arena.spawnA() : Arena.spawnB();
	}

	private void prepare(ServerPlayer p, Role role) {
		p.stopSleepInBed(false, false);
		p.removeAllEffects();
		p.getInventory().clearContent();
		p.setGameMode(GameType.ADVENTURE);
		p.setHealth(p.getMaxHealth());
		p.getFoodData().setFoodLevel(20);
		p.fallDistance = 0;
		Vec3 s = genre == Genre.FINALE ? spawnOf(Role.HERO) : spawnOf(role); // в финале все вместе
		p.teleportTo(level, s.x, s.y, s.z, Set.of(), role == Role.HERO ? -90f : 90f, 0f, true);
		if (genre == Genre.WESTERN) {
			p.getInventory().setItem(0, new ItemStack(Items.BOW));
			return;
		}
		if (genre == Genre.FINALE) {
			p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
			p.getInventory().setItem(1, new ItemStack(Items.BOW));
			p.getInventory().setItem(2, new ItemStack(Items.ARROW, 32));
			return;
		}
		if (role == Role.HERO && genre == Genre.ESCAPE) {
			p.getInventory().setItem(0, new ItemStack(Items.WOODEN_SWORD));
			p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, MobEffectInstance.INFINITE_DURATION, 0, false, false));
			return;
		}
		if (role == Role.HERO && genre == Genre.WAVES) {
			p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
			p.getInventory().setItem(1, new ItemStack(Items.BOW));
			p.getInventory().setItem(2, new ItemStack(Items.ARROW, 24));
			return;
		}
		if (role == Role.HERO) {
			p.getInventory().setItem(0, new ItemStack(Items.STONE_SWORD));
			p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, MobEffectInstance.INFINITE_DURATION, 0, false, false));
		} else {
			p.getInventory().setItem(0, new ItemStack(Items.IRON_SWORD));
			p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.ZOMBIE_HEAD));
			p.addEffect(new MobEffectInstance(MobEffects.SPEED, MobEffectInstance.INFINITE_DURATION, 0, false, false));
		}
	}

	private <T extends Mob> T spawn(EntityType<T> type, Vec3 at) {
		T m = type.spawn(level, net.minecraft.core.BlockPos.containing(at), EntitySpawnReason.EVENT);
		if (m != null) {
			m.addTag(TAG);
			m.setPersistenceRequired();
			mobs.add(m);
		}
		return m;
	}

	/** Хозяин Энда: гигантский эндермен. Настоящий дракон вне Энда не держится на арене. */
	private void spawnBoss() {
		foe = spawn(EntityTypes.ENDERMAN, Arena.middle());
		if (foe != null) {
			foe.setCustomName(Component.literal("Хозяин Энда"));
			foe.getAttribute(Attributes.SCALE).setBaseValue(2.5);
			foe.getAttribute(Attributes.MAX_HEALTH).setBaseValue(200);
			foe.setHealth(200f);
			blink = true;
			summon = true;
		}
	}

	private static final String[] NAMES = {"Монстр", "Невидимка", "Палач", "Проклятый", "Призыватель", "Тьма"};

	private static void attr(Mob m, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> a, double v) {
		AttributeInstance i = m.getAttribute(a);
		if (i != null) {
			i.setBaseValue(v);
		}
	}

	/** Монстр ночи: у каждой из шести ночей свой, дальше по кругу, но сильнее. */
	private void spawnMonster() {
		int k = night % 6;
		EntityType<? extends Mob> type = switch (k) {
			case 2 -> EntityTypes.VINDICATOR;
			case 3 -> EntityTypes.WITHER_SKELETON;
			case 5 -> EntityTypes.RAVAGER;
			default -> EntityTypes.ZOMBIE;
		};
		foe = spawn(type, Arena.spawnB());
		if (foe == null) {
			return;
		}
		foe.setCustomName(Component.literal(NAMES[k]));
		attr(foe, Attributes.MAX_HEALTH, Math.min(120, 40 + 12 * night));
		foe.setHealth(foe.getMaxHealth());
		AttributeInstance dmg = foe.getAttribute(Attributes.ATTACK_DAMAGE);
		if (dmg != null) {
			dmg.setBaseValue(Math.max(dmg.getBaseValue(), 5 + night));
		}
		if (type == EntityTypes.ZOMBIE) {
			attr(foe, Attributes.MOVEMENT_SPEED, 0.3);
		}
		if (k >= 1) {
			foe.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
		}
		blink = k == 1 || k == 3 || k == 5;
		summon = k == 4;
		aura = k == 3 ? 1 : k == 4 ? 2 : 0;
		if (k == 1) {
			foe.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, MobEffectInstance.INFINITE_DURATION, 0, false, false));
		}
	}

	/** Умения монстра: телепорт к игроку, призыв помощников, проклятие вблизи. */
	private void tickFoe() {
		ServerPlayer t = nearest(foe);
		if (t == null) {
			return;
		}
		if (blink && tick % 100 == 0) {
			foe.teleportTo(t.getX() + level.getRandom().nextInt(5) - 2, t.getY(), t.getZ() + level.getRandom().nextInt(5) - 2);
		}
		if (summon && tick % 300 == 0 && mobs.stream().filter(Mob::isAlive).count() < 8) {
			for (int i = 0; i < 2; i++) {
				Mob helper = spawn(EntityTypes.ZOMBIE, new Vec3(foe.getX() + 2 * i - 1, foe.getY(), foe.getZ() + 2));
				if (helper != null) {
					helper.setCustomName(Component.literal("Помощник"));
				}
			}
		}
		if (aura > 0 && tick % 20 == 0 && foe.distanceToSqr(t) < 12) {
			t.addEffect(new MobEffectInstance(aura == 1 ? MobEffects.WITHER : MobEffects.SLOWNESS, 60, aura == 1 ? 0 : 1, false, true));
		}
	}

	private void spawnFoe() {
		if (genre != Genre.WESTERN) {
			spawnMonster();
		} else {
			foe = spawn(EntityTypes.SKELETON, Arena.spawnB());
			if (foe != null) {
				foe.setCustomName(Component.literal("Бандит"));
				foe.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN)); // маска: днём скелет не горит
				foe.setNoAi(true); // не стреляет до колокола
			}
		}
	}

	/** Брат убитого днём животного: большой, злой и идёт к ближайшему игроку. */
	private void spawnGiant() {
		EntityType<?> type = journal.animals.get(level.getRandom().nextInt(journal.animals.size()));
		if (type.create(level, EntitySpawnReason.EVENT) instanceof Mob m) {
			Vec3 at = Arena.middle();
			m.snapTo(at.x, at.y, at.z, 0f, 0f);
			m.getAttribute(Attributes.SCALE).setBaseValue(3.5);
			m.getAttribute(Attributes.MAX_HEALTH).setBaseValue(60);
			m.setHealth(60f);
			m.setCustomName(Component.literal("Брат-великан: ").append(type.getDescription()));
			m.addTag(TAG + "_giant");
			m.setPersistenceRequired();
			level.addFreshEntity(m);
			mobs.add(m);
			say("Брат убитого животного пришёл отомстить!");
		}
	}

	// ---------- события от игры ----------

	/** Возвращает false, если смерть надо отменить. */
	public boolean allowDeath(LivingEntity e) {
		if (e instanceof ServerPlayer p && players.contains(p)) {
			p.setHealth(p.getMaxHealth()); // смерть не настоящая
			deaths.add(p);
			return false;
		}
		if (e == foe && genre == Genre.FINALE) {
			bossDead = true;
			return true;
		}
		if (e == foe) {
			foeRespawn = genre == Genre.HORROR || genre == Genre.ESCAPE ? 100 : -1;
			if (genre == Genre.WESTERN) {
				deaths.add(null); // null = умер соперник-моб
			}
		}
		return true;
	}

	/** Можно ли нанести урон. В вестерне бьют только стрелы и только после колокола. */
	public boolean allowDamage(LivingEntity e, DamageSource source) {
		boolean ours = e instanceof ServerPlayer p && players.contains(p) || e == foe;
		if (!ours || genre != Genre.WESTERN) {
			return true;
		}
		return phase == Phase.FIGHT && source.is(DamageTypeTags.IS_PROJECTILE);
	}

	/** Все мобы этого сна (для тестов: в тот же тик их ещё не видно через поиск по миру). */
	public List<Mob> mobs() {
		return List.copyOf(mobs);
	}

	public boolean has(ServerPlayer p) {
		return players.contains(p);
	}

	// ---------- ход сна ----------

	public void tick() {
		if (finished) {
			return;
		}
		tick++;
		for (ServerPlayer p : players) {
			if (p.getY() < Arena.CENTER.getY() - 3) { // упал в пропасть
				p.setHealth(p.getMaxHealth());
				deaths.add(p);
			}
		}
		if (tick % 10 == 0) {
			giantsAttack();
			clearStrangers();
		}
		if (tick % 40 == 0) {
			for (ServerPlayer p : players) {
				if (journal.peepers.contains(p.getUUID())) {
					p.addEffect(new MobEffectInstance(MobEffects.GLOWING, 100, 0, false, false)); // сундук-свидетель
				}
			}
		}
		if (foe != null && !foe.isRemoved() && genre != Genre.WESTERN) {
			tickFoe();
		}
		switch (genre) {
			case HORROR -> tickHorror();
			case WESTERN -> tickWestern();
			case ESCAPE -> tickEscape();
			case WAVES -> tickWaves();
			case FINALE -> tickFinale();
		}
		if (!finished && tick >= limit) {
			endByTime();
		}
	}

	private void giantsAttack() {
		for (Mob m : mobs) {
			if (m.isRemoved() || !m.entityTags().contains(TAG + "_giant")) {
				continue;
			}
			ServerPlayer target = nearest(m);
			if (target == null) {
				continue;
			}
			m.getNavigation().moveTo(target, 1.3);
			double reach = m.getBbWidth() / 2 + 2.5;
			if (m.distanceToSqr(target) < reach * reach) {
				target.hurtServer(level, level.damageSources().mobAttack(m), 6f);
			}
		}
	}

	private ServerPlayer nearest(Mob m) {
		ServerPlayer best = null;
		for (ServerPlayer p : players) {
			if (best == null || m.distanceToSqr(p) < m.distanceToSqr(best)) {
				best = p;
			}
		}
		return best;
	}

	/** Выгоняем из арены чужих монстров, которые сами заспавнились в темноте. */
	private void clearStrangers() {
		for (Monster m : level.getEntitiesOfClass(Monster.class, Arena.box())) {
			if (!m.entityTags().contains(TAG)) {
				m.discard();
			}
		}
	}

	private void tickHorror() {
		for (ServerPlayer p : deaths) {
			if (p == null) {
				continue;
			}
			if (roleOf(p) == Role.HERO) {
				finish(Role.VILLAIN, "Героя поймали");
				return;
			}
			Vec3 s = Arena.spawnB(); // злодей не умирает насовсем: вернём на место
			p.teleportTo(level, s.x, s.y, s.z, Set.of(), 90f, 0f, true);
		}
		deaths.clear();
		if (foeRespawn > 0 && --foeRespawn == 0) {
			spawnFoe();
		}
	}

	private static Journal withMaze(Journal j) {
		if (!j.broken.isEmpty()) {
			return j;
		}
		Journal c = new Journal(); // без сломанных блоков лабиринта нет, берём обычный мшистый кирпич
		c.animals.addAll(j.animals);
		c.peepers.addAll(j.peepers);
		c.fall = j.fall;
		c.broken.add(Blocks.MOSSY_STONE_BRICKS);
		return c;
	}

	private int keys() {
		int n = 0;
		var inv = players.get(0).getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).is(Items.GOLD_NUGGET)) {
				n += inv.getItem(i).getCount();
			}
		}
		return n;
	}

	/** Ключи лежат в случайных клетках лабиринта, на полу (не над дырой). */
	private void spawnKeys() {
		for (int i = 0; i < KEYS; i++) {
			for (int tries = 0; tries < 30; tries++) {
				int dx = -14 + 2 * (1 + level.getRandom().nextInt(13)), dz = -14 + 2 * level.getRandom().nextInt(15);
				if (level.getBlockState(Arena.CENTER.offset(dx, 0, dz)).isAir()) {
					continue;
				}
				ItemStack key = new ItemStack(Items.GOLD_NUGGET);
				key.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Ключ"));
				net.minecraft.world.entity.item.ItemEntity e = new net.minecraft.world.entity.item.ItemEntity(level, Arena.CENTER.getX() + dx + 0.5, Arena.CENTER.getY() + 1, Arena.CENTER.getZ() + dz + 0.5, key);
				e.setGlowingTag(true);
				level.addFreshEntity(e);
				break;
			}
		}
	}

	private void tickEscape() {
		tickHorror(); // поймали героя — победа злодея; монстр и злодей-игрок как в хорроре
		if (!finished && keys() >= KEYS) {
			finish(Role.HERO, "Герой собрал все ключи и сбежал");
		}
	}

	private void tickWaves() {
		tickHorror();
		if (!finished && tick >= 40 && waveMobs.stream().noneMatch(Mob::isAlive)) {
			if (wave >= WAVES_TOTAL) {
				finish(Role.HERO, "Все волны отбиты");
			} else {
				spawnWave(++wave);
			}
		}
	}

	private void spawnWave(int w) {
		overlay("Волна " + w + " из " + WAVES_TOTAL + "!");
		for (int i = 0; i < 2 + 2 * w; i++) {
			EntityType<? extends Mob> type = w == 3 && i % 4 == 0 ? EntityTypes.VINDICATOR : w >= 2 && i % 3 == 0 ? EntityTypes.SKELETON : EntityTypes.ZOMBIE;
			Vec3 b = Arena.spawnB();
			Mob m = spawn(type, new Vec3(b.x - 2 - level.getRandom().nextInt(6), b.y, b.z + level.getRandom().nextInt(9) - 4));
			if (m != null) {
				attr(m, Attributes.MAX_HEALTH, 20 + 4 * night);
				m.setHealth(m.getMaxHealth());
				m.setCustomName(Component.literal("Волна " + w));
				if (type == EntityTypes.SKELETON) {
					m.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
				}
				waveMobs.add(m);
			}
		}
	}

	private void tickFinale() {
		for (ServerPlayer p : deaths) {
			if (p != null) {
				deathCount++;
				Vec3 s = Arena.spawnA();
				p.teleportTo(level, s.x, s.y, s.z, Set.of(), -90f, 0f, true);
			}
		}
		deaths.clear();
		if (bossDead) {
			finish(Role.HERO, "Хозяин Энда повержен");
		} else if (deathCount >= MAX_DEATHS) {
			finish(Role.VILLAIN, "Хозяин Энда оказался сильнее");
		} else if (foe != null && !foe.isRemoved() && tick % 10 == 0) {
			Vec3 m = Arena.middle(); // эндермен телепортируется: не даём ему уйти с арены
			if (foe.getY() < Arena.CENTER.getY() - 3 || foe.distanceToSqr(m.x, m.y, m.z) > 400) {
				foe.teleportTo(m.x, m.y, m.z);
			}
			ServerPlayer t = nearest(foe);
			if (t != null) {
				foe.setTarget(t);
			}
		}
	}

	private void tickWestern() {
		phaseTick++;
		switch (phase) {
			case COUNTDOWN -> {
				deaths.clear();
				if (phaseTick == 1) {
					overlay("Раунд " + round + ". Ждите колокол...");
				}
				if (phaseTick >= bellAt) {
					ring();
				}
			}
			case FIGHT -> {
				if (!deaths.isEmpty()) {
					ServerPlayer dead = deaths.iterator().next(); // null — умер соперник-моб
					roundWon(dead == null ? Role.HERO : roleOf(dead) == Role.HERO ? Role.VILLAIN : Role.HERO);
				}
			}
			case PAUSE -> {
				deaths.clear();
				if (phaseTick >= 60) {
					nextRound();
				}
			}
		}
	}

	private void ring() {
		phase = Phase.FIGHT;
		phaseTick = 0;
		Vec3 m = Arena.middle();
		level.playSound(null, m.x, m.y, m.z, SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 5f, 1f);
		for (ServerPlayer p : players) {
			p.getInventory().add(new ItemStack(Items.ARROW, 6));
		}
		if (foe != null) {
			foe.setNoAi(false);
		}
		overlay("ЗВОН! Огонь!");
	}

	private void roundWon(Role r) {
		if (r == Role.HERO) {
			heroWins++;
		} else {
			villainWins++;
		}
		phase = Phase.PAUSE;
		phaseTick = 0;
		deaths.clear();
		say("Раунд " + round + " берёт " + r.ru + ". Счёт " + heroWins + ":" + villainWins);
		if (heroWins >= WINS_NEEDED || villainWins >= WINS_NEEDED) {
			finish(r, "Дуэль окончена");
		}
	}

	private void nextRound() {
		round++;
		phase = Phase.COUNTDOWN;
		phaseTick = 0;
		bellAt = 60 + level.getRandom().nextInt(80);
		for (int i = 0; i < players.size(); i++) {
			prepare(players.get(i), i == 0 ? Role.HERO : Role.VILLAIN);
		}
		if (players.size() == 1) {
			if (foe != null) {
				foe.discard();
			}
			spawnFoe();
		}
	}

	private void endByTime() {
		if (genre == Genre.FINALE) {
			finish(Role.VILLAIN, "Время вышло, Хозяин Энда выстоял");
		} else if (genre == Genre.ESCAPE || genre == Genre.WAVES) {
			finish(Role.VILLAIN, "Время вышло, герой не справился");
		} else if (genre == Genre.HORROR) {
			finish(Role.HERO, "Герой дожил до рассвета");
		} else if (heroWins != villainWins) {
			finish(heroWins > villainWins ? Role.HERO : Role.VILLAIN, "Время вышло, побеждает ведущий по счёту");
		} else {
			finish(null, "Время вышло, ничья");
		}
	}

	private void finish(Role w, String why) {
		finished = true;
		winner = w;
		say(why + ". " + (w == null ? "Победителя нет." : "Победил " + w.ru + "."));
	}

	/** Игрок вышел из игры или сон прерван: все, кто онлайн, возвращаются. */
	public void abort() {
		if (!finished) {
			finished = true;
			winner = null;
		}
	}

	/** Убирает мобов, возвращает игроков и чистит арену. false — кого-то вернуть не вышло, арену не трогаем. */
	public boolean cleanup() {
		for (Mob m : mobs) {
			m.discard();
		}
		boolean ok = true;
		for (ServerPlayer p : players) {
			if (!p.hasDisconnected() && !Snapshot.restore(p)) {
				ok = Snapshot.exists(p) ? false : ok; // false только если снимок есть, но не прочитался
			}
		}
		if (ok) {
			Arena.clear(level);
		}
		return ok;
	}

	/** Строка над панелью предметов для игрока. */
	public String hud(ServerPlayer p) {
		int left = Math.max(0, limit - tick) / 20;
		String t = genre.ru + " | " + (genre == Genre.FINALE ? "вы вместе" : roleOf(p).ru) + " | " + left / 60 + ":" + String.format("%02d", left % 60);
		return switch (genre) {
			case WESTERN -> t + " | раунд " + round + " | счёт " + heroWins + ":" + villainWins + " | " + (phase == Phase.FIGHT ? "ОГОНЬ!" : "ждите колокол");
			case ESCAPE -> t + " | ключи " + keys() + "/" + KEYS;
			case WAVES -> t + " | волна " + wave + "/" + WAVES_TOTAL;
			case FINALE -> t + " | смертей " + deathCount + "/" + MAX_DEATHS;
			default -> t;
		};
	}

	public String status() {
		int left = (limit - tick) / 20;
		String s = genre.ru + ", осталось " + left / 60 + ":" + String.format("%02d", left % 60);
		return genre == Genre.WESTERN ? s + ", счёт " + heroWins + ":" + villainWins : s;
	}

	private void say(String text) {
		for (ServerPlayer p : players) {
			p.sendSystemMessage(Component.literal(text));
		}
	}

	private void overlay(String text) {
		for (ServerPlayer p : players) {
			p.sendOverlayMessage(Component.literal(text));
		}
	}
}
