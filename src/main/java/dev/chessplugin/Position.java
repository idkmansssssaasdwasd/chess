package dev.chessplugin;

import java.util.ArrayList;
import java.util.List;

/** A move. promo is 0 or one of q r b n (lowercase). */
record Move(int from, int to, char promo) {}

/** Full chess rules: legal moves, castling, en passant, promotion, draw detection helpers. */
final class Position {
    // index = rank * 8 + file, a1 = 0, h8 = 63. Uppercase = white, lowercase = black, ' ' = empty.
    final char[] b = new char[64];
    boolean white = true, wK = true, wQ = true, bK = true, bQ = true;
    int ep = -1, half = 0, full = 1;

    private static final int[][] KN = {{2, 1}, {2, -1}, {-2, 1}, {-2, -1}, {1, 2}, {1, -2}, {-1, 2}, {-1, -2}};
    // first four are straight lines, last four are diagonals
    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    static Position start() {
        Position p = new Position();
        String back = "RNBQKBNR";
        for (int f = 0; f < 8; f++) {
            p.b[f] = back.charAt(f);
            p.b[8 + f] = 'P';
            p.b[48 + f] = 'p';
            p.b[56 + f] = Character.toLowerCase(back.charAt(f));
        }
        for (int i = 16; i < 48; i++) p.b[i] = ' ';
        return p;
    }

    Position copy() {
        Position c = new Position();
        System.arraycopy(b, 0, c.b, 0, 64);
        c.white = white; c.wK = wK; c.wQ = wQ; c.bK = bK; c.bQ = bQ;
        c.ep = ep; c.half = half; c.full = full;
        return c;
    }

    private static boolean in(int r, int f) { return r >= 0 && r < 8 && f >= 0 && f < 8; }

    boolean attacked(int sq, boolean byWhite) {
        int r = sq / 8, f = sq % 8;
        int pr = byWhite ? r - 1 : r + 1;
        char pawn = byWhite ? 'P' : 'p';
        for (int df = -1; df <= 1; df += 2) {
            if (in(pr, f + df) && b[pr * 8 + f + df] == pawn) return true;
        }
        char kn = byWhite ? 'N' : 'n', kg = byWhite ? 'K' : 'k';
        for (int[] d : KN) {
            if (in(r + d[0], f + d[1]) && b[(r + d[0]) * 8 + f + d[1]] == kn) return true;
        }
        for (int dr = -1; dr <= 1; dr++) {
            for (int df = -1; df <= 1; df++) {
                if ((dr != 0 || df != 0) && in(r + dr, f + df) && b[(r + dr) * 8 + f + df] == kg) return true;
            }
        }
        char rk = byWhite ? 'R' : 'r', bs = byWhite ? 'B' : 'b', q = byWhite ? 'Q' : 'q';
        for (int i = 0; i < 8; i++) {
            boolean straight = i < 4;
            int rr = r + DIRS[i][0], ff = f + DIRS[i][1];
            while (in(rr, ff)) {
                char c = b[rr * 8 + ff];
                if (c != ' ') {
                    if (c == q || (straight && c == rk) || (!straight && c == bs)) return true;
                    break;
                }
                rr += DIRS[i][0];
                ff += DIRS[i][1];
            }
        }
        return false;
    }

    int kingSq(boolean w) {
        char k = w ? 'K' : 'k';
        for (int i = 0; i < 64; i++) if (b[i] == k) return i;
        return -1;
    }

    boolean inCheck(boolean w) {
        int k = kingSq(w);
        return k >= 0 && attacked(k, !w);
    }

    List<Move> legal() {
        List<Move> out = new ArrayList<>();
        for (Move m : pseudo()) {
            if (!apply(m).inCheck(white)) out.add(m);
        }
        return out;
    }

    private List<Move> pseudo() {
        List<Move> out = new ArrayList<>();
        for (int s = 0; s < 64; s++) {
            char c = b[s];
            if (c == ' ' || Character.isUpperCase(c) != white) continue;
            int r = s / 8, f = s % 8;
            char t = Character.toLowerCase(c);
            switch (t) {
                case 'p' -> pawn(out, s, r, f);
                case 'n' -> { for (int[] d : KN) step(out, s, r + d[0], f + d[1]); }
                case 'k' -> {
                    for (int[] d : DIRS) step(out, s, r + d[0], f + d[1]);
                    castle(out, s);
                }
                default -> {
                    for (int i = 0; i < 8; i++) {
                        if (t == 'b' && i < 4) continue;
                        if (t == 'r' && i >= 4) continue;
                        slide(out, s, r, f, DIRS[i]);
                    }
                }
            }
        }
        return out;
    }

    private void step(List<Move> out, int s, int r, int f) {
        if (!in(r, f)) return;
        char t = b[r * 8 + f];
        if (t == ' ' || Character.isUpperCase(t) != white) out.add(new Move(s, r * 8 + f, '\0'));
    }

    private void slide(List<Move> out, int s, int r, int f, int[] d) {
        int rr = r + d[0], ff = f + d[1];
        while (in(rr, ff)) {
            char t = b[rr * 8 + ff];
            if (t == ' ') out.add(new Move(s, rr * 8 + ff, '\0'));
            else {
                if (Character.isUpperCase(t) != white) out.add(new Move(s, rr * 8 + ff, '\0'));
                break;
            }
            rr += d[0];
            ff += d[1];
        }
    }

    private void addPawn(List<Move> out, int from, int to, boolean promo) {
        if (promo) for (char p : "qrbn".toCharArray()) out.add(new Move(from, to, p));
        else out.add(new Move(from, to, '\0'));
    }

    private void pawn(List<Move> out, int s, int r, int f) {
        int dir = white ? 1 : -1, startRank = white ? 1 : 6, lastRank = white ? 7 : 0;
        int r1 = r + dir;
        if (r1 < 0 || r1 > 7) return;
        if (b[r1 * 8 + f] == ' ') {
            addPawn(out, s, r1 * 8 + f, r1 == lastRank);
            if (r == startRank && b[(r + 2 * dir) * 8 + f] == ' ') out.add(new Move(s, (r + 2 * dir) * 8 + f, '\0'));
        }
        for (int df = -1; df <= 1; df += 2) {
            int ff = f + df;
            if (ff < 0 || ff > 7) continue;
            int t = r1 * 8 + ff;
            char tc = b[t];
            if ((tc != ' ' && Character.isUpperCase(tc) != white) || (tc == ' ' && t == ep)) {
                addPawn(out, s, t, r1 == lastRank);
            }
        }
    }

    private void castle(List<Move> out, int s) {
        if (white && s == 4) {
            if (wK && b[7] == 'R' && b[5] == ' ' && b[6] == ' '
                    && !attacked(4, false) && !attacked(5, false) && !attacked(6, false)) out.add(new Move(4, 6, '\0'));
            if (wQ && b[0] == 'R' && b[1] == ' ' && b[2] == ' ' && b[3] == ' '
                    && !attacked(4, false) && !attacked(3, false) && !attacked(2, false)) out.add(new Move(4, 2, '\0'));
        } else if (!white && s == 60) {
            if (bK && b[63] == 'r' && b[61] == ' ' && b[62] == ' '
                    && !attacked(60, true) && !attacked(61, true) && !attacked(62, true)) out.add(new Move(60, 62, '\0'));
            if (bQ && b[56] == 'r' && b[57] == ' ' && b[58] == ' ' && b[59] == ' '
                    && !attacked(60, true) && !attacked(59, true) && !attacked(58, true)) out.add(new Move(60, 58, '\0'));
        }
    }

    Position apply(Move m) {
        Position n = copy();
        char p = n.b[m.from()], cap = n.b[m.to()];
        boolean pawn = Character.toLowerCase(p) == 'p';
        if (pawn && cap == ' ' && m.from() % 8 != m.to() % 8) n.b[m.to() + (white ? -8 : 8)] = ' '; // en passant
        n.b[m.to()] = m.promo() != 0 ? (white ? Character.toUpperCase(m.promo()) : m.promo()) : p;
        n.b[m.from()] = ' ';
        if (Character.toLowerCase(p) == 'k' && Math.abs(m.to() - m.from()) == 2) { // castling: move the rook
            if (m.to() > m.from()) { n.b[m.from() + 1] = n.b[m.from() + 3]; n.b[m.from() + 3] = ' '; }
            else { n.b[m.from() - 1] = n.b[m.from() - 4]; n.b[m.from() - 4] = ' '; }
        }
        n.ep = (pawn && Math.abs(m.to() - m.from()) == 16) ? (m.from() + m.to()) / 2 : -1;
        n.half = (pawn || cap != ' ') ? 0 : half + 1;
        n.rights(m.from());
        n.rights(m.to());
        if (!white) n.full++;
        n.white = !white;
        return n;
    }

    private void rights(int sq) {
        switch (sq) {
            case 4 -> { wK = false; wQ = false; }
            case 60 -> { bK = false; bQ = false; }
            case 0 -> wQ = false;
            case 7 -> wK = false;
            case 56 -> bQ = false;
            case 63 -> bK = false;
            default -> { }
        }
    }

    boolean insufficientMaterial() {
        int minors = 0;
        for (char c : b) {
            char t = Character.toLowerCase(c);
            if (t == 'p' || t == 'r' || t == 'q') return false;
            if (t == 'n' || t == 'b') minors++;
        }
        return minors <= 1;
    }

    String key() {
        return new String(b) + white + wK + wQ + bK + bQ + ep;
    }
}
