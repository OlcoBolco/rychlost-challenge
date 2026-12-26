package cz.kdytobylo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Online hra „Kdy to bylo?“ po místní Wi-Fi: malý HTTP server bez závislostí.
 * Stejná logika i API jako online/server.js. Nepoužívá nic z Androidu, takže jde spustit i na počítači:
 *   java cz.kdytobylo.GameServer <složka se soubory www> [port]
 */
public final class GameServer {

    /** Odkud se berou soubory stránek (host.html, hrac.html, index.html, styl.css, qrcode.js, udalosti.js). */
    public interface Assets { byte[] read(String name) throws IOException; }

    private static final Map<String, String[]> FILES = new HashMap<>();
    static {
        FILES.put("/", new String[]{"host.html", "text/html"});
        FILES.put("/hrac", new String[]{"hrac.html", "text/html"});
        FILES.put("/hra", new String[]{"index.html", "text/html"});
        FILES.put("/styl.css", new String[]{"styl.css", "text/css"});
        FILES.put("/qrcode.js", new String[]{"qrcode.js", "text/javascript"});
        FILES.put("/udalosti.js", new String[]{"udalosti.js", "text/javascript"});
        FILES.put("/obrazky.js", new String[]{"obrazky.js", "text/javascript"});
    }
    private static final List<String> ALL_CATS = Arrays.asList("s", "c", "v", "k", "p", "j", "d", "h", "b", "m", "f", "o", "g", "z", "l", "i", "x", "y");
    private static final List<Integer> LIMITS = Arrays.asList(0, 15, 30, 60, 90);

    private final Assets assets;
    private final SecureRandom rnd = new SecureRandom();
    private final ScheduledExecutorService sched = Executors.newScheduledThreadPool(1);
    private final List<Client> clients = new CopyOnWriteArrayList<>();
    private ServerSocket ss;
    private int port;

    // události
    private final List<int[]> years = new ArrayList<>(); // [rok]
    private final List<String[]> cards = new ArrayList<>(); // [téma, text, vysvětlivka]

    // stav hry
    private static final class Player { String id, name; int tot; int conns; }
    private static final class Last { Integer g; Integer d; int p; }
    private String phase;
    private int max, limit, round;
    private List<String> cats;
    private final List<Player> players = new ArrayList<>();
    private final List<Integer> deck = new ArrayList<>();
    private Integer card;
    private final Map<String, Integer> guesses = new HashMap<>();
    private final Map<String, Last> last = new HashMap<>();
    private Long deadline;
    private String img, gid;
    private boolean voided, go;
    private int dur;
    private final Map<String, Integer> w = new HashMap<>();
    private static final int[] WF = {1, 2, 3, 4, 6, 8, 12, 17, 25, 40};
    private ScheduledFuture<?> timer;

    public GameServer(Assets assets) throws IOException {
        this.assets = assets;
        loadCards();
        reset();
    }

    public int port() { return port; }

    // ---------- události ----------
    private void loadCards() throws IOException {
        String src = new String(assets.read("udalosti.js"), StandardCharsets.UTF_8);
        int a = src.indexOf('[', src.indexOf("UDALOSTI"));
        int b = src.lastIndexOf(']');
        List<?> list = (List<?>) Json.parse(src.substring(a, b + 1));
        for (Object o : list) {
            List<?> e = (List<?>) o;
            years.add(new int[]{((Double) e.get(0)).intValue()});
            cards.add(new String[]{(String) e.get(1), (String) e.get(2), e.size() > 3 ? (String) e.get(3) : null});
        }
    }

    // ---------- logika hry ----------
    private void reset() {
        phase = "setup"; max = 4; cats = new ArrayList<>(ALL_CATS); limit = 0;
        players.clear(); deck.clear(); card = null; round = 0; guesses.clear(); last.clear(); deadline = null;
        img = null; gid = newId(); voided = false; w.clear();
    }

    static int pts(int d) { return (int) Math.round(100 * Math.exp(-d / 25.0)); }

    private int wOf(String k) { Integer v = w.get(k); return WF[Math.min(10, Math.max(1, v == null ? 1 : v)) - 1]; }

    private boolean deckHas(String cat) {
        for (int id : deck) if (cards.get(id)[0].equals(cat)) return true;
        return false;
    }

    /** Šance témat: nejdřív se podle vah vylosuje téma, pak karta z něj, která ještě nebyla. */
    private int draw() {
        List<String> cs = new ArrayList<>();
        for (String k : cats) for (String[] c : cards) if (c[0].equals(k)) { cs.add(k); break; }
        if (cs.isEmpty()) for (String[] c : cards) if (!cs.contains(c[0])) cs.add(c[0]);
        int tot = 0; for (String k : cs) tot += wOf(k);
        double r = rnd.nextDouble() * tot; String cat = cs.get(cs.size() - 1);
        for (String k : cs) { r -= wOf(k); if (r < 0) { cat = k; break; } }
        if (!deckHas(cat)) {
            List<Integer> add = new ArrayList<>();
            for (int i = 0; i < cards.size(); i++) if (cards.get(i)[0].equals(cat) && (card == null || i != card)) add.add(i);
            Collections.shuffle(add, rnd); deck.addAll(add);
        }
        if (!deckHas(cat)) for (int i = 0; i < cards.size(); i++) if (cards.get(i)[0].equals(cat)) deck.add(i);
        List<Integer> pool = new ArrayList<>();
        for (int i = 0; i < deck.size(); i++) if (cards.get(deck.get(i))[0].equals(cat)) pool.add(i);
        return deck.remove((int) pool.get(rnd.nextInt(pool.size())));
    }

    private void setW(Object o) {
        w.clear();
        if (o instanceof Map) for (Map.Entry<?, ?> e : ((Map<?, ?>) o).entrySet()) {
            String k = String.valueOf(e.getKey());
            if (k.matches("[a-z]") && e.getValue() instanceof Number) {
                double d = ((Number) e.getValue()).doubleValue();
                if (d == Math.floor(d) && d >= 2 && d <= 10) w.put(k, (int) d);
            }
        }
    }

    private void cancelTimer() { if (timer != null) { timer.cancel(false); timer = null; } }

    private void ask() {
        card = draw(); round++; guesses.clear(); last.clear(); phase = "question"; img = null; voided = false;
        // Hostitel nejdřív přečte otázku; hráči píšou a čas běží až po „Můžete psát“.
        cancelTimer(); go = false; deadline = null;
    }

    private void go() {
        if (!"question".equals(phase) || go) return;
        go = true;
        deadline = limit > 0 ? System.currentTimeMillis() + limit * 1000L : null;
        dur = limit;
        if (limit > 0) timer = sched.schedule(() -> { synchronized (this) { reveal(); push(); } }, limit * 1000L + 300, TimeUnit.MILLISECONDS);
    }

    private void reveal() {
        if (!"question".equals(phase)) return;
        cancelTimer();
        int y = years.get(card)[0];
        for (Player p : players) {
            Integer g = guesses.get(p.id);
            Last r = new Last();
            if (g != null) { r.g = g; r.d = Math.abs(g - y); r.p = pts(r.d); }
            p.tot += r.p;
            last.put(p.id, r);
        }
        phase = "reveal"; deadline = null;
    }

    /** Hostitel ukončí kolo bez bodů: tipy se ukážou, ale nikdo nic nezíská. */
    private void skip() {
        if (!"question".equals(phase)) return;
        cancelTimer();
        int y = years.get(card)[0];
        for (Player p : players) {
            Integer g = guesses.get(p.id);
            Last r = new Last();
            if (g != null) { r.g = g; r.d = Math.abs(g - y); }
            last.put(p.id, r);
        }
        phase = "reveal"; deadline = null; voided = true;
    }

    private Map<String, Object> lastMap(Last l) {
        if (l == null) return null;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("g", l.g); m.put("p", l.p); m.put("d", l.d);
        return m;
    }

    private List<Player> sorted() {
        List<Player> s = new ArrayList<>(players);
        s.sort((a, b) -> b.tot - a.tot);
        return s;
    }

    private Player find(String id) {
        if (id == null) return null;
        for (Player p : players) if (p.id.equals(id)) return p;
        return null;
    }

    private boolean open() { return "reveal".equals(phase) || "over".equals(phase); }

    private synchronized Map<String, Object> hostView() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("role", "host"); v.put("phase", phase); v.put("go", go); v.put("max", max); v.put("cats", new ArrayList<>(cats));
        v.put("limit", limit); v.put("round", round); v.put("deadline", deadline); v.put("now", System.currentTimeMillis());
        v.put("w", new LinkedHashMap<>(w)); v.put("void", voided); v.put("dur", dur > 0 ? dur : limit);
        List<Object> ps = new ArrayList<>();
        for (Player p : players) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.id); m.put("name", p.name); m.put("tot", p.tot);
            m.put("answered", guesses.containsKey(p.id)); m.put("online", p.conns > 0);
            ps.add(m);
        }
        v.put("players", ps);
        if (card != null) {
            String[] c = cards.get(card);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", card); m.put("c", c[0]); m.put("t", c[1]);
            m.put("y", open() ? years.get(card)[0] : null); m.put("e", open() ? c[2] : null);
            v.put("card", m);
        } else v.put("card", null);
        v.put("img", img);
        if (open()) {
            List<Object> b = new ArrayList<>();
            for (Player p : sorted()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", p.id); m.put("name", p.name); m.put("tot", p.tot); m.put("last", lastMap(last.get(p.id)));
                b.add(m);
            }
            v.put("board", b);
        } else v.put("board", null);
        v.put("port", port);
        List<Object> ad = new ArrayList<>();
        for (String[] a : lanAddrs()) { Map<String, Object> m = new LinkedHashMap<>(); m.put("ip", a[0]); m.put("name", a[1]); ad.add(m); }
        v.put("addrs", ad);
        v.put("total", cards.size());
        if (round > 0) {
            Map<String, Object> sv = new LinkedHashMap<>();
            sv.put("gid", gid); sv.put("max", max); sv.put("cats", new ArrayList<>(cats)); sv.put("w", new LinkedHashMap<>(w)); sv.put("limit", limit);
            sv.put("round", round); sv.put("deck", new ArrayList<>(deck));
            List<Object> sp = new ArrayList<>();
            for (Player p : players) { Map<String, Object> m = new LinkedHashMap<>(); m.put("id", p.id); m.put("name", p.name); m.put("tot", p.tot); sp.add(m); }
            sv.put("players", sp);
            v.put("save", sv);
        } else v.put("save", null);
        return v;
    }

    private synchronized Map<String, Object> playerView(String id) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("role", "player");
        Player me = find(id);
        if (me == null) {
            v.put("phase", "join"); v.put("full", players.size() >= max);
            boolean op = !"setup".equals(phase) && !"over".equals(phase);
            v.put("open", op);
            List<Object> free = new ArrayList<>();
            if (op) for (Player p : players) if (p.conns == 0) free.add(p.name);
            v.put("free", free);
            return v;
        }
        v.put("phase", phase); v.put("go", go); v.put("round", round); v.put("deadline", deadline); v.put("now", System.currentTimeMillis());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", me.id); m.put("name", me.name); m.put("tot", me.tot);
        v.put("me", m);
        v.put("guess", guesses.get(id));
        v.put("year", open() && card != null ? years.get(card)[0] : null);
        v.put("mine", open() ? lastMap(last.get(id)) : null);
        v.put("void", open() && voided);
        // Po vyhodnocení vidí hráči i otázku a vysvětlivku.
        v.put("text", open() && card != null ? cards.get(card)[1] : null);
        v.put("expl", open() && card != null ? cards.get(card)[2] : null);
        if (open()) {
            List<Object> b = new ArrayList<>();
            for (Player p : sorted()) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("name", p.name); r.put("tot", p.tot); r.put("last", lastMap(last.get(p.id))); r.put("me", p.id.equals(id));
                b.add(r);
            }
            v.put("board", b);
        } else v.put("board", null);
        List<Object> names = new ArrayList<>();
        for (Player p : players) names.add(p.name);
        v.put("names", names);
        v.put("img", ("question".equals(phase) || open()) && img != null && !img.isEmpty() ? img : null);
        return v;
    }

    private Player freeSlot(Object n) {
        String nm = n == null ? "" : String.valueOf(n).trim();
        for (Player p : players) if (p.conns == 0 && p.name.equalsIgnoreCase(nm)) return p;
        return null;
    }

    private String cleanName(Object n, Player own) {
        String s = n == null ? "" : String.valueOf(n);
        s = s.replaceAll("[\\u0000-\\u001f<>]", "").trim();
        if (s.length() > 16) s = s.substring(0, 16).trim();
        if (s.isEmpty()) s = "Hráč";
        if (taken(s, own)) { int i = 2; while (taken(s + " " + i, own)) i++; s = s + " " + i; }
        return s;
    }

    private boolean taken(String x, Player own) {
        for (Player p : players) if (p != own && p.name.equalsIgnoreCase(x)) return true;
        return false;
    }

    private String newId() {
        byte[] b = new byte[9];
        rnd.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static int num(Object o, int def) { return o instanceof Number ? ((Number) o).intValue() : def; }

    private synchronized String hostCmd(String name, Map<String, Object> b) {
        switch (name) {
            case "prepare": {
                max = Math.min(12, Math.max(1, num(b.get("max"), 4)));
                List<String> cs = new ArrayList<>();
                if (b.get("cats") instanceof List) for (Object o : (List<?>) b.get("cats"))
                    if (o instanceof String && ((String) o).matches("[a-z]")) cs.add((String) o);
                if (!cs.isEmpty()) cats = cs;
                int l = num(b.get("limit"), 0);
                limit = LIMITS.contains(l) ? l : 0;
                setW(b.get("w"));
                deck.clear(); card = null; round = 0; guesses.clear(); last.clear();
                if (Boolean.TRUE.equals(b.get("keepPlayers"))) { for (Player p : players) p.tot = 0; }
                else players.clear();
                // Jména ze šablony: místa čekají, až se hráč se stejným jménem připojí.
                if (b.get("names") instanceof List) for (Object n : (List<?>) b.get("names")) {
                    if (players.size() >= max) break;
                    Player p = new Player(); p.id = newId(); p.name = cleanName(n, p); players.add(p);
                }
                while (players.size() > max) players.remove(players.size() - 1);
                gid = newId(); img = null;
                phase = "lobby";
                return null;
            }
            case "restore": {
                Map<?, ?> s = b.get("snap") instanceof Map ? (Map<?, ?>) b.get("snap") : new HashMap<>();
                cancelTimer(); reset();
                max = Math.min(12, Math.max(1, num(s.get("max"), 4)));
                List<String> cs = new ArrayList<>();
                if (s.get("cats") instanceof List) for (Object o : (List<?>) s.get("cats"))
                    if (o instanceof String && ((String) o).matches("[a-z]")) cs.add((String) o);
                if (!cs.isEmpty()) cats = cs;
                int l = num(s.get("limit"), 0);
                limit = LIMITS.contains(l) ? l : 0;
                setW(s.get("w"));
                round = Math.max(0, num(s.get("round"), 0));
                if (s.get("deck") instanceof List) for (Object o : (List<?>) s.get("deck")) {
                    int i = num(o, -1);
                    if (o instanceof Number && ((Number) o).doubleValue() == i && i >= 0 && i < cards.size()) deck.add(i);
                }
                if (s.get("gid") instanceof String && ((String) s.get("gid")).matches("[\\w-]{1,30}")) gid = (String) s.get("gid");
                if (s.get("players") instanceof List) for (Object o : (List<?>) s.get("players")) {
                    if (!(o instanceof Map) || players.size() >= max) continue;
                    Map<?, ?> x = (Map<?, ?>) o;
                    Player p = new Player();
                    p.id = x.get("id") instanceof String && ((String) x.get("id")).matches("[\\w-]{1,30}") ? (String) x.get("id") : newId();
                    p.tot = Math.max(0, num(x.get("tot"), 0));
                    p.name = cleanName(x.get("name"), p);
                    players.add(p);
                }
                for (Client c : clients) { Player m = find(c.id); if (m != null) m.conns++; }
                phase = "lobby";
                return null;
            }
            case "img": {
                if (num(b.get("round"), -1) != round || card == null) return null;
                String u = b.get("url") == null ? "" : String.valueOf(b.get("url"));
                img = u.length() < 1000 && u.matches("https://upload\\.wikimedia\\.org/[^\\s\"'<>]+") ? u : "";
                return null;
            }
            case "start": if (!players.isEmpty()) ask(); return null;
            case "next": if ("reveal".equals(phase) || "lobby".equals(phase)) ask(); return null;
            case "reveal": reveal(); return null;
            case "skip": skip(); return null;
            case "go": go(); return null;
            case "settings": {
                if (b.get("cats") instanceof List) {
                    List<String> cs = new ArrayList<>();
                    for (Object o : (List<?>) b.get("cats")) {
                        if (!(o instanceof String) || !((String) o).matches("[a-z]") || cs.contains(o)) continue;
                        for (String[] c : cards) if (c[0].equals(o)) { cs.add((String) o); break; }
                    }
                    if (!cs.isEmpty()) cats = cs;
                }
                if (b.get("w") != null) setW(b.get("w"));
                if (b.get("limit") instanceof Number && LIMITS.contains(num(b.get("limit"), -1))) limit = num(b.get("limit"), 0);
                return null;
            }
            case "end": cancelTimer(); if ("question".equals(phase)) reveal(); phase = "over"; deadline = null; return null;
            case "setup": cancelTimer(); phase = "setup"; return null;
            case "reset": {
                cancelTimer();
                int m = max, lm = limit; List<String> cs = cats; Map<String, Integer> ww = new HashMap<>(w);
                reset(); max = m; limit = lm; cats = cs; w.putAll(ww);
                return null;
            }
            case "kick": {
                Object id = b.get("id");
                players.removeIf(p -> p.id.equals(id));
                if (id != null) guesses.remove(String.valueOf(id));
                return null;
            }
            default: return "Neznámý příkaz";
        }
    }

    // ---------- adresy v místní síti ----------
    private List<String[]> addrCache;
    private long addrAt;

    private static int rank(String n) {
        if (n.matches("(?i)^(wlan|ap|swlan|softap|en|eth|wl).*")) return 0;
        if (n.matches("(?i).*(rmnet|ccmni|pdp|tun|docker|br-|veth).*")) return 2;
        return 1;
    }

    synchronized List<String[]> lanAddrs() {
        if (addrCache != null && System.currentTimeMillis() - addrAt < 10000) return addrCache;
        List<String[]> found = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try { if (!ni.isUp()) continue; } catch (Exception e) { continue; }
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        String ip = a.getHostAddress();
                        boolean dup = false;
                        for (String[] f : found) if (f[0].equals(ip)) dup = true;
                        if (!dup) found.add(new String[]{ip, ni.getName()});
                    }
                }
            }
        } catch (Exception ignored) { }
        found.sort((x, y) -> rank(x[1]) - rank(y[1]));
        addrCache = found; addrAt = System.currentTimeMillis();
        return found;
    }

    private boolean isLocal(Socket s) {
        InetAddress a = s.getInetAddress();
        if (a == null) return false;
        if (a.isLoopbackAddress()) return true;
        String ip = a.getHostAddress();
        for (String[] x : lanAddrs()) if (x[0].equals(ip)) return true;
        return false;
    }

    // ---------- živé aktualizace (Server-Sent Events) ----------
    private static final class Client { final OutputStream out; final boolean host; final String id;
        Client(OutputStream out, boolean host, String id) { this.out = out; this.host = host; this.id = id; } }

    private void push() {
        for (Client c : clients) {
            String data = Json.write(c.host ? hostView() : playerView(c.id));
            send(c, "data: " + data + "\n\n");
        }
    }

    private void send(Client c, String s) {
        try {
            synchronized (c) { c.out.write(s.getBytes(StandardCharsets.UTF_8)); c.out.flush(); }
        } catch (IOException e) { clients.remove(c); }
    }

    // ---------- HTTP ----------
    /** Spustí server na prvním volném portu od 8080. */
    public void start() throws IOException {
        IOException err = null;
        for (int p = 8080; p < 8090; p++) {
            try { start(p); return; } catch (IOException e) { err = e; }
        }
        throw err;
    }

    public void start(int p) throws IOException {
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        s.bind(new InetSocketAddress("0.0.0.0", p));
        ss = s; port = p;
        Thread t = new Thread(this::acceptLoop, "kdy-to-bylo-server");
        t.setDaemon(true);
        t.start();
        sched.scheduleAtFixedRate(() -> { for (Client c : clients) send(c, ": ping\n\n"); }, 20, 20, TimeUnit.SECONDS);
    }

    public void stop() {
        try { if (ss != null) ss.close(); } catch (IOException ignored) { }
        sched.shutdownNow();
    }

    private void acceptLoop() {
        while (!ss.isClosed()) {
            try {
                Socket s = ss.accept();
                Thread t = new Thread(() -> handle(s), "kdy-to-bylo-spojeni");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (ss.isClosed()) return;
            }
        }
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) throw new IOException("Řádek je moc dlouhý");
        }
        if (c == -1 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static void respond(OutputStream out, int code, String type, byte[] body, String extra) throws IOException {
        String status = code == 200 ? "OK" : code == 302 ? "Found" : code == 403 ? "Forbidden" : code == 404 ? "Not Found" : code == 409 ? "Conflict" : "Bad Request";
        String h = "HTTP/1.1 " + code + " " + status + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + body.length + "\r\n"
            + "Cache-Control: no-store\r\nConnection: close\r\n" + (extra == null ? "" : extra) + "\r\n";
        out.write(h.getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    private static void json(OutputStream out, int code, Object o) throws IOException {
        respond(out, code, "application/json; charset=utf-8", Json.write(o).getBytes(StandardCharsets.UTF_8), null);
    }

    private static Map<String, Object> err(String msg) { Map<String, Object> m = new LinkedHashMap<>(); m.put("error", msg); return m; }
    private static Map<String, Object> ok() { Map<String, Object> m = new LinkedHashMap<>(); m.put("ok", true); return m; }

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(30000);
            InputStream in = sock.getInputStream();
            OutputStream out = sock.getOutputStream();
            String line = readLine(in);
            if (line == null) return;
            String[] parts = line.split(" ");
            if (parts.length < 2) return;
            String method = parts[0], target = parts[1];
            int len = 0;
            String h;
            while ((h = readLine(in)) != null && !h.isEmpty()) {
                int i = h.indexOf(':');
                if (i > 0 && h.substring(0, i).trim().equalsIgnoreCase("content-length")) len = Integer.parseInt(h.substring(i + 1).trim());
            }
            String path = target, query = "";
            int q = target.indexOf('?');
            if (q >= 0) { path = target.substring(0, q); query = target.substring(q + 1); }
            Map<String, String> qs = new HashMap<>();
            for (String kv : query.split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) qs.put(URLDecoder.decode(kv.substring(0, e), "UTF-8"), URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
            }

            if ("GET".equals(method) && FILES.containsKey(path)) {
                if ("/".equals(path) && !isLocal(sock)) { respond(out, 302, "text/plain", new byte[0], "Location: /hrac\r\n"); return; }
                String[] f = FILES.get(path);
                respond(out, 200, f[1] + "; charset=utf-8", assets.read(f[0]), null);
                return;
            }
            if ("/api/ping".equals(path)) {
                Map<String, Object> m = ok(); m.put("host", isLocal(sock));
                json(out, 200, m); return;
            }
            if ("/api/events".equals(path)) {
                boolean host = "host".equals(qs.get("role"));
                if (host && !isLocal(sock)) { json(out, 403, err("Jen pro hostitele")); return; }
                sock.setSoTimeout(0);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\nConnection: keep-alive\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
                String id = qs.getOrDefault("id", "");
                Client c = new Client(out, host, id);
                synchronized (this) { Player me = find(id); if (me != null) me.conns++; }
                clients.add(c);
                push();
                try { while (in.read() != -1) { /* čekáme na odpojení */ } } catch (IOException ignored) { }
                clients.remove(c);
                synchronized (this) { Player me = find(id); if (me != null) me.conns = Math.max(0, me.conns - 1); }
                push();
                return;
            }
            if (!"POST".equals(method)) { json(out, 404, err("Nenalezeno")); return; }
            if (len > 100000) { json(out, 400, err("Chybný požadavek")); return; }
            byte[] buf = new byte[len];
            int r = 0;
            while (r < len) { int n = in.read(buf, r, len - r); if (n < 0) break; r += n; }
            Map<String, Object> b;
            try {
                Object o = len == 0 ? new LinkedHashMap<String, Object>() : Json.parse(new String(buf, 0, r, StandardCharsets.UTF_8));
                if (!(o instanceof Map)) throw new IllegalArgumentException();
                @SuppressWarnings("unchecked") Map<String, Object> mm = (Map<String, Object>) o;
                b = mm;
            } catch (RuntimeException e) { json(out, 400, err("Chybný požadavek")); return; }

            if (path.startsWith("/api/host/")) {
                if (!isLocal(sock)) { json(out, 403, err("Hru může řídit jen hostitel")); return; }
                String e = hostCmd(path.substring(10), b);
                if (e != null) { json(out, 404, err(e)); return; }
                push(); json(out, 200, ok()); return;
            }
            if ("/api/join".equals(path)) {
                Map<String, Object> res;
                int code = 200;
                synchronized (this) {
                    Player me = find(b.get("id") instanceof String ? (String) b.get("id") : null);
                    if (me != null) {
                        me.name = cleanName(b.get("name") != null ? b.get("name") : me.name, me);
                        res = new LinkedHashMap<>(); res.put("id", me.id);
                    } else if ("setup".equals(phase) || "over".equals(phase)) {
                        code = 409; res = err("Hostitel ještě nepřipravil hru. Zkus to za chvíli.");
                    } else if ((me = freeSlot(b.get("name"))) != null) {
                        // Uložená hra nebo šablona: hráč se stejným jménem dostane zpět své místo i body.
                        res = new LinkedHashMap<>(); res.put("id", me.id);
                    } else if (players.size() >= max) {
                        code = 409; res = err("Hra je plná.");
                    } else {
                        me = new Player(); me.id = newId(); me.name = cleanName(b.get("name"), me);
                        players.add(me);
                        res = new LinkedHashMap<>(); res.put("id", me.id);
                    }
                }
                if (code == 200) push();
                json(out, code, res); return;
            }
            if ("/api/guess".equals(path)) {
                int code = 200; Map<String, Object> res;
                synchronized (this) {
                    Player me = find(b.get("id") instanceof String ? (String) b.get("id") : null);
                    Object gv = b.get("g");
                    if (me == null) { code = 404; res = err("Nejsi ve hře"); }
                    else if (!"question".equals(phase) || !go) { code = 409; res = err("Počkej, až hostitel řekne, že můžete psát."); }
                    else if (!(gv instanceof Number) || Double.isNaN(((Number) gv).doubleValue()) || Math.abs(((Number) gv).doubleValue()) > 9999) { code = 400; res = err("Neplatný rok"); }
                    else {
                        guesses.put(me.id, (int) ((Number) gv).doubleValue());
                        boolean all = true;
                        for (Player p : players) if (!guesses.containsKey(p.id)) all = false;
                        if (all) reveal();
                        res = ok();
                    }
                }
                if (code == 200) push();
                json(out, code, res); return;
            }
            json(out, 404, err("Nenalezeno"));
        } catch (Exception ignored) { }
    }

    // ---------- spuštění na počítači (pro testy) ----------
    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        GameServer g = new GameServer(name -> Files.readAllBytes(Paths.get(dir, name)));
        if (args.length > 1) g.start(Integer.parseInt(args[1])); else g.start();
        System.out.println("Kdy to bylo? běží na http://localhost:" + g.port());
        for (String[] a : g.lanAddrs()) System.out.println("Hráči: http://" + a[0] + ":" + g.port() + "/hrac (" + a[1] + ")");
        Thread.currentThread().join();
    }
}
