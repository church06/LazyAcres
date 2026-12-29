package dev.sdesolator.lazyacres.greenhouse;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** /greenhouse check [pos]. A position always examines the actual block, even if the operator holds seeds. */
public final class GreenhouseCommand {
	private GreenhouseCommand() {
	}

	public static void register(final CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("greenhouse")
			.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
			.then(Commands.literal("check")
				.executes(ctx -> check(ctx.getSource(), BlockPos.containing(ctx.getSource().getPosition()), true))
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.executes(ctx -> check(ctx.getSource(), BlockPosArgument.getLoadedBlockPos(ctx, "pos"), false)))));
	}

	private static int check(CommandSourceStack source, BlockPos pos, boolean here) {
		final ServerLevel level = source.getLevel();
		if (!level.isLoaded(pos)) {
			source.sendFailure(GreenhouseCheck.describe(new Greenhouse.Result(Greenhouse.Status.UNLOADED, 0, 0, pos)));
			return 0;
		}
		// The surface of farmland lies just below the next block's lower edge.
		if (here && level.getBlockState(pos).is(Blocks.FARMLAND)) pos = pos.above();
		BlockState state = level.getBlockState(pos);
		if (here && source.getEntity() instanceof ServerPlayer player
				&& player.getMainHandItem().getItem() instanceof BlockItem item
				&& Greenhouse.isCrop(item.getBlock().defaultBlockState())) {
			state = item.getBlock().defaultBlockState();
		}
		final Greenhouse.Result result = Greenhouse.evaluate(level, pos, false, state);
		final boolean outOfSeason = Greenhouse.isOutOfSeason(level, pos, state);
		final Component text = GreenhouseCheck.describe(result);
		final String label = !Greenhouse.isCrop(state) && result.climate() != null ? "[Room] "
			: "[" + state.getBlock().getName().getString() + (outOfSeason ? ", out of season] " : ", in season] ");
		source.sendSuccess(() -> Component.literal(label).append(text), false);
		return result.status().ok() ? 1 : 0;
	}
}
