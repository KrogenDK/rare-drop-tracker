package com.droptracker.client;

import net.minecraft.ChatFormatting;

/** Colours for each drop tier, matching how Hypixel colours them in chat. */
public final class RarityColors {
	private RarityColors() {}

	public static int argb(String rarity) {
		return switch (rarity == null ? "" : rarity) {
			case "RARE" -> 0xFF5555FF;
			case "VERY RARE" -> 0xFFAA00AA;
			case "CRAZY RARE" -> 0xFFFF55FF;
			case "INSANE" -> 0xFFFF5555;
			case "PRAY TO RNGESUS", "RNGESUS INCARNATE" -> 0xFFFF55FF;
			case "PET" -> 0xFFFFAA00;
			case "SACK" -> 0xFF55FFFF;
			case "NUCLEUS" -> 0xFFFF55FF;
			case "CHEST" -> 0xFFFFAA00;
			case "OWNED" -> 0xFF8FB8C9;
			default -> 0xFF55FF55;
		};
	}

	public static ChatFormatting chat(String rarity) {
		return switch (rarity == null ? "" : rarity) {
			case "RARE" -> ChatFormatting.BLUE;
			case "VERY RARE" -> ChatFormatting.DARK_PURPLE;
			case "CRAZY RARE", "PRAY TO RNGESUS", "RNGESUS INCARNATE" -> ChatFormatting.LIGHT_PURPLE;
			case "INSANE" -> ChatFormatting.RED;
			case "PET" -> ChatFormatting.GOLD;
			case "SACK" -> ChatFormatting.AQUA;
			case "NUCLEUS" -> ChatFormatting.LIGHT_PURPLE;
			case "CHEST" -> ChatFormatting.GOLD;
			case "OWNED" -> ChatFormatting.DARK_AQUA;
			default -> ChatFormatting.GREEN;
		};
	}
}
