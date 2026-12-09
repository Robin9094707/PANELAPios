package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static eu.simplexsmp.adminsuite.SimplexAdminSuite.appMap;

/** Shared preview and execution boundary for app, web and the Java/Bedrock admin menus. */
final class AccountTransfer {
    static final String FEATURE = "account-transfer-v1";
    private static final String ENDPOINT = "/v1/account-transfer";
    private static final String CONFIRM = "TAUSCHEN";
    private static final long VALID_MS = 90_000;
    private final SimplexAdminSuite plugin;
    private final Path root = Path.of(".").toAbsolutePath().normalize();
    private final AccountTransferFiles files;
    private final Set<UUID> held = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean executing = new AtomicBoolean();
    private volatile boolean recoveryUnavailable;

    /**
     * What a transfer touches. {@code playerData} is the classic swap of both game states (default on, so older
     * clients keep their behaviour); {@code simplexHomes} copies or moves live SimplexHomes homes from the old to the new account.
     */
    record Options(boolean playerData, boolean points, boolean luckPerms, boolean homes, boolean multiverse, HomeTransfer.Request simplexHomes) {
        Options {
            if (simplexHomes == null) simplexHomes = new HomeTransfer.Request(HomeTransfer.OFF, HomeTransfer.MERGE, List.of());
            if (!playerData) { points = false; luckPerms = false; homes = false; multiverse = false; }
        }
        static Options from(Map<String,Object> body) {
            Object names = body.get("homeNames");
            List<String> list = names instanceof List<?> raw ? raw.stream().map(String::valueOf).toList() : List.of();
            return new Options(!Boolean.FALSE.equals(body.get("playerData")), Boolean.TRUE.equals(body.get("points")), Boolean.TRUE.equals(body.get("luckPerms")),
                Boolean.TRUE.equals(body.get("homes")), Boolean.TRUE.equals(body.get("multiverse")),
                new HomeTransfer.Request(Objects.toString(body.get("homeMode"), ""), Objects.toString(body.get("homeTarget"), ""), list));
        }
        Map<String,Object> json() {
            return appMap("playerData", playerData, "points", points, "luckPerms", luckPerms, "homes", homes, "multiverse", multiverse,
                "homeMode", simplexHomes.mode(), "homeTarget", simplexHomes.target(), "homeNames", simplexHomes.names());
        }
        Options withData(boolean on) { return new Options(on, points, luckPerms, homes, multiverse, simplexHomes); }
        Options withHomes(String mode, String target) { return new Options(playerData, points, luckPerms, homes, multiverse, new HomeTransfer.Request(mode, target, simplexHomes.names())); }
    }
    record Selection(UUID old, UUID current, Options options) {}
    record Context(AccountTransferFiles.Account old, AccountTransferFiles.Account current,
                   List<File> worlds, List<Path> homes, Path simplexHomes, Path multiverse, Plugin luckPerms, Long oldPoints, Long newPoints,
                   HomesAdmin.HomeSnapshot liveHomes) {}
    record Draft(Selection selection, Context context, AccountTransferFiles.Plan plan, HomeTransfer.Plan homes,
                 AccountTransferLuckPerms.Pair rights, String revision) {}

    AccountTransfer(SimplexAdminSuite plugin) {
        this.plugin = plugin;
        files = new AccountTransferFiles(root, plugin.getDataFolder().toPath().resolve("account-transfers"));
        try {
            for (Path directory : files.pending()) {
                Properties index = AccountTransferFiles.index(directory);
                UUID old = UUID.fromString(index.getProperty("old")), current = UUID.fromString(index.getProperty("new"));
                try {
                    if (AccountTransferFiles.needsRecovery(directory, "files")) {
                        files.restore(directory);
                        plugin.getLogger().warning("Unterbrochenen Datei-Tausch zurückgesetzt: " + directory.getFileName());
                    }
                    if (AccountTransferFiles.needsRecovery(directory, "rights"))
                        throw new IOException("LuckPerms-Zustand anhand von luckperms-before.json prüfen.");
                } catch (IOException error) {
                    held.add(old);
                    held.add(current);
                    plugin.getLogger().severe("Account-Transfer muss wiederhergestellt werden (" + directory.getFileName() + "): " + error.getMessage());
                }
            }
        } catch (IOException | RuntimeException error) {
            recoveryUnavailable = true;
            plugin.getLogger().severe("Account-Transfer-Journal konnte nicht gelesen werden: " + error.getMessage());
        }
    }

    boolean held(UUID id) { return held.contains(id); }

    private Map<String,Object> capabilities() {
        return appMap("points", plugin.pointsEconomy != null,
            "luckPerms", enabled("LuckPerms") != null,
            "homes", !homeFolders().isEmpty() || simplexHomesFolder() != null,
            "multiverse", multiverseFolder() != null,
            "homesDetected", present("SimplexHomes", "Essentials"),
            "simplexHomes", liveHomesAvailable(),
            "simplexHomesDetected", present("SimplexHomes"),
            "multiverseDetected", present("Multiverse-Inventories") || Files.isDirectory(root.resolve("plugins/Multiverse-Inventories")),
            "confirmation", CONFIRM, "ready", !recoveryUnavailable);
    }

    private boolean liveHomesAvailable() { return plugin.homesAdmin != null && plugin.homesAdmin.transferAvailable(); }

    private Path simplexHomesFolder() {
        Path folder = root.resolve("plugins/SimplexHomes");
        return enabled("SimplexHomes") == null && Files.isRegularFile(folder.resolve("player-homes-index.yml"))
            && Files.isDirectory(folder.resolve("player-homes")) ? folder : null;
    }

    private Plugin enabled(String name) {
        Plugin addon = Bukkit.getPluginManager().getPlugin(name);
        return addon != null && addon.isEnabled() ? addon : null;
    }

    private boolean present(String... names) {
        return Arrays.stream(names).anyMatch(name -> Bukkit.getPluginManager().getPlugin(name) != null
            || Files.isDirectory(root.resolve("plugins").resolve(name)));
    }

    private List<Path> homeFolders() {
        List<Path> folders = new ArrayList<>();
        Path essentials = root.resolve("plugins/Essentials/userdata");
        if (enabled("Essentials") == null && Files.isDirectory(essentials)) folders.add(essentials);
        // SimplexHomes builds may use different storage. Only an explicitly verified, per-UUID YAML layout is accepted.
        String configured = plugin.getConfig().getString("account-transfer.simplex-homes-directory", "").trim();
        if (!configured.isEmpty() && enabled("SimplexHomes") == null) {
            Path parent = root.resolve("plugins/SimplexHomes");
            Path folder = root.resolve(configured).normalize();
            if (folder.startsWith(parent) && Files.isDirectory(folder) && !folders.contains(folder)) folders.add(folder);
        }
        return List.copyOf(folders);
    }

    private Path multiverseFolder() {
        Path folder = root.resolve("plugins/Multiverse-Inventories");
        return enabled("Multiverse-Inventories") == null && Files.isDirectory(folder) ? folder : null;
    }

    private AccountTransferFiles.Account account(UUID id) {
        var profile = plugin.expansionProfile(id);
        if (profile == null) throw new IllegalArgumentException("Spielerprofil wurde nicht gefunden.");
        return new AccountTransferFiles.Account(id, profile.displayName());
    }

    private List<Map<String,Object>> players(String input) {
        String query = input.strip().toLowerCase(Locale.ROOT);
        if (query.length() > 64) throw new IllegalArgumentException("Suchbegriff ist zu lang.");
        return plugin.expansionProfiles().stream()
            .filter(p -> query.isBlank() || p.displayName().toLowerCase(Locale.ROOT).contains(query) || p.uniqueId().toString().equals(query))
            .limit(24)
            .map(p -> appMap("id", p.uniqueId().toString(), "name", p.displayName(), "online", Bukkit.getPlayer(p.uniqueId()) != null))
            .toList();
    }

    private Context context(Selection selected, boolean ownLock) throws Exception { return context(selected, ownLock, false); }

    private Context context(Selection selected, boolean ownLock, boolean prepareHomes) throws Exception {
        if (recoveryUnavailable) throw new AppApiManager.ApiError(503, "Transfer-Journal muss zuerst geprüft werden.");
        UUID old = selected.old, current = selected.current;
        if (old.equals(current)) throw new IllegalArgumentException("Wähle zwei verschiedene Accounts.");
        Options options = selected.options;
        if (!options.playerData && !options.simplexHomes.active())
            throw new IllegalArgumentException("Wähle Spielerdaten, Homes oder beides.");
        if (!ownLock && (held(old) || held(current))) throw new AppApiManager.ApiError(409, "Einer der Accounts ist für einen Transfer reserviert.");
        // SimplexHomes reads homes.yml on every access, so a homes-only transfer works while players are online.
        if (options.playerData && (Bukkit.getPlayer(old) != null || Bukkit.getPlayer(current) != null))
            throw new AppApiManager.ApiError(409, "Beide Accounts müssen ausgeloggt sein.");
        if (options.simplexHomes.active() && !liveHomesAvailable())
            throw new AppApiManager.ApiError(409, "SimplexHomes ist nicht aktiv oder unterstützt keine Home-Übertragung.");
        var homeFolders = options.homes ? homeFolders() : List.<Path>of();
        Path simplexHomes = options.homes ? simplexHomesFolder() : null;
        Path multiverse = options.multiverse ? multiverseFolder() : null;
        Plugin rights = options.luckPerms ? enabled("LuckPerms") : null;
        if ((options.homes && homeFolders.isEmpty() && simplexHomes == null) || (options.multiverse && multiverse == null)
            || (options.luckPerms && rights == null) || (options.points && plugin.pointsEconomy == null))
            throw new AppApiManager.ApiError(409, "Eine ausgewählte Integration ist gerade nicht verfügbar.");
        Long left = options.points ? plugin.getPointsApi().balance(old) : null;
        Long right = options.points ? plugin.getPointsApi().balance(current) : null;
        var oldAccount = account(old);
        var newAccount = account(current);
        var liveHomes = options.simplexHomes.active()
            ? plugin.homesAdmin.transferSnapshot(old, oldAccount.name(), current, newAccount.name(), prepareHomes) : null;
        return new Context(oldAccount, newAccount, options.playerData ? Bukkit.getWorlds().stream().map(World::getWorldFolder).toList() : List.of(),
            homeFolders, simplexHomes, multiverse, rights, left, right, liveHomes);
    }

    private Draft draft(Selection selection, Context context) throws Exception {
        var permissions = context.luckPerms == null ? null : AccountTransferLuckPerms.load(context.luckPerms, selection.old, selection.current);
        var plan = selection.options.playerData
            ? files.plan(context.worlds, context.old, context.current, context.homes, context.simplexHomes, context.multiverse) : null;
        var live = context.liveHomes;
        HomeTransfer.Plan homes = live == null ? null : HomeTransfer.plan(live.source().bytes(), live.target().bytes(),
            selection.current, live.target().name(), selection.old, selection.options.simplexHomes);
        // The homes part of the revision uses the files as they were, because the planned result carries a timestamp.
        String homeState = live == null ? "-" : AccountTransferFiles.hash(live.source().bytes()) + "/" + AccountTransferFiles.hash(live.target().bytes());
        String revision = AccountTransferFiles.hash((selection.toString() + "\n" + (plan == null ? "-" : plan.revision())
            + "\n" + context.oldPoints + "\n" + context.newPoints + "\n" + homeState
            + "\n" + (permissions == null ? "-" : permissions.revision())).getBytes(StandardCharsets.UTF_8));
        return new Draft(selection, context, plan, homes, permissions, revision);
    }

    /** Player files and both homes.yml files as one journal, so a crash restores everything together. */
    private AccountTransferFiles.Plan journal(Draft draft) throws IOException {
        var changes = new ArrayList<AccountTransferFiles.Change>();
        if (draft.plan != null) changes.addAll(draft.plan.changes());
        var live = draft.context.liveHomes;
        if (draft.homes != null) {
            if (live.target().file() == null) throw new IOException("SimplexHomes-Ordner des neuen Accounts fehlt.");
            changes.add(new AccountTransferFiles.Change(real(live.target().file()), live.target().bytes(), draft.homes.targetAfter()));
            if (!Arrays.equals(draft.homes.sourceAfter(), live.source().bytes()))
                changes.add(new AccountTransferFiles.Change(real(live.source().file()), live.source().bytes(), draft.homes.sourceAfter()));
        }
        return new AccountTransferFiles.Plan(changes, List.of(), draft.revision);
    }

    private static Path real(Path file) throws IOException {
        return file.toAbsolutePath().normalize().getParent().toRealPath().resolve(file.getFileName().toString());
    }

    private Map<String,Object> homesPreview(Draft draft) {
        if (draft.homes == null) return null;
        var live = draft.context.liveHomes;
        var request = draft.selection.options.simplexHomes;
        return appMap("mode", request.mode(), "target", request.target(), "names", request.names(),
            "sourceName", live.source().name(), "targetName", live.target().name(), "version", live.version(),
            "source", draft.homes.source(), "existing", draft.homes.target(),
            "transferred", draft.homes.transferred(), "renamed", draft.homes.renamed(), "removed", draft.homes.removed(),
            "resultCount", draft.homes.resultCount(), "limit", live.targetLimit(), "overLimit", draft.homes.resultCount() > live.targetLimit());
    }

    private static String homeVerb(HomeTransfer.Request request) { return request.mode().equals(HomeTransfer.MOVE) ? "verschoben" : "kopiert"; }

    private List<Map<String,Object>> rows(Draft draft) {
        var rows = new ArrayList<Map<String,Object>>(draft.plan == null ? List.of() : draft.plan.rows());
        if (draft.homes != null) {
            var request = draft.selection.options.simplexHomes;
            int sourceCount = draft.homes.source().size();
            rows.add(appMap("area", "SimplexHomes", "path", request.target().equals(HomeTransfer.REPLACE) ? "Ziel-Homes werden ersetzt" : "Ziel-Homes bleiben erhalten",
                "old", sourceCount + " Homes · " + draft.homes.transferred() + " werden " + homeVerb(request),
                "new", draft.homes.target().size() + " → " + draft.homes.resultCount() + " Homes"
                    + (draft.homes.renamed() > 0 ? " · " + draft.homes.renamed() + " umbenannt" : "")));
        }
        if (draft.context.oldPoints != null)
            rows.add(appMap("area", "Simplex Points", "path", "", "old", draft.context.oldPoints + " SP", "new", draft.context.newPoints + " SP"));
        if (draft.rights != null)
            rows.add(appMap("area", "LuckPerms", "path", "", "old", draft.rights.old().primary() + " · " + draft.rights.old().nodes().size() + " Einträge",
                "new", draft.rights.current().primary() + " · " + draft.rights.current().nodes().size() + " Einträge"));
        return rows;
    }

    private Object execute(Selection selection, String revision, String actor, Runnable authority) throws Exception {
        boolean reserved = false;
        Path pendingDirectory = null;
        if (!executing.compareAndSet(false, true)) throw new AppApiManager.ApiError(409, "Ein Account-Transfer läuft bereits.");
        try {
            Context context = main(() -> {
                authority.run();
                Context current = context(selection, false, true);
                held.add(selection.old);
                held.add(selection.current);
                return current;
            });
            reserved = true;
            Draft actual = draft(selection, context);
            if (!actual.revision.equals(revision)) throw changed();
            UUID id = UUID.randomUUID();
            var journal = journal(actual);
            Path directory = files.backup(id, context.old, context.current, journal);
            pendingDirectory = directory;
            if (actual.rights != null) AccountTransferLuckPerms.backup(actual.rights, directory);
            if (context.oldPoints != null)
                AccountTransferFiles.write(directory.resolve("points-before.txt"),
                    (context.oldPoints + "\n" + context.newPoints + "\n").getBytes(StandardCharsets.UTF_8));
            main(() -> {
                authority.run();
                Context latest = context(selection, true);
                if (!Objects.equals(latest.oldPoints, context.oldPoints) || !Objects.equals(latest.newPoints, context.newPoints)
                    || !latest.homes.equals(context.homes) || !Objects.equals(latest.simplexHomes, context.simplexHomes)
                    || !Objects.equals(latest.multiverse, context.multiverse)
                    || latest.luckPerms != context.luckPerms) throw changed();
                if (selection.options.playerData && (Bukkit.getPlayer(selection.old) != null || Bukkit.getPlayer(selection.current) != null)) throw changed();
                if (actual.homes == null) files.commit(directory, journal);
                else synchronized (plugin.homesAdmin.transferLock()) { files.commit(directory, journal); }
                return null;
            });

            var successes = new ArrayList<String>();
            var errors = new ArrayList<String>();
            if (selection.options.playerData) successes.add("Spielstand und ausgewählte Dateien getauscht");
            if (actual.homes != null) {
                try { main(() -> { plugin.homesAdmin.transferRefresh(selection.old, selection.current); return null; }); }
                catch (Exception error) { plugin.getLogger().warning("SimplexHomes-Zähler nach Transfer " + id + ": " + error); }
                successes.add("SimplexHomes: " + actual.homes.transferred() + " Homes " + homeVerb(selection.options.simplexHomes)
                    + (selection.options.simplexHomes.target().equals(HomeTransfer.REPLACE) ? " · bisherige Ziel-Homes ersetzt" : " · bisherige Ziel-Homes behalten"));
            }
            if (context.oldPoints != null) {
                try {
                    main(() -> {
                        authority.run();
                        if (!plugin.pointsEconomy.store.swapBalances(selection.old, selection.current,
                                context.oldPoints, context.newPoints, "Account-Transfer " + id)) throw changed();
                        try {
                            plugin.pointsEconomy.mirror(selection.old);
                            plugin.pointsEconomy.mirror(selection.current);
                        } catch (RuntimeException error) { plugin.getLogger().warning("Punkteanzeige nach Transfer " + id + " wird später synchronisiert."); }
                        return null;
                    });
                    successes.add("Simplex Points getauscht");
                } catch (Exception error) { errors.add("Simplex Points: " + message(error)); }
            }
            if (actual.rights != null) {
                try {
                    main(() -> { authority.run(); if (enabled("LuckPerms") != context.luckPerms) throw changed(); return null; });
                    var currentRights = AccountTransferLuckPerms.load(context.luckPerms, selection.old, selection.current);
                    if (!currentRights.revision().equals(actual.rights.revision())) throw changed();
                    AccountTransferFiles.write(directory.resolve("rights.pending"), new byte[0]);
                    try { AccountTransferLuckPerms.swap(currentRights); }
                    catch (Exception error) {
                        if (error.getSuppressed().length == 0 && !(error instanceof TimeoutException))
                            AccountTransferFiles.write(directory.resolve("rights.restored"), new byte[0]);
                        throw error;
                    }
                    AccountTransferFiles.write(directory.resolve("rights.completed"), new byte[0]);
                    successes.add("LuckPerms-Gruppen und Rechte getauscht");
                } catch (Exception error) {
                    errors.add("LuckPerms: " + message(error) + " · Sicherung " + id);
                    if (AccountTransferFiles.needsRecovery(directory, "rights"))
                        plugin.getLogger().severe("LuckPerms-Rücksetzung prüfen: " + id + " " + error);
                }
            }
            boolean complete = errors.isEmpty();
            String status = complete ? "Account-Transfer abgeschlossen" : "Account-Transfer teilweise abgeschlossen";
            String arrow = selection.options.playerData ? " ↔ " : " → ";
            try {
                var report = appMap("id", id.toString(), "actor", actor, "completed", successes, "errors", errors);
                AccountTransferFiles.write(directory.resolve("result.json"), DiscordBotManager.Json.stringify(report).getBytes(StandardCharsets.UTF_8));
                main(() -> { plugin.suiteAudit(actor, status, context.old.name() + arrow + context.current.name() + " · " + id); return null; });
            } catch (Exception error) { plugin.getLogger().warning("Transfer " + id + " ausgeführt, Ergebnisprotokoll nicht vollständig: " + error); }
            return appMap("ok", complete, "title", status, "completed", successes, "errors", errors, "backup", id.toString());
        } finally {
            if (reserved) {
                // Keep the lock when the file journal could not be restored.
                if (!AccountTransferFiles.needsRecovery(pendingDirectory, "files") && !AccountTransferFiles.needsRecovery(pendingDirectory, "rights")) {
                    held.remove(selection.old);
                    held.remove(selection.current);
                }
            }
            executing.set(false);
        }
    }

    private static AppApiManager.ApiError changed() {
        return new AppApiManager.ApiError(409, "Daten haben sich seit der Vorschau geändert. Bitte neu prüfen.");
    }

    private <T> T main(Callable<T> task) throws Exception {
        if (Bukkit.isPrimaryThread()) return task.call();
        AtomicInteger state = new AtomicInteger();
        FutureTask<T> work = new FutureTask<>(() -> {
            if (!state.compareAndSet(0, 1)) throw new CancellationException();
            return task.call();
        });
        Bukkit.getScheduler().runTask(plugin, work);
        try { return work.get(12, TimeUnit.SECONDS); }
        catch (ExecutionException error) {
            if (error.getCause() instanceof Exception cause) throw cause;
            throw error;
        } catch (TimeoutException error) {
            // If already started, wait for the outcome rather than release a reservation during a write.
            if (state.compareAndSet(0, 2)) throw new IOException("Server hat die Anfrage nicht rechtzeitig angenommen.");
            return work.get();
        }
    }

    private static String message(Throwable error) {
        String text = error.getMessage();
        return text == null || text.isBlank() ? error.getClass().getSimpleName() : text;
    }

    boolean route(AppApiManager api, HttpExchange exchange, AppApiSecurity.Key key, String path, String method, long rev) throws Exception {
        if (!path.equals(ENDPOINT) && !path.startsWith(ENDPOINT + "/")) return false;
        Runnable authority = () -> {
            if (!api.currentListener(rev)) throw new AppApiManager.ApiError(503, "Panel-Verbindung wurde neu geladen.");
            if (!api.security.valid(key) || api.security.locked(key)) throw new AppApiManager.ApiError(401, "Sitzung abgelaufen.");
            if (!key.scope().equals("full") || key.id().startsWith("user:") && !api.security.users.owner(key.label()))
                throw new AppApiManager.ApiError(403, "Der Account-Transfer benötigt den Hauptadmin oder einen Vollzugriffsschlüssel.");
        };
        authority.run();
        Object reply;
        if (method.equals("GET") && path.equals(ENDPOINT)) {
            reply = api.onMain(rev, this::capabilities);
        } else if (method.equals("GET") && path.equals(ENDPOINT + "/players")) {
            String query = AppApiManager.query(exchange.getRequestURI()).getOrDefault("q", "");
            reply = appMap("items", api.onMain(rev, () -> players(query)));
        } else if (method.equals("POST") && path.equals(ENDPOINT + "/preview")) {
            if (!api.rate("account-transfer-preview:" + key.id(), 10)) throw new AppApiManager.ApiError(429, "Bitte kurz warten.");
            var body = AppApiManager.body(exchange, 4096);
            Selection selection = selection(body);
            var draft = draft(selection, api.onMain(rev, () -> context(selection, false)));
            var payload = appMap("kind", FEATURE, "old", selection.old.toString(), "new", selection.current.toString(),
                "options", selection.options.json(), "revision", draft.revision);
            String ticket = api.security.prepare(key, DiscordBotManager.Json.stringify(payload), System.currentTimeMillis(), VALID_MS);
            int fileCount = (draft.plan == null ? 0 : draft.plan.changes().size()) + (draft.homes == null ? 0
                : draft.selection.options.simplexHomes.mode().equals(HomeTransfer.MOVE) ? 2 : 1);
            var preview = appMap("ticket", ticket, "oldName", draft.context.old.name(), "newName", draft.context.current.name(),
                "rows", rows(draft), "fileCount", fileCount, "expiresIn", VALID_MS / 1000,
                "playerData", selection.options.playerData);
            var homes = homesPreview(draft);
            if (homes != null) preview.put("simplexHomes", homes);
            reply = preview;
        } else if (method.equals("POST") && path.equals(ENDPOINT + "/execute")) {
            if (!api.rate("account-transfer-execute:" + key.id(), 6)) throw new AppApiManager.ApiError(429, "Bitte kurz warten.");
            var body = AppApiManager.body(exchange, 4096);
            if (!CONFIRM.equals(AiAdmin.text(body, "confirm"))) throw new IllegalArgumentException("Zum Bestätigen TAUSCHEN eingeben.");
            var stored = api.security.consume(key, AiAdmin.text(body, "ticket"), System.currentTimeMillis());
            var payload = AiAdmin.object(DiscordBotManager.Json.parse(stored));
            if (!FEATURE.equals(AiAdmin.text(payload, "kind"))) throw new IllegalArgumentException("Bestätigung gehört zu einer anderen Aktion.");
            reply = execute(selection(payload), AiAdmin.text(payload, "revision"), api.actorName(key), authority);
        } else throw new AppApiManager.ApiError(405, "Unbekannte Transfer-Anfrage.");
        AppApiManager.send(exchange, 200, reply);
        return true;
    }

    private static Selection selection(Map<String,Object> body) {
        return new Selection(UUID.fromString(AiAdmin.text(body, "old")), UUID.fromString(AiAdmin.text(body, "new")),
            Options.from(AiAdmin.object(body.get("options"))));
    }

    boolean gameAllowed(Player player) {
        return (plugin.appApi == null || !plugin.appApi.remote(player)) && plugin.adminAccess.master(player) && plugin.adminSessionUsable(player);
    }

    void open(Player admin) {
        choose(admin, "Alter Account", "", old -> choose(admin, "Neuer Account", "",
            current -> options(admin, new Selection(old, current, Options.from(capabilities())))));
    }

    private void choose(Player admin, String title, String filter, Consumer<UUID> picked) {
        if (!gameAllowed(admin)) return;
        List<AdminUpdateMenu.Button> menu = new ArrayList<>();
        menu.add(new AdminUpdateMenu.Button("Spieler suchen", "Name oder UUID eingeben", Material.SPYGLASS,
            () -> plugin.adminUpdate.prompt(admin, title + " suchen", filter, text -> choose(admin, title, text, picked))));
        for (var player : players(filter)) {
            UUID id = UUID.fromString(player.get("id").toString());
            boolean online = Boolean.TRUE.equals(player.get("online"));
            menu.add(new AdminUpdateMenu.Button(player.get("name").toString(), online ? "Online · nur Homes übertragbar" : id.toString(),
                online ? Material.LIME_DYE : Material.PLAYER_HEAD, () -> picked.accept(id)));
        }
        menu.add(new AdminUpdateMenu.Button("Abbrechen", "Zur Admin-Zentrale", Material.OAK_DOOR, () -> plugin.adminUpdate.open(admin)));
        plugin.adminUpdate.show(admin, title + " wählen", menu, 0);
    }

    private void options(Player admin, Selection selected) {
        if (!gameAllowed(admin)) return;
        if (selected.old.equals(selected.current)) { plugin.menuError(admin, "Wähle zwei verschiedene Accounts."); open(admin); return; }
        var enabled = capabilities();
        var o = selected.options;
        var h = o.simplexHomes;
        List<AdminUpdateMenu.Button> menu = new ArrayList<>();
        menu.add(AdminUpdateMenu.info(account(selected.old).name() + (o.playerData ? " ↔ " : " → ") + account(selected.current).name(),
            o.playerData ? "Beide Spielstände werden getauscht. Das Inventar des neuen Accounts landet auf dem alten."
                : "Nur Homes: der Spielstand bleibt unverändert.", Material.CHEST));
        menu.add(new AdminUpdateMenu.Button("Spielerdaten tauschen" + (o.playerData ? " · an" : " · aus"), "Inventar, Fortschritte, Statistiken …",
            Material.LEVER, () -> options(admin, new Selection(selected.old, selected.current, o.withData(!o.playerData)))));
        if (o.playerData) {
            addToggle(menu, admin, selected, "Simplex Points", "points", o.points, new Options(true, !o.points, o.luckPerms, o.homes, o.multiverse, h), enabled);
            addToggle(menu, admin, selected, "LuckPerms", "luckPerms", o.luckPerms, new Options(true, o.points, !o.luckPerms, o.homes, o.multiverse, h), enabled);
            addToggle(menu, admin, selected, "Homes-Dateien tauschen", "homes", o.homes, new Options(true, o.points, o.luckPerms, !o.homes, o.multiverse, h), enabled);
            addToggle(menu, admin, selected, "Multiverse-Inventories", "multiverse", o.multiverse, new Options(true, o.points, o.luckPerms, o.homes, !o.multiverse, h), enabled);
        }
        if (Boolean.TRUE.equals(enabled.get("simplexHomes"))) {
            String next = switch (h.mode()) { case HomeTransfer.OFF -> HomeTransfer.COPY; case HomeTransfer.COPY -> HomeTransfer.MOVE; default -> HomeTransfer.OFF; };
            String label = switch (h.mode()) { case HomeTransfer.COPY -> "kopieren"; case HomeTransfer.MOVE -> "verschieben"; default -> "aus"; };
            menu.add(new AdminUpdateMenu.Button("SimplexHomes · " + label, "Homes vom alten auf den neuen Account · aus → kopieren → verschieben",
                Material.OAK_DOOR, () -> options(admin, new Selection(selected.old, selected.current, o.withHomes(next, h.target())))));
            if (h.active()) {
                boolean replace = h.target().equals(HomeTransfer.REPLACE);
                menu.add(new AdminUpdateMenu.Button(replace ? "Ziel-Homes · ersetzen" : "Ziel-Homes · behalten + hinzufügen",
                    replace ? "Homes des neuen Accounts werden durch die übertragenen ersetzt" : "Eigene Homes des neuen Accounts bleiben, gleiche Namen bekommen _2",
                    replace ? Material.LAVA_BUCKET : Material.WATER_BUCKET,
                    () -> options(admin, new Selection(selected.old, selected.current, o.withHomes(h.mode(), replace ? HomeTransfer.MERGE : HomeTransfer.REPLACE)))));
            }
        } else menu.add(AdminUpdateMenu.info("SimplexHomes", "Nicht aktiv oder zu alt für die Home-Übertragung", Material.GRAY_DYE));
        menu.add(new AdminUpdateMenu.Button("Vorschau erstellen", "Bestand auf beiden Seiten prüfen", Material.WRITABLE_BOOK,
            () -> async(admin, () -> draft(selected, main(() -> context(selected, false))), plan -> review(admin, plan))));
        menu.add(new AdminUpdateMenu.Button("Auswahl ändern", "Accounts neu wählen", Material.OAK_DOOR, () -> open(admin)));
        plugin.adminUpdate.show(admin, "Account-Transfer", menu, 0);
    }

    private void addToggle(List<AdminUpdateMenu.Button> menu, Player admin, Selection selected, String title, String key,
                           boolean on, Options updated, Map<String,Object> allowed) {
        if (Boolean.TRUE.equals(allowed.get(key)))
            menu.add(new AdminUpdateMenu.Button(title + (on ? " · an" : " · aus"), "Für diesen Tausch umschalten", Material.LEVER,
                () -> options(admin, new Selection(selected.old, selected.current, updated))));
        else menu.add(AdminUpdateMenu.info(title, "Auf diesem Server aktuell nicht verfügbar", Material.GRAY_DYE));
    }

    private void review(Player admin, Draft draft) {
        long expires = System.currentTimeMillis() + VALID_MS;
        var used = new AtomicBoolean();
        List<AdminUpdateMenu.Button> menu = new ArrayList<>();
        menu.add(AdminUpdateMenu.info(draft.context.old.name() + (draft.selection.options.playerData ? " ↔ " : " → ") + draft.context.current.name(),
            draft.selection.options.playerData ? "Links liegt der bisherige Stand des alten Accounts. Beim Tausch werden beide Seiten vertauscht."
                : "Nur SimplexHomes werden übertragen.", Material.CHEST));
        for (var row : rows(draft)) menu.add(AdminUpdateMenu.info(row.get("area").toString(),
            row.get("path") + "\nAlt: " + row.get("old") + "\nNeu: " + row.get("new"), Material.PAPER));
        if (draft.homes != null) {
            var existing = draft.homes.target();
            if (!existing.isEmpty()) menu.add(AdminUpdateMenu.info("Neuer Account hat schon " + existing.size() + " Homes",
                String.join(", ", existing.stream().limit(12).map(row -> row.get("name").toString()).toList())
                    + (existing.size() > 12 ? " …" : "") + "\n" + (draft.selection.options.simplexHomes.target().equals(HomeTransfer.REPLACE)
                    ? "Diese werden ersetzt." : "Diese bleiben erhalten."), Material.OAK_SIGN));
            var live = draft.context.liveHomes;
            if (draft.homes.resultCount() > live.targetLimit())
                menu.add(AdminUpdateMenu.info("Über dem Home-Limit", draft.homes.resultCount() + " Homes bei Limit " + live.targetLimit()
                    + ". Der Spieler kann dann keine neuen setzen.", Material.ORANGE_DYE));
        }
        menu.add(new AdminUpdateMenu.Button("Tausch bestätigen", "TAUSCHEN eintippen · Vorschau 90 Sekunden gültig", Material.EMERALD,
            () -> plugin.adminUpdate.prompt(admin, "Account-Transfer bestätigen", "", input -> {
                if (!gameAllowed(admin)) return;
                if (!CONFIRM.equals(input.strip())) { plugin.menuError(admin, "Zum Bestätigen TAUSCHEN eingeben."); return; }
                if (System.currentTimeMillis() > expires || !used.compareAndSet(false, true)) {
                    plugin.menuError(admin, "Bitte eine neue Vorschau erstellen."); options(admin, draft.selection); return;
                }
                async(admin, () -> execute(draft.selection, draft.revision, admin.getName(), () -> {
                    if (!gameAllowed(admin)) throw new AppApiManager.ApiError(403, "Hauptadmin-Sitzung abgelaufen.");
                }), reply -> {
                    Map<String,Object> result = AiAdmin.object(reply);
                    String details = result.get("completed") + "\n" + result.get("errors") + "\nSicherung: " + result.get("backup");
                    plugin.adminUpdate.detail(admin, result.get("title").toString(), details, () -> open(admin));
                });
            })));
        menu.add(new AdminUpdateMenu.Button("Zurück", "Optionen ändern", Material.OAK_DOOR, () -> options(admin, draft.selection)));
        plugin.adminUpdate.show(admin, "Tauschvorschau", menu, 0);
    }

    private <T> void async(Player admin, Callable<T> work, Consumer<T> show) {
        if (!gameAllowed(admin)) return;
        plugin.menuNotice(admin, "Account-Transfer wird bearbeitet …");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                T result = work.call();
                Bukkit.getScheduler().runTask(plugin, () -> { if (gameAllowed(admin)) show.accept(result); });
            } catch (Exception error) {
                Bukkit.getScheduler().runTask(plugin, () -> { if (gameAllowed(admin)) plugin.menuError(admin, message(error)); });
            }
        });
    }
}
