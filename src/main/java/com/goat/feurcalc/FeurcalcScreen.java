package com.goat.feurcalc;

import com.cobblemon.mod.common.api.abilities.AbilityTemplate;
import com.cobblemon.mod.common.api.abilities.Abilities;
import com.cobblemon.mod.common.api.moves.MoveTemplate;
import com.cobblemon.mod.common.api.moves.Moves;
import com.cobblemon.mod.common.api.pokemon.Natures;
import com.cobblemon.mod.common.api.pokemon.PokemonSpecies;
import com.cobblemon.mod.common.api.pokemon.moves.Learnset;
import com.cobblemon.mod.common.api.types.ElementalType;
import com.cobblemon.mod.common.api.types.ElementalTypes;
import com.cobblemon.mod.common.client.CobblemonClient;
import com.cobblemon.mod.common.client.gui.battle.BattleGUI;
import com.cobblemon.mod.common.pokemon.FormData;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.cobblemon.mod.common.pokemon.Nature;
import com.cobblemon.mod.common.pokemon.Species;
import com.goat.feurmod.ui.Theme;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/**
 * Le calculateur façon Showdex : à gauche toi (A), à droite l'adversaire (B), le terrain en haut.
 * Tout est modifiable : Pokémon, niveau, PV, talent, objet, nature, Téra, statut, attaques, IV, EV, boosts.
 * Ligne "Set" : les sets Smogon et le set le plus joué sur Showdown (comme Showdex).
 */
public final class FeurcalcScreen extends Screen {
    // Couleurs : le thème commun de Feurmod (façon Showdex)
    private static final int C_LABEL = Theme.LABEL;
    private static final int C_TEXT = Theme.TEXT;
    private static final int C_DIM = Theme.MUTED;
    private static final int C_TITLE = Theme.GOLD;
    private static final int C_CHIP = Theme.CARD;
    private static final int C_HOVER = Theme.CARD_HOVER;
    private static final int C_ON = Theme.ON;
    private static final int C_PLUS = 0xFFFF9A8A;
    private static final int C_MINUS = 0xFF8AB4FF;

    // Colonnes du tableau des stats (relatives au bord intérieur du panneau), calculées dans init()
    private static final int COL_IV_W = 22;
    private static final int COL_EV_W = 28;
    private int colBaseRight = 66;
    private int colIv = 74;
    private int colEv = 101;
    private int colStatRight = 160;
    private int colBoost = 168;
    /** Boutons de boost : [−] [+1] [+] */
    private int boostStep = 11;
    private int boostGap = 2;

    // Espacements (un peu plus serrés sur les petits écrans)
    /** Barre du haut sur deux étages : en-tête (titre, état, actions) puis bande du terrain. */
    private static final int TOP_BAR_H = 33;
    /** Colonne du milieu (météo, champ, effets, actions) entre les deux panneaux, quand l'écran est assez large. */
    private static final int MID_W = 86;
    private boolean midMode;
    private int midX;
    private int topGap = 7;
    /** Hauteur des pastilles dans une ligne de rowH (le reste fait l'espace entre deux lignes). */
    private int chipH = 13;
    /** Largeur des étiquettes "Talent", "Nature"... et "Set" / "PV". */
    private int infoLabelW = 40;
    private int smallLabelW = 22;
    private int bandH = 23;

    @Nullable private final Screen parent;
    private final CalcState state = CalcState.INSTANCE;

    // Mise en page
    private int x0;
    private int contentW;
    private int topY;
    private int panelY;
    private int panelW;
    private int panelH;
    private int rowH;
    private final Layout[] layouts = {new Layout(), new Layout()};

    private static final class Layout {
        int panelX;
        int x;
        int w;
        int headerY;
        int setY;
        int hpY;
        int infoY;
        int movesY;
        int statsY;
        int sideY;
    }

    // Champs de saisie
    private final EditBox[][] ivBoxes = new EditBox[2][6];
    private final EditBox[][] evBoxes = new EditBox[2][6];
    private final EditBox[] levelBoxes = new EditBox[2];
    private final EditBox[] hpBoxes = new EditBox[2];
    private final List<NumberBox> numberBoxes = new ArrayList<>();
    private boolean syncingBoxes;

    private record NumberBox(EditBox box, IntSupplier getter, IntConsumer setter, int min, int max, int step, int side,
                             boolean spread, int x, int y, int w, int h) {
    }

    // Zones cliquables, refaites à chaque image
    private record Hit(int x, int y, int w, int h, Runnable left, @Nullable Runnable right) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<Hit> hits = new ArrayList<>();
    private final List<Consumer<GuiGraphics>> iconOps = new ArrayList<>();
    private final List<Consumer<GuiGraphics>> textOps = new ArrayList<>();
    @Nullable private List<Component> tooltip;

    @Nullable private Picker picker;
    /** Panneau "Qui envoyer ?" ouvert. */
    private boolean teamOpen;
    private int teamX;
    private int teamY;
    private int teamW;
    private int teamHovered = -1;
    /** Le mode double ajoute une ligne (Coup d'Main, Garde-Ami) : la mise en page en dépend. */
    private boolean layoutDoubles;
    private static final int C_REVEALED = 0xFF8FE3A0;
    private final Map<String, FormData> pickerForms = new HashMap<>();

    public FeurcalcScreen(@Nullable Screen parent) {
        super(Component.translatable("feurcalc.title"));
        this.parent = parent;
        CalcEngine.warmUp();
        SmogonSets.load();
        state.tick();
    }

    private MonState mon(int side) {
        return side == 0 ? state.a : state.b;
    }

    private FieldState.Side fieldSide(int side) {
        return side == 0 ? state.field.a : state.field.b;
    }

    // =======================================================================================
    // Construction

    @Override
    protected void init() {
        numberBoxes.clear();
        picker = null;

        // Largeur : deux panneaux séparés par un vrai espace
        int panelGap = width >= 520 ? 10 : 6;
        midMode = width - 12 >= 2 * 250 + MID_W + 2 * panelGap;
        if (midMode) {
            contentW = Math.min(width - 12, 600 + MID_W + 2 * panelGap);
            x0 = (width - contentW) / 2;
            panelW = (contentW - MID_W - 2 * panelGap) / 2;
            midX = x0 + panelW + panelGap;
        } else {
            contentW = Math.min(width - 12, 600);
            x0 = (width - contentW) / 2;
            panelW = (contentW - panelGap) / 2;
        }
        int barH = midMode ? 0 : TOP_BAR_H;
        int pad = panelW >= 260 ? 7 : 5;

        // Hauteur : version aérée si l'écran est assez grand, sinon version compacte
        layoutDoubles = state.field.doubles;
        int rows = layoutDoubles ? 19 : 18; // Vampigraine / Salaison ; en double : une ligne de plus pour Coup d'Main / Garde-Ami
        boolean roomy = true;
        int fixed = 91; // tout ce qui n'est pas une ligne de rowH (marges, en-tête, Set, PV, séparateurs)
        topGap = midMode ? 0 : 7;
        int avail = height - 8 - barH - topGap;
        rowH = (avail - fixed) / rows;
        if (rowH < 12) {
            roomy = false;
            fixed = 68;
            topGap = midMode ? 0 : 4;
            avail = height - 4 - barH - topGap;
            rowH = (avail - fixed) / rows;
        }
        rowH = Mth.clamp(rowH, 10, 16);
        chipH = rowH - (rowH >= 13 ? 3 : 2);
        panelH = fixed + rows * rowH;

        // Centré verticalement
        int total = barH + topGap + panelH;
        topY = Math.max(2, (height - total) / 2);
        panelY = topY + barH + topGap;

        // Largeur des étiquettes : la plus longue + un espace
        infoLabelW = 0;
        for (String key : new String[]{"feurcalc.ability", "feurcalc.item", "feurcalc.nature", "feurcalc.tera",
                "feurcalc.status", "feurcalc.speed"}) {
            infoLabelW = Math.max(infoLabelW, font.width(Names.tr(key)));
        }
        infoLabelW += 6;
        smallLabelW = Math.max(font.width(Names.tr("feurcalc.set")), font.width(Names.tr("feurcalc.stat.hp"))) + 6;

        int sectionGap = roomy ? 8 : 5;
        bandH = roomy ? 23 : 19;
        for (int s = 0; s < 2; s++) {
            Layout l = layouts[s];
            l.panelX = s == 0 ? x0 : midMode ? midX + MID_W + panelGap : x0 + panelW + panelGap;
            l.x = l.panelX + pad;
            l.w = panelW - 2 * pad;
            l.headerY = panelY + (roomy ? 5 : 4);
            l.setY = l.headerY + (roomy ? 24 : 18);
            l.hpY = l.setY + (roomy ? 17 : 14);
            l.infoY = l.hpY + (roomy ? 18 : 15);
            l.movesY = l.infoY + 3 * rowH + sectionGap;
            l.statsY = l.movesY + 5 * rowH + sectionGap;
            l.sideY = l.statsY + 7 * rowH + sectionGap;
        }
        computeStatColumns(layouts[0].w);

        for (int s = 0; s < 2; s++) {
            Layout l = layouts[s];
            final int side = s;
            levelBoxes[s] = numberBox(side, l.x + l.w - 26, l.headerY + 1, 26, 12,
                    () -> mon(side).level, v -> mon(side).level = v, 1, 100, 1, false);
            hpBoxes[s] = numberBox(side, hpBoxX(l), l.hpY, 26, 12,
                    () -> mon(side).hpPercent, v -> mon(side).hpPercent = v, 0, 100, 5, false);
            for (int i = 0; i < 6; i++) {
                final int stat = i;
                int y = statRowY(l, i);
                ivBoxes[s][i] = numberBox(side, l.x + colIv, y, COL_IV_W, chipH,
                        () -> mon(side).ivs[stat], v -> mon(side).ivs[stat] = v, 0, 31, 1, true);
                evBoxes[s][i] = numberBox(side, l.x + colEv, y, COL_EV_W, chipH,
                        () -> mon(side).evs[stat], v -> mon(side).evs[stat] = v, 0, 252, 4, true);
            }
        }
        syncBoxes(true);
    }

    /** Colonnes du tableau des stats : le plus d'espace possible entre elles sans dépasser du panneau. */
    private void computeStatColumns(int lw) {
        int labelW = 0;
        for (int i = 0; i < 6; i++) {
            labelW = Math.max(labelW, font.width(Names.statLabel(i)));
        }
        labelW += font.width("−");
        int w3 = font.width("255");
        int w4 = font.width("1234");
        int evLeft = 8 + font.width("510"); // EV restants, tout à droite
        // 1er essai : on garde la place des EV restants ; sinon on s'en passe
        for (int pass = 0; pass < 2; pass++) {
            for (int gap = 11; gap >= 2; gap--) {
                boostStep = gap >= 5 ? 11 : 10;
                boostGap = gap >= 5 ? 2 : 1;
                colBaseRight = labelW + Math.max(3, gap - 2) + w3;
                colIv = colBaseRight + gap;
                colEv = colIv + COL_IV_W + Math.max(2, gap - 3);
                colStatRight = colEv + COL_EV_W + gap + w4;
                colBoost = colStatRight + gap;
                if (colBoost + boostWidth() + (pass == 0 ? evLeft : 0) <= lw) {
                    return;
                }
            }
        }
    }

    private int boostWidth() {
        return 2 * boostStep + 20 + 2 * boostGap;
    }

    /** Position X de la case "PV %". */
    private int hpBoxX(Layout l) {
        return l.x + l.w - font.width("999/999") - 10 - font.width("%") - 3 - 26;
    }

    /** Y du texte centré dans une pastille de hauteur h. */
    private static int textY(int y, int h) {
        return y + (h - 7) / 2;
    }

    private int statRowY(Layout l, int stat) {
        return l.statsY + rowH * (stat + 1);
    }

    private EditBox numberBox(int side, int x, int y, int w, int h, IntSupplier getter, IntConsumer setter,
                              int min, int max, int step, boolean spread) {
        EditBox box = Theme.fieldBox(font, x, y, w, h, Component.empty());
        box.setMaxLength(3);
        box.setFilter(s -> s.matches("\\d{0,3}"));
        NumberBox nb = new NumberBox(box, getter, setter, min, max, step, side, spread, x, y, w, h);
        box.setResponder(text -> {
            if (syncingBoxes) {
                return;
            }
            int value = text.isEmpty() ? min : Mth.clamp(Integer.parseInt(text), min, max);
            setter.accept(value);
            if (spread) {
                state.spreadEdited(mon(side));
            }
        });
        numberBoxes.add(nb);
        addRenderableWidget(box);
        return box;
    }

    /** Remet dans les cases les valeurs actuelles (sauf la case où tu es en train d'écrire). */
    private void syncBoxes(boolean force) {
        syncingBoxes = true;
        for (NumberBox nb : numberBoxes) {
            boolean empty = mon(nb.side()).isEmpty();
            nb.box().visible = !empty;
            if (!force && nb.box().isFocused()) {
                continue;
            }
            String expected = String.valueOf(nb.getter().getAsInt());
            if (!nb.box().getValue().equals(expected)) {
                nb.box().setValue(expected);
            }
        }
        syncingBoxes = false;
    }

    @Override
    public void tick() {
        super.tick();
        if (state.field.doubles != layoutDoubles) {
            rebuildWidgets();
        }
        syncBoxes(false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        SavedSets.saveIfNeeded();
        CalcState.saveSeenIfNeeded();
        Screen target = parent;
        if (target instanceof BattleGUI && CobblemonClient.INSTANCE.getBattle() == null) {
            target = null;
        }
        if (minecraft != null) {
            minecraft.setScreen(target);
        }
    }

    @Override
    public void removed() {
        SavedSets.saveIfNeeded();
        CalcState.saveSeenIfNeeded();
        super.removed();
    }

    // =======================================================================================
    // Souris / clavier

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (teamOpen) {
            List<TeamMatchups.Row> rows = TeamMatchups.rows();
            int h = TeamPanel.height(rows.size());
            boolean inside = mx >= teamX && mx < teamX + teamW && my >= teamY && my < teamY + h;
            if (inside && teamHovered >= 0 && teamHovered < rows.size() && !rows.get(teamHovered).fainted()) {
                // Ce Pokémon passe à gauche (côté A)
                state.a.copyFrom(MonState.fromPokemon(rows.get(teamHovered).pokemon()));
                playClick();
                syncBoxes(true);
                teamOpen = false;
            } else if (!inside) {
                teamOpen = false;
            }
            return true;
        }
        if (picker != null) {
            if (picker.isInside(mx, my)) {
                if (picker.mouseClicked(mx, my, button)) {
                    picker = null;
                }
            } else {
                picker = null;
            }
            return true;
        }
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit hit = hits.get(i);
            if (hit.contains(mx, my)) {
                Runnable action = button == GLFW.GLFW_MOUSE_BUTTON_RIGHT ? hit.right() : hit.left();
                if (action != null && (button == GLFW.GLFW_MOUSE_BUTTON_LEFT || button == GLFW.GLFW_MOUSE_BUTTON_RIGHT)) {
                    setFocused(null);
                    playClick();
                    action.run();
                    syncBoxes(true);
                    return true;
                }
            }
        }
        boolean handled = super.mouseClicked(mx, my, button);
        if (!handled) {
            setFocused(null);
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (teamOpen) {
            return true;
        }
        if (picker != null) {
            picker.mouseScrolled(scrollY);
            return true;
        }
        for (NumberBox nb : numberBoxes) {
            if (nb.box().visible && hover((int) mx, (int) my, nb.x(), nb.y(), nb.w(), nb.h())) {
                int value = nb.getter().getAsInt();
                if (hasShiftDown()) {
                    value = scrollY > 0 ? nb.max() : nb.min();
                } else {
                    value += (int) Math.signum(scrollY) * nb.step();
                }
                nb.setter().accept(Mth.clamp(value, nb.min(), nb.max()));
                if (nb.spread()) {
                    state.spreadEdited(mon(nb.side()));
                }
                syncBoxes(true);
                return true;
            }
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int key, int scancode, int modifiers) {
        if (teamOpen && key == GLFW.GLFW_KEY_ESCAPE) {
            teamOpen = false;
            return true;
        }
        if (picker != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                picker = null;
                return true;
            }
            if (picker.keyPressed(key, scancode, modifiers)) {
                picker = null;
            }
            return true;
        }
        boolean typing = getFocused() instanceof EditBox box && box.isFocused();
        if (typing && (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            setFocused(null);
            syncBoxes(true);
            return true;
        }
        if (!typing && FeurcalcClient.openKey != null && FeurcalcClient.openKey.matches(key, scancode)) {
            onClose();
            return true;
        }
        return super.keyPressed(key, scancode, modifiers);
    }

    @Override
    public boolean charTyped(char c, int modifiers) {
        if (picker != null) {
            picker.charTyped(c, modifiers);
            return true;
        }
        return super.charTyped(c, modifiers);
    }

    private void playClick() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
        }
    }

    // =======================================================================================
    // Affichage

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        for (int s = 0; s < 2; s++) {
            Layout l = layouts[s];
            int accent = s == 0 ? Theme.ACCENT : Theme.ACCENT_RED;
            Theme.panel(g, l.panelX, panelY, panelW, panelH, 4, Theme.PANEL, Theme.mix(Theme.PANEL_BORDER, accent, 0.35F));
            // Bandeau du haut, teinté bleu (toi) ou rouge (l'adversaire)
            Theme.rect(g, l.panelX + 1, panelY + 1, panelW - 2, bandH, 3, Theme.mix(Theme.HEADER, accent, 0.16F));
            g.fill(l.panelX + 4, panelY + 1, l.panelX + panelW - 4, panelY + 2, Theme.withAlpha(accent, 0xC0));
            if (mon(s).isEmpty()) {
                continue;
            }
            // Cartes des attaques, bandes du tableau des stats
            for (int i = 0; i < 4; i++) {
                int y = l.movesY + rowH * (i + 1);
                Theme.rect(g, l.x - 3, y, l.w + 6, chipH, 2, Theme.CARD_ALT);
            }
            for (int i = 0; i < 6; i += 2) {
                int y = statRowY(l, i);
                Theme.rect(g, l.x - 3, y - 1, l.w + 6, chipH + 2, 2, Theme.CARD_ALT);
            }
            // Séparateurs au milieu de l'espace entre deux blocs
            int half = (l.statsY - (l.movesY + 5 * rowH)) / 2;
            Theme.divider(g, l.x, l.movesY - half - 1, l.w);
            Theme.divider(g, l.x, l.statsY - half - 1, l.w);
            Theme.divider(g, l.x, l.sideY - half - 1, l.w);
        }
        // Fonds des cases de saisie (niveau, PV, IV, EV)
        for (NumberBox nb : numberBoxes) {
            if (nb.box().visible) {
                Theme.field(g, nb.x(), nb.y(), nb.w(), nb.h(), nb.box().isFocused(),
                        picker == null && hover(mouseX, mouseY, nb.x(), nb.y(), nb.w(), nb.h()));
            }
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.flush();

        hits.clear();
        iconOps.clear();
        textOps.clear();
        tooltip = null;
        boolean overlay = picker != null || teamOpen;
        int mx = overlay ? -10000 : mouseX;
        int my = overlay ? -10000 : mouseY;

        if (midMode) {
            drawMiddle(g, mx, my);
        } else {
            drawTopBar(g, mx, my);
        }
        for (int s = 0; s < 2; s++) {
            drawPanel(g, s, mx, my);
        }
        g.flush();
        for (Consumer<GuiGraphics> op : iconOps) {
            op.accept(g);
        }
        g.flush();
        for (Consumer<GuiGraphics> op : textOps) {
            op.accept(g);
        }
        g.flush();

        if (teamOpen) {
            drawTeam(g, mouseX, mouseY);
        } else if (picker != null) {
            picker.render(g, mouseX, mouseY, partialTick);
        } else if (tooltip != null && !tooltip.isEmpty()) {
            List<FormattedCharSequence> lines = new ArrayList<>();
            for (Component c : tooltip) {
                lines.addAll(font.split(c, 260));
            }
            g.renderTooltip(font, lines, mouseX, mouseY);
        }
    }

    /** Le panneau "Qui envoyer ?" : toute ton équipe contre le Pokémon de droite. Clic = il passe à gauche. */
    private void drawTeam(GuiGraphics g, int mouseX, int mouseY) {
        TeamMatchups.want();
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        g.fill(0, 0, width, height, 0x88000000);
        teamW = Math.min(contentW - 20, 340);
        teamX = (width - teamW) / 2;
        teamY = panelY + 8;
        TeamPanel.Result result = TeamPanel.draw(g, font, teamX, teamY, teamW, mouseX, mouseY, Theme.POPUP);
        teamHovered = result.hovered();
        g.flush();
        String hint = Names.tr("feurcalc.team.hint");
        g.drawString(font, hint, (width - font.width(hint)) / 2, teamY + result.height() + 5, Theme.MUTED, false);
        g.pose().popPose();
        List<TeamMatchups.Row> rows = TeamMatchups.rows();
        if (teamHovered >= 0 && teamHovered < rows.size()) {
            List<FormattedCharSequence> lines = new ArrayList<>();
            for (Component c : TeamPanel.tooltip(rows.get(teamHovered), true)) {
                lines.addAll(font.split(c, 260));
            }
            g.renderTooltip(font, lines, mouseX, mouseY);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Outils de dessin

    private void text(String s, int x, int y, int color) {
        textOps.add(g -> g.drawString(font, s, x, y, color, false));
    }

    private void textRight(String s, int right, int y, int color) {
        text(s, right - font.width(s), y, color);
    }

    private void textCenter(String s, int center, int y, int color) {
        text(s, center - font.width(s) / 2, y, color);
    }

    private boolean hover(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    /** Une "pastille" cliquable. */
    private void chip(GuiGraphics g, int x, int y, int w, int h, String label, int color, boolean on, boolean center,
                      int mx, int my, @Nullable Runnable left, @Nullable Runnable right, @Nullable List<Component> tip) {
        boolean hovered = hover(mx, my, x, y, w, h);
        boolean clickable = left != null || right != null;
        int bg = on ? C_ON : C_CHIP;
        if (hovered && clickable) {
            bg = on ? Theme.lighten(C_ON, 0.12F) : C_HOVER;
        }
        Theme.rect(g, x, y, w, h, 2, bg);
        if (clickable && !on && h >= 8) {
            g.fill(x + 2, y, x + w - 2, y + 1, 0x12FFFFFF); // petit relief
        }
        String s = Ui.ellipsize(font, label, w - (center ? 4 : 8));
        int ty = textY(y, h);
        if (center) {
            textCenter(s, x + w / 2, ty, color);
        } else {
            text(s, x + 4, ty, color);
        }
        if (left != null || right != null) {
            hits.add(new Hit(x, y, w, h, left != null ? left : () -> { }, right));
        }
        if (hovered && tip != null) {
            tooltip = tip;
        }
    }

    private void tipArea(int mx, int my, int x, int y, int w, int h, List<Component> tip) {
        if (hover(mx, my, x, y, w, h)) {
            tooltip = tip;
        }
    }

    private static net.minecraft.network.chat.MutableComponent tr(String key, Object... args) {
        return Component.translatable(key, args);
    }

    // ---------------------------------------------------------------------------------------
    // Barre du haut : terrain global

    private static final String[] WEATHER_PICKS = {"", "Sun", "Rain", "Sand", "Snow"};
    private static final int[] WEATHER_COLORS = {0xFFC8D0D8, 0xFFF2C14E, 0xFF6FB6FF, 0xFFD9B36A, 0xFFBFE7FF};
    private static final int[] TERRAIN_COLORS = {0xFFC8D0D8, 0xFFFFE066, 0xFF7FE08A, 0xFFFF8AD8, 0xFFF4B6FF};

    private void drawTopBar(GuiGraphics g, int mx, int my) {
        FieldState f = state.field;
        int y = topY;
        int right = x0 + contentW;
        // Carte : en-tête en haut, bande du terrain en dessous
        Theme.rect(g, x0, y, contentW, TOP_BAR_H, 3, 0xE80E1218);
        Theme.rect(g, x0 + 1, y + 17, contentW - 2, TOP_BAR_H - 18, 2, 0xF0121820);
        g.fill(x0 + 2, y + 16, right - 2, y + 17, 0xFF232B35);
        Theme.outline(g, x0, y, contentW, TOP_BAR_H, 3, 0xFF2B3440);

        // ---- Étage 1 : Feurcalc · état · qui contre qui ........ actions
        int h = 13;
        int ry = y + 2;
        int x = x0 + 5;
        text("Feurcalc", x, textY(ry, h), C_TITLE);
        x += font.width("Feurcalc") + 8;

        String status;
        int statusColor = C_DIM;
        List<Component> statusTip = null;
        switch (CalcEngine.status()) {
            case LOADING, NOT_STARTED -> status = Names.tr("feurcalc.engine.loading");
            case FAILED -> {
                status = Names.tr("feurcalc.engine.failed");
                statusColor = 0xFFFF6A5A;
                statusTip = List.of(Component.literal(CalcEngine.error()));
            }
            default -> {
                if (state.lastError() != null) {
                    status = Names.tr("feurcalc.engine.error");
                    statusColor = 0xFFFF6A5A;
                    statusTip = List.of(Component.literal(state.lastError()));
                } else if (state.isCalculating()) {
                    status = Names.tr("feurcalc.engine.calculating");
                } else {
                    status = state.inBattle ? Names.tr("feurcalc.engine.battle") : "";
                    statusColor = 0xFF7FE08A;
                }
            }
        }

        // Actions à droite (placées d'abord pour savoir la place qui reste au milieu)
        String teamLabel = Names.tr("feurcalc.team.button");
        String exportLabel = Names.tr("feurcalc.export.button");
        String swapLabel = "⇄ " + Names.tr("feurcalc.swap.short");
        int teamW = font.width(teamLabel) + 12;
        int exportW = font.width(exportLabel) + 12;
        int swapW = font.width(swapLabel) + 10;
        int ax = right - 5 - 14 - 4 - swapW - 4 - exportW - 4 - teamW;
        actionButton(g, ax, ry, teamW, h, teamLabel, C_TITLE, 0xFF6B5A22, mx, my, () -> {
            teamOpen = true;
            teamHovered = -1;
            TeamMatchups.want();
        }, List.of(tr("feurcalc.tip.team"), tr("feurcalc.tip.team2")));
        actionButton(g, ax + teamW + 4, ry, exportW, h, exportLabel, C_TITLE, 0xFF6B5A22, mx, my, TeamExport::copyParty,
                List.of(tr("feurcalc.tip.export"), tr("feurcalc.tip.export2")));
        int sx = ax + teamW + 4 + exportW + 4;
        actionButton(g, sx, ry, swapW, h, swapLabel, C_TEXT, 0xFF343F4D, mx, my, state::swapSides, List.of(tr("feurcalc.tip.swap")));
        actionButton(g, sx + swapW + 4, ry, 14, h, "?", C_TEXT, 0xFF343F4D, mx, my, null, List.of(
                tr("feurcalc.help.1"), tr("feurcalc.help.2"), tr("feurcalc.help.3"), tr("feurcalc.help.4"), tr("feurcalc.help.5"),
                tr("feurcalc.help.6"), tr("feurcalc.help.7"), tr("feurcalc.help.8")));

        if (!status.isEmpty() && x + font.width(status) + 12 < ax) {
            int pw = font.width(status) + 10;
            Theme.rect(g, x, ry, pw, h, 6, Theme.withAlpha(statusColor, 0x30));
            text(status, x + 5, textY(ry, h), statusColor);
            if (statusTip != null) {
                tipArea(mx, my, x, ry, pw, h, statusTip);
            }
            x += pw + 8;
        }
        if (!state.a.isEmpty() && !state.b.isEmpty() && ax - x > 40) {
            String vs = Ui.ellipsize(font, monName(state.a) + " " + Names.tr("feurcalc.vs") + " " + monName(state.b), ax - x - 6);
            text(vs, x, textY(ry, h), C_DIM);
        }

        // ---- Étage 2 : Météo [Aucune|Soleil|...]  Champ [Aucun|Électrique|...]  ........ interrupteurs
        ry = y + 19;
        x = x0 + 5;
        String[] weatherLabels = new String[WEATHER_PICKS.length];
        for (int i = 0; i < WEATHER_PICKS.length; i++) weatherLabels[i] = Names.weatherName(WEATHER_PICKS[i]);
        String[] terrainLabels = new String[Names.TERRAINS.length];
        for (int i = 0; i < Names.TERRAINS.length; i++) terrainLabels[i] = Names.terrainName(Names.TERRAINS[i]);
        boolean primal = !f.weather.isEmpty() && java.util.Arrays.asList(WEATHER_PICKS).indexOf(f.weather) < 0;
        String primalLabel = primal ? Names.weatherName(f.weather) : "";
        String weatherWord = Names.tr("feurcalc.bar.weather");
        String terrainWord = Names.tr("feurcalc.bar.terrain");
        String[] switchLabels = {Names.tr("feurcalc.field.gravity"), Names.tr("feurcalc.field.trickroom"),
                Names.tr("feurcalc.field.crit"), Names.tr("feurcalc.field.doubles")};
        String[] switchShort = {Names.tr("feurcalc.field.gravity.short"), Names.tr("feurcalc.field.trickroom.short"),
                Names.tr("feurcalc.field.crit.short"), Names.tr("feurcalc.field.doubles.short")};

        int weatherSegW = font.width(weatherWord) + 4 + segmentsWidth(weatherLabels) + (primal ? font.width(primalLabel) + 8 : 0);
        int terrainSegW = font.width(terrainWord) + 4 + segmentsWidth(terrainLabels);
        int switchesW = switchesWidth(switchLabels);
        int avail = contentW - 10;
        // Tout en un clic si ça tient ; sinon le champ redevient une pastille qui défile, puis la météo aussi
        boolean terrainSeg = weatherSegW + 10 + terrainSegW + 10 + switchesW <= avail;
        String[] switches = terrainSeg || weatherSegW + 10 + 90 + 10 + switchesW <= avail ? switchLabels : switchShort;
        switchesW = switchesWidth(switches);
        boolean weatherSeg = terrainSeg || weatherSegW + 10 + 90 + 10 + switchesW <= avail;

        if (weatherSeg) {
            text(weatherWord, x, textY(ry, h), C_DIM);
            x += font.width(weatherWord) + 4;
            x = segments(g, x, ry, h, WEATHER_PICKS, weatherLabels, WEATHER_COLORS, f.weather, v -> f.weather = v, mx, my,
                    List.of(tr("feurcalc.tip.weather")));
            if (primal) {
                int pw = font.width(primalLabel) + 8;
                Theme.rect(g, x - 2, ry, pw, h, 2, 0xFF5A2318);
                textCenter(primalLabel, x - 2 + pw / 2, textY(ry, h), 0xFFFF9A6A);
                x += pw;
            }
        } else {
            String label = Names.tr("feurcalc.field.weather", Names.weatherName(f.weather));
            int w = font.width(label) + 10;
            chip(g, x, ry, w, h, label, C_TEXT, !f.weather.isEmpty(), true, mx, my,
                    () -> f.weather = cycle(Names.WEATHERS, f.weather, 1), () -> f.weather = cycle(Names.WEATHERS, f.weather, -1),
                    List.of(tr("feurcalc.tip.weather"), tr("feurcalc.tip.cycle")));
            x += w;
        }
        x += 10;
        if (terrainSeg) {
            text(terrainWord, x, textY(ry, h), C_DIM);
            x += font.width(terrainWord) + 4;
            segments(g, x, ry, h, Names.TERRAINS, terrainLabels, TERRAIN_COLORS, f.terrain, v -> f.terrain = v, mx, my,
                    List.of(tr("feurcalc.tip.terrain")));
        } else {
            String label = Names.tr("feurcalc.field.terrain", Names.terrainName(f.terrain));
            int w = font.width(label) + 10;
            chip(g, x, ry, w, h, label, C_TEXT, !f.terrain.isEmpty(), true, mx, my,
                    () -> f.terrain = cycle(Names.TERRAINS, f.terrain, 1), () -> f.terrain = cycle(Names.TERRAINS, f.terrain, -1),
                    List.of(tr("feurcalc.tip.terrain"), tr("feurcalc.tip.cycle")));
        }

        int tx = right - 5 - switchesW;
        tx = toggleSwitch(g, tx, ry, h, switches[0], f.gravity, mx, my, () -> f.gravity = !f.gravity, List.of(tr("feurcalc.tip.gravity")));
        tx = toggleSwitch(g, tx, ry, h, switches[1], f.trickRoom, mx, my, () -> f.trickRoom = !f.trickRoom, List.of(tr("feurcalc.tip.trickroom")));
        tx = toggleSwitch(g, tx, ry, h, switches[2], f.crit, mx, my, () -> f.crit = !f.crit, List.of(tr("feurcalc.tip.crit")));
        toggleSwitch(g, tx, ry, h, switches[3], f.doubles, mx, my, () -> f.doubles = !f.doubles,
                List.of(tr("feurcalc.tip.doubles"), tr("feurcalc.tip.doubles2")));
    }

    /**
     * Colonne du milieu, de haut en bas : Feurcalc et l'état, puis trois cartes (Météo, Champ, Effets), puis les actions.
     * Chaque choix est une ligne pleine largeur, en un clic ; l'espace libre est réparti entre les cartes.
     */
    private void drawMiddle(GuiGraphics g, int mx, int my) {
        FieldState f = state.field;
        int x = midX;
        int w = MID_W;
        int border = Theme.mix(Theme.PANEL_BORDER, C_TITLE, 0.30F);
        Theme.panel(g, x, panelY, w, panelH, 4, Theme.PANEL, border);
        Theme.rect(g, x + 1, panelY + 1, w - 2, bandH, 3, Theme.mix(Theme.HEADER, C_TITLE, 0.10F));
        g.fill(x + 4, panelY + 1, x + w - 4, panelY + 2, Theme.withAlpha(C_TITLE, 0xC0));
        int cx = x + w / 2;

        // En-tête : Feurcalc + état
        CalcEngine.Status es = CalcEngine.status();
        boolean showStatus = state.inBattle || es != CalcEngine.Status.READY;
        textCenter("Feurcalc", cx, panelY + (bandH - 8) / 2 - (showStatus ? 4 : 0), C_TITLE);
        if (showStatus) {
            String st = es == CalcEngine.Status.FAILED ? Names.tr("feurcalc.engine.failed")
                    : es != CalcEngine.Status.READY ? Names.tr("feurcalc.engine.loading") : Names.tr("feurcalc.engine.battle");
            int stColor = es == CalcEngine.Status.FAILED ? 0xFFFF6A5A : es == CalcEngine.Status.READY ? 0xFF7FE08A : C_DIM;
            int sw = font.width(st);
            int sy = panelY + bandH - 9;
            textOps.add(gg -> {
                gg.pose().pushPose();
                gg.pose().translate(cx, sy, 0);
                gg.pose().scale(0.75F, 0.75F, 1);
                gg.drawString(font, st, -sw / 2, 0, stColor, false);
                gg.pose().popPose();
            });
        }

        boolean primal = !f.weather.isEmpty() && java.util.Arrays.asList(WEATHER_PICKS).indexOf(f.weather) < 0;
        int weatherRows = WEATHER_PICKS.length + (primal ? 1 : 0);
        int rows = weatherRows + Names.TERRAINS.length + 4;
        int ix = x + 4;
        int iw = w - 8;
        int bh = 13;
        int actionsH = 3 * bh + 2 * 3;
        int top = panelY + bandH + 5;
        int bottom = panelY + panelH - 5 - actionsH;
        // Hauteur d'une ligne, puis l'espace qui reste réparti entre les cartes et les actions
        int titles = 3 * 10;
        int ih = Mth.clamp((bottom - top - titles - 3 * 4 - 8) / rows, 9, 14);
        int free = Math.max(0, bottom - top - titles - rows * ih - 3 * 4);
        int gap = Math.min(10, free / 3);
        int y = top;

        y = midTitle(g, Names.tr("feurcalc.bar.weather"), ix, y, iw);
        int cardY = y;
        Theme.rect(g, ix, cardY, iw, weatherRows * ih + 4, 3, 0xFF141A22);
        y += 2;
        for (int i = 0; i < WEATHER_PICKS.length; i++) {
            String v = WEATHER_PICKS[i];
            midOption(g, ix, y, iw, ih, Names.weatherName(v), WEATHER_COLORS[i], v.equals(f.weather), i == 0, mx, my,
                    () -> f.weather = v, List.of(tr("feurcalc.tip.weather")));
            y += ih;
        }
        if (primal) {
            midOption(g, ix, y, iw, ih, Names.weatherName(f.weather), 0xFFFF9A6A, true, false, mx, my, null,
                    List.of(tr("feurcalc.tip.weather")));
            y += ih;
        }
        Theme.outline(g, ix, cardY, iw, weatherRows * ih + 4, 3, 0xFF252D38);
        y += 2 + gap;

        y = midTitle(g, Names.tr("feurcalc.bar.terrain"), ix, y, iw);
        cardY = y;
        Theme.rect(g, ix, cardY, iw, Names.TERRAINS.length * ih + 4, 3, 0xFF141A22);
        y += 2;
        for (int i = 0; i < Names.TERRAINS.length; i++) {
            String v = Names.TERRAINS[i];
            midOption(g, ix, y, iw, ih, Names.terrainName(v), TERRAIN_COLORS[i], v.equals(f.terrain), i == 0, mx, my,
                    () -> f.terrain = v, List.of(tr("feurcalc.tip.terrain")));
            y += ih;
        }
        Theme.outline(g, ix, cardY, iw, Names.TERRAINS.length * ih + 4, 3, 0xFF252D38);
        y += 2 + gap;

        y = midTitle(g, Names.tr("feurcalc.bar.effects"), ix, y, iw);
        cardY = y;
        Theme.rect(g, ix, cardY, iw, 4 * ih + 4, 3, 0xFF141A22);
        y += 2;
        midSwitch(g, ix, y, iw, ih, Names.tr("feurcalc.field.gravity"), f.gravity, mx, my, () -> f.gravity = !f.gravity,
                List.of(tr("feurcalc.tip.gravity")));
        y += ih;
        midSwitch(g, ix, y, iw, ih, Names.tr("feurcalc.field.trickroom"), f.trickRoom, mx, my, () -> f.trickRoom = !f.trickRoom,
                List.of(tr("feurcalc.tip.trickroom")));
        y += ih;
        midSwitch(g, ix, y, iw, ih, Names.tr("feurcalc.field.crit.short2"), f.crit, mx, my, () -> f.crit = !f.crit,
                List.of(tr("feurcalc.tip.crit")));
        y += ih;
        midSwitch(g, ix, y, iw, ih, Names.tr("feurcalc.field.doubles"), f.doubles, mx, my, () -> f.doubles = !f.doubles,
                List.of(tr("feurcalc.tip.doubles"), tr("feurcalc.tip.doubles2")));
        Theme.outline(g, ix, cardY, iw, 4 * ih + 4, 3, 0xFF252D38);

        // Actions en bas : Équipe et Export pleine largeur, puis ⇄ et ? côte à côte
        int by = panelY + panelH - 5 - actionsH;
        g.fill(ix + 6, by - 4, ix + iw - 6, by - 3, 0xFF252D38);
        filledButton(g, ix, by, iw, bh, Names.tr("feurcalc.team.button"), mx, my, () -> {
            teamOpen = true;
            teamHovered = -1;
            TeamMatchups.want();
        }, List.of(tr("feurcalc.tip.team"), tr("feurcalc.tip.team2")));
        by += bh + 3;
        filledButton(g, ix, by, iw, bh, Names.tr("feurcalc.export.button"), mx, my, TeamExport::copyParty,
                List.of(tr("feurcalc.tip.export"), tr("feurcalc.tip.export2")));
        by += bh + 3;
        int helpW = 16;
        actionButton(g, ix, by, iw - helpW - 3, bh, "⇄ " + Names.tr("feurcalc.swap.short"), C_TEXT, 0xFF343F4D, mx, my,
                state::swapSides, List.of(tr("feurcalc.tip.swap")));
        actionButton(g, ix + iw - helpW, by, helpW, bh, "?", C_TITLE, 0xFF343F4D, mx, my, null, List.of(
                tr("feurcalc.help.1"), tr("feurcalc.help.2"), tr("feurcalc.help.3"), tr("feurcalc.help.4"), tr("feurcalc.help.5"),
                tr("feurcalc.help.6"), tr("feurcalc.help.7"), tr("feurcalc.help.8")));
    }

    /** Titre de carte : petit, en majuscules, avec un point doré. Renvoie le y suivant. */
    private int midTitle(GuiGraphics g, String title, int x, int y, int w) {
        String t = title.toUpperCase(java.util.Locale.ROOT);
        g.fill(x + 1, y + 2, x + 3, y + 6, Theme.withAlpha(C_TITLE, 0xC0));
        int tw = font.width(t);
        textOps.add(gg -> {
            gg.pose().pushPose();
            gg.pose().translate(x + 6, y + 1, 0);
            gg.pose().scale(0.75F, 0.75F, 1);
            gg.drawString(font, t, 0, 0, Theme.LABEL, false);
            gg.pose().popPose();
        });
        g.fill(x + 8 + (int) (tw * 0.75F), y + 4, x + w, y + 5, 0xFF1E252F);
        return y + 10;
    }

    /** Une valeur de météo / champ : pastille de couleur + nom ; celle en cours teintée avec une coche. */
    private void midOption(GuiGraphics g, int x, int y, int w, int h, String label, int color, boolean on, boolean none,
                           int mx, int my, @Nullable Runnable pick, List<Component> tip) {
        boolean hovered = hover(mx, my, x + 2, y, w - 4, h);
        int rx = x + 2;
        int rw = w - 4;
        if (on) {
            Theme.rect(g, rx, y, rw, h, 2, none ? 0xFF262E39 : Theme.withAlpha(color, 0x40));
            Theme.outline(g, rx, y, rw, h, 2, none ? 0xFF343F4D : Theme.withAlpha(color, 0xA0));
        } else if (hovered && pick != null) {
            Theme.rect(g, rx, y, rw, h, 2, 0xFF1E2630);
        }
        int dy = y + (h - 4) / 2;
        if (none) {
            Theme.outline(g, rx + 4, dy, 4, 4, 1, on ? 0xFFC8D0D8 : 0xFF5A6572);
        } else {
            Theme.rect(g, rx + 4, dy, 4, 4, 1, on ? color : Theme.withAlpha(color, 0x90));
        }
        int textColor = on ? 0xFFFFFFFF : none ? Theme.TEXT_2 : Theme.mix(color, 0xFFFFFFFF, 0.15F);
        text(Ui.ellipsize(font, label, rw - 22), rx + 12, textY(y, h), textColor);
        if (on && !none) {
            text("✔", rx + rw - 9, textY(y, h), color);
        }
        if (pick != null) {
            hits.add(new Hit(rx, y, rw, h, pick, null));
        }
        if (hovered) {
            tooltip = tip;
        }
    }

    /** Un effet (Gravité, Distorsion...) : nom à gauche, interrupteur arrondi à droite (violet quand activé). */
    private void midSwitch(GuiGraphics g, int x, int y, int w, int h, String label, boolean on, int mx, int my,
                           Runnable flip, List<Component> tip) {
        int rx = x + 2;
        int rw = w - 4;
        boolean hovered = hover(mx, my, rx, y, rw, h);
        if (on) {
            Theme.rect(g, rx, y, rw, h, 2, 0x332C2560);
        } else if (hovered) {
            Theme.rect(g, rx, y, rw, h, 2, 0xFF1E2630);
        }
        text(Ui.ellipsize(font, label, rw - 24), rx + 4, textY(y, h), on ? 0xFFFFFFFF : Theme.TEXT_2);
        int tw = 15;
        int th = 8;
        int sx = rx + rw - tw - 3;
        int sy = y + (h - th) / 2;
        Theme.rect(g, sx, sy, tw, th, 4, on ? 0xFF6A5AE0 : 0xFF2A323D);
        Theme.outline(g, sx, sy, tw, th, 4, on ? 0xFF9C90FF : 0xFF3A4452);
        int kx = on ? sx + tw - 7 : sx + 1;
        Theme.rect(g, kx, sy + 1, 6, th - 2, 3, on ? 0xFFFFFFFF : 0xFF7A8592);
        hits.add(new Hit(rx, y, rw, h, flip, null));
        if (hovered) {
            tooltip = tip;
        }
    }

    /** Bouton plein (Équipe, Export) : fond doré sombre, texte doré, s'éclaire au survol. */
    private void filledButton(GuiGraphics g, int x, int y, int w, int h, String label, int mx, int my, Runnable click,
                              List<Component> tip) {
        boolean hovered = hover(mx, my, x, y, w, h);
        Theme.rect(g, x, y, w, h, 3, hovered ? 0xFF3A3115 : 0xFF2A2412);
        Theme.outline(g, x, y, w, h, 3, hovered ? 0xFFB09030 : 0xFF6B5A22);
        g.fill(x + 3, y + 1, x + w - 3, y + 2, 0x18FFFFFF);
        textCenter(label, x + w / 2, textY(y, h), C_TITLE);
        hits.add(new Hit(x, y, w, h, click, null));
        if (hovered) {
            tooltip = tip;
        }
    }

    private String monName(MonState m) {
        return m.displayName.isEmpty() && m.species != null ? m.species.getTranslatedName().getString() : m.displayName;
    }

    /** Bouton d'action du bandeau : contour coloré, fond qui s'éclaire au survol. */
    private void actionButton(GuiGraphics g, int x, int y, int w, int h, String label, int color, int border,
                              int mx, int my, @Nullable Runnable click, List<Component> tip) {
        boolean hovered = hover(mx, my, x, y, w, h);
        Theme.rect(g, x, y, w, h, 2, hovered && click != null ? C_HOVER : 0x00000000);
        Theme.outline(g, x, y, w, h, 2, hovered ? Theme.lighten(border, 0.25F) : border);
        textCenter(label, x + w / 2, textY(y, h), color);
        if (click != null) {
            hits.add(new Hit(x, y, w, h, click, null));
        }
        if (hovered) {
            tooltip = tip;
        }
    }

    private int segmentsWidth(String[] labels) {
        int w = 0;
        for (String l : labels) w += font.width(l) + 8;
        return w;
    }

    /** Choix en un clic : toutes les valeurs côte à côte, celle en cours surlignée dans sa couleur. Renvoie la fin. */
    private int segments(GuiGraphics g, int x, int y, int h, String[] values, String[] labels, int[] colors, String current,
                         java.util.function.Consumer<String> set, int mx, int my, List<Component> tip) {
        int total = segmentsWidth(labels);
        Theme.rect(g, x, y, total, h, 2, 0xFF151B23);
        int sx = x;
        for (int i = 0; i < values.length; i++) {
            int w = font.width(labels[i]) + 8;
            boolean on = values[i].equals(current);
            boolean hovered = hover(mx, my, sx, y, w, h);
            if (on) {
                Theme.rect(g, sx, y, w, h, 2, i == 0 ? 0xFF2B3440 : Theme.withAlpha(colors[i], 0x55));
            } else if (hovered) {
                Theme.rect(g, sx, y, w, h, 2, C_HOVER);
            }
            if (i > 0 && !on && !values[i - 1].equals(current)) {
                g.fill(sx, y + 2, sx + 1, y + h - 2, 0xFF343F4D);
            }
            textCenter(labels[i], sx + w / 2, textY(y, h), on ? 0xFFFFFFFF : colors[i]);
            String value = values[i];
            hits.add(new Hit(sx, y, w, h, () -> set.accept(value), null));
            if (hovered) {
                tooltip = tip;
            }
            sx += w;
        }
        Theme.outline(g, x, y, total, h, 2, 0xFF343F4D);
        return sx;
    }

    private int switchesWidth(String[] labels) {
        int w = 0;
        for (String l : labels) w += 13 + 3 + font.width(l) + 8;
        return w - 8;
    }

    /** Interrupteur : petite glissière (violette quand activée) + son nom. Renvoie où mettre le suivant. */
    private int toggleSwitch(GuiGraphics g, int x, int y, int h, String label, boolean on, int mx, int my,
                             Runnable flip, List<Component> tip) {
        int w = 13 + 3 + font.width(label);
        int ty = y + (h - 7) / 2;
        boolean hovered = hover(mx, my, x, y, w, h);
        Theme.rect(g, x, ty, 13, 7, 3, on ? 0xFF5B4BD6 : 0xFF2B3440);
        g.fill(on ? x + 7 : x + 1, ty + 1, on ? x + 12 : x + 6, ty + 6, on ? 0xFFFFFFFF : 0xFF8A949E);
        text(label, x + 16, textY(y, h), on ? 0xFFFFFFFF : hovered ? C_TEXT : C_DIM);
        hits.add(new Hit(x, y, w, h, flip, null));
        if (hovered) {
            tooltip = tip;
        }
        return x + w + 8;
    }

    private static String cycle(String[] values, String current, int direction) {
        int index = 0;
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(current)) {
                index = i;
            }
        }
        return values[Math.floorMod(index + direction, values.length)];
    }

    // ---------------------------------------------------------------------------------------
    // Un panneau (A ou B)

    private void drawPanel(GuiGraphics g, int s, int mx, int my) {
        Layout l = layouts[s];
        MonState m = mon(s);
        if (m.isEmpty()) {
            drawEmptyPanel(g, s, mx, my);
            return;
        }
        drawHeader(g, s, l, m, mx, my);
        drawSet(g, s, l, m, mx, my);
        drawHp(g, s, l, m, mx, my);
        drawInfo(g, s, l, m, mx, my);
        drawMoves(g, s, l, m, mx, my);
        drawStats(g, s, l, m, mx, my);
        drawSide(g, s, l, mx, my);
    }

    private void drawEmptyPanel(GuiGraphics g, int s, int mx, int my) {
        Layout l = layouts[s];
        String label = Names.tr(s == 0 ? "feurcalc.side.a" : "feurcalc.side.b");
        text(label, l.x, textY(l.headerY, 14), s == 0 ? 0xFF8AC4FF : 0xFFFF9A9A);
        String choose = Names.tr("feurcalc.choose_pokemon");
        int w = font.width(choose) + 20;
        int x = l.panelX + (panelW - w) / 2;
        int y = panelY + panelH / 2 - 12;
        chip(g, x, y, w, 18, choose, C_TITLE, false, true, mx, my, () -> openSpeciesPicker(s, x, y + 18), null, null);
        if (s == 0 && !CalcState.party().isEmpty()) {
            String party = Names.tr("feurcalc.from_party");
            int pw = font.width(party) + 20;
            int px = l.panelX + (panelW - pw) / 2;
            chip(g, px, y + 24, pw, 15, party, C_TEXT, false, true, mx, my, () -> state.cycleParty(1), null, null);
        }
    }

    private void drawHeader(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int y = l.headerY;
        int h = 14;
        // Partie droite : flèches de l'équipe (A) + niveau
        int right = l.x + l.w;
        textRight(Names.tr("feurcalc.level"), right - 31, textY(y + 1, 12), C_LABEL);
        int arrowsRight = right - 31 - font.width(Names.tr("feurcalc.level")) - 8;
        int nameMax = arrowsRight - l.x - 36;
        if (s == 0 && !CalcState.party().isEmpty()) {
            chip(g, arrowsRight - 26, y + 1, 12, 12, "◀", C_TEXT, false, true, mx, my, () -> state.cycleParty(-1), null,
                    List.of(tr("feurcalc.tip.party")));
            chip(g, arrowsRight - 12, y + 1, 12, 12, "▶", C_TEXT, false, true, mx, my, () -> state.cycleParty(1), null,
                    List.of(tr("feurcalc.tip.party")));
            nameMax -= 32;
            arrowsRight -= 32;
        }
        // Combat double : lequel des Pokémon en jeu (1/2, 2/2) est utilisé ici
        int slots = s == 0 ? state.myActiveCount() : state.oppActiveCount();
        if (slots >= 2) {
            int slot = (s == 0 ? state.mySlot() : state.oppSlot()) + 1;
            chip(g, arrowsRight - 24, y + 1, 24, 12, slot + "/" + slots, C_TITLE, false, true, mx, my,
                    () -> {
                        if (s == 0) {
                            state.cycleMySlot();
                        } else {
                            state.cycleOppSlot();
                        }
                    }, null, List.of(tr(s == 0 ? "feurcalc.tip.slot_mine" : "feurcalc.tip.slot_theirs")));
            nameMax -= 30;
        }

        // Nom du Pokémon (clic : en choisir un autre ; clic droit : valeurs par défaut)
        String name = m.displayName.isEmpty() ? m.species.getTranslatedName().getString() : m.displayName;
        String formName = formLabel(m.form);
        if (!formName.isEmpty()) {
            name += " (" + formName + ")";
        }
        int nameW = Math.min(font.width(name) + 12, Math.max(40, nameMax));
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal(m.species.getTranslatedName().getString()).withStyle(ChatFormatting.YELLOW));
        tip.add(tr(switch (m.source) {
            case PARTY -> "feurcalc.source.party";
            case BATTLE -> SavedSets.has(m.key()) ? "feurcalc.source.battle_saved" : "feurcalc.source.battle";
            default -> SavedSets.has(m.key()) ? "feurcalc.source.saved" : "feurcalc.source.custom";
        }).withStyle(ChatFormatting.GRAY));
        tip.add(tr("feurcalc.tip.species"));
        if (m.source != MonState.Source.PARTY) {
            tip.add(tr("feurcalc.tip.reset"));
        }
        int color = s == 0 ? 0xFF9AD0FF : 0xFFFFB0A0;
        chip(g, l.x, y, nameW, h, name, color, false, false, mx, my,
                () -> openSpeciesPicker(s, l.x, y + h),
                m.source == MonState.Source.PARTY ? null : () -> {
                    m.applyDefaults();
                    SavedSets.forget(m);
                }, tip);

        // Types (ou type Téra si activé)
        int tx = l.x + nameW + 6;
        List<String> types = m.tera && !m.teraType.isEmpty() ? List.of(m.teraType) : Names.formTypes(m.calcForm());
        for (String type : types) {
            ElementalType et = Names.type(type);
            final int ix = tx;
            if (et != null) {
                Theme.rect(g, ix, y + 1, 12, 12, 2, Theme.typeBackground(et.getHue()));
                iconOps.add(gg -> Ui.typeIcon(gg, et, ix + 1, y + 2, 10));
                tipArea(mx, my, ix, y + 1, 12, 12, List.of(Component.literal(Names.typeName(type))));
                tx += 15;
            } else if (type.equalsIgnoreCase("stellar")) {
                text("✦", ix, textY(y, h), 0xFFFFE08A);
                tx += 10;
            }
        }
        if (m.tera) {
            text(Names.tr("feurcalc.tera.short"), tx + 2, textY(y, h), 0xFFFFE08A);
        }
    }

    private static String formLabel(@Nullable FormData form) {
        if (form == null || form == form.getSpecies().getStandardForm()
                || form.getName().equalsIgnoreCase(form.getSpecies().getStandardForm().getName())
                || form.getName().equalsIgnoreCase("normal")) {
            return "";
        }
        String key = "cobblemon.ui.pokedex.info.form." + form.showdownId();
        if (I18n.exists(key) && !I18n.get(key).isBlank()) {
            return I18n.get(key);
        }
        return form.getName();
    }

    // ---------------------------------------------------------------------------------------
    // Ligne "Set" : sets Smogon + set le plus joué sur Showdown (façon Showdex)

    private void drawSet(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int y = l.setY;
        int h = 12;
        text(Names.tr("feurcalc.set"), l.x, textY(y, h), C_LABEL);
        int x = l.x + smallLabelW;
        int w = l.w - smallLabelW - 2 * 13 - 4;
        List<SmogonSets.SmogonSet> sets = SmogonSets.forMon(m);
        SmogonSets.SmogonSet current = null;
        int index = -1;
        for (int i = 0; i < sets.size(); i++) {
            if (sets.get(i).id().equals(m.setId)) {
                current = sets.get(i);
                index = i;
                break;
            }
        }

        String label;
        int color;
        boolean loading = SmogonSets.status() == SmogonSets.Status.LOADING || SmogonSets.status() == SmogonSets.Status.NOT_STARTED;
        if (!m.setId.isEmpty() && !m.setId.equals(MonState.SAVED)) {
            label = (current != null ? current.fullLabel() : m.setLabel)
                    + (m.setModified ? " " + Names.tr("feurcalc.set.modified") : "");
            color = m.setModified ? 0xFFFFC870 : 0xFFFFE08A;
        } else if (m.setId.equals(MonState.SAVED)) {
            label = Names.tr("feurcalc.set.saved");
            color = C_TEXT;
        } else if (m.source == MonState.Source.PARTY) {
            label = Names.tr("feurcalc.set.party");
            color = 0xFF9AD0FF;
        } else if (loading || m.autoSet) {
            label = Names.tr("feurcalc.set.loading");
            color = C_DIM;
        } else if (sets.isEmpty()) {
            label = Names.tr(SmogonSets.status() == SmogonSets.Status.FAILED ? "feurcalc.set.failed" : "feurcalc.set.none");
            color = C_DIM;
        } else {
            label = Names.tr("feurcalc.set.default");
            color = C_DIM;
        }
        String counter = sets.isEmpty() ? "" : (index >= 0 ? (index + 1) + "/" + sets.size() : String.valueOf(sets.size()));

        List<Component> tip = new ArrayList<>();
        if (current != null) {
            tip.addAll(SmogonSets.tooltip(current));
            if (m.setModified) {
                tip.add(tr("feurcalc.set.modified_tip").withStyle(ChatFormatting.GOLD));
            }
        }
        tip.add(tr("feurcalc.tip.set").withStyle(ChatFormatting.DARK_GRAY));
        if (!SmogonSets.date().isEmpty()) {
            tip.add(tr("feurcalc.tip.set_data", SmogonSets.date(), sets.size()).withStyle(ChatFormatting.DARK_GRAY));
        }
        int counterW = counter.isEmpty() ? 0 : font.width(counter) + 6;
        if (counterW >= w / 3) {
            counterW = 0;
        }
        label = Ui.ellipsize(font, label, w - 8 - counterW);
        chip(g, x, y, w, h, label, color, false, false, mx, my, () -> openSetPicker(s, x, y + h), () -> stepSet(s, 1), tip);
        if (counterW > 0) {
            // petit compteur "3/12" à droite de la pastille
            g.fill(x + w - counterW, y, x + w, y + h, 0x30000000);
            textRight(counter, x + w - 3, textY(y, h), C_DIM);
        }
        chip(g, x + w + 4, y, 12, h, "◀", sets.isEmpty() ? C_DIM : C_TEXT, false, true, mx, my,
                sets.isEmpty() ? null : () -> stepSet(s, -1), null, List.of(tr("feurcalc.tip.set_prev")));
        chip(g, x + w + 18, y, 12, h, "▶", sets.isEmpty() ? C_DIM : C_TEXT, false, true, mx, my,
                sets.isEmpty() ? null : () -> stepSet(s, 1), null, List.of(tr("feurcalc.tip.set_next")));
    }

    /** Set suivant / précédent de la liste. */
    private void stepSet(int s, int direction) {
        MonState m = mon(s);
        List<SmogonSets.SmogonSet> sets = SmogonSets.forMon(m);
        if (sets.isEmpty()) {
            return;
        }
        int index = -1;
        for (int i = 0; i < sets.size(); i++) {
            if (sets.get(i).id().equals(m.setId)) {
                index = i;
            }
        }
        int next = index < 0 ? (direction > 0 ? 0 : sets.size() - 1) : Math.floorMod(index + direction, sets.size());
        applySet(s, sets.get(next));
    }

    private void applySet(int s, SmogonSets.SmogonSet set) {
        MonState m = mon(s);
        SmogonSets.apply(m, set);
        if (m.source != MonState.Source.PARTY) {
            SavedSets.remember(m); // retenu pour cette espèce, comme un spread réglé à la main
        }
    }

    private void openSetPicker(int s, int x, int y) {
        MonState m = mon(s);
        List<SmogonSets.SmogonSet> sets = SmogonSets.forMon(m);
        Map<String, SmogonSets.SmogonSet> byId = new HashMap<>();
        List<Picker.Entry> entries = new ArrayList<>();
        if (!sets.isEmpty()) {
            entries.add(Picker.Entry.of("@best", Names.tr("feurcalc.set.best"), "", null, false, "auto")
                    .withGroup("", List.of(tr("feurcalc.set.best_tip"))));
        } else {
            entries.add(Picker.Entry.of("@none", Names.tr(SmogonSets.status() == SmogonSets.Status.READY
                    ? "feurcalc.set.none" : "feurcalc.set.loading"), "", null, true, ""));
        }
        String lastFormat = null;
        for (SmogonSets.SmogonSet set : sets) {
            if (!set.format().id().equals(lastFormat)) {
                lastFormat = set.format().id();
                entries.add(Picker.Entry.header(set.format().label()));
            }
            String detail = set.isUsage() ? usagePercent(set.usage()) : "";
            entries.add(Picker.Entry.of(set.id(), set.displayName(), detail, null, false, set.format().label())
                    .withGroup(set.format().label(), SmogonSets.tooltip(set)));
            byId.put(set.id(), set);
        }
        setFocused(null);
        picker = new Picker(font, tr("feurcalc.picker.set"), entries, x, y, width, height, 210, e -> {
            if (e.id().equals("@best")) {
                SavedSets.forget(m);
                SmogonSets.applyBest(m);
            } else {
                SmogonSets.SmogonSet set = byId.get(e.id());
                if (set != null) {
                    applySet(s, set);
                }
            }
            syncBoxes(true);
        });
        picker.select(m.setId);
        picker.filter.setFocused(true);
    }

    private static String usagePercent(double usage) {
        double p = usage * 100;
        return (p >= 10 ? String.format(Locale.ROOT, "%.0f", p) : String.format(Locale.ROOT, "%.1f", p)).replace('.', ',') + "%";
    }

    private void drawHp(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int y = l.hpY;
        int h = 12;
        text(Names.tr("feurcalc.stat.hp"), l.x, textY(y, h), C_LABEL);
        int barX = l.x + smallLabelW;
        int boxX = hpBoxX(l);
        int barRight = boxX - 7;
        int barW = Math.max(10, barRight - barX);
        Theme.bar(g, barX, y + (h - 5) / 2, barW, 5, Mth.clamp(m.hpPercent, 0, 100) / 100F, Theme.hpColor(m.hpPercent), Theme.TRACK);
        text("%", boxX + 26 + 3, textY(y, h), C_LABEL);
        JsonObject summary = state.side(s == 0);
        if (summary != null) {
            String hp = CalcState.getInt(summary, "curHP", 0) + "/" + CalcState.getInt(summary, "maxHP", 0);
            textRight(hp, l.x + l.w, textY(y, h), C_TEXT);
        }
        tipArea(mx, my, barX, y, barW, h, List.of(tr("feurcalc.tip.hp")));
    }

    private void drawInfo(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int colGap = 10;
        int colW = (l.w - colGap) / 2;
        int labelW = infoLabelW;
        int left = l.x;
        int rightCol = l.x + colW + colGap;
        int h = chipH;

        // Ligne 1 : talent | objet
        final int y = l.infoY;
        text(Names.tr("feurcalc.ability"), left, textY(y, h), C_LABEL);
        List<Component> abilityTip = new ArrayList<>();
        String desc = Names.abilityDescription(m.ability);
        if (!desc.isEmpty()) {
            abilityTip.add(Component.literal(desc));
        }
        if (m.abilityRevealed()) {
            abilityTip.add(tr("feurcalc.tip.revealed").withStyle(ChatFormatting.GREEN));
        }
        abilityTip.add(tr("feurcalc.tip.ability"));
        chip(g, left + labelW, y, colW - labelW, h, Names.abilityName(m.ability), m.abilityRevealed() ? C_REVEALED : C_TEXT,
                false, false, mx, my,
                () -> openAbilityPicker(s, left + labelW, y + h), () -> cycleAbility(s), abilityTip);

        text(Names.tr("feurcalc.item"), rightCol, textY(y, h), C_LABEL);
        ItemStack stack = Names.itemStack(m.item);
        int itemX = rightCol + labelW;
        int iconSpace = stack.isEmpty() ? 0 : 10;
        if (!stack.isEmpty()) {
            iconOps.add(gg -> {
                gg.pose().pushPose();
                gg.pose().translate(itemX + 3, y + (h - 9) / 2F, 0);
                gg.pose().scale(0.5625F, 0.5625F, 1F);
                gg.renderItem(stack, 0, 0);
                gg.pose().popPose();
            });
        }
        boolean lost = m.item.isEmpty() && !m.lostItem.isEmpty();
        String itemName = lost ? Names.tr("feurcalc.item.lost", Names.itemName(m.lostItem))
                : m.item.isEmpty() ? Names.tr("feurcalc.none") : Names.itemName(m.item);
        List<Component> itemTip = new ArrayList<>();
        if (lost) {
            itemTip.add(tr("feurcalc.tip.item_lost", Names.itemName(m.lostItem)).withStyle(ChatFormatting.GOLD));
        } else if (m.itemRevealed()) {
            itemTip.add(tr("feurcalc.tip.revealed").withStyle(ChatFormatting.GREEN));
        }
        itemTip.add(tr("feurcalc.tip.item"));
        int itemColor = m.itemRevealed() && !m.item.isEmpty() ? C_REVEALED : m.item.isEmpty() ? C_DIM : C_TEXT;
        chip(g, itemX, y, colW - labelW, h, (iconSpace > 0 ? "   " : "") + itemName, itemColor,
                false, false, mx, my, () -> openItemPicker(s, itemX, y + h), () -> {
                    m.item = "";
                    state.spreadEdited(m);
                }, itemTip);

        // Ligne 2 : nature | Téra
        final int y2 = l.infoY + rowH;
        text(Names.tr("feurcalc.nature"), left, textY(y2, h), C_LABEL);
        Nature nature = Names.nature(m.nature);
        chip(g, left + labelW, y2, colW - labelW, h, Names.natureName(m.nature), C_TEXT, false, false, mx, my,
                () -> openNaturePicker(s, left + labelW, y2 + h), null,
                List.of(Component.literal(Names.natureEffect(nature)), tr("feurcalc.tip.nature")));

        text(Names.tr("feurcalc.tera"), rightCol, textY(y2, h), C_LABEL);
        int toggleW = 24;
        // Formes Méga : d'abord celles de Cobblemon (Méga du serveur, même custom), sinon celles de Showdown
        List<FormData> megaForms = MonState.megaForms(m.species);
        if (megaForms.contains(m.form)) {
            megaForms.clear(); // déjà Méga-évolué (en combat) : pas de bouton
        }
        List<String> megaNames = new ArrayList<>();
        for (FormData f : megaForms) {
            megaNames.add(f.getName());
        }
        JsonObject megaSummary = state.side(s == 0);
        if (megaNames.isEmpty() && megaSummary != null && megaSummary.has("megas")
                && !MonState.megaForms(m.species).contains(m.form)) {
            megaSummary.getAsJsonArray("megas").forEach(e -> megaNames.add(e.getAsString()));
        }
        if (m.mega > megaNames.size()) {
            m.mega = 0;
        }
        int megaW = megaNames.isEmpty() ? 0 : font.width("Méga X") + 8;
        int teraW = colW - labelW - toggleW - 4 - (megaW > 0 ? megaW + 4 : 0);
        int teraX = rightCol + labelW;
        ElementalType teraIcon = Names.type(m.teraType);
        if (teraIcon != null) {
            final int iy = y2;
            iconOps.add(gg -> Ui.typeIcon(gg, teraIcon, teraX + 3, iy + (h - 9) / 2, 9));
        }
        chip(g, teraX, y2, teraW, h, (teraIcon != null ? "   " : "") + Names.typeName(m.teraType), C_TEXT, false, false,
                mx, my, () -> openTeraPicker(s, teraX, y2 + h), null, List.of(tr("feurcalc.tip.tera_type")));
        final int ty = y2;
        chip(g, teraX + teraW + 4, ty, toggleW, h, m.tera ? "ON" : "off", m.tera ? C_TEXT : C_DIM, m.tera, true, mx, my,
                () -> m.tera = !m.tera, null, List.of(tr("feurcalc.tip.tera")));
        if (megaW > 0) {
            int count = megaNames.size();
            String megaLabel = m.mega == 0 ? "Méga" : "Méga" + megaSuffix(megaNames.get(m.mega - 1));
            List<Component> megaTip = new ArrayList<>();
            megaTip.add(tr("feurcalc.tip.mega"));
            if (m.mega > 0) {
                megaTip.add(Component.literal(megaNames.get(m.mega - 1)).withStyle(ChatFormatting.YELLOW));
            }
            megaTip.add(tr("feurcalc.tip.cycle"));
            chip(g, teraX + teraW + 4 + toggleW + 4, ty, megaW, h, megaLabel, m.mega > 0 ? 0xFFFFB0E0 : C_DIM, m.mega > 0, true,
                    mx, my, () -> setMega(m, (m.mega + 1) % (count + 1), megaForms, megaNames),
                    () -> setMega(m, 0, megaForms, megaNames), megaTip);
        }

        // Ligne 3 : statut | vitesse
        final int y3 = l.infoY + 2 * rowH;
        text(Names.tr("feurcalc.status"), left, textY(y3, h), C_LABEL);
        chip(g, left + labelW, y3, colW - labelW, h, Names.statusName(m.status), m.status.isEmpty() ? C_DIM : 0xFFFFB070,
                false, false, mx, my, () -> m.status = cycle(Names.STATUSES, m.status, 1),
                () -> m.status = cycle(Names.STATUSES, m.status, -1), List.of(tr("feurcalc.tip.cycle")));

        text(Names.tr("feurcalc.speed"), rightCol, textY(y3, h), C_LABEL);
        JsonObject mine = state.side(s == 0);
        JsonObject theirs = state.side(s != 0);
        if (mine != null && theirs != null) {
            int sp = CalcState.getInt(mine, "speed", 0);
            int other = CalcState.getInt(theirs, "speed", 0);
            // Sous Distorsion, le plus lent agit en premier : la flèche dit qui joue avant
            int first = state.field.whoMovesFirst(0, sp, 0, other);
            String arrow;
            int color;
            String key;
            if (first > 0) {
                arrow = " ▲";
                color = 0xFF7FE08A;
                key = "feurcalc.speed.faster";
            } else if (first < 0) {
                arrow = " ▼";
                color = 0xFFFF8A7A;
                key = "feurcalc.speed.slower";
            } else {
                arrow = " =";
                color = 0xFFFFE07A;
                key = "feurcalc.speed.tie";
            }
            String label = sp + arrow;
            text(label, rightCol + labelW + 4, textY(y3, h), color);
            List<Component> speedTip = new ArrayList<>(List.of(tr(key, sp, other), tr("feurcalc.tip.speed")));
            if (state.field.trickRoom) {
                speedTip.add(tr("feurcalc.tip.speed.trickroom").withStyle(ChatFormatting.LIGHT_PURPLE));
            }
            tipArea(mx, my, rightCol, y3, colW, h, speedTip);
        }
    }

    private void drawMoves(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int y = l.movesY;
        int koRight = l.x + l.w;
        int koColW = 56;
        int dmgRight = koRight - koColW;
        int barW = 64;
        int barX = dmgRight - barW;
        int hy = textY(y, chipH) + (rowH - chipH) / 2;
        MonState target = mon(1 - s);
        String vs = Names.tr("feurcalc.moves.vs", target.isEmpty() ? "?" : shortName(target));
        // Bouton Z (capacités Z, comme Showdex), juste avant la colonne des dégâts
        int zW = 18;
        int zX = barX - 8 - zW;
        chip(g, zX, y + (rowH - chipH) / 2, zW, chipH, "Z", m.z ? 0xFF7FD3FF : C_DIM, m.z, true, mx, my,
                () -> m.z = !m.z, () -> m.z = false, List.of(tr("feurcalc.tip.z")));
        text(Ui.ellipsize(font, vs, zX - 6 - l.x), l.x, hy, C_LABEL);
        textCenter(Names.tr("feurcalc.moves.damage"), barX + barW / 2, hy, C_LABEL);
        textCenter(Names.tr("feurcalc.moves.ko"), koRight - (koColW - 6) / 2, hy, C_LABEL);

        for (int i = 0; i < 4; i++) {
            final int slot = i;
            int ry = y + rowH * (i + 1);
            int h = chipH;
            String id = m.moves[i];
            MoveTemplate template = Names.move(id);
            if (template != null) {
                ElementalType type = template.getElementalType();
                iconOps.add(gg -> Ui.typeIcon(gg, type, l.x + 1, ry + (h - 9) / 2, 9));
            }
            int nameX = l.x + 14;
            int nameW = barX - 6 - nameX;
            String label = id.isEmpty() ? Names.tr("feurcalc.moves.empty") : Names.moveName(id);
            JsonObject r = id.isEmpty() || target.isEmpty() ? null : state.move(s == 0, i);
            if (r != null && !CalcState.getString(r, "zName").isEmpty()) {
                // Nom de la capacité Z (traduit si Cobblemon la connaît)
                String zName = CalcState.getString(r, "zName");
                String zId = Names.normalize(zName);
                label = Names.move(zId) != null ? Names.moveName(zId) : zName;
            }
            List<Component> tip = new ArrayList<>();
            if (template != null) {
                tip.add(template.getDisplayName().copy().withStyle(ChatFormatting.YELLOW));
                String cat = template.getDamageCategory().getDisplayName().getString();
                String power = template.getPower() > 0 ? String.valueOf((int) template.getPower()) : "—";
                tip.add(tr("feurcalc.tip.move_info", Names.typeName(template.getElementalType().getName()), cat, power)
                        .withStyle(ChatFormatting.GRAY));
            }
            if (r != null && !CalcState.getString(r, "desc").isEmpty()) {
                tip.add(Component.literal(CalcState.getString(r, "desc")).withStyle(ChatFormatting.WHITE));
            }
            if (r != null && !CalcState.getString(r, "koAfter").isEmpty()) {
                tip.add(tr("feurcalc.tip.ko_after", endOfTurnFr(CalcState.getString(r, "koAfter"))).withStyle(ChatFormatting.AQUA));
            }
            boolean seen = !id.isEmpty() && m.revealedMoves.contains(id);
            if (seen) {
                tip.add(tr("feurcalc.tip.revealed_move").withStyle(ChatFormatting.GREEN));
            }
            tip.add(tr("feurcalc.tip.move").withStyle(ChatFormatting.DARK_GRAY));
            chip(g, nameX, ry, nameW, h, label, id.isEmpty() ? C_DIM : seen ? C_REVEALED : C_TEXT, false, false, mx, my,
                    () -> openMovePicker(s, slot, nameX, ry + h), () -> {
                        m.moves[slot] = "";
                        state.spreadEdited(m);
                    }, tip);

            if (template != null) {
                // liseré de la couleur du type à gauche de la ligne
                g.fill(l.x - 3, ry + 2, l.x - 2, ry + h - 2, 0xFF000000 | template.getElementalType().getHue());
            }
            if (id.isEmpty() || target.isEmpty()) {
                continue;
            }
            int ty = textY(ry, h);
            Theme.rect(g, barX, ry + 1, barW, h - 2, 2, Theme.FIELD);
            if (r == null) {
                textCenter("…", barX + barW / 2, ty, C_DIM);
                continue;
            }
            if (!r.has("known") || !r.get("known").getAsBoolean()) {
                textCenter("?", barX + barW / 2, ty, C_DIM);
                continue;
            }
            if ("Status".equals(CalcState.getString(r, "category"))) {
                textCenter(Names.tr("feurcalc.moves.status"), barX + barW / 2, ty, C_DIM);
                continue;
            }
            double min = CalcState.getDouble(r, "minPct", 0);
            double max = CalcState.getDouble(r, "maxPct", 0);
            int n = CalcState.getInt(r, "koN", 0);
            double chance = CalcState.getDouble(r, "koChance", 0);
            int color = max <= 0 ? C_DIM : Names.koColor(n, chance);
            // Barre de dégâts : foncé = dégâts minimum, clair = jusqu'au maximum (100 % = barre pleine)
            int maxW = (int) Math.round(barW * Math.min(100, max) / 100.0);
            int minW = (int) Math.round(barW * Math.min(100, min) / 100.0);
            if (maxW > 0) {
                Theme.rect(g, barX, ry + 1, Math.max(2, maxW), h - 2, 2, Theme.withAlpha(color, 0x38));
            }
            if (minW > 0) {
                Theme.rect(g, barX, ry + 1, Math.max(2, minW), h - 2, 2, Theme.withAlpha(color, 0x6A));
            }
            String dmg = max <= 0 ? "0%" : String.format(Locale.ROOT, "%.1f–%.1f%%", min, max);
            if (font.width(dmg) > barW - 6) {
                dmg = String.format(Locale.ROOT, "%.0f–%.0f%%", min, max);
            }
            textCenter(dmg, barX + barW / 2, ty, max <= 0 ? C_DIM : Theme.lighten(color, 0.35F));
            String ko = Names.koText(n, chance);
            if (!ko.isEmpty()) {
                int koW = Math.min(koColW - 6, font.width(ko) + 8);
                int koCenter = koRight - (koColW - 6) / 2;
                Theme.rect(g, koCenter - koW / 2, ry + 1, koW, h - 2, 2, Theme.darken(color, 0.62F));
                textCenter(Ui.ellipsize(font, ko, koW - 4), koCenter, ty, color);
            }
            tipArea(mx, my, barX, ry, koRight - barX, h, tip);
        }
    }

    /** "Charizard-Mega-X" / "Mega-X" / "mega_y" → " X", "Venusaur-Mega" / "Mega" → "". */
    private static String megaSuffix(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        int i = lower.indexOf("mega");
        String rest = i < 0 ? "" : name.substring(i + 4).replaceAll("[-_]", " ").trim();
        return rest.isEmpty() ? "" : " " + rest.toUpperCase(Locale.ROOT);
    }

    /** Talents des Méga de Showdown qui changent la météo (quand Cobblemon n'a pas la forme). */
    private static final Map<String, String> SHOWDOWN_MEGA_ABILITY = Map.of(
            "Charizard-Mega-Y", "drought", "Tyranitar-Mega", "sandstream", "Abomasnow-Mega", "snowwarning");

    /** Active / change / enlève la Méga : talent de la forme Méga (sa météo / son champ suivent tout seuls). */
    private void setMega(MonState m, int value, List<FormData> megaForms, List<String> megaNames) {
        String ability = null;
        if (value > 0 && !megaForms.isEmpty() && value <= megaForms.size()) {
            ability = MonState.defaultAbility(megaForms.get(value - 1));
        } else if (value > 0 && value <= megaNames.size()) {
            ability = SHOWDOWN_MEGA_ABILITY.get(megaNames.get(value - 1));
        }
        m.setMega(value, ability);
        state.tick();
    }

    /** Traduit la fin de la phrase de KO de Showdown : "Stealth Rock, Leftovers recovery, and toxic damage". */
    static String endOfTurnFr(String en) {
        String[][] words = {
            {"Leftovers recovery", "Restes"}, {"Black Sludge recovery", "Boue Noire (soin)"}, {"Black Sludge damage", "Boue Noire"},
            {"Grassy Terrain recovery", "Champ Herbu"}, {"Rain Dish recovery", "Cuvette"}, {"Dry Skin recovery", "Peau Sèche (soin)"},
            {"Dry Skin damage", "Peau Sèche"}, {"Ice Body recovery", "Corps Gel"}, {"Poison Heal", "Soin Poison"},
            {"Shell Bell recovery", "Grelot Coque"}, {"Leech Seed damage", "Vampigraine"}, {"Leech Seed recovery", "Vampigraine (soin)"},
            {"Salt Cure damage", "Salaison"}, {"toxic damage", "poison grave"}, {"poison damage", "poison"},
            {"burn damage", "brûlure"}, {"sandstorm damage", "tempête de sable"}, {"hail damage", "grêle"},
            {"Solar Power damage", "Force Soleil"}, {"Sticky Barb damage", "Piquants"}, {"Bad Dreams", "Mauvais Rêve"},
            {"Stealth Rock", "Piège de Roc"}, {"layers of Spikes", "couches de Picots"}, {"layer of Spikes", "couche de Picots"},
            {"Steelsurge", "Pics Acier"}, {"Life Orb recoil", "Orbe Vie"}, {"recoil damage", "contrecoup"},
            {" and ", " et "}, {", and ", ", et "},
        };
        String out = en;
        for (String[] w : words) {
            out = out.replace(w[0], w[1]);
        }
        return out;
    }

    private String shortName(MonState m) {
        return m.displayName.isEmpty() ? m.species.getTranslatedName().getString() : m.displayName;
    }

    private void drawStats(GuiGraphics g, int s, Layout l, MonState m, int mx, int my) {
        int y = l.statsY;
        int ty = textY(y, chipH) + (rowH - chipH) / 2;
        textRight(Names.tr("feurcalc.col.base"), l.x + colBaseRight, ty, C_LABEL);
        textCenter("IV", l.x + colIv + COL_IV_W / 2, ty, C_LABEL);
        int evTotal = m.evTotal();
        String ev = "EV";
        textCenter(ev, l.x + colEv + COL_EV_W / 2, ty, evTotal > 510 ? 0xFFFF6A5A : C_LABEL);
        tipArea(mx, my, l.x + colEv, y, COL_EV_W, rowH,
                List.of(tr("feurcalc.tip.ev_total", evTotal), tr("feurcalc.tip.scroll")));
        textRight(Names.tr("feurcalc.col.stat"), l.x + colStatRight, ty, C_LABEL);
        textCenter(Names.tr("feurcalc.col.boost"), l.x + colBoost + boostWidth() / 2, ty, C_LABEL);
        int remaining = Math.max(0, 510 - evTotal);
        if (colBoost + boostWidth() + 8 + font.width("510") <= l.w) {
            textRight(String.valueOf(remaining), l.x + l.w, ty, evTotal > 510 ? 0xFFFF6A5A : 0xFF6A7480);
            tipArea(mx, my, l.x + l.w - 20, y, 20, rowH, List.of(tr("feurcalc.tip.ev_left", remaining)));
        }

        JsonObject summary = state.side(s == 0);
        JsonObject stats = summary != null && summary.has("stats") ? summary.getAsJsonObject("stats") : null;
        Map<com.cobblemon.mod.common.api.pokemon.stats.Stat, Integer> base = m.calcForm().getBaseStats();
        for (int i = 0; i < 6; i++) {
            final int stat = i;
            int ry = statRowY(l, i);
            int rty = textY(ry, chipH);
            int nat = Names.natureModifier(m.nature, i);
            String label = Names.statLabel(i) + (nat > 0 ? "+" : nat < 0 ? "−" : "");
            text(label, l.x, rty, nat > 0 ? C_PLUS : nat < 0 ? C_MINUS : C_LABEL);
            JsonObject used = summary != null && summary.has("base") ? summary.getAsJsonObject("base") : null;
            Integer b = used != null && used.has(Names.STAT_IDS[i]) ? Integer.valueOf(used.get(Names.STAT_IDS[i]).getAsInt())
                    : base.get(Names.STATS[i]);
            textRight(b == null ? "?" : String.valueOf(b), l.x + colBaseRight, rty, b == null ? C_DIM : Theme.statColor(b));

            if (stats != null && stats.has(Names.STAT_IDS[i])) {
                int raw = stats.get(Names.STAT_IDS[i]).getAsInt();
                int boost = i == 0 ? 0 : m.boosts[i];
                int value = boosted(raw, boost);
                String weatherTip = weatherStatTip(summary, i);
                if (weatherTip != null) {
                    value = value * 3 / 2; // Glace sous la Neige : Déf ×1,5 ; Roche dans le Sable : Déf.Spé ×1,5
                }
                textRight(String.valueOf(value), l.x + colStatRight, rty,
                        boost > 0 || (weatherTip != null && boost == 0) ? 0xFF7FE08A : boost < 0 ? 0xFFFF8A7A : C_TEXT);
                if (boost != 0 || weatherTip != null) {
                    List<Component> tip = new java.util.ArrayList<>(List.of(tr("feurcalc.tip.boosted", raw, value)));
                    if (weatherTip != null) tip.add(tr(weatherTip));
                    tipArea(mx, my, l.x + colStatRight - 30, ry, 30, chipH, tip);
                }
            }
            if (i == 0) {
                continue;
            }
            int bx = l.x + colBoost;
            int h = chipH;
            chip(g, bx, ry, boostStep, h, "−", C_TEXT, false, true, mx, my,
                    () -> m.boosts[stat] = Math.max(-6, m.boosts[stat] - 1), null, null);
            int boost = m.boosts[i];
            String bt = boost > 0 ? "+" + boost : String.valueOf(boost);
            int vx = bx + boostStep + boostGap;
            chip(g, vx, ry, 20, h, bt, boost > 0 ? 0xFF7FE08A : boost < 0 ? 0xFFFF8A7A : C_DIM, false, true, mx, my,
                    null, () -> m.boosts[stat] = 0, null);
            chip(g, vx + 20 + boostGap, ry, boostStep, h, "+", C_TEXT, false, true, mx, my,
                    () -> m.boosts[stat] = Math.min(6, m.boosts[stat] + 1), null, null);
        }
    }

    /** Le bonus de météo sur une stat (déjà compté par le calcul des dégâts), ou null. */
    @Nullable
    private String weatherStatTip(@Nullable JsonObject summary, int i) {
        String w = state.field.weather;
        String type = i == 2 && "Snow".equals(w) ? "Ice" : i == 4 && "Sand".equals(w) ? "Rock" : null;
        if (type == null || summary == null || !summary.has("types")) {
            return null;
        }
        for (com.google.gson.JsonElement t : summary.getAsJsonArray("types")) {
            if (t.getAsString().equalsIgnoreCase(type)) {
                return i == 2 ? "feurcalc.tip.snow_def" : "feurcalc.tip.sand_spd";
            }
        }
        return null;
    }

    private static int boosted(int raw, int boost) {
        if (boost >= 0) {
            return raw * (2 + boost) / 2;
        }
        return raw * 2 / (2 - boost);
    }

    private void drawSide(GuiGraphics g, int s, Layout l, int mx, int my) {
        FieldState.Side side = fieldSide(s);
        String who = shortName(mon(s));
        int gap = 5;
        int w = (l.w - 2 * gap) / 3;
        int h = chipH;
        int y = l.sideY;
        chip(g, l.x, y, w, h, Names.tr("feurcalc.side.reflect"), C_TEXT, side.reflect, true, mx, my,
                () -> side.reflect = !side.reflect, null, List.of(tr("feurcalc.tip.reflect", who)));
        chip(g, l.x + w + gap, y, w, h, Names.tr("feurcalc.side.light_screen"), C_TEXT, side.lightScreen, true, mx, my,
                () -> side.lightScreen = !side.lightScreen, null, List.of(tr("feurcalc.tip.light_screen", who)));
        chip(g, l.x + l.w - w, y, w, h, Names.tr("feurcalc.side.aurora_veil"), C_TEXT, side.auroraVeil, true, mx, my,
                () -> side.auroraVeil = !side.auroraVeil, null, List.of(tr("feurcalc.tip.aurora_veil", who)));
        y += rowH;
        chip(g, l.x, y, w, h, Names.tr("feurcalc.side.stealth_rock"), C_TEXT, side.stealthRock, true, mx, my,
                () -> side.stealthRock = !side.stealthRock, null, List.of(tr("feurcalc.tip.hazards", who)));
        chip(g, l.x + w + gap, y, w, h, Names.tr("feurcalc.side.spikes", side.spikes), C_TEXT, side.spikes > 0, true, mx, my,
                () -> side.spikes = (side.spikes + 1) % 4, () -> side.spikes = Math.floorMod(side.spikes - 1, 4),
                List.of(tr("feurcalc.tip.hazards", who), tr("feurcalc.tip.cycle")));
        chip(g, l.x + l.w - w, y, w, h, Names.tr("feurcalc.side.tailwind"), C_TEXT, side.tailwind, true, mx, my,
                () -> side.tailwind = !side.tailwind, null, List.of(tr("feurcalc.tip.tailwind", who)));
        // Dégâts de fin de tour (comptés dans les chances de KO)
        y += rowH;
        int halfW = (l.w - gap) / 2;
        chip(g, l.x, y, halfW, h, Names.tr("feurcalc.side.leech_seed"), C_TEXT, side.seeded, true, mx, my,
                () -> side.seeded = !side.seeded, null, List.of(tr("feurcalc.tip.leech_seed", who)));
        chip(g, l.x + l.w - halfW, y, halfW, h, Names.tr("feurcalc.side.salt_cure"), C_TEXT, side.saltCure, true, mx, my,
                () -> side.saltCure = !side.saltCure, null, List.of(tr("feurcalc.tip.salt_cure", who)));
        if (layoutDoubles && state.field.doubles) {
            // Le partenaire en combat double
            y += rowH;
            int half = (l.w - gap) / 2;
            chip(g, l.x, y, half, h, Names.tr("feurcalc.side.helping_hand"), C_TEXT, side.helpingHand, true, mx, my,
                    () -> side.helpingHand = !side.helpingHand, null, List.of(tr("feurcalc.tip.helping_hand", who)));
            chip(g, l.x + l.w - half, y, half, h, Names.tr("feurcalc.side.friend_guard"), C_TEXT, side.friendGuard, true, mx, my,
                    () -> side.friendGuard = !side.friendGuard, null, List.of(tr("feurcalc.tip.friend_guard", who)));
        }
    }

    // =======================================================================================
    // Fenêtres de choix

    private void openPicker(Component title, List<Picker.Entry> entries, int x, int y, Consumer<Picker.Entry> onPick) {
        setFocused(null);
        picker = new Picker(font, title, entries, x, y, width, height, e -> {
            onPick.accept(e);
            syncBoxes(true);
        });
        picker.filter.setFocused(true);
    }

    private void openSpeciesPicker(int s, int x, int y) {
        pickerForms.clear();
        List<Species> all = new ArrayList<>(PokemonSpecies.getSpecies());
        all.sort(Comparator.comparingInt(Species::getNationalPokedexNumber));
        List<Picker.Entry> entries = new ArrayList<>();
        // Ton équipe (vraies stats : IV, EV, nature, talent, objet, attaques)
        List<Pokemon> team = CalcState.party();
        if (!team.isEmpty()) {
            String teamGroup = Names.tr("feurcalc.picker.team");
            entries.add(Picker.Entry.header(teamGroup));
            for (int i = 0; i < team.size(); i++) {
                Pokemon p = team.get(i);
                String label = p.getDisplayName(false).getString() + " · " + Names.tr("feurcalc.level_short", p.getLevel());
                List<String> types = Names.formTypes(p.getForm());
                entries.add(Picker.Entry.of("team:" + i, label, "#" + (i + 1), Names.type(types.isEmpty() ? "" : types.get(0)),
                        false, p.getSpecies().getName() + " " + p.getSpecies().getTranslatedName().getString())
                        .withGroup(teamGroup, null));
            }
        }
        // Adversaires déjà croisés en combat (le plus récent en premier), avec ce qu'ils ont révélé
        if (!CalcState.seenOpponents().isEmpty()) {
            entries.add(Picker.Entry.header(Names.tr("feurcalc.picker.seen")));
            List<Map.Entry<UUID, MonState>> seen = new ArrayList<>(CalcState.seenOpponents().entrySet());
            java.util.Collections.reverse(seen);
            for (Map.Entry<UUID, MonState> e : seen) {
                MonState sm = e.getValue();
                String label = shortName(sm) + " · " + Names.tr("feurcalc.level_short", sm.level);
                entries.add(Picker.Entry.of("seen:" + e.getKey(), label, "", null, false, sm.species.getName())
                        .withGroup(Names.tr("feurcalc.picker.seen"), null));
            }
        }
        if (!team.isEmpty() || !CalcState.seenOpponents().isEmpty()) {
            entries.add(Picker.Entry.header(Names.tr("feurcalc.picker.species")));
        }
        for (Species species : all) {
            String name = species.getTranslatedName().getString();
            String number = "#" + species.getNationalPokedexNumber();
            FormData standard = species.getStandardForm();
            Set<FormData> forms = new LinkedHashSet<>();
            forms.add(standard);
            forms.addAll(species.getForms());
            for (FormData form : forms) {
                String id = form.showdownId() + "@" + species.getResourceIdentifier();
                if (pickerForms.containsKey(id)) {
                    continue;
                }
                pickerForms.put(id, form);
                String form1 = form == standard ? "" : formLabel(form);
                String label = form1.isEmpty() ? name : name + " (" + form1 + ")";
                entries.add(Picker.Entry.of(id, label, number, null, !species.getImplemented(), species.getName() + " " + form.getName()));
            }
        }
        openPicker(tr("feurcalc.picker.species"), entries, x, y, e -> {
            if (e.id().startsWith("team:")) {
                List<Pokemon> party = CalcState.party();
                int idx = Integer.parseInt(e.id().substring(5));
                if (idx < party.size()) {
                    mon(s).copyFrom(MonState.fromPokemon(party.get(idx)));
                    state.tick();
                }
                return;
            }
            if (e.id().startsWith("seen:")) {
                MonState seen = CalcState.seenOpponents().get(UUID.fromString(e.id().substring(5)));
                if (seen != null) {
                    mon(s).copyFrom(seen);
                    state.tick();
                }
                return;
            }
            FormData form = pickerForms.get(e.id());
            if (form == null) {
                return;
            }
            MonState m = mon(s);
            int level = MonState.defaultLevel(m.isEmpty() ? 50 : m.level);
            MonState fresh = MonState.fromForm(form.getSpecies(), form, level);
            if (!SavedSets.apply(fresh)) {
                fresh.autoSet = true; // le set le plus joué, dès que les sets sont chargés
            }
            m.copyFrom(fresh);
            state.tick();
        });
    }

    private void openAbilityPicker(int s, int x, int y) {
        MonState m = mon(s);
        List<String> own = MonState.formAbilities(m.form);
        List<Picker.Entry> entries = new ArrayList<>();
        for (String id : own) {
            entries.add(Picker.Entry.of(id, Names.abilityName(id), "", null, false, ""));
        }
        List<Picker.Entry> others = new ArrayList<>();
        for (AbilityTemplate template : Abilities.all()) {
            String id = template.getName();
            if (own.contains(id) || id.equals("dummy")) {
                continue;
            }
            others.add(Picker.Entry.of(id, Names.abilityName(id), "", null, true, ""));
        }
        others.sort(Comparator.comparing(e -> Names.normalize(e.label())));
        entries.addAll(others);
        openPicker(tr("feurcalc.picker.ability"), entries, x, y, e -> {
            m.ability = e.id();
            state.spreadEdited(m);
        });
    }

    private void cycleAbility(int s) {
        MonState m = mon(s);
        List<String> own = MonState.formAbilities(m.form);
        if (own.isEmpty()) {
            return;
        }
        int index = own.indexOf(m.ability);
        m.ability = own.get((index + 1) % own.size());
        state.spreadEdited(m);
    }

    private void openItemPicker(int s, int x, int y) {
        MonState m = mon(s);
        List<Picker.Entry> entries = new ArrayList<>();
        entries.add(Picker.Entry.of("", Names.tr("feurcalc.none"), "", null, false, "aucun none"));
        for (Map.Entry<String, Item> e : Names.itemsById().entrySet()) {
            ItemStack stack = new ItemStack(e.getValue());
            entries.add(Picker.Entry.item(e.getKey(), stack.getHoverName().getString(), stack));
        }
        openPicker(tr("feurcalc.picker.item"), entries, x, y, e -> {
            m.item = e.id();
            state.spreadEdited(m);
        });
    }

    private void openNaturePicker(int s, int x, int y) {
        MonState m = mon(s);
        List<Picker.Entry> entries = new ArrayList<>();
        List<Nature> natures = new ArrayList<>(Natures.all());
        natures.sort(Comparator.comparing(n -> Names.normalize(I18n.get(n.getDisplayName()))));
        for (Nature nature : natures) {
            String id = nature.getName().getPath();
            entries.add(Picker.Entry.of(id, I18n.get(nature.getDisplayName()), Names.natureEffect(nature), null, false, ""));
        }
        openPicker(tr("feurcalc.picker.nature"), entries, x, y, e -> {
            m.nature = e.id();
            state.spreadEdited(m);
        });
    }

    private void openTeraPicker(int s, int x, int y) {
        MonState m = mon(s);
        List<Picker.Entry> entries = new ArrayList<>();
        for (ElementalType type : ElementalTypes.all()) {
            entries.add(Picker.Entry.of(type.getName(), type.getDisplayName().getString(), "", type, false, ""));
        }
        entries.add(Picker.Entry.of("stellar", Names.tr("feurcalc.type.stellar"), "", null, false, "stellar"));
        openPicker(tr("feurcalc.picker.tera"), entries, x, y, e -> {
            m.teraType = e.id();
            state.spreadEdited(m);
        });
    }

    /** Ligne d'attaque avec son % d'utilisation à droite (comme Showdex). */
    private Picker.Entry movePickerEntry(MoveTemplate template, int pct, boolean dim) {
        String detail = pct >= 0 ? pct + " %" : moveDetail(template);
        return Picker.Entry.of(template.getName(), template.getDisplayName().getString(), detail, template.getElementalType(), dim, "");
    }

    private void openMovePicker(int s, int slot, int x, int y) {
        MonState m = mon(s);
        Set<String> learnable = new LinkedHashSet<>();
        if (m.form != null) {
            Learnset learnset = m.form.getMoves();
            for (List<MoveTemplate> list : learnset.getLevelUpMoves().values()) {
                addNames(learnable, list);
            }
            addNames(learnable, learnset.getTmMoves());
            addNames(learnable, learnset.getEggMoves());
            addNames(learnable, learnset.getTutorMoves());
            addNames(learnable, learnset.getEvolutionMoves());
            addNames(learnable, learnset.getLegacyMoves());
            addNames(learnable, learnset.getSpecialMoves());
            addNames(learnable, learnset.getFormChangeMoves());
        }
        // Comme Showdex : les attaques du set choisi, puis les plus jouées sur Showdown (avec leur %), puis le reste
        Map<String, Integer> usagePct = new java.util.LinkedHashMap<>();
        SmogonSets.SmogonSet usage = SmogonSets.usageFor(m);
        if (usage != null) {
            for (int i = 0; i < usage.moves().size(); i++) {
                usagePct.put(usage.moves().get(i), i < usage.movePcts().length ? usage.movePcts()[i] : -1);
            }
            for (int i = 0; i < usage.moreMoves().size(); i++) {
                usagePct.putIfAbsent(usage.moreMoves().get(i), i < usage.moreMovePcts().length ? usage.moreMovePcts()[i] : -1);
            }
        }
        Set<String> pool = new LinkedHashSet<>();
        SmogonSets.SmogonSet current = SmogonSets.current(m);
        if (current != null) {
            pool.addAll(current.moves());
        }
        for (String id : m.moves) {
            if (!id.isEmpty()) {
                pool.add(id);
            }
        }
        Map<String, MoveTemplate> byId = new HashMap<>();
        for (MoveTemplate template : Moves.all()) {
            byId.put(template.getName(), template);
        }

        List<Picker.Entry> poolEntries = new ArrayList<>();
        List<Picker.Entry> usageEntries = new ArrayList<>();
        Set<String> listed = new java.util.HashSet<>();
        String poolGroup = Names.tr("feurcalc.moves.pool");
        String usageGroup = Names.tr("feurcalc.moves.usage");
        for (String id : pool) {
            MoveTemplate template = byId.get(id);
            if (template != null && listed.add(id)) {
                poolEntries.add(movePickerEntry(template, usagePct.getOrDefault(id, -1), !learnable.isEmpty() && !learnable.contains(id))
                        .withGroup(poolGroup, List.of(Component.literal(moveDetail(template)))));
            }
        }
        // Les plus jouées : tri par % décroissant
        List<Map.Entry<String, Integer>> byUsage = new ArrayList<>(usagePct.entrySet());
        byUsage.sort((u1, u2) -> Integer.compare(u2.getValue(), u1.getValue()));
        for (Map.Entry<String, Integer> e : byUsage) {
            MoveTemplate template = byId.get(e.getKey());
            if (template != null && listed.add(e.getKey())) {
                usageEntries.add(movePickerEntry(template, e.getValue(), !learnable.isEmpty() && !learnable.contains(e.getKey()))
                        .withGroup(usageGroup, List.of(Component.literal(moveDetail(template)))));
            }
        }

        List<Picker.Entry> main = new ArrayList<>();
        List<Picker.Entry> others = new ArrayList<>();
        for (MoveTemplate template : Moves.all()) {
            String id = template.getName();
            if (listed.contains(id)) {
                continue;
            }
            boolean learns = learnable.contains(id);
            Picker.Entry entry = Picker.Entry.of(id, template.getDisplayName().getString(), moveDetail(template),
                    template.getElementalType(), !learns, "");
            (learns ? main : others).add(entry);
        }
        main.sort(Comparator.comparing(e -> Names.normalize(e.label())));
        others.sort(Comparator.comparing(e -> Names.normalize(e.label())));
        List<Picker.Entry> entries = new ArrayList<>();
        entries.add(Picker.Entry.of("", Names.tr("feurcalc.moves.none"), "", null, false, "aucune none"));
        if (!poolEntries.isEmpty()) {
            entries.add(Picker.Entry.header(poolGroup));
            entries.addAll(poolEntries);
        }
        if (!usageEntries.isEmpty()) {
            entries.add(Picker.Entry.header(usageGroup));
            entries.addAll(usageEntries);
        }
        if (!poolEntries.isEmpty() || !usageEntries.isEmpty()) {
            entries.add(Picker.Entry.header(Names.tr("feurcalc.moves.all")));
        }
        entries.addAll(main);
        entries.addAll(others);
        openPicker(tr("feurcalc.picker.move", slot + 1), entries, x, y, e -> {
            m.moves[slot] = e.id();
            state.spreadEdited(m);
        });
    }

    private static void addNames(Set<String> target, Collection<MoveTemplate> moves) {
        for (MoveTemplate template : moves) {
            target.add(template.getName());
        }
    }

    private static String moveDetail(MoveTemplate template) {
        String category = template.getDamageCategory().getName().toLowerCase(Locale.ROOT);
        String shortCat = Names.tr("feurcalc.category." + category);
        if (template.getPower() > 0) {
            return shortCat + " " + (int) template.getPower();
        }
        return shortCat;
    }
}
