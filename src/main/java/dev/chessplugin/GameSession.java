package dev.chessplugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** One running game. Renders a clean 2D board in chat, with every square clickable. */
final class GameSession {
    // ---- look & feel: tweak these to restyle the board ----
    private static final TextColor LIGHT = TextColor.color(0xEEEED2);   // light square marker
    private static final TextColor DARK = TextColor.color(0x769656);    // dark square marker
    private static final TextColor WHITE_PIECE = TextColor.color(0xFFFFFF);
    private static final TextColor BLACK_PIECE = TextColor.color(0xE8A33D);
    private static final TextColor LAST_MOVE = TextColor.color(0xF6F669);
    private static final TextColor MOVE_DOT = TextColor.color(0x8FD14F);
    private static final TextColor CAPTURE = TextColor.color(0xFF5555);
    private static final TextColor MUTED = TextColor.color(0x8A8A8A);
    private static final String EMPTY = "-";   // all glyphs are 5px wide in the default font, so columns stay aligned
    private static final String DOT = "o";

    private final ChessPlugin plugin;
    private final UUID whiteId, blackId;
    private final String whiteName, blackName;

    private Position pos = Position.start();
    private List<Move> legal = pos.legal();
    private final Map<String, Integer> seen = new HashMap<>();
    private int selected = -1;
    private Move last;
    private Move pendingPromo;
    private boolean over;
    private Component result = Component.empty();
    private UUID drawOffer;

    GameSession(ChessPlugin plugin, Player white, Player black) {
        this.plugin = plugin;
        this.whiteId = white.getUniqueId();
        this.blackId = black.getUniqueId();
        this.whiteName = white.getName();
        this.blackName = black.getName();
        seen.put(pos.key(), 1);
    }

    boolean has(UUID id) { return whiteId.equals(id) || blackId.equals(id); }

    private boolean isTurn(UUID id) { return (pos.white ? whiteId : blackId).equals(id); }

    private UUID other(UUID id) { return whiteId.equals(id) ? blackId : whiteId; }

    private String nameOf(UUID id) { return whiteId.equals(id) ? whiteName : blackName; }

    // ------------------------------------------------------------------ input

    void click(Player p, int sq) {
        UUID me = p.getUniqueId();
        if (over) return;
        if (!isTurn(me)) { p.sendMessage(ChessPlugin.msg("It's not your turn.", NamedTextColor.GRAY)); return; }
        if (pendingPromo != null) { show(); return; }
        char c = pos.b[sq];
        boolean own = c != ' ' && Character.isUpperCase(c) == pos.white;
        if (own) {
            boolean movable = legal.stream().anyMatch(m -> m.from() == sq);
            selected = (sq == selected || !movable) ? -1 : sq;
            show();
            return;
        }
        if (selected >= 0) {
            List<Move> ms = legal.stream().filter(m -> m.from() == selected && m.to() == sq).toList();
            if (ms.size() == 1) { play(ms.get(0)); return; }
            if (ms.size() > 1) { pendingPromo = ms.get(0); show(); return; }
        }
        selected = -1;
        show();
    }

    void promote(Player p, char piece) {
        if (over || pendingPromo == null || !isTurn(p.getUniqueId())) return;
        for (Move m : legal) {
            if (m.from() == pendingPromo.from() && m.to() == pendingPromo.to() && m.promo() == piece) {
                play(m);
                return;
            }
        }
    }

    void resign(Player p) {
        if (over) return;
        finish(Component.text(p.getName() + " resigned. " + nameOf(other(p.getUniqueId())) + " wins.", NamedTextColor.GOLD));
    }

    void offerDraw(Player p) {
        if (over) return;
        UUID me = p.getUniqueId();
        if (drawOffer != null && !drawOffer.equals(me)) {
            finish(Component.text("Draw agreed.", NamedTextColor.GOLD));
            return;
        }
        drawOffer = me;
        show();
    }

    void forfeit(UUID quitter) {
        if (over) return;
        finish(Component.text(nameOf(quitter) + " left the game. " + nameOf(other(quitter)) + " wins.", NamedTextColor.GOLD));
    }

    // ------------------------------------------------------------------ game flow

    private void play(Move m) {
        pos = pos.apply(m);
        last = m;
        selected = -1;
        pendingPromo = null;
        drawOffer = null;
        legal = pos.legal();
        int count = seen.merge(pos.key(), 1, Integer::sum);
        sound(Sound.BLOCK_WOOD_PLACE, 1.0f);

        String winner = nameOf(pos.white ? blackId : whiteId);
        if (legal.isEmpty()) {
            if (pos.inCheck(pos.white)) finish(Component.text("Checkmate. " + winner + " wins.", NamedTextColor.GOLD));
            else finish(Component.text("Stalemate. Draw.", NamedTextColor.GOLD));
        } else if (count >= 3) {
            finish(Component.text("Draw by threefold repetition.", NamedTextColor.GOLD));
        } else if (pos.half >= 100) {
            finish(Component.text("Draw by the fifty-move rule.", NamedTextColor.GOLD));
        } else if (pos.insufficientMaterial()) {
            finish(Component.text("Draw by insufficient material.", NamedTextColor.GOLD));
        } else {
            show();
        }
    }

    private void finish(Component res) {
        over = true;
        result = res;
        selected = -1;
        pendingPromo = null;
        show();
        sound(Sound.ENTITY_PLAYER_LEVELUP, 1.2f);
        plugin.remove(this);
    }

    private void sound(Sound s, float pitch) {
        for (UUID id : new UUID[]{whiteId, blackId}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.playSound(p.getLocation(), s, 0.6f, pitch);
        }
    }

    // ------------------------------------------------------------------ rendering

    void show() {
        for (UUID id : new UUID[]{whiteId, blackId}) show(id);
    }

    void show(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) p.sendMessage(board(id));
    }

    private static String sqName(int s) { return "" + (char) ('a' + s % 8) + (s / 8 + 1); }

    private Component board(UUID viewer) {
        boolean whiteView = !blackId.equals(viewer);
        boolean mover = !over && isTurn(viewer);
        Set<Integer> dests = new HashSet<>();
        if (mover && selected >= 0) for (Move m : legal) if (m.from() == selected) dests.add(m.to());

        TextComponent.Builder out = Component.text();
        out.append(Component.newline());
        out.append(player("White", whiteName, pos.white && !over))
                .append(Component.text("   vs   ", MUTED))
                .append(player("Black", blackName, !pos.white && !over))
                .append(Component.newline());

        for (int i = 0; i < 8; i++) {
            int r = whiteView ? 7 - i : i;
            out.append(Component.text(" " + (r + 1) + " ", MUTED));
            for (int j = 0; j < 8; j++) {
                int f = whiteView ? j : 7 - j;
                out.append(square(r * 8 + f, mover, dests));
            }
            out.append(Component.text(" " + (r + 1), MUTED)).append(Component.newline());
        }
        StringBuilder files = new StringBuilder("   ");
        for (int j = 0; j < 8; j++) files.append(' ').append((char) ('a' + (whiteView ? j : 7 - j))).append(' ');
        out.append(Component.text(files.toString(), MUTED)).append(Component.newline());

        out.append(Component.text(" ")).append(status(viewer, mover));
        if (!over) out.append(Component.newline()).append(Component.text(" ")).append(footer(viewer));
        return out.build();
    }

    private Component player(String side, String name, boolean active) {
        Component c = Component.text(side + " ", MUTED).append(Component.text(name, active ? NamedTextColor.WHITE : MUTED));
        return active ? c.decorate(TextDecoration.BOLD) : c;
    }

    private Component square(int s, boolean clickable, Set<Integer> dests) {
        char c = pos.b[s];
        boolean lightSquare = (s / 8 + s % 8) % 2 == 1;
        boolean dest = dests.contains(s);
        boolean lastSq = last != null && (last.from() == s || last.to() == s);
        String glyph;
        TextColor color;
        boolean bold = true, underline = false;
        if (c == ' ') {
            glyph = dest ? DOT : EMPTY;
            color = dest ? MOVE_DOT : lastSq ? LAST_MOVE : lightSquare ? LIGHT : DARK;
            bold = dest;
        } else {
            glyph = String.valueOf(Character.toUpperCase(c));
            color = Character.isUpperCase(c) ? WHITE_PIECE : BLACK_PIECE;
            if (dest) color = CAPTURE;
            if (s == selected) { color = LAST_MOVE; underline = true; }
            if (last != null && last.to() == s) underline = true;
        }
        Component t = Component.text(" " + glyph + " ", color)
                .decoration(TextDecoration.BOLD, bold)
                .decoration(TextDecoration.UNDERLINED, underline)
                .hoverEvent(HoverEvent.showText(Component.text(sqName(s))));
        return clickable ? t.clickEvent(ClickEvent.runCommand("/chess sq " + sqName(s))) : t;
    }

    private Component status(UUID viewer, boolean mover) {
        if (over) return result;
        if (pendingPromo != null && mover) {
            TextComponent.Builder b = Component.text().append(Component.text("Promote to  ", NamedTextColor.WHITE));
            String[][] opts = {{"q", "Queen"}, {"r", "Rook"}, {"b", "Bishop"}, {"n", "Knight"}};
            for (String[] o : opts) {
                b.append(button(o[0].toUpperCase(), MOVE_DOT, "/chess promote " + o[0], o[1])).append(Component.text(" "));
            }
            return b.build();
        }
        String check = pos.inCheck(pos.white) ? "  Check!" : "";
        if (mover) return Component.text("Your move" + check, NamedTextColor.GREEN);
        return Component.text("Waiting for " + nameOf(other(viewer)) + check, MUTED);
    }

    private Component footer(UUID viewer) {
        TextComponent.Builder b = Component.text();
        b.append(button("Resign", CAPTURE, "/chess resign", "Resign the game")).append(Component.text("  "));
        if (drawOffer == null) b.append(button("Offer draw", MUTED, "/chess draw", "Offer a draw"));
        else if (drawOffer.equals(viewer)) b.append(Component.text("Draw offered", MUTED));
        else b.append(button("Accept draw", MOVE_DOT, "/chess draw", nameOf(drawOffer) + " offered a draw"));
        return b.build();
    }

    static Component button(String label, TextColor color, String cmd, String hover) {
        return Component.text("[" + label + "]", color)
                .clickEvent(ClickEvent.runCommand(cmd))
                .hoverEvent(HoverEvent.showText(Component.text(hover)));
    }
}
