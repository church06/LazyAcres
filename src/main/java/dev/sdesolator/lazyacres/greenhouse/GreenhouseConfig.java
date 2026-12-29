package dev.sdesolator.lazyacres.greenhouse;

import dev.sdesolator.lazyacres.autofarm.AcresConfig;

/** Greenhouse settings from the shared Lazy Acres configuration. */
public final class GreenhouseConfig {
	/** Largest number of connected inside cells a greenhouse room may have. */
	public static int maxRoomVolume = 8192;
	/** Skylight level at the crop that counts as enough daylight. */
	public static int minSkyLight = 10;
	/** Light a Sun Lamp gives within lampFullRadius blocks sideways; one level less per block further out. */
	public static int lampLight = 15;
	public static int lampFullRadius = 2;
	/** The lamp must hang this many blocks above the crop. */
	public static int lampMinAbove = 1;
	public static int lampMaxAbove = 6;
	/** Turn off Serene Seasons' "below the underground level and out of sky = always fertile" rule. */
	public static boolean disableUndergroundExemption = true;
	/** How long (game ticks) a found room is trusted without changes; block changes clear it at once. */
	public static int roomCacheTicks = 1200;
	/** How long a failed check (open or oversized space) is trusted; block changes in that space clear it at once. */
	public static int failCacheTicks = 1200;

	/** Temperatures use the Serene Seasons biome scale multiplied by ten. */
	public static boolean temperature = true;
	/** Maximum thickness of an internal partition, measured along the face normal. */
	private static final int DEFAULT_INTERNAL_DEPTH = 2;
	public static int internalDepth = DEFAULT_INTERNAL_DEPTH;
	public static double winterMin = 0, springMin = 4, autumnMin = 4, summerMin = 7;
	public static double heatCap = 10, sunHeat = 36, lampHeat = 2400, furnaceHeat = 2400;
	private static final double DEFAULT_GLASS_LOSS = 10;
	public static double glassLoss = DEFAULT_GLASS_LOSS, defaultLoss = 4, stoneLoss = 2, woodLoss = 1.5, insulatedLoss = 1;

	private GreenhouseConfig() {
	}

	public static void load(AcresConfig config) {
		maxRoomVolume = config.number("greenhouse_max_room_volume", 8192, 64, 65536);
		minSkyLight = config.number("greenhouse_min_sky_light", 10, 0, 15);
		lampLight = config.number("greenhouse_lamp_light", 15, 1, 15);
		lampFullRadius = config.number("greenhouse_lamp_full_radius", 2, 0, 16);
		lampMinAbove = config.number("greenhouse_lamp_min_above", 1, 1, 32);
		lampMaxAbove = config.number("greenhouse_lamp_max_above", 6, lampMinAbove, 32);
		disableUndergroundExemption = config.flag("greenhouse_disable_underground_exemption", true);
		roomCacheTicks = config.number("greenhouse_room_cache_ticks", 1200, 20, 72000);
		failCacheTicks = config.number("greenhouse_fail_cache_ticks", 1200, 1, 72000);
		temperature = config.flag("greenhouse_temperature", true);
		winterMin = config.decimal("greenhouse_min_winter", 0, -100, 100);
		springMin = config.decimal("greenhouse_min_spring", 4, -100, 100);
		autumnMin = config.decimal("greenhouse_min_autumn", 4, -100, 100);
		summerMin = config.decimal("greenhouse_min_summer", 7, -100, 100);
		heatCap = config.decimal("greenhouse_heat_cap", 10, 0, 100);
		sunHeat = config.decimal("greenhouse_heat_sunlight", 36, 0, 100000);
		lampHeat = config.decimal("greenhouse_heat_sun_lamp", 2400, 0, 100000);
		furnaceHeat = config.decimal("greenhouse_heat_furnace", 2400, 0, 100000);
		glassLoss = config.decimal("greenhouse_loss_glass", DEFAULT_GLASS_LOSS, 0.01, 100);
		defaultLoss = config.decimal("greenhouse_loss_default", 4, 0.01, 100);
		stoneLoss = config.decimal("greenhouse_loss_stone", 2, 0.01, 100);
		woodLoss = config.decimal("greenhouse_loss_wood", 1.5, 0.01, 100);
		insulatedLoss = config.decimal("greenhouse_loss_insulated", 1, 0.01, 100);
		internalDepth = config.number("greenhouse_internal_depth", DEFAULT_INTERNAL_DEPTH, 1, 8);
	}
}
