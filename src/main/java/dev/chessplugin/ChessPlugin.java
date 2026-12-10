package dev.chessplugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class ChessPlugin extends JavaPlugin implements Listener, TabExecutor {
    private static final TextColor ACCENT = TextColor.color(0x8FD14F);
    private static final long CHALLENGE_MS = 60_000L;

    private final Map<UUID, GameSession> games = new HashMap<>();
    /** Pending challenges, keyed by the player who was challenged. */
    private final Map<UUID, Challenge> challenges = new HashMap<>();

    private record Challenge(UUID from, Boolean challengerWhite, long expires) {}

    @Override
    public void onEnable() {
        var cmd = getCommand("chess");
        if (cmd != null) { cmd.setExecutor(this); cmd.setTabCompleter(this); }
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    static Component msg(String text, TextColor color) {
        return Component.text("Chess ", ACCENT).append(Component.text(text, color));
    }

    void remove(GameSession g) { games.values().removeIf(x -> x == g); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        challenges.remove(id);
        challenges.values().removeIf(c -> c.from().equals(id));
        GameSession g = games.get(id);
        if (g != null) g.forfeit(id);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] a) {
        if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        GameSession g = games.get(p.getUniqueId());
        switch (sub) {
            case "challenge" -> challenge(p, a);
            case "accept" -> accept(p);
            case "decline" -> decline(p);
            case "sq" -> {
                int sq = a.length > 1 ? parseSquare(a[1]) : -1;
                if (g == null) notInGame(p); else if (sq >= 0) g.click(p, sq);
            }
            case "promote" -> {
                if (g == null) notInGame(p);
                else if (a.length > 1 && a[1].length() == 1 && "qrbn".contains(a[1].toLowerCase(Locale.ROOT))) {
                    g.promote(p, a[1].toLowerCase(Locale.ROOT).charAt(0));
                }
            }
            case "resign" -> { if (g == null) notInGame(p); else g.resign(p); }
            case "draw" -> { if (g == null) notInGame(p); else g.offerDraw(p); }
            case "board" -> { if (g == null) notInGame(p); else g.show(p.getUniqueId()); }
            default -> help(p);
        }
        return true;
    }

    private void notInGame(Player p) { p.sendMessage(msg("You're not in a game. Try /chess challenge <player>.", NamedTextColor.GRAY)); }

    private static int parseSquare(String s) {
        if (s.length() != 2) return -1;
        int f = s.charAt(0) - 'a', r = s.charAt(1) - '1';
        return (f < 0 || f > 7 || r < 0 || r > 7) ? -1 : r * 8 + f;
    }

    private void help(Player p) {
        p.sendMessage(Component.newline()
                .append(msg("Commands", NamedTextColor.WHITE)).append(Component.newline())
                .append(Component.text("  /chess challenge <player> [white|black|random]", NamedTextColor.GRAY)).append(Component.newline())
                .append(Component.text("  /chess accept   /chess decline", NamedTextColor.GRAY)).append(Component.newline())
                .append(Component.text("  /chess resign   /chess draw   /chess board", NamedTextColor.GRAY)));
    }

    private void challenge(Player p, String[] a) {
        if (a.length < 2) { help(p); return; }
        Player target = Bukkit.getPlayerExact(a[1]);
        if (target == null) { p.sendMessage(msg("That player isn't online.", NamedTextColor.RED)); return; }
        if (target.equals(p)) { p.sendMessage(msg("You can't challenge yourself.", NamedTextColor.RED)); return; }
        if (games.containsKey(p.getUniqueId())) { p.sendMessage(msg("Finish your current game first.", NamedTextColor.RED)); return; }
        if (games.containsKey(target.getUniqueId())) { p.sendMessage(msg(target.getName() + " is already in a game.", NamedTextColor.RED)); return; }

        Boolean white = null;
        if (a.length > 2) {
            switch (a[2].toLowerCase(Locale.ROOT)) {
                case "white" -> white = true;
                case "black" -> white = false;
                default -> { }
            }
        }
        challenges.put(target.getUniqueId(), new Challenge(p.getUniqueId(), white, System.currentTimeMillis() + CHALLENGE_MS));
        p.sendMessage(msg("Challenge sent to " + target.getName() + ". It expires in 60 seconds.", NamedTextColor.GRAY));
        target.sendMessage(Component.newline()
                .append(msg(p.getName() + " challenges you to a game of chess.", NamedTextColor.WHITE)).append(Component.newline())
                .append(Component.text("  ")
                        .append(GameSession.button("Accept", ACCENT, "/chess accept", "Start the game"))
                        .append(Component.text("  "))
                        .append(GameSession.button("Decline", TextColor.color(0xFF5555), "/chess decline", "Decline the challenge"))));
    }

    private void accept(Player p) {
        Challenge c = challenges.remove(p.getUniqueId());
        if (c == null || c.expires() < System.currentTimeMillis()) {
            p.sendMessage(msg("You have no pending challenge.", NamedTextColor.GRAY));
            return;
        }
        Player challenger = Bukkit.getPlayer(c.from());
        if (challenger == null) { p.sendMessage(msg("The challenger went offline.", NamedTextColor.GRAY)); return; }
        if (games.containsKey(challenger.getUniqueId()) || games.containsKey(p.getUniqueId())) {
            p.sendMessage(msg("One of you is already in a game.", NamedTextColor.RED));
            return;
        }
        boolean challengerWhite = c.challengerWhite() != null ? c.challengerWhite() : ThreadLocalRandom.current().nextBoolean();
        GameSession g = challengerWhite ? new GameSession(this, challenger, p) : new GameSession(this, p, challenger);
        games.put(challenger.getUniqueId(), g);
        games.put(p.getUniqueId(), g);
        g.show();
    }

    private void decline(Player p) {
        Challenge c = challenges.remove(p.getUniqueId());
        if (c == null) { p.sendMessage(msg("You have no pending challenge.", NamedTextColor.GRAY)); return; }
        Player challenger = Bukkit.getPlayer(c.from());
        if (challenger != null) challenger.sendMessage(msg(p.getName() + " declined your challenge.", NamedTextColor.GRAY));
        p.sendMessage(msg("Challenge declined.", NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            for (String x : List.of("challenge", "accept", "decline", "resign", "draw", "board")) {
                if (x.startsWith(a[0].toLowerCase(Locale.ROOT))) out.add(x);
            }
        } else if (a.length == 2 && a[0].equalsIgnoreCase("challenge")) {
            for (Player pl : Bukkit.getOnlinePlayers()) {
                if (pl.getName().toLowerCase(Locale.ROOT).startsWith(a[1].toLowerCase(Locale.ROOT))) out.add(pl.getName());
            }
        } else if (a.length == 3 && a[0].equalsIgnoreCase("challenge")) {
            for (String x : List.of("white", "black", "random")) if (x.startsWith(a[2].toLowerCase(Locale.ROOT))) out.add(x);
        }
        return out;
    }
}
