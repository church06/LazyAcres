package dev.sdesolator.lazyacres.greenhouse;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Greenhouse rule (server side).
 *
 * <p>Out-of-season crops need a closed room, enough light and (when enabled) enough heat. Closed: a flood
 * fill from the crop through every cell air can pass never reaches a cell open to the sky, never leaves the build
 * height and stays within {@link GreenhouseConfig#maxRoomVolume} cells. Air passes between two cells unless either
 * block has a full face toward the other ({@link GreenhouseSeasons#SEALS} always block, {@link GreenhouseSeasons#LEAKS}
 * never do). Light: skylight at the crop of at least {@link GreenhouseConfig#minSkyLight}, or a lit Sun Lamp that
 * touches the same room and hangs above the crop within the configured range.
 *
 * <p>Rooms are cached and shared by every crop inside them. Any change to a block in or around a room that changes how
 * air passes, insulation, heat sources or roof exposure clears that room. Cache time is a fallback.
 */
public final class Greenhouse {
	public enum Status {
		OK_SKY, OK_LAMP, LEAK, TOO_LARGE, UNLOADED, DARK, COLD;

		public boolean ok() {
			return this == OK_SKY || this == OK_LAMP;
		}
	}

	/** Shared across crops. Temperature units are ten times the Serene Seasons biome temperature. */
	public record Climate(double outside, double inside, double heat, double loss, double cap) {
		public boolean meets(double minimum) {
			return inside + 1e-6 >= minimum; // SS returns float; an exact threshold must pass.
		}
	}

	/**
	 * @param where the cell open to the sky for {@link Status#LEAK}, the lamp for {@link Status#OK_LAMP}, else null
	 */
	public record Result(Status status, int volume, int skyLight, BlockPos where, int lampLight,
		Climate climate, Double minimum) {
		public Result(Status status, int volume, int skyLight, BlockPos where, int lampLight) {
			this(status, volume, skyLight, where, lampLight, null, null);
		}

		public Result(final Status status, final int volume, final int skyLight, final BlockPos where) {
			this(status, volume, skyLight, where, 0);
		}
	}

	private static final class Room {
		final LongOpenHashSet cells;
		final List<BlockPos> lamps;
		final RoomHeat heat;
		final int minX, minY, minZ, maxX, maxY, maxZ;
		final long expires;

		Room(final LongOpenHashSet cells, final List<BlockPos> lamps, final int[] box, final long expires, RoomHeat heat) {
			this.cells = cells;
			this.lamps = lamps;
			this.heat = heat;
			this.minX = box[0] - 1;
			this.minY = box[1] - 1;
			this.minZ = box[2] - 1;
			this.maxX = box[3] + 1;
			this.maxY = box[4] + 1;
			this.maxZ = box[5] + 1;
			this.expires = expires;
		}

		boolean around(final BlockPos pos) {
			return pos.getX() >= this.minX && pos.getX() <= this.maxX && pos.getY() >= this.minY && pos.getY() <= this.maxY
				&& pos.getZ() >= this.minZ && pos.getZ() <= this.maxZ;
		}
	}

	/**
	 * A failed check, shared by every cell the failed scan visited (all crops in the same open or oversized space get the
	 * same answer). {@code box} is the scanned area: a block change inside it forgets the failure at once.
	 */
	private static final class Failure {
		final Result result;
		final long expires;
		final int[] box;
		final LongOpenHashSet cells;
		boolean dead;

		Failure(final Result result, final long expires, final int[] box, final LongOpenHashSet cells) {
			this.result = result;
			this.expires = expires;
			this.box = box;
			this.cells = cells;
		}

		boolean around(final BlockPos pos) {
			return pos.getX() >= this.box[0] - 1 && pos.getX() <= this.box[3] + 1 && pos.getY() >= this.box[1] - 1
				&& pos.getY() <= this.box[4] + 1 && pos.getZ() >= this.box[2] - 1 && pos.getZ() <= this.box[5] + 1;
		}
	}

	private static final class LevelCache {
		final Long2ObjectOpenHashMap<Room> byCell = new Long2ObjectOpenHashMap<>();
		final List<Room> rooms = new ArrayList<>();
		final Long2ObjectOpenHashMap<Failure> failures = new Long2ObjectOpenHashMap<>();
		/** Chunk section -> failures whose scanned area touches it, so a block change can forget them. */
		final Long2ObjectOpenHashMap<List<Failure>> failuresBySection = new Long2ObjectOpenHashMap<>();
		long lastPrune;

		void putFailure(final Failure failure) {
			final LongIterator cells = failure.cells.iterator();
			while (cells.hasNext()) {
				final Failure old = this.failures.put(cells.nextLong(), failure);
				if (old != null && old != failure) {
					this.kill(old);
				}
			}
			final int[] b = failure.box;
			for (int sx = (b[0] - 1) >> 4; sx <= (b[3] + 1) >> 4; sx++) {
				for (int sy = (b[1] - 1) >> 4; sy <= (b[4] + 1) >> 4; sy++) {
					for (int sz = (b[2] - 1) >> 4; sz <= (b[5] + 1) >> 4; sz++) {
						this.failuresBySection.computeIfAbsent(SectionPos.asLong(sx, sy, sz), k -> new ArrayList<>())
							.add(failure);
					}
				}
			}
		}

		/** Drop a failure from the cell map; its section entries are cleaned up lazily. */
		void kill(final Failure failure) {
			if (failure.dead) {
				return;
			}
			failure.dead = true;
			final LongIterator cells = failure.cells.iterator();
			while (cells.hasNext()) {
				final long cell = cells.nextLong();
				if (this.failures.get(cell) == failure) {
					this.failures.remove(cell);
				}
			}
		}

		void forgetFailuresAround(final BlockPos pos) {
			final long section = SectionPos.asLong(pos);
			final List<Failure> list = this.failuresBySection.get(section);
			if (list == null) {
				return;
			}
			list.removeIf(failure -> {
				if (failure.dead) {
					return true;
				}
				if (failure.around(pos)) {
					this.kill(failure);
					return true;
				}
				return false;
			});
			if (list.isEmpty()) {
				this.failuresBySection.remove(section);
			}
		}

		void remove(final Room room) {
			final LongIterator it = room.cells.iterator();
			while (it.hasNext()) {
				final long cell = it.nextLong();
				if (this.byCell.get(cell) == room) {
					this.byCell.remove(cell);
				}
			}
		}

		void prune(final long now) {
			if (now - this.lastPrune < 200L) {
				return;
			}
			this.lastPrune = now;
			for (final Iterator<Room> it = this.rooms.iterator(); it.hasNext();) {
				final Room room = it.next();
				if (room.expires <= now) {
					this.remove(room);
					it.remove();
				}
			}
			for (final Failure failure : new ArrayList<>(this.failures.values())) {
				if (failure.expires <= now) {
					this.kill(failure);
				}
			}
			for (final Iterator<List<Failure>> it = this.failuresBySection.values().iterator(); it.hasNext();) {
				final List<Failure> list = it.next();
				list.removeIf(failure -> failure.dead);
				if (list.isEmpty()) {
					it.remove();
				}
			}
		}
	}

	private static final Map<Level, LevelCache> CACHES = new WeakHashMap<>();
	private static final long UNLOADED_RETRY_TICKS = 100L;

	private Greenhouse() {
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Season helpers

	static boolean isCrop(BlockState state) {
		return GreenhouseSeasons.SEASONS != null && GreenhouseSeasons.SEASONS.isCrop(state);
	}

	/** True when Serene Seasons treats this block as a seasonal crop that is out of season here and now. */
	public static boolean isOutOfSeason(final Level level, final BlockPos pos, final BlockState state) {
		return GreenhouseSeasons.SEASONS != null && GreenhouseSeasons.SEASONS.isOutOfSeason(level, pos, state);
	}

	public static boolean isGreenhouse(final Level level, final BlockPos crop) {
		return evaluate(level, crop, true).status().ok();
	}

	/**
	 * Sun Lamp light at {@code pos} (0 when none). Plants use it in place of their real light level when it is
	 * brighter, for the vanilla growth and survival checks, because block light alone fades long before the lamp's
	 * stated area ends. Server only.
	 */
	public static int lampLight(final Level level, final BlockPos pos) {
		return level.isClientSide() ? 0 : evaluate(level, pos, true).lampLight();
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Evaluation

	/** Full check for the crop at {@code crop}. {@code useCache = false} rescans (and refreshes the cache). */
	public static Result evaluate(final Level level, final BlockPos crop, final boolean useCache) {
		return evaluate(level, crop, useCache, null);
	}

	/** Held seeds can be checked against a room without placing them or changing cached crop requirements. */
	static Result evaluate(Level level, BlockPos crop, boolean useCache, BlockState heldCrop) {
		final long now = level.getGameTime();
		final LevelCache cache = CACHES.computeIfAbsent(level, l -> new LevelCache());
		cache.prune(now);
		final long key = crop.asLong();

		final Room cached = cache.byCell.get(key);
		if (cached != null) {
			if (useCache && cached.expires > now) {
				return light(level, crop, cached, heldCrop);
			}
			cache.remove(cached);
			cache.rooms.remove(cached);
		}
		final Failure failure = cache.failures.get(key);
		if (failure != null) {
			if (useCache && failure.expires > now) {
				return failure.result;
			}
			cache.kill(failure);
		}

		final Scan scan = scan(level, crop);
		if (scan.failure != null) {
			// an unloaded neighbour may load any moment: retry soon, and only for this crop
			final boolean unloaded = scan.failure.status() == Status.UNLOADED;
			final LongOpenHashSet cells = unloaded ? new LongOpenHashSet(new long[] {key}) : scan.cells;
			cells.add(key);
			cache.putFailure(new Failure(scan.failure,
				now + (unloaded ? UNLOADED_RETRY_TICKS : GreenhouseConfig.failCacheTicks), scan.box, cells));
			return scan.failure;
		}
		final Room room = new Room(scan.cells, scan.lamps, scan.box, now + GreenhouseConfig.roomCacheTicks, scan.heat);
		cache.rooms.add(room);
		final LongIterator it = room.cells.iterator();
		while (it.hasNext()) {
			cache.byCell.put(it.nextLong(), room);
		}
		return light(level, crop, room, heldCrop);
	}

	private static Result light(final Level level, final BlockPos crop, final Room room, BlockState heldCrop) {
		final int volume = room.cells.size();
		final int sky = level.getBrightness(LightLayer.SKY, crop);
		// brightest lit Sun Lamp of this room that hangs above the crop
		int lampLight = 0;
		BlockPos best = null;
		for (final BlockPos lamp : room.lamps) {
			final int above = lamp.getY() - crop.getY();
			if (above < GreenhouseConfig.lampMinAbove || above > GreenhouseConfig.lampMaxAbove) {
				continue;
			}
			final int light = lampLightAt(lamp, crop);
			if (light <= lampLight) {
				continue;
			}
			final BlockState state = level.getBlockState(lamp);
			if (state.is(GreenhouseSeasons.SUN_LAMPS) && isLit(state)) {
				lampLight = light;
				best = lamp;
			}
		}
		Status status = sky >= GreenhouseConfig.minSkyLight ? Status.OK_SKY
			: lampLight >= GreenhouseConfig.minSkyLight ? Status.OK_LAMP : Status.DARK;
		if (status == Status.OK_SKY) best = null;
		if (room.heat == null) return new Result(status, volume, sky, best, lampLight);
		Climate climate = room.heat.climate(level);
		BlockState state = heldCrop != null ? heldCrop : level.getBlockState(crop);
		Double minimum = GreenhouseSeasons.SEASONS.minimum(state);
		if (status.ok() && minimum != null && !climate.meets(minimum) && isOutOfSeason(level, crop, state)) {
			status = Status.COLD;
		}
		// A cold room still lights plants for vanilla survival; only the seasonal exemption is withheld.
		return new Result(status, volume, sky, best, lampLight, climate, minimum);
	}

	/**
	 * Sun Lamp light reaching a crop: {@link GreenhouseConfig#lampLight} on the square of
	 * {@link GreenhouseConfig#lampFullRadius} blocks around the spot under the lamp (5x5 by default), then fading like
	 * vanilla light, one level per block walked along the ground (diagonals count as two steps).
	 */
	public static int lampLightAt(final BlockPos lamp, final BlockPos crop) {
		final int r = GreenhouseConfig.lampFullRadius;
		final int dx = Math.max(0, Math.abs(lamp.getX() - crop.getX()) - r);
		final int dz = Math.max(0, Math.abs(lamp.getZ() - crop.getZ()) - r);
		return Math.max(0, GreenhouseConfig.lampLight - dx - dz);
	}

	static boolean isLit(final BlockState state) {
		return !state.hasProperty(RedstoneLampBlock.LIT) || state.getValue(RedstoneLampBlock.LIT);
	}

	private static final class Scan {
		Result failure;
		RoomHeat heat;
		LongOpenHashSet cells;
		List<BlockPos> lamps;
		int[] box;
	}

	private static Scan scan(final Level level, final BlockPos start) {
		final Scan scan = new Scan();
		final int max = GreenhouseConfig.maxRoomVolume;
		final LongOpenHashSet visited = new LongOpenHashSet();
		final RoomHeat.Boundary boundary = temperatureEnabled() ? new RoomHeat.Boundary() : null;
		final LongOpenHashSet lampCells = new LongOpenHashSet();
		final List<BlockPos> lamps = new ArrayList<>();
		final LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
		final int[] box = {start.getX(), start.getY(), start.getZ(), start.getX(), start.getY(), start.getZ()};
		final BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
		visited.add(start.asLong());
		queue.enqueue(start.asLong());

		scan.box = box;
		scan.cells = visited;
		while (!queue.isEmpty()) {
			final BlockPos pos = BlockPos.of(queue.dequeueLong());
			if (!level.isLoaded(pos)) {
				scan.failure = new Result(Status.UNLOADED, visited.size(), 0, pos);
				return scan;
			}
			// open to the sky: nothing at all above this cell
			if (pos.getY() >= level.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ())) {
				scan.failure = new Result(Status.LEAK, visited.size(), 0, pos);
				// the opening can be closed anywhere above this cell, so let changes up to the sky reach this failure
				box[0] = Math.min(box[0], pos.getX());
				box[2] = Math.min(box[2], pos.getZ());
				box[3] = Math.max(box[3], pos.getX());
				box[5] = Math.max(box[5], pos.getZ());
				box[4] = level.getMaxY();
				return scan;
			}
			final BlockState state = level.getBlockState(pos);
			for (final Direction dir : Direction.values()) {
				next.setWithOffset(pos, dir);
				final long nextKey = next.asLong();
				if (visited.contains(nextKey)) {
					continue;
				}
				if (level.isOutsideBuildHeight(next)) {
					scan.failure = new Result(Status.LEAK, visited.size(), 0, pos);
					return scan;
				}
				if (!level.isLoaded(next)) {
					scan.failure = new Result(Status.UNLOADED, visited.size(), 0, next.immutable());
					return scan;
				}
				final BlockState nextState = level.getBlockState(next);
				if (nextState.is(GreenhouseSeasons.SUN_LAMPS) && lampCells.add(nextKey)) {
					lamps.add(next.immutable());
				}
				final boolean innerSeal = closes(level, pos, state, dir);
				if (innerSeal || closes(level, next, nextState, dir.getOpposite())) {
					if (boundary != null) boundary.add(nextKey, dir, innerSeal);
					continue;
				}
				visited.add(nextKey);
				if (visited.size() > max) {
					scan.failure = new Result(Status.TOO_LARGE, visited.size(), 0, null);
					return scan;
				}
				box[0] = Math.min(box[0], next.getX());
				box[1] = Math.min(box[1], next.getY());
				box[2] = Math.min(box[2], next.getZ());
				box[3] = Math.max(box[3], next.getX());
				box[4] = Math.max(box[4], next.getY());
				box[5] = Math.max(box[5], next.getZ());
				queue.enqueue(nextKey);
			}
		}
		if (boundary != null) {
			BlockPos center = new BlockPos((box[0] + box[3]) >> 1, (box[1] + box[4]) >> 1, (box[2] + box[5]) >> 1);
			scan.heat = new RoomHeat(level, center, visited, boundary, box[1]);
		}
		scan.cells = visited;
		scan.lamps = lamps;
		scan.box = box;
		return scan;
	}

	/** Whether the block at {@code pos} stops air on its {@code face} side. */
	static boolean closes(final Level level, final BlockPos pos, final BlockState state, final Direction face) {
		if (state.is(GreenhouseSeasons.LEAKS)) {
			return false;
		}
		if (state.is(GreenhouseSeasons.SEALS)) {
			return true;
		}
		final VoxelShape shape = state.getCollisionShape(level, pos);
		return !shape.isEmpty() && Block.isFaceFull(shape, face);
	}

	/** Bit mask of the faces through which the block stops air; 64 = always closed. */
	private static int sealMask(final Level level, final BlockPos pos, final BlockState state) {
		if (state.is(GreenhouseSeasons.LEAKS)) {
			return 0;
		}
		if (state.is(GreenhouseSeasons.SEALS)) {
			return 64;
		}
		final VoxelShape shape = state.getCollisionShape(level, pos);
		if (shape.isEmpty()) {
			return 0;
		}
		int mask = 0;
		for (final Direction dir : Direction.values()) {
			if (Block.isFaceFull(shape, dir)) {
				mask |= 1 << dir.ordinal();
			}
		}
		return mask;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Cache invalidation

	static boolean temperatureEnabled() {
		return GreenhouseConfig.temperature && GreenhouseSeasons.SEASONS != null;
	}

	static void clearCache() {
		CACHES.clear();
	}

	static void unload(Level level, ChunkPos chunk) {
		final LevelCache cache = CACHES.get(level);
		if (cache == null) return;
		cache.rooms.removeIf(room -> {
			if (room.maxX < chunk.getMinBlockX() || room.minX > chunk.getMaxBlockX()
				|| room.maxZ < chunk.getMinBlockZ() || room.minZ > chunk.getMaxBlockZ()) return false;
			cache.remove(room);
			return true;
		});
	}

	/** Called for every block change in a loaded server chunk. */
	public static void onBlockChanged(final Level level, final BlockPos pos, final BlockState oldState,
		final BlockState newState) {
		final LevelCache cache = CACHES.get(level);
		if (cache == null || cache.rooms.isEmpty() && cache.failuresBySection.isEmpty()) {
			return;
		}
		final boolean lampChanged = oldState.is(GreenhouseSeasons.SUN_LAMPS) != newState.is(GreenhouseSeasons.SUN_LAMPS);
		final boolean geometry = lampChanged || sealMask(level, pos, oldState) != sealMask(level, pos, newState);
		final boolean thermal = temperatureEnabled() && !cache.rooms.isEmpty();
		final boolean material = thermal && !geometry && RoomHeat.changed(oldState, newState);
		final boolean shade = thermal && (geometry || oldState.is(Blocks.SNOW) != newState.is(Blocks.SNOW)
			|| oldState.propagatesSkylightDown() != newState.propagatesSkylightDown()
			|| oldState.getLightDampening() != newState.getLightDampening());
		if (!geometry && !material && !shade) return;
		for (final Iterator<Room> it = cache.rooms.iterator(); it.hasNext();) {
			final Room room = it.next();
			if (((geometry || material) && room.around(pos)) || (shade && room.heat != null && room.heat.aboveRoof(pos))) {
				cache.remove(room);
				it.remove();
			}
		}
		if (geometry) cache.forgetFailuresAround(pos);
	}
}
