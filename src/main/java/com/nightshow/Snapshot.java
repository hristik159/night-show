package com.nightshow;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;

/**
 * Снимок игрока на диске: инвентарь, опыт, здоровье, еда, режим игры и место.
 * Пока файл снимка существует, игрок считается «находящимся во сне».
 */
public final class Snapshot {
	private Snapshot() {}

	private static Path file(MinecraftServer server, UUID id) {
		return server.getWorldPath(LevelResource.ROOT).resolve("nightshow").resolve("snapshots").resolve(id + ".dat");
	}

	public static boolean exists(ServerPlayer p) {
		return Files.exists(file(p.level().getServer(), p.getUUID()));
	}

	/** Сохраняет игрока. Уже существующий снимок НЕ перезаписывается: в нём настоящее состояние. */
	public static void save(ServerPlayer p) throws IOException {
		Path file = file(p.level().getServer(), p.getUUID());
		if (Files.exists(file)) {
			return;
		}
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, p.registryAccess());
		p.getInventory().save(out.list("Inventory", ItemStackWithSlot.CODEC));
		out.putInt("Slot", p.getInventory().getSelectedSlot());
		out.putInt("XpLevel", p.experienceLevel);
		out.putFloat("XpP", p.experienceProgress);
		out.putInt("XpTotal", p.totalExperience);
		out.putFloat("Health", p.getHealth());
		out.putInt("Food", p.getFoodData().getFoodLevel());
		out.putFloat("Saturation", p.getFoodData().getSaturationLevel());
		out.putString("Mode", p.gameMode.getGameModeForPlayer().getSerializedName());
		out.putString("Dim", p.level().dimension().identifier().toString());
		out.putDouble("X", p.getX());
		out.putDouble("Y", p.getY());
		out.putDouble("Z", p.getZ());
		out.putFloat("Yaw", p.getYRot());
		out.putFloat("Pitch", p.getXRot());
		CompoundTag tag = out.buildResult();

		Files.createDirectories(file.getParent());
		Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		NbtIo.writeCompressed(tag, tmp);
		Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
	}

	/** Возвращает игрока как было. Файл удаляется только после успешного возврата. */
	public static boolean restore(ServerPlayer p) {
		MinecraftServer server = p.level().getServer();
		Path file = file(server, p.getUUID());
		if (!Files.exists(file)) {
			return false;
		}
		CompoundTag tag;
		try {
			tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
		} catch (IOException e) {
			NightShow.LOGGER.error("Не удалось прочитать снимок {}", file, e);
			return false;
		}
		ValueInput in = TagValueInput.create(ProblemReporter.DISCARDING, p.registryAccess(), tag);

		Inventory inv = p.getInventory();
		inv.clearContent();
		inv.load(in.listOrEmpty("Inventory", ItemStackWithSlot.CODEC));
		inv.setSelectedSlot(in.getIntOr("Slot", 0));
		p.removeAllEffects();
		p.clearFire();
		p.fallDistance = 0;
		p.experienceLevel = in.getIntOr("XpLevel", 0);
		p.experienceProgress = in.getFloatOr("XpP", 0f);
		p.totalExperience = in.getIntOr("XpTotal", 0);
		p.setGameMode(GameType.byName(in.getStringOr("Mode", "survival"), GameType.SURVIVAL));

		ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse(in.getStringOr("Dim", "minecraft:overworld"))));
		if (level == null) {
			level = server.getLevel(Level.OVERWORLD);
		}
		p.teleportTo(level, in.getDoubleOr("X", 0), in.getDoubleOr("Y", 100), in.getDoubleOr("Z", 0), Set.of(), in.getFloatOr("Yaw", 0f), in.getFloatOr("Pitch", 0f), true);
		p.setHealth(in.getFloatOr("Health", 20f));
		p.getFoodData().setFoodLevel(in.getIntOr("Food", 20));
		p.getFoodData().setSaturation(in.getFloatOr("Saturation", 5f));

		try {
			Files.delete(file);
		} catch (IOException e) {
			NightShow.LOGGER.error("Игрок возвращён, но снимок не удалён: {}", file, e);
		}
		return true;
	}
}
