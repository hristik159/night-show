package com.nightshow;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Арена сна: площадка высоко над миром, далеко от всего. После сна убирается. */
public final class Arena {
	private Arena() {}

	/** Центр пола. Пол на этой высоте, стены вокруг. */
	public static final BlockPos CENTER = new BlockPos(30000, 250, 30000);
	static final int R = 15; // стены на расстоянии R, внутри 29 x 29
	static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	public static Vec3 spawnA() {
		return new Vec3(CENTER.getX() - 14 + 0.5, CENTER.getY() + 1, CENTER.getZ() + 0.5);
	}

	public static Vec3 spawnB() {
		return new Vec3(CENTER.getX() + 14 + 0.5, CENTER.getY() + 1, CENTER.getZ() + 0.5);
	}

	public static Vec3 middle() {
		return new Vec3(CENTER.getX() + 0.5, CENTER.getY() + 1, CENTER.getZ() + 0.5);
	}

	public static AABB box() {
		return new AABB(CENTER.getX() - R - 1, CENTER.getY() - 40, CENTER.getZ() - R - 1, CENTER.getX() + R + 2, CENTER.getY() + 12, CENTER.getZ() + R + 2);
	}

	static void load(ServerLevel level) {
		for (int cx = (CENTER.getX() - R - 1) >> 4; cx <= (CENTER.getX() + R + 1) >> 4; cx++) {
			for (int cz = (CENTER.getZ() - R - 1) >> 4; cz <= (CENTER.getZ() + R + 1) >> 4; cz++) {
				level.getChunk(cx, cz);
			}
		}
	}

	private static void set(ServerLevel level, int dx, int dy, int dz, BlockState state) {
		level.setBlock(CENTER.offset(dx, dy, dz), state, FLAGS);
	}

	/** Всё убирает: блоки и существ (кроме игроков). */
	public static void clear(ServerLevel level) {
		load(level);
		for (Entity e : level.getEntities((Entity) null, box(), x -> !(x instanceof Player))) {
			e.discard();
		}
		BlockState air = Blocks.AIR.defaultBlockState();
		for (int dx = -R - 1; dx <= R + 1; dx++) {
			for (int dz = -R - 1; dz <= R + 1; dz++) {
				for (int dy = -1; dy <= 10; dy++) {
					BlockPos p = CENTER.offset(dx, dy, dz);
					if (!level.getBlockState(p).isAir()) {
						level.setBlock(p, air, FLAGS | Block.UPDATE_SUPPRESS_DROPS);
					}
				}
			}
		}
	}

	/** Строит арену и сцены из журнала. {@code open} — в лабиринте больше проходов (для вестерна). */
	public static void build(ServerLevel level, Journal journal, boolean open) {
		clear(level);
		RandomSource rnd = level.getRandom();
		BlockState floor = Blocks.STONE_BRICKS.defaultBlockState();
		BlockState wall = Blocks.DEEPSLATE_BRICKS.defaultBlockState();
		for (int dx = -R; dx <= R; dx++) {
			for (int dz = -R; dz <= R; dz++) {
				set(level, dx, 0, dz, floor);
				if (Math.abs(dx) == R || Math.abs(dz) == R) {
					for (int dy = 1; dy <= 8; dy++) {
						set(level, dx, dy, dz, wall);
					}
				}
			}
		}
		if (!journal.broken.isEmpty()) {
			maze(level, journal.broken, rnd, open);
		}
		if (journal.hasFall()) {
			holes(level, rnd);
		}
		if (!journal.peepers.isEmpty()) {
			set(level, 0, 1, 0, Blocks.CHEST.defaultBlockState());
		}
	}

	/** Лабиринт из блоков, которые сломали. Клетки на чётных координатах 0..28, стены между ними. */
	static void maze(ServerLevel level, List<Block> pool, RandomSource rnd, boolean open) {
		int n = 29;
		boolean[][] free = new boolean[n][n];
		Deque<int[]> stack = new ArrayDeque<>();
		free[0][0] = true;
		stack.push(new int[] {0, 0});
		int[][] dirs = {{2, 0}, {-2, 0}, {0, 2}, {0, -2}};
		while (!stack.isEmpty()) {
			int[] c = stack.peek();
			List<int[]> next = new ArrayList<>();
			for (int[] d : dirs) {
				int x = c[0] + d[0], z = c[1] + d[1];
				if (x >= 0 && z >= 0 && x < n && z < n && !free[x][z]) {
					next.add(new int[] {x, z});
				}
			}
			if (next.isEmpty()) {
				stack.pop();
				continue;
			}
			int[] t = next.get(rnd.nextInt(next.size()));
			free[(c[0] + t[0]) / 2][(c[1] + t[1]) / 2] = true;
			free[t[0]][t[1]] = true;
			stack.push(t);
		}
		for (int x = 0; x < n; x++) {
			for (int z = 0; z < n; z++) {
				boolean passage = (x + z) % 2 == 1; // стена между двумя клетками (а не столбик на углу)
				if (open && passage && rnd.nextFloat() < 0.35f) {
					free[x][z] = true;
				}
				if (!free[x][z]) {
					BlockState block = pool.get(rnd.nextInt(pool.size())).defaultBlockState();
					for (int dy = 1; dy <= 3; dy++) {
						set(level, x - 14, dy, z - 14, block);
					}
				}
			}
		}
	}

	/** Пропасть поперёк арены с мостом посередине и дыры в полу. Места появления игроков не трогаем. */
	static void holes(ServerLevel level, RandomSource rnd) {
		BlockState air = Blocks.AIR.defaultBlockState();
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -14; dz <= 14; dz++) {
				if (Math.abs(dz) > 1) {
					set(level, dx, 0, dz, air);
				}
			}
		}
		for (int i = 0; i < 8; i++) {
			int hx = rnd.nextInt(21) - 10, hz = rnd.nextInt(25) - 12; // hx в -10..10: далеко от точек появления на ±14
			if (Math.abs(hx) <= 4 && Math.abs(hz) <= 4) {
				continue; // центр (мост, сундук, великан) не трогаем
			}
			int size = 2 + rnd.nextInt(2);
			for (int x = 0; x < size; x++) {
				for (int z = 0; z < size; z++) {
					set(level, hx + x, 0, hz + z, air);
				}
			}
		}
	}
}
