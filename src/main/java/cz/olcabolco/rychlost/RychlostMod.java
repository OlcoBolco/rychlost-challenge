package cz.olcabolco.rychlost;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionPredicates;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * „Minecraft, ale každou minutu jsem rychlejší“
 * Každý interval dostane hráč o úroveň vyšší efekt Speed.
 */
public class RychlostMod implements ModInitializer {

	/** Stav jednoho hráče ve výzvě. */
	private static final class Stav {
		int level = 0;
		int sekundy = 0;
	}

	private static final Map<UUID, Stav> HRACI = new HashMap<>();
	private static boolean vsichni = false; // výzva pro všechny (i nově připojené)
	private static boolean pauza = false;
	private static int interval = 60;       // sekund mezi zrychlením
	private static int max = 50;            // maximální úroveň Speed
	private static int tiky = 0;

	@Override
	public void onInitialize() {
		ServerTickEvents.END_SERVER_TICK.register(RychlostMod::tik);
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, environment) -> registrujPrikazy(dispatcher));
	}

	// ---------------------------------------------------------------- logika

	private static void tik(MinecraftServer server) {
		if (++tiky < 20) return; // jednou za sekundu
		tiky = 0;

		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			Stav s = HRACI.get(p.getUUID());
			if (s == null) {
				if (!vsichni) continue;
				s = new Stav();
				HRACI.put(p.getUUID(), s);
			}
			if (!pauza) {
				s.sekundy++;
				if (s.sekundy >= interval) {
					s.sekundy = 0;
					if (s.level < max) {
						s.level++;
						oznamZrychleni(p, s.level);
					}
				}
			}
			aplikuj(p, s.level);
			actionbar(p, s);
		}
	}

	/** Nastaví efekt Speed podle úrovně (a obnoví ho po smrti / mléku). */
	private static void aplikuj(ServerPlayer p, int level) {
		if (level <= 0) {
			p.removeEffect(MobEffects.SPEED);
			return;
		}
		int amp = Math.min(level, 255) - 1;
		MobEffectInstance akt = p.getEffect(MobEffects.SPEED);
		if (akt != null && akt.getAmplifier() == amp && akt.isInfiniteDuration()) return;
		if (akt != null) p.removeEffect(MobEffects.SPEED);
		// -1 = nekonečná délka; bez částic, s ikonou
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, -1, amp, false, false, true));
	}

	private static void titulek(ServerPlayer p, String nadpis, String podnadpis) {
		p.connection.send(new ClientboundSetTitlesAnimationPacket(5, 30, 10));
		p.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(podnadpis)));
		p.connection.send(new ClientboundSetTitleTextPacket(Component.literal(nadpis)));
	}

	private static void zvuk(ServerPlayer p, float vyska) {
		p.level().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.0F, vyska);
	}

	private static void oznamZrychleni(ServerPlayer p, int level) {
		titulek(p, "§6§lRYCHLEJI!", "§eRychlost §f§l" + level);
		zvuk(p, 1.5F);
	}

	private static void actionbar(ServerPlayer p, Stav s) {
		String txt = "§6⚡ Rychlost: §f§l" + s.level
				+ (s.level >= max ? " §7(max)"
				: pauza ? "   §7⏸ pauza"
				: "   §7⏱ další za §f" + (interval - s.sekundy) + " s");
		p.sendOverlayMessage(Component.literal(txt));
	}

	private static void start(ServerPlayer p) {
		HRACI.put(p.getUUID(), new Stav());
		aplikuj(p, 0);
		titulek(p, "§a§lSTART!", "§eKaždých " + interval + " s budeš rychlejší");
		zvuk(p, 2.0F);
	}

	// ---------------------------------------------------------------- příkazy

	private static void registrujPrikazy(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("rychlost")
				.requires(PermissionPredicates.require(Identifier.fromNamespaceAndPath("rychlost", "admin"), PermissionLevel.GAMEMASTERS))
				.executes(RychlostMod::napoveda)
				.then(Commands.literal("start").executes(ctx -> {
					HRACI.clear();
					vsichni = true;
					pauza = false;
					for (ServerPlayer p : ctx.getSource().getServer().getPlayerList().getPlayers()) start(p);
					return ok(ctx, "§aVýzva spuštěna pro všechny hráče.");
				}))
				.then(Commands.literal("ja").executes(ctx -> {
					ServerPlayer p = ctx.getSource().getPlayerOrException();
					pauza = false;
					start(p);
					return ok(ctx, "§aVýzva spuštěna jen pro tebe.");
				}))
				.then(Commands.literal("hrac")
						.then(Commands.argument("hrac", EntityArgument.player()).executes(ctx -> {
							ServerPlayer p = EntityArgument.getPlayer(ctx, "hrac");
							pauza = false;
							start(p);
							return ok(ctx, "§aVýzva spuštěna pro " + p.getScoreboardName() + ".");
						})))
				.then(Commands.literal("stop").executes(ctx -> {
					vsichni = false;
					pauza = false;
					for (ServerPlayer p : ctx.getSource().getServer().getPlayerList().getPlayers()) {
						if (HRACI.containsKey(p.getUUID())) {
							p.removeEffect(MobEffects.SPEED);
							p.sendOverlayMessage(Component.literal("§cVýzva ukončena"));
						}
					}
					HRACI.clear();
					return ok(ctx, "§cVýzva ukončena, rychlost vrácena na normál.");
				}))
				.then(Commands.literal("pauza").executes(ctx -> {
					pauza = true;
					return ok(ctx, "§eOdpočet pozastaven (rychlost zůstává).");
				}))
				.then(Commands.literal("pokracuj").executes(ctx -> {
					pauza = false;
					return ok(ctx, "§aOdpočet pokračuje.");
				}))
				.then(Commands.literal("interval")
						.then(Commands.argument("sekundy", IntegerArgumentType.integer(1, 3600)).executes(ctx -> {
							interval = IntegerArgumentType.getInteger(ctx, "sekundy");
							return ok(ctx, "§aZrychlení teď každých §f" + interval + " s§a.");
						})))
				.then(Commands.literal("max")
						.then(Commands.argument("uroven", IntegerArgumentType.integer(1, 255)).executes(ctx -> {
							max = IntegerArgumentType.getInteger(ctx, "uroven");
							return ok(ctx, "§aMaximální rychlost: §f" + max + "§a.");
						})))
				.then(Commands.literal("level")
						.then(Commands.argument("hrac", EntityArgument.player())
								.then(Commands.argument("uroven", IntegerArgumentType.integer(0, 255)).executes(ctx -> {
									ServerPlayer p = EntityArgument.getPlayer(ctx, "hrac");
									int n = IntegerArgumentType.getInteger(ctx, "uroven");
									Stav s = HRACI.computeIfAbsent(p.getUUID(), u -> new Stav());
									s.level = n;
									s.sekundy = 0;
									aplikuj(p, n);
									return ok(ctx, "§a" + p.getScoreboardName() + " má teď rychlost §f" + n + "§a.");
								}))))
		);
	}

	private static int ok(CommandContext<CommandSourceStack> ctx, String zprava) {
		ctx.getSource().sendSuccess(() -> Component.literal("§6[Rychlost] §r" + zprava), true);
		return 1;
	}

	private static int napoveda(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		String[] radky = {
				"§6[Rychlost] §ePříkazy:",
				"§f/rychlost start §7– spustí výzvu všem",
				"§f/rychlost ja §7– spustí výzvu jen tobě",
				"§f/rychlost hrac <jméno> §7– spustí výzvu jednomu hráči",
				"§f/rychlost stop §7– ukončí výzvu",
				"§f/rychlost pauza §7/ §fpokracuj §7– pozastaví / spustí odpočet",
				"§f/rychlost interval <s> §7– po kolika sekundách zrychlit (teď " + interval + ")",
				"§f/rychlost max <n> §7– maximální úroveň (teď " + max + ")",
				"§f/rychlost level <jméno> <n> §7– ručně nastaví úroveň"
		};
		for (String r : radky) ctx.getSource().sendSuccess(() -> Component.literal(r), false);
		return 1;
	}
}
