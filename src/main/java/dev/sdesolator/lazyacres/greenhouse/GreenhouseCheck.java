package dev.sdesolator.lazyacres.greenhouse;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Sneak and right-click a seasonal crop with an empty hand to see whether it is in a working greenhouse. */
public final class GreenhouseCheck {
	private static final DustParticleOptions YELLOW = new DustParticleOptions(0xFFD84A, 1.2F);

	private GreenhouseCheck() {
	}

	public static InteractionResult onUseBlock(final Player player, final Level level, final InteractionHand hand,
		final BlockHitResult hit) {
		if (hand != InteractionHand.MAIN_HAND || !player.isShiftKeyDown() || !player.getMainHandItem().isEmpty()) {
			return InteractionResult.PASS;
		}
		final BlockPos pos = hit.getBlockPos();
		final BlockState state = level.getBlockState(pos);
		if (!Greenhouse.isCrop(state)) {
			return InteractionResult.PASS;
		}
		if (!(level instanceof ServerLevel serverLevel) || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.SUCCESS;
		}
		final Greenhouse.Result result = Greenhouse.isOutOfSeason(level, pos, state) ? Greenhouse.evaluate(level, pos, false)
			: null;
		serverPlayer.sendSystemMessage(describe(result));
		if (result != null && result.status() == Greenhouse.Status.OK_LAMP && result.where() != null) {
			final BlockPos lamp = result.where();
			serverLevel.sendParticles(serverPlayer, YELLOW, true, false, lamp.getX() + 0.5, lamp.getY() - 0.1,
				lamp.getZ() + 0.5, 12, 0.3, 0.05, 0.3, 0.0);
		}
		return InteractionResult.SUCCESS;
	}

	/** Message for a check result; null means the crop is in season. */
	public static Component describe(final Greenhouse.Result result) {
		if (result == null) {
			return Component.translatableWithFallback("lazy_acres.greenhouse.check.in_season",
				"这株作物现在当季，露天就能长，不需要温室。");
		}
		var message = switch (result.status()) {
			case OK_SKY -> Component.translatableWithFallback("lazy_acres.greenhouse.check.ok_sky",
				"温室正常：封闭（房间 %s 格），天光 %s / %s。", result.volume(), result.skyLight(),
				GreenhouseConfig.minSkyLight);
			case OK_LAMP -> Component.translatableWithFallback("lazy_acres.greenhouse.check.ok_lamp",
				"温室正常：封闭（房间 %s 格），太阳灯光照 %s / %s（灯在 %s）。", result.volume(), result.lampLight(),
				GreenhouseConfig.minSkyLight, xyz(result.where()));
			case LEAK -> Component.translatableWithFallback("lazy_acres.greenhouse.check.leak",
				"温室没有封闭，漏风坐标为 %s。", xyz(result.where()));
			case TOO_LARGE -> Component.translatableWithFallback("lazy_acres.greenhouse.check.too_large",
				"不是温室：房间超过 %s 格，太大了，请用墙或楼板分隔。", GreenhouseConfig.maxRoomVolume);
			case UNLOADED -> Component.translatableWithFallback("lazy_acres.greenhouse.check.unloaded",
				"暂时判断不了：房间延伸到了没加载的区块。");
			case COLD -> Component.translatableWithFallback("lazy_acres.greenhouse.check.cold",
				"房间封闭且光照充足，但温度偏低，反季作物暂停生长。");
			case DARK -> Component.translatableWithFallback("lazy_acres.greenhouse.check.dark",
				"封闭了（房间 %1$s 格），但光照不够：天光 %2$s / %3$s，太阳灯光照 %4$s。太阳灯正下方 %5$s×%6$s 范围是 %7$s，再往外像原版光照一样每走一格减 1，灯要挂在作物上方 %8$s～%9$s 格。", result.volume(), result.skyLight(),
				GreenhouseConfig.minSkyLight, result.lampLight(), GreenhouseConfig.lampFullRadius * 2 + 1,
				GreenhouseConfig.lampFullRadius * 2 + 1, GreenhouseConfig.lampLight, GreenhouseConfig.lampMinAbove,
				GreenhouseConfig.lampMaxAbove);
		};
		var climate = result.climate();
		if (climate == null) return message;
		message.append(Component.translatableWithFallback("lazy_acres.greenhouse.check.climate",
			"\n室外 %s，室内 %s，总热量 %s，总散热 %s，升温上限 %s。",
			number(climate.outside()), number(climate.inside()), number(climate.heat()), number(climate.loss()),
			number(climate.cap())));
		if (result.minimum() != null) {
			message.append(climate.meets(result.minimum())
				? Component.translatableWithFallback("lazy_acres.greenhouse.check.warm", " 反季最低温 %s，已达标。", number(result.minimum()))
				: Component.translatableWithFallback("lazy_acres.greenhouse.check.cool", " 反季最低温 %s，未达标。", number(result.minimum())));
		}
		return message;
	}

	private static String number(double value) {
		return String.format(Locale.ROOT, "%.2f", value);
	}

	private static String xyz(final BlockPos pos) {
		return pos == null ? "?" : pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
	}
}
