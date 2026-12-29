package eu.simplexsmp.adminsuite;

import com.sun.net.httpserver.HttpExchange;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.*;

final class AdminDelegation {
    static final String FEATURE = "admin-delegation-v1";
    static final String ROUTE = "/v1/admin-access";
    private static final String STAFF_NOTIFICATIONS = "/v1/staff-chat/notifications";
    private static final Set<String> NON_DELEGABLE = Set.of("*", "action.accounts.update", "action.setup.create", "devices.manage",
        "action.server.console", "action.server.suite", "action.suite.command", "action.menu.action", "action.management.apply",
        "action.luckperms.edit", "action.commands.global", "action.links.update");
    private record LinkCode(String user, UUID player, long expires, String session) { }

    private final SimplexAdminSuite plugin;
    private final AppApiManager api;
    private final AppApiSecurity security;
    private final AppUsers users;
    private final Map<String, LinkCode> codes = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

    AdminDelegation(SimplexAdminSuite plugin, AppApiManager api) {
        this.plugin = plugin;
        this.api = api;
        this.security = api.security;
        this.users = security.users;
    }

    private static boolean user(AppApiSecurity.Key key) { return key.id().startsWith("user:"); }

    private String missing(String name) {
        Set<String> chain=new HashSet<>();
        for(String cursor=name;users.teamChild(cursor);){
            if(!chain.add(cursor))return "Zuordnung durch Hauptadmin prüfen lassen";
            cursor=users.adminPolicy(cursor).manager();
            if(cursor.isEmpty()||!users.enabled(cursor)||users.pausedUntil(cursor)>0)return "Zugang der Teamleitung ist inaktiv";
        }
        AppUsers.AdminPolicy policy = users.adminPolicy(name);
        UUID minecraft = users.minecraft(name);
        if ((policy.requireMinecraft() || policy.requireDiscord()) && minecraft == null) return "Minecraft-Konto verknüpfen";
        if (policy.requireDiscord() && (plugin.accountLinks == null || plugin.accountLinks.store.byMinecraft(minecraft) == null)) {
            return "Discord-Konto in Minecraft mit /link verknüpfen";
        }
        return plugin.adminTeam == null ? "" : plugin.adminTeam.panelHint(name);
    }

    boolean usable(AppApiSecurity.Key key) {
        return !user(key) || users.pausedUntil(key.label()) == 0 && missing(key.label()).isEmpty();
    }

    void enforce(AppApiSecurity.Key key, String path) {
        if (!user(key) || Set.of(ROUTE + "/me", "/v1/logout", "/v1/health", "/v1/account").contains(path)) return;
        String name = key.label();
        if (users.pausedUntil(name) != 0) throw new AppApiManager.ApiError(423, "Dein Admin-Zugang wurde vorübergehend pausiert.");
        String missing = missing(name);
        if (!missing.isEmpty()) throw new AppApiManager.ApiError(403, missing + ". Öffne im Panel „Admin-Zugänge & Kontoverknüpfung“.");
    }

    boolean route(HttpExchange exchange, AppApiSecurity.Key key, String path, String method, long revision) throws Exception {
        if (!Set.of(ROUTE, ROUTE + "/me", STAFF_NOTIFICATIONS).contains(path)) return false;
        if (!user(key)) throw new AppApiManager.ApiError(403, "Melde dich mit einem Panel-Konto an.");
        if (!Set.of("GET", "POST").contains(method)) throw new AppApiManager.ApiError(405, "Methode nicht erlaubt.");
        Map<String, Object> input = method.equals("POST") ? AppApiManager.body(exchange, 24_000) : null;
        if(path.equals(ROUTE)&&input!=null&&Set.of("password-grant","password-set","password-reset").contains(text(input,"operation"))){
            passwordAction(exchange,key,revision,input);
            return true;
        }
        if (path.equals(ROUTE) && input != null && "discord".equals(input.get("operation")) && !text(input, "discord").isBlank()) {
            requireOwner(users.owner(key.label()));
            plugin.discordRelay().validateLinkTarget(text(input, "discord"));
        }
        if(path.equals(ROUTE)&&input!=null&&"invite".equals(input.get("operation"))&&!api.rate("team-invite:"+key.label(),6))
            throw new AppApiManager.ApiError(429,"Bitte vor der nächsten Einladung kurz warten.");
        Object result = api.onMain(revision, () -> {
            if (!security.valid(key) || security.locked(key)) throw new AppApiManager.ApiError(401, "Sitzung ist abgelaufen.");
            enforce(key, path);
            String actor = key.label();
            if (path.equals(ROUTE + "/me")) {
                if (input == null) return row(actor, actor, false);
                if (!"issue-link".equals(input.get("operation"))) throw new IllegalArgumentException("Aktion nicht verfügbar.");
                return issue(actor, key.hash(), text(input, "player"));
            }
            if (path.equals(STAFF_NOTIFICATIONS)) {
                api.requirePermission(key, "data.staff-chat");
                if (plugin.staffChat == null) throw new AppApiManager.ApiError(503, "Staff-Chat nicht geladen.");
                UUID linked = users.minecraft(actor);
                if (input == null) return plugin.staffChat.notifications(linked);
                if (linked == null) throw new AppApiManager.ApiError(409, "Verknüpfe zuerst dein Minecraft-Konto.");
                return plugin.staffChat.notifications(linked, bool(input, "enabled"), text(input, "duration"));
            }
            if (input == null) return overview(actor);
            if("invite".equals(input.get("operation"))){
                String target=AppUsers.username(text(input,"username"));
                Set<String> known=new TreeSet<>();
                for(var entry:catalog())known.add(String.valueOf(entry.get("id")));
                String secret=users.invite(actor,target,strings(input,"rights"),bool(input,"recruit"),known);
                log(actor,target,"Neues Panel-Konto angelegt");
                exchange.getResponseHeaders().set("Cache-Control","no-store");
                return SimplexAdminSuite.appMap("username",target,"initialPassword",secret);
            }
            if(Set.of("approve-password","deny-password").contains(text(input,"operation"))){
                requireOwner(users.owner(actor));
                plugin.reviewPassword(actor,users.minecraft(actor),text(input,"requestId"),"approve-password".equals(input.get("operation")));
                return SimplexAdminSuite.appMap("ok",true);
            }
            return apply(actor, input);
        });
        AppApiManager.send(exchange, 200, result);
        return true;
    }

    private boolean gameEligible(String actor,String target){
        UUID id=users.minecraft(target);
        return id!=null&&!id.equals(users.minecraft(actor))&&plugin.personalPasswordAvailable(id)
            &&(users.owner(actor)||plugin.adminAccess!=null&&!plugin.adminAccess.protectedPasswordTarget(id));
    }

    private boolean allowedPassword(String actor,String target,boolean game){
        return users.canPassword(actor,target,game)&&(!game||gameEligible(actor,target));
    }

    private void passwordAction(HttpExchange exchange, AppApiSecurity.Key key,long revision,Map<String,Object> input)throws Exception{
        String actor=key.label(), target=AppUsers.username(text(input,"username"));
        String operation=text(input,"operation"),kind=text(input,"kind");
        if(!Set.of("panel","minecraft").contains(kind))throw new IllegalArgumentException("Unbekannter Zugang.");
        boolean game=kind.equals("minecraft"),grant=operation.equals("password-grant"),reset=operation.equals("password-reset");
        if(!api.rate("admin-password:"+actor,6))throw new AppApiManager.ApiError(429,"Bitte eine Minute warten.");
        exchange.getResponseHeaders().set("Cache-Control","no-store, private");
        String proof=text(input,"current");
        if(proof.isEmpty()||proof.length()>256||!actor.equals(users.verifyPassword(actor,proof)))
            throw new AppApiManager.ApiError(403,"Dein Panel-Passwort ist falsch.");
        if(grant?!users.owner(actor):!users.canPassword(actor,target,game))
            throw new AppApiManager.ApiError(403,"Passwortverwaltung nicht freigegeben.");
        String secret=reset?AccountCrypto.password():text(input,"next");
        if(!grant){
            AppUsers.checkPassword(secret);
            if(secret.isBlank()||secret.equals(proof)||!secret.equals(secret.strip())||secret.contains("\n")||secret.contains("\r"))
                throw new IllegalArgumentException("Ein eigenständiges Passwort ohne äußere Leerzeichen und Zeilenumbrüche wählen.");
        }
        // Expensive password derivations run on the HTTP worker. Recheck session, target and scope on commit.
        UUID linked=users.minecraft(target);
        Properties fields=grant||game?null:AppUsers.preparedPassword(target,secret);
        Runnable install=game&&!grant?SimplexAdminSuite.prepareGamePassword(actor,linked,secret,plugin):null;
        Object result=api.onMain(revision,()->{
            if(!security.valid(key)||security.locked(key))throw new AppApiManager.ApiError(401,"Sitzung abgelaufen.");
            enforce(key,ROUTE);
            if(game&&(!Objects.equals(linked,users.minecraft(target))||!Objects.toString(linked,"").equals(text(input,"minecraft"))))
                throw new IllegalArgumentException("Minecraft-Verknüpfung geändert. Bitte neu laden.");
            String label=game?"Minecraft":"Panel";
            if(grant){
                requireOwner(users.owner(actor));
                boolean on=bool(input,"enabled");
                String manager=text(input,"manager");
                if(game&&on&&!gameEligible(manager,target))throw new IllegalArgumentException("Dieser Minecraft-Zugang ist geschützt oder nicht verfügbar.");
                users.grantPassword(actor,target,manager,game,on);
                log(actor,target,label+"-Passwortverwaltung für "+manager+(on?" freigegeben":" gesperrt"));
            }else{
                if(!allowedPassword(actor,target,game))throw new AppApiManager.ApiError(403,"Berechtigung fehlt. Konto neu laden.");
                if(game)install.run();else api.accounts.managedPassword(actor,target,fields);
                log(actor,target,label+(reset?"-Passwort zurückgesetzt":"-Passwort neu gesetzt"));
            }
            return SimplexAdminSuite.appMap("ok",true,"generated",reset?secret:"");
        });
        AppApiManager.send(exchange,200,result);
    }

    private Map<String, Object> overview(String actor) {
        boolean owner = users.owner(actor);
        List<Map<String, Object>> rows = users.list().stream().map(r -> String.valueOf(r.get("username")))
            .filter(name -> owner || users.adminPolicy(name).manager().equals(actor))
            .map(name -> row(name, actor, true)).toList();
        Set<String> held=users.permissions(actor);
        if(owner){
            var known=catalogIds();
            for(var item:rows)item.put("quickRights",users.quickScope(actor,String.valueOf(item.get("username")),known).stream().sorted().toList());
        }
        var choices=catalog().stream().filter(c->held.contains("*")||held.contains(String.valueOf(c.get("id")))).toList();
        return SimplexAdminSuite.appMap("items", rows,"canRecruit",users.canRecruit(actor),"inviteCatalog",users.canRecruit(actor)?choices:List.of(),
            "rightLabels",choices, "owner", owner, "self", row(actor, actor, false),
            "catalog", owner ? catalog() : List.of(),"passwordRequests",owner ? plugin.passwordRequests() : List.of());
    }

    private Map<String, Object> row(String name, String actor, boolean management) {
        UUID uuid = users.minecraft(name);
        AccountLinks.Link discord = uuid == null || plugin.accountLinks == null ? null : plugin.accountLinks.store.byMinecraft(uuid);
        var policy = users.adminPolicy(name);
        var profile = uuid == null ? null : plugin.expansionProfiles().stream().filter(p -> p.uniqueId().equals(uuid)).findFirst().orElse(null);
        Map<String, Object> row = SimplexAdminSuite.appMap("username", name, "owner", users.owner(name), "enabled", users.enabled(name),
            "minecraft", uuid == null ? "" : uuid.toString(), "minecraftName", profile == null ? "" : profile.displayName(),
            "discord", discord == null ? "" : discord.discord(), "pausedUntil", users.pausedUntil(name),
            "requireMinecraft", policy.requireMinecraft(), "requireDiscord", policy.requireDiscord(), "missing", missing(name));
        if (management) {
            row.put("manager", policy.manager());
            row.put("passwordPanel",allowedPassword(actor,name,false));
            row.put("passwordGame",allowedPassword(actor,name,true));
            if(users.owner(actor)&&!users.owner(name)&&!policy.manager().isBlank()){
                row.put("passwordDelegation",true);
                row.put("grantPanel",users.passwordGrant(name,false));
                row.put("grantGame",users.passwordGrant(name,true));
                row.put("gameDelegable",gameEligible(policy.manager(),name));
            }
            if(Boolean.TRUE.equals(row.get("passwordGame")))row.put("personalPassword",plugin.personalPasswordSet(uuid));
            row.put("teamChild",users.teamChild(name));
            row.put("canRecruit",users.canRecruit(name));
            row.put("mayPromote",users.mayPromote(actor,name));
            row.put("mustChange",users.mustChange(name));
            row.put("canPause", canPause(actor, name));
            row.put("delegatePause", policy.canPause());
            row.put("grants", policy.grants().stream().sorted().toList());
            row.put("editableRights", users.editableDelegatedRights(actor, name).stream().sorted().toList());
            row.put("permissions", users.permissions(name).stream().filter(v -> !v.isBlank()).sorted().toList());
        }
        return row;
    }

    private Set<String> catalogIds(){
        Set<String> ids=new TreeSet<>();
        for(var c:catalog())ids.add(String.valueOf(c.get("id")));
        return ids;
    }
    private List<Map<String, Object>> catalog() {
        Set<String> seen=new HashSet<>();
        return api.permissionCatalog().stream().filter(row -> delegable(String.valueOf(row.get("id"))) && seen.add(String.valueOf(row.get("id")))).toList();
    }

    static boolean delegable(String right) {
        if (NON_DELEGABLE.contains(right)) return false;
        return right.startsWith("data.") && !right.equals("data.access")
            || right.startsWith("ticket.") || right.startsWith("chat.") || right.startsWith("staff-chat.")
            || Set.of("action.player.punish", "action.player.notes", "action.reports.update", "action.tasks.update",
                "action.bans.remove", "action.locks.update", "action.moderation.restrict", "ban-center.manage").contains(right);
    }

    private boolean canPause(String actor, String target) {
        if (actor.equals(target) || users.owner(target) || !users.exists(target)) return false;
        var policy = users.adminPolicy(target);
        return users.owner(actor) || !users.ownerPaused(target) && policy.manager().equals(actor) && policy.canPause() && users.enabled(actor)
            && users.pausedUntil(actor) == 0 && missing(actor).isEmpty();
    }

    private Map<String, Object> apply(String actor, Map<String, Object> input) throws IOException {
        String target = AppUsers.username(text(input, "username"));
        if (!users.exists(target)) throw new IllegalArgumentException("Panel-Konto nicht gefunden.");
        boolean owner = users.owner(actor);
        String operation = text(input, "operation");
        switch (operation) {
            case "recruit" -> {
                boolean on=bool(input,"enabled");
                users.promote(actor,target,on);
                log(actor,target,on?"Neue Admins erlaubt":"Neue Admins gesperrt");
            }
            case "pause", "resume", "disable", "enable" -> changeAccess(actor, target, operation, text(input, "duration"));
            case "policy" -> {
                requireOwner(owner);
                String manager = text(input, "manager");
                if (!manager.isBlank()) manager = AppUsers.username(manager);
                Set<String> grants = strings(input, "grants");
                Set<String> known = new HashSet<>();
                for (var entry : catalog()) known.add(String.valueOf(entry.get("id")));
                if (!known.containsAll(grants)) throw new IllegalArgumentException("Die Auswahl enthält ein unbekanntes oder geschütztes Recht.");
                users.setAdminPolicy(target, new AppUsers.AdminPolicy(manager, grants, bool(input, "canPause"),
                    bool(input, "requireMinecraft"), bool(input, "requireDiscord")));
                log(actor, target, "Vorgaben geändert");
            }
            case "quick-rights" -> {
                requireOwner(owner);
                users.quickEdit(actor,target,strings(input,"rights"),catalogIds());
                log(actor,target,"Teamrechte geändert");
            }
            case "rights" -> {
                Set<String> requested = strings(input, "rights");
                users.setDelegatedRights(actor, target, requested);
                log(actor, target, "Delegierte Rechte geändert");
            }
            case "discord" -> {
                requireOwner(owner);
                UUID uuid = users.minecraft(target);
                if (uuid == null) throw new IllegalArgumentException("Verknüpfe zuerst das Minecraft-Konto.");
                String discord = text(input, "discord");
                String expected = text(input, "expected");
                if (!uuid.toString().equals(text(input, "minecraft"))) throw new IllegalArgumentException("Minecraft-Verknüpfung wurde geändert. Lade die Seite neu.");
                if (discord.isEmpty()) {
                    if (!plugin.accountLinks.store.unlink(uuid, expected)) throw new IllegalArgumentException("Discord-Verknüpfung wurde geändert. Lade die Seite neu.");
                } else {
                    var profile = plugin.expansionProfile(uuid);
                    if (profile == null) throw new IllegalArgumentException("Minecraft-Spieler nicht gefunden.");
                    var linked = plugin.accountLinks.store.replace(uuid, expected, discord, profile.displayName());
                    plugin.discordRelay().syncLinkedNickname(linked, profile.displayName());
                }
                log(actor, target, discord.isEmpty() ? "Discord getrennt" : "Discord verknüpft");
            }
            case "minecraft" -> {
                requireOwner(owner);
                String value = text(input, "minecraft").trim();
                UUID uuid = value.isEmpty() ? null : resolveMinecraft(value);
                setMinecraft(target, uuid);
                log(actor, target, uuid == null ? "Minecraft getrennt" : "Minecraft verknüpft");
            }
            default -> throw new IllegalArgumentException("Unbekannte Admin-Aktion.");
        }
        var result=row(target,actor,true);
        if(owner)result.put("quickRights",users.quickScope(actor,target,catalogIds()).stream().sorted().toList());
        return result;
    }

    private UUID resolveMinecraft(String value) {
        UUID id = plugin.controlResolve(value.trim());
        if (id == null || plugin.expansionProfile(id) == null) throw new IllegalArgumentException("Minecraft-Spieler nicht gefunden. Das Konto muss den Server bereits besucht haben.");
        return id;
    }

    private void setMinecraft(String name, UUID uuid) throws IOException {
        users.setMinecraft(name, uuid);
        codes.values().removeIf(code -> code.user().equals(name));
    }

    private Map<String, Object> issue(String actor, String session, String minecraftName) {
        if (users.pausedUntil(actor) != 0) throw new AppApiManager.ApiError(423, "Dein Admin-Zugang wurde vorübergehend pausiert.");
        if (users.minecraft(actor) != null) throw new IllegalArgumentException("Für eine neue Verknüpfung muss der Hauptadmin zuerst die alte lösen.");
        UUID uuid = resolveMinecraft(minecraftName);
        if (!users.userForMinecraft(uuid).isEmpty()) throw new IllegalArgumentException("Dieses Minecraft-Konto ist bereits verknüpft.");
        long now = System.currentTimeMillis();
        codes.values().removeIf(code -> code.expires() < now || code.user().equals(actor));
        byte[] entropy = new byte[18];
        random.nextBytes(entropy);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        codes.put(code, new LinkCode(actor, uuid, now + 300_000L, session));
        return SimplexAdminSuite.appMap("command", "/panellink " + code);
    }

    boolean linkCommand(CommandSender sender, String[] args) {
        if (!(sender instanceof Player player) || api.remote(player) || args.length != 1) {
            sender.sendMessage(plugin.prefix() + "Kopiere den Einmalbefehl aus „Admin-Zugänge & Kontoverknüpfung“.");
            return true;
        }
        LinkCode code = codes.get(args[0]);
        if (code == null || !code.player().equals(player.getUniqueId()) || code.expires() < System.currentTimeMillis() || !users.enabled(code.user()) || users.pausedUntil(code.user()) > 0
            || !users.sessionActive(code.session(), code.user()) || users.locked(code.session()) || users.minecraft(code.user()) != null) {
            sender.sendMessage(plugin.prefix() + "Der Verknüpfungscode ist ungültig oder abgelaufen.");
            return true;
        }
        try {
            setMinecraft(code.user(), player.getUniqueId());
            log(code.user(), code.user(), "Minecraft-Verknüpfung selbst bestätigt");
            sender.sendMessage(plugin.prefix() + "Dein Minecraft-Konto wurde mit deinem Panel-Konto verknüpft.");
        } catch (IOException | IllegalArgumentException e) {
            sender.sendMessage(plugin.prefix() + (e instanceof IllegalArgumentException ? e.getMessage() : "Speicherfehler."));
        }
        return true;
    }

    private void changeAccess(String actor, String target, String operation, String duration) throws IOException {
        if (!canPause(actor, target)) throw new AppApiManager.ApiError(403, "Du darfst diesen Admin-Zugang nicht ändern.");
        if (operation.equals("pause")) {
            var time = SimplexAdminSuite.DurationValue.parse(duration);
            if (time == null || time.toMillis() > 30L * 86400_000) throw new IllegalArgumentException("Dauer zwischen 1s und 30d angeben.");
            users.setPausedUntil(target, System.currentTimeMillis() + time.toMillis(), users.owner(actor));
        } else if (operation.equals("resume")) {
            users.setPausedUntil(target, 0);
        } else {
            requireOwner(users.owner(actor));
            users.setEnabled(target, operation.equals("enable"));
        }
        if (plugin.adminAccess != null) plugin.adminAccess.refreshPanelSuspension();
        log(actor, target, switch (operation) { case "pause" -> "Admin-Zugang pausiert · " + duration; case "resume" -> "Pause aufgehoben"; case "enable" -> "Admin-Zugang aktiviert"; default -> "Admin-Zugang deaktiviert"; });
    }

    boolean menuAllowed(Player player) {
        return !gameActor(player).isEmpty();
    }

    private String gameActor(Player player) {
        if (api.remote(player) || !plugin.adminSessionUsable(player)) return "";
        String actor = users.userForMinecraft(player.getUniqueId());
        return actor.isEmpty() || !users.enabled(actor) || users.pausedUntil(actor) != 0 || !missing(actor).isEmpty() ? "" : actor;
    }

    void open(Player player) {
        String actor = gameActor(player);
        if (actor.isEmpty()) return;
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        for (Object value : (List<?>) overview(actor).get("items")) {
            Map<?, ?> row = (Map<?, ?>) value;
            String name = String.valueOf(row.get("username"));
            String status=!Boolean.TRUE.equals(row.get("enabled"))?"Deaktiviert":users.pausedUntil(name)>0?"Pausiert":"Aktiv";
            String role=users.owner(name)?"Hauptadmin":users.canRecruit(name)?"Darf befördern":"Team";
            buttons.add(new AdminUpdateMenu.Button(name,status+" • "+role+" • "+(users.permissions(name).contains("*")?"Vollzugriff":users.permissions(name).size()+" Rechte"),
                Material.PLAYER_HEAD, () -> openAccount(player, name)));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", "Team", Material.ARROW, () -> plugin.unifiedMenu.category(player, "Team")));
        plugin.adminUpdate.show(player, "Admin-Zugänge", buttons, 0);
    }

    private void openAccount(Player player, String target) {
        String actor = gameActor(player);
        if (actor.isEmpty() || !users.exists(target) || !users.owner(actor) && !users.adminPolicy(target).manager().equals(actor)) return;
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        if(users.mayPromote(actor,target)){
            boolean enable=!users.canRecruit(target);
            String title=enable?"Neue Admins erlauben":"Neue Admins sperren";
            buttons.add(new AdminUpdateMenu.Button(title,"Nur eigene freigegebene Rechte • gilt in App und Web",Material.TRIPWIRE_HOOK,
                ()->gameConfirm(player,target,title,()->gameApply(player,target,"recruit",Map.of("enabled",enable)))));
        }
        if (canPause(actor, target)) {
            boolean paused = users.pausedUntil(target) != 0;
            buttons.add(new AdminUpdateMenu.Button(paused ? "Pause aufheben" : "Zugang 1 Stunde pausieren", "Wirkt in App und Webpanel",
                Material.CLOCK, () -> gameChange(player, target, paused ? "resume" : "pause")));
            if (users.owner(actor)) {
                boolean enabled = users.enabled(target);
                buttons.add(new AdminUpdateMenu.Button(enabled ? "Zugang deaktivieren" : "Zugang aktivieren", "App- und Web-Zugang",
                    Material.REDSTONE, () -> gameConfirm(player, target, enabled ? "Zugang deaktivieren" : "Zugang aktivieren",
                        () -> gameChange(player, target, enabled ? "disable" : "enable"))));
            }
        }
        if (users.owner(actor)) {
            UUID linked = users.minecraft(target);
            buttons.add(new AdminUpdateMenu.Button("Minecraft verknüpfen", linked == null ? "Spielername oder UUID" : linked.toString(),
                Material.TRIPWIRE_HOOK, () -> plugin.adminUpdate.prompt(player, "Minecraft-Spielername oder UUID", "", value ->
                    gameApply(player, target, "minecraft", Map.of("minecraft", value)))));
            if (linked != null) buttons.add(new AdminUpdateMenu.Button("Minecraft trennen", linked.toString(), Material.SHEARS,
                () -> gameConfirm(player, target, "Minecraft trennen", () -> gameApply(player, target, "minecraft", Map.of("minecraft", "")))));
            if (linked != null) {
                var old = plugin.accountLinks.store.byMinecraft(linked);
                String expected = old == null ? "" : old.discord();
                buttons.add(new AdminUpdateMenu.Button("Discord verknüpfen", expected.isEmpty() ? "Discord-Benutzer-ID" : expected,
                    Material.PAPER, () -> plugin.adminUpdate.prompt(player, "Discord-Benutzer-ID", expected, value ->
                        gameDiscord(player, target, linked.toString(), expected, value.trim()))));
                if (!expected.isEmpty()) buttons.add(new AdminUpdateMenu.Button("Discord trennen", expected, Material.SHEARS,
                    () -> gameConfirm(player, target, "Discord trennen", () -> gameDiscord(player, target, linked.toString(), expected, ""))));
            }
            if(!users.quickScope(actor,target,catalogIds()).isEmpty())
                buttons.add(new AdminUpdateMenu.Button("Teamrechte","Rechte nach Bereich verwalten",Material.WRITABLE_BOOK,()->gameRights(player,target)));
            if (!users.owner(target)) buttons.add(new AdminUpdateMenu.Button("Vorgaben & Delegation", "Kontopflicht und Vorgesetzter", Material.BOOK,
                () -> gamePolicy(player, target)));
        } else if (!users.editableDelegatedRights(actor, target).isEmpty()) {
            buttons.add(new AdminUpdateMenu.Button("Freigegebene Rechte", "Einzelrechte ändern", Material.WRITABLE_BOOK,
                () -> gameRights(player, target)));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", "Admin-Zugänge", Material.ARROW, () -> open(player)));
        plugin.adminUpdate.show(player, target, buttons, 0);
    }

    private void gameDiscord(Player player, String target, String minecraft, String expected, String discord) {
        if (!users.owner(gameActor(player))) return;
        Map<String, Object> input = Map.of("minecraft", minecraft, "expected", expected, "discord", discord);
        if (discord.isEmpty()) {
            gameApply(player, target, "discord", input);
            return;
        }
        var bot = plugin.discordRelay();
        if (bot == null) { player.sendMessage(plugin.prefix() + "Discord-Bot ist nicht verfügbar."); return; }
        org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                bot.validateLinkTarget(discord);
                plugin.runAdminTask(() -> gameApply(player, target, "discord", input));
            } catch (Exception e) {
                String message = e instanceof IllegalArgumentException ? e.getMessage() : "Discord-Verknüpfung konnte nicht geprüft werden.";
                plugin.runAdminTask(() -> player.sendMessage(plugin.prefix() + message));
            }
        });
    }

    private void gameConfirm(Player player, String target, String title, Runnable confirm) {
        plugin.adminUpdate.show(player, title, List.of(
            new AdminUpdateMenu.Button("Bestätigen", target, Material.LIME_DYE, confirm),
            new AdminUpdateMenu.Button("Abbrechen", target, Material.RED_DYE, () -> openAccount(player, target))), 0);
    }

    private void gamePolicy(Player player, String target) {
        if (!users.owner(gameActor(player)) || users.owner(target) || !users.exists(target)) return;
        var policy = users.adminPolicy(target);
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        buttons.add(new AdminUpdateMenu.Button("Vorgesetzten auswählen", policy.manager().isBlank() ? "Nur Hauptadmin" : policy.manager(),
            Material.PLAYER_HEAD, () -> gameManagers(player, target)));
        buttons.add(new AdminUpdateMenu.Button("Minecraft-Pflicht " + (policy.requireMinecraft() ? "aus" : "an"), "Gilt für App und Web",
            Material.TRIPWIRE_HOOK, () -> gamePolicyChange(player, target, policy.manager(), policy.grants(), policy.canPause(), !policy.requireMinecraft(), policy.requireDiscord())));
        buttons.add(new AdminUpdateMenu.Button("Discord-Pflicht " + (policy.requireDiscord() ? "aus" : "an"), "Discord-Verknüpfung des Minecraft-Kontos",
            Material.PAPER, () -> gamePolicyChange(player, target, policy.manager(), policy.grants(), policy.canPause(), policy.requireMinecraft(), !policy.requireDiscord())));
        if (!policy.manager().isEmpty()) {
            buttons.add(new AdminUpdateMenu.Button("Pausieren " + (policy.canPause() ? "entziehen" : "erlauben"), policy.manager(),
                Material.CLOCK, () -> gamePolicyChange(player, target, policy.manager(), policy.grants(), !policy.canPause(), policy.requireMinecraft(), policy.requireDiscord())));
            buttons.add(new AdminUpdateMenu.Button("Rechte zur Verwaltung freigeben", policy.grants().size() + " ausgewählt", Material.WRITABLE_BOOK,
                () -> gameGrants(player, target)));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", target, Material.ARROW, () -> openAccount(player, target)));
        plugin.adminUpdate.show(player, "Vorgaben · " + target, buttons, 0);
    }

    private void gameManagers(Player player, String target) {
        if (!users.owner(gameActor(player))) return;
        var policy = users.adminPolicy(target);
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        buttons.add(new AdminUpdateMenu.Button("Nur Hauptadmin", "Delegation entfernen", Material.BARRIER,
            () -> gamePolicyChange(player, target, "", Set.of(), false, policy.requireMinecraft(), policy.requireDiscord())));
        for (var account : users.list()) {
            String name = String.valueOf(account.get("username"));
            if (name.equals(target) || users.owner(name)) continue;
            buttons.add(new AdminUpdateMenu.Button(name, "Als Vorgesetzten einsetzen", Material.PLAYER_HEAD,
                () -> gamePolicyChange(player, target, name, Set.of(), false, policy.requireMinecraft(), policy.requireDiscord())));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", target, Material.ARROW, () -> gamePolicy(player, target)));
        plugin.adminUpdate.show(player, "Vorgesetzter · " + target, buttons, 0);
    }

    private void gameGrants(Player player, String target) {
        if (!users.owner(gameActor(player))) return;
        var policy = users.adminPolicy(target);
        if (policy.manager().isEmpty()) return;
        Set<String> owned = users.permissions(policy.manager());
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        for (var item : catalog()) {
            String id = String.valueOf(item.get("id"));
            if (!owned.contains("*") && !owned.contains(id) && !policy.grants().contains(id)) continue;
            boolean selected = policy.grants().contains(id);
            buttons.add(new AdminUpdateMenu.Button(String.valueOf(item.get("title")), selected ? "Freigegeben" : "Gesperrt",
                selected ? Material.LIME_DYE : Material.GRAY_DYE, () -> {
                    var current = users.adminPolicy(target);
                    if (!policy.equals(current)) { gameGrants(player, target); return; }
                    Set<String> next = new HashSet<>(current.grants());
                    if (selected) next.remove(id); else next.add(id);
                    try {
                        apply(gameActor(player), policyInput(target, current.manager(), next, current.canPause(), current.requireMinecraft(), current.requireDiscord()));
                    } catch (IOException | IllegalArgumentException | AppApiManager.ApiError e) { player.sendMessage(plugin.prefix() + e.getMessage()); }
                    gameGrants(player, target);
                }));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", target, Material.ARROW, () -> gamePolicy(player, target)));
        plugin.adminUpdate.show(player, "Rechte freigeben · " + target, buttons, 0);
    }

    private void gameRights(Player player, String target) {
        gameCategory(player,target,null);
    }

    private void gameCategory(Player player,String target,String group){
        String actor=gameActor(player);
        if(actor.isBlank()||!users.exists(target))return;
        boolean owner=users.owner(actor);
        Set<String> allowed=owner?users.quickScope(actor,target,catalogIds()):users.editableDelegatedRights(actor,target);
        Set<String> current = new HashSet<>(users.permissions(target));
        current.retainAll(allowed);
        List<AdminUpdateMenu.Button> buttons = new ArrayList<>();
        var entries=catalog();
        if(group==null){
            Map<String,int[]> counts=new LinkedHashMap<>();
            for(var item:entries){
                String id=String.valueOf(item.get("id"));
                if(!allowed.contains(id))continue;
                int[] count=counts.computeIfAbsent(String.valueOf(item.getOrDefault("group","Weitere")),k->new int[2]);
                count[1]++;
                if(current.contains(id))count[0]++;
            }
            counts.forEach((key,count)->buttons.add(new AdminUpdateMenu.Button(key,count[0]+" / "+count[1]+" aktiv",
                Material.BOOK,()->gameCategory(player,target,key))));
        }else for (var item : entries) {
            String id = String.valueOf(item.get("id"));
            if (!allowed.contains(id)) continue;
            String category=String.valueOf(item.getOrDefault("group","Weitere"));
            if(!group.equals(category))continue;
            boolean active = current.contains(id);
            buttons.add(new AdminUpdateMenu.Button(String.valueOf(item.get("title")), active ? "Aktiv • Entziehen" : "Aus • Erteilen",
                active ? Material.LIME_DYE : Material.GRAY_DYE, () -> {
                    Set<String> next = new HashSet<>(users.permissions(target));
                    if(!actor.equals(gameActor(player)))return;
                    Set<String> fresh=owner?users.quickScope(actor,target,catalogIds()):users.editableDelegatedRights(actor,target);
                    if(!fresh.contains(id))return;
                    next.retainAll(fresh);
                    if (active) next.remove(id); else next.add(id);
                    try { apply(gameActor(player), Map.of("username", target, "operation", owner?"quick-rights":"rights", "rights", new ArrayList<>(next))); }
                    catch (IOException | IllegalArgumentException | AppApiManager.ApiError e) { player.sendMessage(plugin.prefix() + e.getMessage()); }
                    gameCategory(player,target,group);
                }));
        }
        buttons.add(new AdminUpdateMenu.Button("Zurück", group==null?target:"Bereiche", Material.ARROW, () -> {
            if(group==null)openAccount(player,target);else gameRights(player,target);
        }));
        plugin.adminUpdate.show(player, (group==null?"Teamrechte":group)+" · " + target, buttons, 0);
    }

    private void gamePolicyChange(Player player, String target, String manager, Set<String> grants, boolean pause, boolean mc, boolean discord) {
        try { apply(gameActor(player), policyInput(target, manager, grants, pause, mc, discord)); }
        catch (IOException | IllegalArgumentException | AppApiManager.ApiError e) { player.sendMessage(plugin.prefix() + e.getMessage()); }
        gamePolicy(player, target);
    }

    private static Map<String, Object> policyInput(String target, String manager, Set<String> grants, boolean pause, boolean mc, boolean discord) {
        return Map.of("username", target, "operation", "policy", "manager", manager, "grants", new ArrayList<>(grants),
            "canPause", pause, "requireMinecraft", mc, "requireDiscord", discord);
    }

    private void gameApply(Player player, String target, String operation, Map<String, Object> fields) {
        Map<String, Object> input = new HashMap<>(fields);
        input.put("operation", operation);
        input.put("username", target);
        try { apply(gameActor(player), input); }
        catch (IOException | IllegalArgumentException | AppApiManager.ApiError e) { player.sendMessage(plugin.prefix() + e.getMessage()); }
        openAccount(player, target);
    }

    private void gameChange(Player player, String target, String operation) {
        try {
            changeAccess(gameActor(player), target, operation, "1h");
            openAccount(player, target);
        } catch (IOException | IllegalArgumentException | AppApiManager.ApiError e) {
            player.sendMessage(plugin.prefix() + e.getMessage());
        }
    }

    private void log(String actor, String target, String detail) {
        plugin.suiteAudit(actor, "Admin-Zugänge", target + " · " + detail);
    }
    private static void requireOwner(boolean owner) {
        if (!owner) throw new AppApiManager.ApiError(403, "Diese Aktion ist dem Hauptadmin vorbehalten.");
    }
    private static String text(Map<String, Object> input, String key) { return String.valueOf(input.getOrDefault(key, "")); }
    private static boolean bool(Map<String, Object> input, String key) {
        if (!(input.get(key) instanceof Boolean value)) throw new IllegalArgumentException("Auswahl fehlt: " + key);
        return value;
    }
    private static Set<String> strings(Map<String, Object> input, String key) {
        if (!(input.get(key) instanceof List<?> list) || list.size() > 512 || list.stream().anyMatch(val -> !(val instanceof String))) {
            throw new IllegalArgumentException("Rechteauswahl ist ungültig.");
        }
        Set<String> result = new HashSet<>();
        for (Object value : list) result.add((String) value);
        return result;
    }
}
