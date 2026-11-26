package com.nightshow;

import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Необычные события в мире днём: каждую-две минуты что-нибудь странное. Только ванильные мобы и предметы. */
public final class Anomalies {
	private Anomalies() {}

	public static final List<String> NAMES = List.of("star", "gravity", "trader", "fog", "rain", "chicken", "speed");
	static final String GOLD = "nightshow_gold";

	private static int cooldown;
	private static final List<Entity> spawned = new ArrayList<>();

	public static void register() {
		// Золотая курица: когда её убили, из неё сыплется золото.
		ServerLivingEntityEvents.AFTER_DEATH.register((e, source) -> {
			if (e.entityTags().contains(GOLD) && e.level() instanceof ServerLevel l) {
				e.spawnAtLocation(l, new ItemStack(Items.GOLD_INGOT, 4));
				e.spawnAtLocation(l, new ItemStack(Items.DIAMOND, 1));
			}
		});
	}

	public static void reset(RandomSource r) {
		cooldown = 600 + r.nextInt(400); // первая аномалия через 30–50 секунд
	}

	/** Раз в 50–90 секунд, но не в последние 30 секунд дня. */
	public static void tick(MinecraftServer server, List<ServerPlayer> players, int dayTicksLeft) {
		if (players.isEmpty() || --cooldown > 0 || dayTicksLeft < 600) {
			return;
		}
		RandomSource r = server.overworld().getRandom();
		cooldown = 1000 + r.nextInt(800);
		trigger(players, NAMES.get(r.nextInt(NAMES.size())));
	}

	/** Убирает всё, что аномалии наколдовали (торговца, туманных монстров, курицу). */
	public static void clear() {
		for (Entity e : spawned) {
			e.discard();
		}
		spawned.clear();
	}

	public static boolean trigger(List<ServerPlayer> players, String name) {
		if (players.isEmpty()) {
			return false;
		}
		ServerPlayer p = players.get(0);
		ServerLevel level = p.level();
		RandomSource r = level.getRandom();
		switch (name) {
			case "star" -> {
				ItemStack[] loot = {new ItemStack(Items.DIAMOND, 2), new ItemStack(Items.GOLDEN_APPLE), new ItemStack(Items.ENDER_PEARL, 2), new ItemStack(Items.EXPERIENCE_BOTTLE, 6), new ItemStack(Items.IRON_INGOT, 8)};
				int dx = r.nextInt(41) - 20, dz = r.nextInt(41) - 20;
				BlockPos at = new BlockPos(p.getBlockX() + dx, p.getBlockY() + 40, p.getBlockZ() + dz);
				ItemEntity item = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, loot[r.nextInt(loot.length)]);
				item.setGlowingTag(true);
				level.addFreshEntity(item);
				announce(players, "Упала звезда! Светящийся предмет приземлится рядом с x=" + at.getX() + " z=" + at.getZ() + ".");
			}
			case "gravity" -> {
				for (ServerPlayer q : players) {
					q.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 1200, 2));
					q.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 1200, 0));
				}
				announce(players, "Лунная гравитация! Минуту вы прыгаете как на луне.");
			}
			case "trader" -> {
				Mob m = (Mob) EntityTypes.WANDERING_TRADER.spawn(level, surface(level, p.getBlockX() + 5, p.getBlockY(), p.getBlockZ() + 5), EntitySpawnReason.EVENT);
				if (m != null) {
					m.setCustomName(Component.literal("Странный торговец"));
					m.setPersistenceRequired();
					spawned.add(m);
				}
				announce(players, "Рядом бродит Странный торговец. До отбоя успейте обменяться!");
			}
			case "fog" -> {
				for (ServerPlayer q : players) {
					q.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 600, 0));
					for (int i = 0; i < 3; i++) {
						Mob z = EntityTypes.ZOMBIE.spawn(level, surface(level, q.getBlockX() + r.nextInt(15) - 7, q.getBlockY(), q.getBlockZ() + r.nextInt(15) - 7), EntitySpawnReason.EVENT);
						if (z != null) {
							z.setCustomName(Component.literal("Тень из тумана"));
							z.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN)); // чтобы не сгорела на солнце
							z.setPersistenceRequired();
							spawned.add(z);
						}
					}
				}
				announce(players, "Наползает туман, и в нём кто-то есть...");
			}
			case "rain" -> {
				ItemStack[] junk = {new ItemStack(Items.APPLE), new ItemStack(Items.BREAD), new ItemStack(Items.COAL), new ItemStack(Items.GOLD_NUGGET, 2), new ItemStack(Items.IRON_NUGGET, 3), new ItemStack(Items.ARROW, 3)};
				for (int i = 0; i < 24; i++) {
					level.addFreshEntity(new ItemEntity(level, p.getX() + r.nextInt(17) - 8, p.getY() + 25 + r.nextInt(6), p.getZ() + r.nextInt(17) - 8, junk[r.nextInt(junk.length)].copy()));
				}
				announce(players, "Дождь из предметов! Подбирайте.");
			}
			case "chicken" -> {
				Mob c = EntityTypes.CHICKEN.spawn(level, surface(level, p.getBlockX() + 4, p.getBlockY(), p.getBlockZ() - 4), EntitySpawnReason.EVENT);
				if (c != null) {
					c.getAttribute(Attributes.SCALE).setBaseValue(2.5);
					c.setCustomName(Component.literal("Золотая курица"));
					c.setGlowingTag(true);
					c.addTag(GOLD);
					c.setPersistenceRequired();
					spawned.add(c);
				}
				announce(players, "Появилась Золотая курица! Если её убить, из неё выпадет золото (но её брат-великан обидится).");
			}
			case "speed" -> {
				for (ServerPlayer q : players) {
					q.addEffect(new MobEffectInstance(MobEffects.SPEED, 800, 2));
				}
				announce(players, "Ураган скорости! Бегите!");
			}
			default -> {
				return false;
			}
		}
		return true;
	}

	/** Первая свободная клетка над землёй рядом с высотой y. */
	private static BlockPos surface(ServerLevel level, int x, int y, int z) {
		for (int yy = y + 8; yy > y - 12; yy--) {
			if (!level.getBlockState(new BlockPos(x, yy - 1, z)).isAir() && level.getBlockState(new BlockPos(x, yy, z)).isAir()) {
				return new BlockPos(x, yy, z);
			}
		}
		return new BlockPos(x, y, z);
	}

	private static void announce(List<ServerPlayer> players, String text) {
		for (ServerPlayer p : players) {
			p.sendSystemMessage(Component.literal("Аномалия: " + text).withStyle(ChatFormatting.GOLD));
		}
	}
}
