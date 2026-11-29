package com.goat.feurcalc;

import com.cobblemon.mod.common.api.moves.MoveTemplate;
import com.cobblemon.mod.common.api.types.ElementalType;
import com.cobblemon.mod.common.client.gui.battle.BattleGUI;
import com.cobblemon.mod.common.client.gui.battle.subscreen.BattleSwitchPokemonSelection;
import com.goat.feurmod.ui.Theme;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Sur l'écran de combat de Cobblemon : un bouton "Feurcalc" en haut au centre, et juste en dessous
 * un résumé des dégâts de tes attaques contre l'adversaire en face (et sa meilleure attaque contre toi).
 */
public final class BattleHud {
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("feurcalc.json");
    private static final int BUTTON_H = 14;
    private static final int ROW = 12;
    private static final int SIDE_TILES = 146; // place prise par les cadres des Pokémon à gauche et à droite
    private static final int COL_W = 170; // largeur d'un cadre quand les deux tiennent côte à côte

    private static Boolean hudVisible;

    private BattleHud() {
    }

    public static void attach(Screen screen) {
        ScreenEvents.afterRender(screen).register((s, graphics, mouseX, mouseY, tickDelta) -> render(s, graphics, mouseX, mouseY));
        ScreenMouseEvents.allowMouseClick(screen).register((s, mouseX, mouseY, button) -> {
            if (overToggle(s, mouseX, mouseY)) {
                click();
                setHudVisible(!hudVisible());
                return false;
            }
            if (!overButton(s, mouseX, mouseY)) {
                return true;
            }
            click();
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
                setHudVisible(!hudVisible());
            } else {
                FeurcalcClient.openScreen(Minecraft.getInstance(), s);
            }
            return false;
        });
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, key, scancode, modifiers) -> {
            if (FeurcalcClient.openKey != null && FeurcalcClient.openKey.matches(key, scancode)) {
                FeurcalcClient.openScreen(Minecraft.getInstance(), s);
                return false;
            }
            if (FeurcalcClient.hudKey != null && FeurcalcClient.hudKey.matches(key, scancode)) {
                click();
                setHudVisible(!hudVisible());
                return false;
            }
            return true;
        });
    }

    private static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    private static String buttonLabel() {
        String key = FeurcalcClient.openKey != null ? FeurcalcClient.openKey.getTranslatedKeyMessage().getString() : "J";
        return "Feurcalc [" + key + "]";
    }

    private static int buttonW(Font font) {
        return font.width(buttonLabel()) + 14;
    }

    /** Le bouton à côté de Feurcalc : masque / affiche le résumé, avec sa touche. */
    private static String toggleLabel() {
        String key = FeurcalcClient.hudKey != null ? FeurcalcClient.hudKey.getTranslatedKeyMessage().getString() : "H";
        return Names.tr(hudVisible() ? "feurcalc.hud.hide" : "feurcalc.hud.show", key);
    }

    private static int toggleW(Font font) {
        return font.width(toggleLabel()) + 14;
    }

    /** Les deux boutons sont centrés ensemble : Feurcalc puis Masquer. */
    private static int buttonX(Screen s, Font font) {
        return (s.width - buttonW(font) - 4 - toggleW(font)) / 2;
    }

    private static boolean overButton(Screen s, double mx, double my) {
        Font font = Minecraft.getInstance().font;
        int x = buttonX(s, font);
        return mx >= x && mx < x + buttonW(font) && my >= 3 && my < 3 + BUTTON_H;
    }

    private static boolean overToggle(Screen s, double mx, double my) {
        Font font = Minecraft.getInstance().font;
        int x = buttonX(s, font) + buttonW(font) + 4;
        return mx >= x && mx < x + toggleW(font) && my >= 3 && my < 3 + BUTTON_H;
    }

    private static void render(Screen s, GuiGraphics g, int mouseX, int mouseY) {
        Font font = Minecraft.getInstance().font;
        CalcState state = CalcState.INSTANCE;
        List<Consumer<GuiGraphics>> icons = new ArrayList<>();
        List<Consumer<GuiGraphics>> texts = new ArrayList<>();

        g.pose().pushPose();
        g.pose().translate(0, 0, 200);

        // Bouton
        int bw = buttonW(font);
        int bx = buttonX(s, font);
        boolean hover = overButton(s, mouseX, mouseY);
        Theme.rect(g, bx, 3, bw, BUTTON_H, 3, hover ? 0xF0283240 : 0xE0141A21);
        Theme.outline(g, bx, 3, bw, BUTTON_H, 2, hover ? Theme.ACCENT : Theme.withAlpha(Theme.ACCENT, 0x90));
        String label = buttonLabel();
        texts.add(gg -> gg.drawString(font, label, bx + 7, 6, Theme.GOLD, false));
        int tw = toggleW(font);
        int tx2 = bx + bw + 4;
        boolean hoverToggle = overToggle(s, mouseX, mouseY);
        Theme.rect(g, tx2, 3, tw, BUTTON_H, 3, hoverToggle ? 0xF0283240 : 0xE0141A21);
        Theme.outline(g, tx2, 3, tw, BUTTON_H, 2, hoverToggle ? Theme.ACCENT : 0xFF29323E);
        String toggleLabel = toggleLabel();
        texts.add(gg -> gg.drawString(font, toggleLabel, tx2 + 7, 6, 0xFFC8D0D8, false));

        // Menu des switchs ouvert : "Qui envoyer ?" (toute ton équipe contre l'adversaire) à la place du résumé
        List<net.minecraft.network.chat.Component> teamTip = null;
        boolean switching = false;
        try {
            switching = s instanceof BattleGUI gui && gui.getCurrentActionSelection() instanceof BattleSwitchPokemonSelection;
        } catch (Throwable ignored) {
            // version de Cobblemon différente : pas de tableau
        }
        int teamW = Math.min(250, s.width - 2 * SIDE_TILES);
        boolean showTeam = switching && hudVisible() && teamW >= 170 && state.inBattle && !state.b.isEmpty();
        if (showTeam) {
            TeamMatchups.want();
            int tx = (s.width - teamW) / 2;
            TeamPanel.Result result = TeamPanel.draw(g, font, tx, 3 + BUTTON_H + 2, teamW, mouseX, mouseY, 0xE8111720);
            List<TeamMatchups.Row> rows = TeamMatchups.rows();
            if (result.hovered() >= 0 && result.hovered() < rows.size()) {
                teamTip = TeamPanel.tooltip(rows.get(result.hovered()), false);
            }
        }

        // Résumé : à gauche tes attaques contre l'adversaire, à droite ses attaques (révélées ou probables) contre toi.
        // Pas assez de place entre les cadres des Pokémon : l'une sous l'autre.
        int gap = s.width - 2 * SIDE_TILES;
        boolean twoColumns = gap >= 2 * COL_W + 6;
        int w = twoColumns ? COL_W : Math.min(190, gap);
        boolean show = !showTeam && hudVisible() && w >= 120 && state.inBattle && !state.a.isEmpty() && !state.b.isEmpty()
                && state.side(true) != null;
        if (show) {
            int top = 3 + BUTTON_H + 2;
            int leftX = twoColumns ? s.width / 2 - 3 - w : (s.width - w) / 2;
            // Chaque cadre : le nom du Pokémon et ses PV, puis ses attaques (dégâts sur celui d'en face)
            String mine = name(state.a) + " (" + state.a.hpPercent + "%)";
            int h = drawSide(g, font, icons, texts, leftX, top, w, mine, 0xFF9AD0FF, state.a.hpPercent, state.a, true, null);
            BattleLog.Revealed revealed = BattleLog.forMon(state.b);
            String theirs = name(state.b) + " (" + state.b.hpPercent + "%)"
                    + (state.oppActiveCount() >= 2
                    ? "  " + Names.tr("feurcalc.hud.target", state.oppSlot() + 1, state.oppActiveCount()) : "");
            drawSide(g, font, icons, texts, twoColumns ? s.width / 2 + 3 : leftX, twoColumns ? top : top + h + 2, w,
                    theirs, 0xFFFF9AA8, state.b.hpPercent, state.b, false, revealed);
        }

        g.flush();
        for (Consumer<GuiGraphics> op : icons) {
            op.accept(g);
        }
        g.flush();
        for (Consumer<GuiGraphics> op : texts) {
            op.accept(g);
        }
        g.flush();
        g.pose().popPose();

        if (teamTip != null && !hover) {
            List<net.minecraft.util.FormattedCharSequence> lines = new ArrayList<>();
            for (net.minecraft.network.chat.Component c : teamTip) {
                lines.addAll(font.split(c, 260));
            }
            g.renderTooltip(font, lines, mouseX, mouseY);
        }
        if (hover) {
            List<net.minecraft.network.chat.Component> tip = List.of(
                    net.minecraft.network.chat.Component.translatable("feurcalc.hud.button.1"),
                    net.minecraft.network.chat.Component.translatable("feurcalc.hud.button.2"));
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    private static String name(MonState m) {
        return m.displayName.isEmpty() ? m.species.getTranslatedName().getString() : m.displayName;
    }

    /**
     * Un cadre : en-tête (qui contre qui, PV de la cible) puis les 4 attaques de l'attaquant avec dégâts et KO.
     * revealed != null : attaques de l'adversaire, en gris tant qu'elles ne sont que probables (set Smogon).
     * Renvoie la hauteur du cadre.
     */
    private static int drawSide(GuiGraphics g, Font font, List<Consumer<GuiGraphics>> icons, List<Consumer<GuiGraphics>> texts,
                                int x, int y, int w, String header, int headerColor, int targetHp,
                                MonState attacker, boolean sideA, @org.jetbrains.annotations.Nullable BattleLog.Revealed revealed) {
        CalcState state = CalcState.INSTANCE;
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            if (!attacker.moves[i].isEmpty()) {
                slots.add(i);
            }
        }
        int h = (1 + Math.max(1, slots.size())) * ROW + 6;
        Theme.rect(g, x, y, w, h, 3, 0xE0111720);
        Theme.outline(g, x, y, w, h, 2, 0xFF29323E);
        int ty = y + 3;
        final int hy = ty;
        texts.add(gg -> gg.drawString(font, Ui.ellipsize(font, header, w - 10), x + 5, hy + 1, headerColor, false));
        Theme.bar(g, x + 5, ty + 10, w - 10, 2, targetHp / 100F, Theme.hpColor(targetHp), Theme.TRACK);
        ty += ROW + 1;
        if (slots.isEmpty()) {
            final int ry = ty;
            texts.add(gg -> gg.drawString(font, "…", x + 15, ry, 0xFF8A949E, false));
        }
        for (int slot : slots) {
            final int ry = ty;
            String id = attacker.moves[slot];
            MoveTemplate template = Names.move(id);
            if (template != null) {
                ElementalType type = template.getElementalType();
                icons.add(gg -> Ui.typeIcon(gg, type, x + 5, ry + 1, 8));
            }
            JsonObject r = state.move(sideA, slot);
            String result = resultText(r);
            int color = resultColor(r);
            int resultW = font.width(result);
            double max = CalcState.getDouble(r, "maxPct", 0);
            if (max > 0) {
                int barW = (int) Math.round((w - 20) * Math.min(100, max) / 100.0);
                Theme.rect(g, x + 15, ry + 9, Math.max(2, barW), 2, 1, Theme.withAlpha(color, 0xB0));
            }
            boolean probable = revealed != null && !revealed.moves.contains(Names.toId(id));
            String name = Ui.ellipsize(font, Names.moveName(id) + (probable ? " ?" : ""), w - 22 - resultW - 6);
            int nameColor = probable ? 0xFF9AA3AD : 0xFFFFFFFF;
            texts.add(gg -> {
                gg.drawString(font, name, x + 15, ry, nameColor, false);
                gg.drawString(font, result, x + w - 5 - resultW, ry, color, false);
            });
            ty += ROW;
        }
        return h;
    }

    private static String resultText(JsonObject r) {
        if (r == null) {
            return "…";
        }
        if (!r.has("known") || !r.get("known").getAsBoolean()) {
            return "?";
        }
        if ("Status".equals(CalcState.getString(r, "category"))) {
            return Names.tr("feurcalc.moves.status");
        }
        double min = CalcState.getDouble(r, "minPct", 0);
        double max = CalcState.getDouble(r, "maxPct", 0);
        if (max <= 0) {
            return "0%";
        }
        String ko = Names.koText(CalcState.getInt(r, "koN", 0), CalcState.getDouble(r, "koChance", 0));
        return String.format(Locale.ROOT, "%.0f–%.0f%%", min, max) + (ko.isEmpty() ? "" : " " + ko);
    }

    private static int resultColor(JsonObject r) {
        if (r == null || CalcState.getDouble(r, "maxPct", 0) <= 0) {
            return 0xFF8A949E;
        }
        return Names.koColor(CalcState.getInt(r, "koN", 0), CalcState.getDouble(r, "koChance", 0));
    }

    // ---------------------------------------------------------------------------------------
    // Préférence : résumé affiché ou non (clic droit sur le bouton)

    public static boolean hudVisible() {
        if (hudVisible == null) {
            hudVisible = true;
            try {
                if (Files.exists(CONFIG)) {
                    JsonObject o = JsonParser.parseString(Files.readString(CONFIG, StandardCharsets.UTF_8)).getAsJsonObject();
                    if (o.has("resumeEnCombat")) {
                        hudVisible = o.get("resumeEnCombat").getAsBoolean();
                    }
                }
            } catch (Exception ignored) {
                // valeur par défaut
            }
        }
        return hudVisible;
    }

    public static void setHudVisible(boolean visible) {
        hudVisible = visible;
        try {
            JsonObject o = new JsonObject();
            o.addProperty("resumeEnCombat", visible);
            Files.createDirectories(CONFIG.getParent());
            Files.writeString(CONFIG, o.toString(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // pas grave
        }
    }
}
