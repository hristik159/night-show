package com.nightshow;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** /nightshow start | stop | sleep | status | test <horror|western> | scene <animal|maze|fall|chest> */
public final class Commands {
	private Commands() {}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		LiteralArgumentBuilder<CommandSourceStack> root = net.minecraft.commands.Commands.literal("nightshow");
		root.then(net.minecraft.commands.Commands.literal("start").executes(c -> result(c.getSource(), Game.start(c.getSource().getServer()), "Сеанс начался. Первый день!")));
		root.then(net.minecraft.commands.Commands.literal("stop").executes(c -> {
			Game.stop(c.getSource().getServer());
			return result(c.getSource(), null, "Сеанс остановлен, все вещи на месте.");
		}));
		root.then(net.minecraft.commands.Commands.literal("sleep").executes(c -> result(c.getSource(), Game.sleepNow(c.getSource().getServer()), "Время вперёд!")));
		root.then(net.minecraft.commands.Commands.literal("status").executes(c -> result(c.getSource(), null, Game.status())));

		LiteralArgumentBuilder<CommandSourceStack> test = net.minecraft.commands.Commands.literal("test");
		for (Dream.Genre g : Dream.Genre.values()) {
			// /nightshow test <жанр> [ночь 1-6]: чем больше номер ночи, тем сильнее монстр
			test.then(net.minecraft.commands.Commands.literal(g.name().toLowerCase())
				.executes(c -> runTest(c.getSource(), g, 1))
				.then(net.minecraft.commands.Commands.argument("night", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 6))
					.executes(c -> runTest(c.getSource(), g, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "night")))));
		}
		root.then(test);

		LiteralArgumentBuilder<CommandSourceStack> scene = net.minecraft.commands.Commands.literal("scene");
		for (String s : Journal.SCENES) {
			scene.then(net.minecraft.commands.Commands.literal(s).executes(c -> {
				ServerPlayer p = c.getSource().getPlayerOrException();
				return result(c.getSource(), Game.test(c.getSource().getServer(), p, Dream.Genre.HORROR, Journal.demo(s, p.getUUID()), 0), "Пробная сцена «" + s + "» (хоррор).");
			}));
		}
		root.then(scene);
		d.register(root);
	}

	private static int runTest(CommandSourceStack src, Dream.Genre g, int night) throws CommandSyntaxException {
		ServerPlayer p = src.getPlayerOrException();
		return result(src, Game.test(src.getServer(), p, g, new Journal(), night - 1), "Пробный сон: " + g.ru + ", ночь " + night + ". Вместо друга будет моб.");
	}

	private static int result(CommandSourceStack src, String error, String ok) {
		if (error != null) {
			src.sendFailure(Component.literal(error));
			return 0;
		}
		src.sendSuccess(() -> Component.literal(ok), true);
		return 1;
	}
}
