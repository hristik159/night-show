package com.nightshow;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Тайный дневник дня: что случилось, из чего ночью сделают сон. */
public final class Journal {
	/** Дневник текущего дня; события игроков пишутся только сюда и только пока {@link #recording}. */
	public static final Journal TODAY = new Journal();
	/** От этого падения (в единицах здоровья, 2 = одно сердце) считаем, что «сильно ударился». */
	static final float HARD_FALL = 5f;

	public final List<EntityType<?>> animals = new ArrayList<>(); // убитые животные
	public final List<Block> broken = new ArrayList<>(); // сломанные чужие блоки
	public final List<UUID> peepers = new ArrayList<>(); // кто лазил в чужие сундуки
	public float fall; // самое сильное падение за день
	public boolean recording;

	private final Map<BlockPos, UUID> owners = new HashMap<>(); // shortcut: только в памяти, после перезапуска сервера забывается
	private final List<Pending> pending = new ArrayList<>();

	private record Pending(ServerLevel level, BlockPos pos, Block block, UUID who, int tick) {}

	private int now;

	public static final List<String> SCENES = List.of("animal", "maze", "fall", "chest");

	/** Выдуманный день с одним событием, для команды /nightshow scene. */
	public static Journal demo(String scene, UUID player) {
		Journal j = new Journal();
		switch (scene) {
			case "animal" -> j.animals.add(net.minecraft.world.entity.EntityTypes.COW);
			case "maze" -> {
				j.broken.add(net.minecraft.world.level.block.Blocks.OAK_PLANKS);
				j.broken.add(net.minecraft.world.level.block.Blocks.COBBLESTONE);
			}
			case "fall" -> j.fall = 10f;
			case "chest" -> j.peepers.add(player);
			default -> throw new IllegalArgumentException(scene);
		}
		return j;
	}

	public void clear() {
		animals.clear();
		broken.clear();
		peepers.clear();
		owners.clear();
		pending.clear();
		fall = 0;
	}

	public boolean isEmpty() {
		return animals.isEmpty() && broken.isEmpty() && peepers.isEmpty() && fall < HARD_FALL;
	}

	public boolean hasFall() {
		return fall >= HARD_FALL;
	}

	/** Каждый тик: выясняем, встал ли блок, который игрок пытался поставить. */
	public void tick() {
		now++;
		for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
			Pending p = it.next();
			if (p.level.getBlockState(p.pos).is(p.block)) {
				owners.put(p.pos, p.who);
				it.remove();
			} else if (now - p.tick > 5) {
				it.remove();
			}
		}
	}

	void onUse(ServerPlayer player, net.minecraft.world.InteractionHand hand, net.minecraft.world.phys.BlockHitResult hit) {
		ServerLevel level = player.level();
		BlockPos clicked = hit.getBlockPos();
		BlockState state = level.getBlockState(clicked);
		if (state.getBlock() instanceof ChestBlock || state.getBlock() instanceof BarrelBlock) {
			UUID owner = owners.get(clicked);
			if (owner != null && !owner.equals(player.getUUID()) && !peepers.contains(player.getUUID())) {
				peepers.add(player.getUUID());
			}
		}
		if (player.getItemInHand(hand).getItem() instanceof BlockItem bi) {
			pending.add(new Pending(level, clicked.relative(hit.getDirection()), bi.getBlock(), player.getUUID(), now));
		}
	}

	void onBreak(ServerPlayer player, BlockPos pos, BlockState state) {
		UUID owner = owners.remove(pos);
		if (owner != null && !owner.equals(player.getUUID())) {
			broken.add(state.getBlock());
		}
	}

	public static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (TODAY.recording && player instanceof ServerPlayer sp) {
				TODAY.onUse(sp, hand, hit);
			}
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, be) -> {
			if (TODAY.recording && player instanceof ServerPlayer sp) {
				TODAY.onBreak(sp, pos, state);
			}
		});
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
			if (TODAY.recording && entity instanceof ServerPlayer && source.is(DamageTypes.FALL)) {
				TODAY.fall = Math.max(TODAY.fall, taken);
			}
		});
		ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((level, killer, killed, source) -> {
			if (TODAY.recording && killer instanceof ServerPlayer && killed instanceof Animal) {
				TODAY.animals.add(killed.getType());
			}
		});
	}
}
