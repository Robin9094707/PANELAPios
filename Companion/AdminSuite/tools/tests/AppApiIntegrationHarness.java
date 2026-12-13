package eu.simplexsmp.adminsuite;

import java.lang.reflect.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import javax.net.ssl.*;
import org.bukkit.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.*;

/** Actual TLS/auth/confirmation transport, real Paper interfaces, synthetic Bukkit services; no live Minecraft claim. */
public final class AppApiIntegrationHarness {
    static int checks;
    static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
    static Object empty(Class<?> t){if(!t.isPrimitive())return t==List.class?List.of():t==Set.class?Set.of():t==Map.class?Map.of():null;if(t==boolean.class)return false;if(t==long.class)return 0L;if(t==double.class)return 0d;if(t==float.class)return 0f;return 0;}
    @SuppressWarnings("unchecked") static <T>T proxy(Class<T> type,InvocationHandler handler){return (T)java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},handler);}
    @SuppressWarnings("unchecked") static Map<String,Object> object(Object data){return (Map<String,Object>)data;}
    static HttpClient client;
    static URI base;
    static HttpResponse<String> call(String path,String token,String body)throws Exception{
        var b=HttpRequest.newBuilder(base.resolve(path)).timeout(java.time.Duration.ofSeconds(20));if(token!=null)b.header("Authorization","Bearer "+token);if(body!=null)b.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body));return client.send(b.build(),HttpResponse.BodyHandlers.ofString());
    }
    static String json(Object value){return DiscordBotManager.Json.stringify(value);}
    public static void main(String[] args)throws Exception{
        System.setProperty("jdk.internal.httpclient.disableHostnameVerification","true"); // Fixture still verifies the exact certificate SHA-256.
        Path dir=Files.createTempDirectory("sas-api-http-");Field serverField=Bukkit.class.getDeclaredField("server");serverField.setAccessible(true);Object old=serverField.get(null);AppApiManager api=null;
        try{
            BukkitTask task=proxy(BukkitTask.class,(p,m,a)->empty(m.getReturnType()));
            BukkitScheduler scheduler=proxy(BukkitScheduler.class,(p,m,a)->{if(a!=null)for(Object item:a){if(item instanceof Runnable work)work.run();else if(item instanceof Consumer<?> consumer)((Consumer<BukkitTask>)consumer).accept(task);}return m.getReturnType()==BukkitTask.class?task:empty(m.getReturnType());});
            var console=proxy(org.bukkit.command.ConsoleCommandSender.class,(p,m,a)->switch(m.getName()){case "getName"->"Console";case "hasPermission","isOp","isPermissionSet"->true;default->empty(m.getReturnType());});
            java.util.concurrent.atomic.AtomicLong worldTime=new java.util.concurrent.atomic.AtomicLong(6000);UUID worldId=UUID.randomUUID();
            World world=proxy(World.class,(p,m,a)->switch(m.getName()){case "getName"->"fixture-world";case "getUID"->worldId;case "getEnvironment"->World.Environment.NORMAL;case "getDifficulty"->Difficulty.NORMAL;case "getLoadedChunks"->new Chunk[0];case "getPlayers"->List.of();case "getWorldBorder"->proxy(WorldBorder.class,(o,n,b)->empty(n.getReturnType()));case "getTime","getFullTime"->worldTime.get();case "setTime"->{worldTime.set((long)a[0]);yield null;}default->empty(m.getReturnType());});
            org.bukkit.plugin.PluginManager plugins=proxy(org.bukkit.plugin.PluginManager.class,(p,m,a)->m.getName().equals("getPlugins")?new org.bukkit.plugin.Plugin[0]:empty(m.getReturnType()));
            Server server=proxy(Server.class,(p,m,a)->switch(m.getName()){case "getName","getVersion","getBukkitVersion","getMinecraftVersion"->"API Fixture";case "getWorlds"->List.of(world);case "getWorld"->a[0].equals("fixture-world")||a[0].equals(worldId)?world:null;case "getPluginManager"->plugins;case "getScheduler"->scheduler;case "getConsoleSender"->console;case "getOnlinePlayers"->List.of();case "isPrimaryThread"->true;case "getLogger"->java.util.logging.Logger.getLogger("AppApiHarness");default->empty(m.getReturnType());});serverField.set(null,server);
            SimplexAdminSuite plugin=Moderation790Harness.plugin(dir);Moderation790Harness.set(plugin,JavaPlugin.class,"isEnabled",true);Moderation790Harness.set(plugin,SimplexAdminSuite.class,"adminActor",new ThreadLocal<String>());Moderation790Harness.set(plugin,SimplexAdminSuite.class,"pendingInputs",new ConcurrentHashMap<>());Moderation790Harness.set(plugin,SimplexAdminSuite.class,"pendingActions",new ConcurrentHashMap<>());
            Moderation790Harness.set(plugin,SimplexAdminSuite.class,"auditedConfig",new HashMap<String,String>());plugin.getConfig().set("prefix","Fixture prefix");plugin.moderationControl=new ModerationControl(plugin);
            var dbConstructor=SimplexAdminSuite.PlayerDatabase.class.getDeclaredConstructor(SimplexAdminSuite.class);dbConstructor.setAccessible(true);Moderation790Harness.set(plugin,SimplexAdminSuite.class,"database",dbConstructor.newInstance(plugin));
            Moderation790Harness.set(plugin,SimplexAdminSuite.class,"appChat",new AppChat());plugin.adminAccess=new AdminAccessManager(plugin);plugin.adminUpdate=new AdminUpdateMenu(plugin);
            Moderation790Harness.set(plugin,SimplexAdminSuite.class,"unifiedMenu",new UnifiedAdminMenu(plugin));
            int port;try(var socket=new java.net.ServerSocket(0)){port=socket.getLocalPort();}
            plugin.getConfig().set("app-api.enabled",true);plugin.getConfig().set("app-api.bind","127.0.0.1");plugin.getConfig().set("app-api.port",port);plugin.getConfig().set("app-api.transport","tls");
            plugin.appEvents=new SuiteEventCenter(plugin);
            api=new AppApiManager(plugin);plugin.appApi=api;api.reload();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);while(!api.active()&&System.nanoTime()<deadline)Thread.sleep(50);check(api.active(),"TLS listener started");
            String pin=(String)Moderation790Harness.get(api,"fingerprint");check(pin.matches("[a-f0-9]{64}"),"self-generated certificate fingerprint");
            System.setProperty("jdk.internal.httpclient.disableHostnameVerification","true");SSLContext ssl=SSLContext.getInstance("TLS");ssl.init(null,new TrustManager[]{new X509TrustManager(){public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}public void checkClientTrusted(X509Certificate[] c,String a){}public void checkServerTrusted(X509Certificate[] c,String a)throws java.security.cert.CertificateException{try{String actual=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded()));if(!actual.equals(pin))throw new java.security.cert.CertificateException("Wrong certificate");}catch(GeneralSecurityException e){throw new java.security.cert.CertificateException(e);}}}},new SecureRandom());
            client=HttpClient.newBuilder().sslContext(ssl).connectTimeout(java.time.Duration.ofSeconds(5)).build();base=URI.create("https://127.0.0.1:"+port);
            var read=api.security.issue("Read","read");var full=api.security.issue("Full","full");var manage=api.security.issue("Manage","manage");
            check(call("/v1/account-transfer", null, null).statusCode() == 401, "account transfer requires a session");
            check(call("/v1/account-transfer", manage.token(), null).statusCode() == 403, "management key cannot transfer player accounts");
            check(call("/v1/account-transfer", full.token(), null).statusCode() == 200, "full key can open account transfer");
            check(call("/v1/account-transfer/execute", full.token(), json(Map.of("confirm", "NEIN"))).statusCode() == 400,
                "transfer requires the typed confirmation");
            check(call("/v1/account-transfer/preview", full.token(), json(Map.of("old", worldId.toString(), "new", worldId.toString()))).statusCode() == 400,
                "same account cannot be selected on both sides");
            communityTools(plugin, dir, read, manage, full);
            assistant(plugin,api,full,worldTime);
            try (var bot = new PowerBot(plugin)) {
                plugin.powerBot = bot;
                check(call("/v1/powerbot/keywords", read.token(), null).statusCode() == 403, "keyword settings require full scope");
                var defaults = call("/v1/powerbot/keywords", full.token(), null);
                check(defaults.statusCode() == 200 && defaults.body().contains("SMP"), "default SMP rule via HTTPS");
                var save = json(Map.of("operation", "save", "keyword", "Hallo", "instructions", "Prüfe auf Eigenwerbung.", "confirmed", true));
                check(call("/v1/powerbot/keywords", full.token(), save).body().contains("Hallo"), "persist and return one edited rule");
                check(call("/v1/powerbot/keywords", full.token(), save).statusCode() == 409, "duplicate rule rejected");
                bot.important("keyword-block", "", "Testspieler", "Minecraft", "Stichwort: Hallo", false);
                var feed = call("/v1/home-events", read.token(), null);
                check(feed.statusCode() == 200 && feed.body().contains("keyword-block") && !feed.body().contains("Stichwort: Hallo"), "compact permission-gated home event feed");
                check(call("/v1/home-events", null, null).statusCode() == 401, "home events require authentication");
                check(call("/v1/powerbot/keywords", full.token(), json(Map.of("operation", "delete", "id", "hallo", "confirmed", true))).statusCode() == 200, "delete a rule via HTTPS");
                plugin.powerBot = null;
            }
            check(call("/v1/health",null,null).statusCode()==401,"no key denied");check(call("/v1/health","invalid",null).statusCode()==401,"invalid key denied");
            check(call("/v1/backups",null,null).statusCode()==401,"anonymous backup request denied");
            check(call("/v1/backups",read.token(),null).statusCode()==403,"backup configuration restricted");
            check(call("/v1/backups",manage.token(),json(Map.of("operation","full"))).statusCode()==403,"non-owner cannot run backups");
            check(call("/v1/database/inspect",read.token(),"{}").statusCode()==403,"read scope cannot create database connections");
            check(call("/v1/database/inspect",full.token(),"{}").statusCode()==400,"scanner validates fields before connecting");
            var health=call("/v1/health",read.token(),null);check(health.statusCode()==200&&object(DiscordBotManager.Json.parse(health.body())).get("serverId").equals(api.security.serverId()),"authenticated stable server identity");
            for(String route:List.of("overview","statistics","worlds","plugins","log-status"))check(call("/v1/data/"+route,read.token(),null).statusCode()==200,"new authenticated data endpoint: "+route);
            check(health.body().contains("log-status"),"health advertises supported features");
            check(call("/v1/data/events",read.token(),null).statusCode()==200,"authenticated event ledger read");
            check(call("/v1/notifications",read.token(),null).statusCode()==403,"read key cannot inspect push settings");
            check(call("/v1/player-nbt",read.token(),"{}").statusCode()==403,"read key cannot write NBT");
            check(call("/v1/player-nbt",manage.token(),"{}").statusCode()==403,"manage key cannot write NBT");
            check(call("/v1/data/chat",read.token(),null).statusCode()==200,"read key may read public chat");
            check(call("/v1/chat",read.token(),"{}").statusCode()==403,"read key cannot send chat");
            check(call("/v1/chat",manage.token(),"{}").statusCode()==403,"manage key cannot impersonate chat sender");
            check(call("/v1/chat",full.token(),json(Map.of("name","@a","message","Hello"))).statusCode()==400,"chat selectors rejected at transport");
            check(call("/v1/prepare",manage.token(),json(SimplexAdminSuite.appMap("path","restart.apply","values",Map.of("operation","cancel")))).statusCode()==403,"restart requires full key");
            check(call("/v1/view?path=restart.apply&operation=cancel",full.token(),null).statusCode()==405,"GET cannot trigger restart");
            check(call("/v1/data/management?section=admins",read.token(),null).statusCode()==403,"admin directory requires full scope");
            check(call("/v1/prepare",manage.token(),json(SimplexAdminSuite.appMap("path","management.apply","values",Map.of("operation","maintenance","value","true")))).statusCode()==403,"manage key cannot modify server/admin state");
            check(call("/v1/view?path=management.apply&operation=maintenance",full.token(),null).statusCode()==405,"GET cannot mutate management");
            String eventClear=json(SimplexAdminSuite.appMap("path","events.clear","values",Map.of()));
            check(call("/v1/prepare",manage.token(),eventClear).statusCode()==403,"manage key cannot clear event ledger");
            check(call("/v1/view?path=events.clear",full.token(),null).statusCode()==405,"GET cannot mutate event ledger");
            String subscription=call("/v1/notifications",full.token(),null).body();check(!subscription.contains("device_key"),"push read omits device key");

            Path pluginRoot=Files.createDirectories(dir.resolve("plugin-fixture/plugins"));
            Files.writeString(pluginRoot.getParent().resolve("bukkit.yml"),"settings:\n  update-folder: update\n");
            Path originalJar=pluginRoot.resolve("SimplexAdminSuite.jar");byte[] oldJar=PluginFiles860Harness.jar("SimplexAdminSuite","8.4.0","eu.simplex.Main",false,61),updateJar=PluginFiles860Harness.jar("SimplexAdminSuite","8.6.0","eu.simplex.Main",false,61);Files.write(originalJar,oldJar);
            Moderation790Harness.set(api,AppApiManager.class,"pluginFiles",new AppPluginFiles(pluginRoot));
            check(health.body().contains("plugin-files-v1"),"new plugin capability advertised");
            check(call("/v1/plugin-files",read.token(),null).body().contains("8.4.0"),"metadata read via authenticated HTTPS without JAR transfer");
            check(call("/v1/plugin-files/inspect?filename=SimplexAdminSuite.jar",read.token(),null).body().contains("sha256"),"checksums via authenticated HTTPS");
            check(call("/v1/plugin-files/inspect?filename=..%2Fescape.jar",full.token(),null).statusCode()==400,"HTTP path traversal denied");
            Map<String,Object> pluginValues=PluginFiles860Harness.plan(originalJar,updateJar,"8.6.0");
            String pluginAction=json(Map.of("path","plugins.stage","values",pluginValues));
            check(call("/v1/prepare",read.token(),pluginAction).statusCode()==403,"read key cannot stage JAR");
            check(call("/v1/prepare",manage.token(),pluginAction).statusCode()==403,"manage key cannot install code");
            var pluginPlan=call("/v1/prepare",full.token(),pluginAction);check(pluginPlan.statusCode()==200,"plugin update preview");
            String pluginTicket=String.valueOf(object(DiscordBotManager.Json.parse(pluginPlan.body())).get("ticket"));
            var uploadRequest=HttpRequest.newBuilder(base.resolve("/v1/plugin-files/upload?ticket="+pluginTicket)).header("Authorization","Bearer "+full.token()).header("Content-Type","application/java-archive").POST(HttpRequest.BodyPublishers.ofByteArray(updateJar)).build();
            var uploadResponse=client.send(uploadRequest,HttpResponse.BodyHandlers.ofString());check(uploadResponse.statusCode()==200&&uploadResponse.body().contains("\"queued\":true"),"real HTTPS binary upload publishes JAR");
            check(client.send(uploadRequest,HttpResponse.BodyHandlers.ofString()).statusCode()==400,"upload confirmation cannot be replayed");
            check(Arrays.equals(Files.readAllBytes(originalJar),oldJar),"remote staging leaves running JAR unchanged");
            check(call("/v1/plugin-files/status?filename=SimplexAdminSuite.jar&sha256="+pluginValues.get("sha256"),read.token(),null).body().contains("\"queued\":true"),"lost-response reconciliation reports exact queued hash");
            String worldAction=json(SimplexAdminSuite.appMap("path","world.update","values",SimplexAdminSuite.appMap("world",worldId.toString(),"field","time","value","12000")));
            check(call("/v1/prepare",read.token(),worldAction).statusCode()==403,"read key cannot alter a world");
            check(call("/v1/prepare",manage.token(),worldAction).statusCode()==403,"world management requires full scope");
            check(call("/v1/view?path=world.update&world=fixture-world&field=time&value=12000",full.token(),null).statusCode()==405,"world mutation never uses GET");
            var worldPlan=call("/v1/prepare",full.token(),worldAction);check(worldPlan.statusCode()==200&&worldTime.get()==6000,"world preview never mutates");
            String worldTicket=String.valueOf(object(DiscordBotManager.Json.parse(worldPlan.body())).get("ticket"));check(call("/v1/execute",full.token(),json(Map.of("ticket",worldTicket))).statusCode()==200&&worldTime.get()==12000,"confirmed world action updates actual World interface");
            check(call("/v1/menu",read.token(),null).statusCode()==403,"read key cannot enter mutable menus");
            String action=json(SimplexAdminSuite.appMap("path","menu.action","values",SimplexAdminSuite.appMap("session","synthetic","revision","1","option","0")));
            check(call("/v1/prepare",read.token(),action).statusCode()==403,"read key cannot prepare mutations");
            check(call("/v1/view?path=server.suite&command=clientsecurity%20off",read.token(),null).statusCode()==405,"generic Suite command never uses read-only GET");
            api.security.users.save("close_only","fixture-password-960",Set.of("ticket.close"),true);
            var login=call("/v1/login",null,json(Map.of("username","close_only","password","fixture-password-960")));check(login.statusCode()==200,"password login via HTTPS");
            String session=String.valueOf(object(DiscordBotManager.Json.parse(login.body())).get("token"));
            check(call("/v1/health",session,null).statusCode()==200,"session can read health");
            check(call("/v1/data/access",session,null).statusCode()==403,"limited user cannot enumerate app accounts");
            check(call("/v1/data/settings",session,null).statusCode()==403,"limited user cannot read settings");
            check(call("/v1/data/community-tools",session,null).statusCode()==403,"tickets-only user cannot read community data");
            check(call("/v1/account-transfer",session,null).statusCode()==403,"non-owner app account cannot open account transfer");
            check(!call("/v1/schema",session,null).body().contains("community.points"),"tickets-only user has no community forms");
            check(call("/v1/menu",session,null).statusCode()==403,"limited user cannot bypass via remote menu");
            check(call("/v1/prepare",session,action).statusCode()==403,"limited user cannot prepare remote menu action");
            check(call("/v1/tickets",session,json(Map.of("id","1","action","delete"))).statusCode()==403,"close permission does not grant delete");
            api.security.users.save("close_only","",Set.of(),false);check(call("/v1/health",session,null).statusCode()==401,"disabled user session rejected immediately");
            var schema=call("/v1/schema",full.token(),null);check(schema.statusCode()==200&&schema.body().contains("player.punish")&&schema.body().contains("menu.action")&&schema.body().contains("security.ultraunban"),"native command schema covers core services");
            var menu=object(DiscordBotManager.Json.parse(call("/v1/menu",full.token(),null).body()));check(menu.get("title").equals("Admin-Zentrale"),"existing menu rendered through delegated actor");
            List<?> options=(List<?>)menu.get("options");check(options.size()>=8,"real original navigation callback list");
            Map<String,Object> option=options.stream().map(AppApiIntegrationHarness::object).filter(o->o.get("name").equals("Spieler")).findFirst().orElseThrow();
            String prepared=json(SimplexAdminSuite.appMap("path","menu.action","values",SimplexAdminSuite.appMap("session",menu.get("session"),"revision",String.valueOf(menu.get("revision")),"option",option.get("id"))));
            var prepare=call("/v1/prepare",full.token(),prepared);check(prepare.statusCode()==200,"prepare creates a bound ticket");String ticket=String.valueOf(object(DiscordBotManager.Json.parse(prepare.body())).get("ticket"));String execution=json(Map.of("ticket",ticket));
            var done=call("/v1/execute",full.token(),execution);check(done.statusCode()==200&&done.body().contains("Spieler"),"same existing menu callback executed once");check(call("/v1/execute",full.token(),execution).statusCode()==400,"replayed ticket rejected");
            var stalePlan=call("/v1/prepare",full.token(),prepared);String stale=String.valueOf(object(DiscordBotManager.Json.parse(stalePlan.body())).get("ticket"));check(call("/v1/execute",full.token(),json(Map.of("ticket",stale))).statusCode()==400,"stale menu revision rejected");
            check(client.send(HttpRequest.newBuilder(base.resolve("/v1/health")).header("Authorization","Bearer "+full.token()).header("Origin","https://browser.example").GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode()==403,"browser Origin rejected");
            var settings=object(DiscordBotManager.Json.parse(call("/v1/data/settings",full.token(),null).body()));
            var prefix=((List<?>)settings.get("items")).stream().map(AppApiIntegrationHarness::object).filter(row->row.get("id").equals("prefix")).findFirst().orElseThrow();
            check(prefix.get("revision") instanceof String,"configuration includes conflict revision");
            String edit=json(SimplexAdminSuite.appMap("path","settings.update","values",SimplexAdminSuite.appMap("key","prefix","value","","expected",prefix.get("revision"))));
            var editPlan=call("/v1/prepare",full.token(),edit);check(editPlan.statusCode()==200,"empty string setting can be prepared");String editTicket=String.valueOf(object(DiscordBotManager.Json.parse(editPlan.body())).get("ticket"));
            var edited=call("/v1/execute",full.token(),json(Map.of("ticket",editTicket)));check(edited.statusCode()==200&&plugin.getConfig().getString("prefix").isEmpty(),"empty value uses real checked setter and persists");
            check(call("/v1/prepare",full.token(),edit).statusCode()==409,"stale setting revision rejected");
            String forbidden=json(SimplexAdminSuite.appMap("path","settings.update","values",SimplexAdminSuite.appMap("key","app-api.enabled","value","false","expected","irrelevant")));
            check(call("/v1/prepare",full.token(),forbidden).statusCode()==403,"API access settings remain local");
            api.security.revoke(full.key().id());check(call("/v1/menu",full.token(),null).statusCode()==401,"revocation immediately denies remote menu");
            api.stop();check(!api.active(),"listener stops without changing Suite data");
            System.out.println("PASS "+checks+" production HTTPS/menu integration checks with synthetic Bukkit services");
        }finally{if(api!=null)api.stop();serverField.set(null,old);try(var stream=Files.walk(dir)){for(Path p:stream.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static void communityTools(SimplexAdminSuite plugin, Path dir, AppApiSecurity.Issued read,
                                       AppApiSecurity.Issued manage, AppApiSecurity.Issued full) throws Exception {
        plugin.discordInvite = new DiscordInvite(plugin);
        plugin.getConfig().set("community.discord-invite-code", "originalInvite");
        check(call("/v1/data/community-tools", null, null).statusCode() == 401, "community read requires authentication");
        var overview = call("/v1/data/community-tools", read.token(), null);
        check(overview.statusCode() == 200 && overview.body().contains("originalInvite"), "read key may see community settings");
        var input = json(Map.of("path", CommunityTools.INVITE, "values",
            Map.of("expected", "originalInvite", "invite", "https://discord.gg/fixtureInvite")));
        check(call("/v1/view?path=community.invite", full.token(), null).statusCode() == 405, "GET cannot modify community settings");
        check(call("/v1/prepare", read.token(), input).statusCode() == 403, "read key cannot prepare community changes");
        check(call("/v1/prepare", manage.token(), input).statusCode() == 403, "invite edit requires full scope");
        var first = call("/v1/prepare", full.token(), input);
        var second = call("/v1/prepare", full.token(), input);
        check(first.statusCode() == 200 && first.body().contains("fixtureInvite") && plugin.discordInvite.code().equals("originalInvite"),
            "community preview leaves the data unchanged");
        var ticket = object(DiscordBotManager.Json.parse(first.body())).get("ticket");
        check(call("/v1/execute", full.token(), json(Map.of("ticket", ticket))).statusCode() == 200
            && plugin.discordInvite.code().equals("fixtureInvite"), "confirmed edit uses the existing invite setting");
        var stale = object(DiscordBotManager.Json.parse(second.body())).get("ticket");
        check(call("/v1/execute", full.token(), json(Map.of("ticket", stale))).statusCode() == 409, "concurrent community edit is rejected");
        check(call("/v1/execute", full.token(), json(Map.of("ticket", ticket))).statusCode() == 400, "one-time community ticket cannot be replayed");

        UUID player = UUID.randomUUID();
        Path economy = dir.resolve("community-fixture.sqlite");
        try (EconomyStore store = new EconomyStore(economy)) {
            store.migrate(player, 45);
            var original = new EconomyStore.Offer("sample", "Name", "Name", new byte[]{1, 2}, 5, 3, 6, 0, "textures/sample", 0, true, new byte[]{3, 4});
            store.put(original);
            store.purchaseItem(player, original.id(), original.revision(), "purchase1");
            check(!store.updateOfferDetails(original, "Old", "Old", 6, 3, true), "a purchase invalidates a stale stock snapshot");
            check(store.updateOfferDetails(store.offer(original.id()), "Neu", "New", 6, 2, false), "edit fresh offer metadata");
            store.note(new EconomyStore.Note("older", player, "fixture", "Alt", "Old", "DE", "EN", 2, true, 1, 1, 1));
            store.note(new EconomyStore.Note("latest", player, "fixture", "Neu", "New", "DE", "EN", 0, true, 2, 0, 0));
        }
        try (EconomyStore store = new EconomyStore(economy)) {
            var saved = store.offer("sample");
            check(saved.de().equals("Neu") && !saved.enabled() && saved.stock() == 2 && saved.limit() == 6, "shop fields survive reopening");
            check(Arrays.equals(saved.item(), new byte[]{1, 2}) && Arrays.equals(saved.currency(), new byte[]{3, 4}),
                "serialized item and payment survive remote editing");
            check(store.balance(player) == 45 && store.receipt("purchase1") != null, "balance and receipt survive remote editing");
            check(store.recentNotes(player, 1).get(0).id().equals("latest") && store.notes(player, false).size() == 2,
                "bounded recent history leaves older delivery records intact");
        }
        check(CommunityTools.pointsAfter(45, 10, "deposit") == 55 && CommunityTools.pointsAfter(45, 10, "withdraw") == 35
            && CommunityTools.pointsAfter(45, 0, "set") == 0, "preview computes all supported point actions");
    }

    private static void assistant(SimplexAdminSuite plugin,AppApiManager api,AppApiSecurity.Issued full,java.util.concurrent.atomic.AtomicLong worldTime)throws Exception{
        var context=new java.util.concurrent.atomic.AtomicReference<String>("");
        plugin.aiAdmin=new AiAdmin(plugin,(instructions,input,schema,tokens)->{
            if(schema.toString().contains("lookups"))return Map.of("lookups",List.of(Map.of("source","worlds","query","","from",0,"to",0),Map.of("source","chat","query","","from",0,"to",0)));
            if(!schema.toString().contains("actions"))return Map.of("summary","Nur vorgelegte Schritte.");
            context.set(input);
            return Map.of("answer","Fixture","summary","Setzt die Zeit","choices",List.of(),"actions",List.of(
                Map.of("kind","world","fields",List.of(Map.of("name","world","value","fixture-world"),Map.of("name","field","value","time"),Map.of("name","value","value","12000"))),
                Map.of("kind","world","fields",List.of(Map.of("name","world","value","fixture-world"),Map.of("name","field","value","time"),Map.of("name","value","value","18000"))),
                Map.of("kind","restart","fields",List.of(Map.of("name","seconds","value","600")))));
        },()->true,(audio,extension)->{
            if(audio.length!=16||!extension.equals("m4a"))throw new IllegalArgumentException("Unexpected audio fixture");
            return "Eine Audiofrage für Simplex";
        });
        long oldTime=worldTime.get();
        try{
            api.security.users.save("assistant-staff","assistant-fixture-password",Set.of("ai.assistant.use","data.worlds","action.world.update"),true);
            String staff=api.security.users.createSession("assistant-staff",System.currentTimeMillis(),3600_000L,Map.of());
            check(call("/v1/assistant/status",null,null).statusCode()==401,"assistant requires authentication");
            check(call("/v1/assistant/status",full.token(),null).statusCode()==403,"generic full key cannot approve");
            plugin.getConfig().set(AiAdmin.ROOT+"owner-api-key-id",full.key().id());
            var started=call("/v1/assistant/ask",staff,json(Map.of("question","Setze die Zeit um")));
            check(started.statusCode()==200,"authorized staff can submit assistant job");
            String id=String.valueOf(object(DiscordBotManager.Json.parse(started.body())).get("id"));
            String url="/v1/assistant/job?id="+id;Map<String,Object> result=Map.of();
            for(int i=0;i<40;i++){result=object(DiscordBotManager.Json.parse(call(url,staff,null).body()));if(!"running".equals(result.get("status")))break;Thread.sleep(25);}
            check("ready".equals(result.get("status")) && AiAdmin.objects(result.get("actions"),10).size()==2,"model cannot propose outside actor action permissions");
            check(worldTime.get()==oldTime&&context.get().contains("fixture-world")&&!context.get().contains("\"source\":\"chat\""),"planning reads only authorized context and does not mutate");
            var actions=AiAdmin.objects(result.get("actions"),6);
            String first=AiAdmin.text(actions.get(0),"id"),second=AiAdmin.text(actions.get(1),"id");
            String approval=json(Map.of("id",id,"confirmed",true,"revision",AiAdmin.text(result,"revision"),"actions",List.of(first)));
            check(call("/v1/assistant/approve",staff,approval).statusCode()==403,"staff cannot approve own plan");
            check(call("/v1/assistant/approve",full.token(),json(Map.of("id",id,"confirmed",false))).statusCode()==403,"owner must explicitly confirm");
            check(worldTime.get()==oldTime,"rejected approval leaves world untouched");
            var summary=call("/v1/assistant/summarize",staff,json(Map.of("id",id)));
            check(summary.statusCode()==200&&worldTime.get()==oldTime,"summarization cannot apply a plan");
            check(call("/v1/assistant/approve",full.token(),approval).statusCode()==200&&worldTime.get()==12000,"only selected owner-approved action applies");
            check(call("/v1/assistant/approve",full.token(),approval).statusCode()==409,"stale plan cannot be replayed");
            var remaining=object(DiscordBotManager.Json.parse(call(url,full.token(),null).body()));
            check(AiAdmin.objects(remaining.get("actions"),6).size()==1,"unchecked action remains pending");
            String remainder=json(Map.of("id",id,"confirmed",true,"revision",AiAdmin.text(remaining,"revision"),"actions",List.of(second)));
            check(call("/v1/assistant/approve",full.token(),remainder).statusCode()==200&&worldTime.get()==18000,"remaining action requires its own approval");
            String path="/v1/assistant/chats";
            check(call(path,null,null).statusCode()==401,"chat list requires authentication");
            var created=call(path,staff,json(Map.of("operation","create","title","Privat","days",7)));
            check(created.statusCode()==200,"staff can start an isolated private chat");
            String chat=AiAdmin.text(object(DiscordBotManager.Json.parse(created.body())),"id"), chatUrl=path+"?id="+chat;
            check(call(chatUrl,full.token(),null).statusCode()==404,"owner cannot read other staff conversations");
            String marker="Unverwechselbarer-Folgekontext";
            assistantChatAsk(staff,chat,marker);
            check(call(chatUrl,staff,null).body().contains(marker),"conversation persisted before answer becomes ready");
            assistantChatAsk(staff,chat,"Und morgen?");
            check(context.get().contains(marker),"follow-up reuses the same chat context");
            String secondChat=AiAdmin.text(object(DiscordBotManager.Json.parse(call(path,staff,json(Map.of("operation","create"))).body())),"id");
            String secondJob=assistantChatAsk(staff,secondChat,"Andere Frage");
            check(!context.get().contains(marker),"separate chat excludes history from the first");
            check(call(path,staff,json(Map.of("operation","delete","id",secondChat))).statusCode()==200,"private chat can be deleted");
            check(call("/v1/assistant/job?id="+secondJob,full.token(),null).statusCode()==404,"deleting a chat cancels open proposals");
            var store=new AiConversations(plugin.getDataFolder().toPath().resolve("assistant-chats"),plugin.getLogger());
            var actor=new AiAdmin.Actor("user-assistant-staff","assistant-staff",()->true,()->false,"ai.assistant.use"::equals,()->true,"user-assistant-staff-"+api.security.users.created("assistant-staff"));
            var hidden=store.open(actor,chat);
            check(!json(hidden).contains("Fixture")&&json(hidden).contains(marker),"reopened chat persists with answer rights rechecked");
            check(store.context(actor,chat,new HashSet<>()).isEmpty(),"revoked sources cannot leak via remembered context");
            Path persisted=plugin.getDataFolder().toPath().resolve("assistant-chats").resolve(AppApiSecurity.hash(actor.storageId())+"-"+chat+".properties");
            Properties stored=new Properties();try(var reader=Files.newBufferedReader(persisted)){stored.load(reader);}
            Map<String,Object> oldChat=new LinkedHashMap<>(object(DiscordBotManager.Json.parse(stored.getProperty("chat"))));
            oldChat.put("at",1L);stored.setProperty("chat",json(oldChat));AtomicState.save(persisted,stored,"expired fixture");
            store.cleanup();check(!Files.exists(persisted)&&call(chatUrl,staff,null).statusCode()==404,"auto-delete removes expired transcript file");
            byte[] audio=new byte[16];audio[4]='f';audio[5]='t';audio[6]='y';audio[7]='p';
            check(transcribe(null,"audio/mp4",audio).statusCode()==401,"anonymous voice upload rejected");
            check(transcribe(staff,"text/plain",audio).statusCode()==415,"unsupported recording rejected");
            check(transcribe(staff,"audio/mp4",new byte[16]).statusCode()==400,"corrupt recording rejected");
            var transcript=transcribe(staff,"audio/mp4",audio);
            check(transcript.statusCode()==200&&transcript.body().contains("Eine Audiofrage"),"authenticated voice input returns editable transcript through the provider boundary");
            String orphan=AiAdmin.text(object(DiscordBotManager.Json.parse(call(path,staff,json(Map.of("operation","create"))).body())),"id");
            api.security.users.delete("assistant-staff");
            api.security.users.save("assistant-staff","assistant-fixture-password",Set.of("ai.assistant.use"),true);
            String newStaff=api.security.users.createSession("assistant-staff",System.currentTimeMillis(),3600_000L,Map.of());
            check(call(path+"?id="+orphan,newStaff,null).statusCode()==404,"a recreated username cannot inherit the old account's chat");
            var audit=Map.<String,Object>of("time",500L,"action","Vanish aktiviert","adminName","Fixture");
            check(AiAdmin.select(List.of(audit),"Vanish",400,600,5,"time","action","adminName").size()==1,"admin log time and names resolve correctly");
            check(AiAdmin.redact("connect 192.168.1.1 with sk-proj-example-secret").equals("connect [IP entfernt] with [Schlüssel entfernt]"),"IP and key redaction");
            Path chatFile=plugin.getDataFolder().toPath().resolve("assistant-chat-fixture.properties");
            AppChat archive=new AppChat();archive.attach(chatFile);
            for(int i=0;i<70;i++)archive.record("","Test","Message "+i,"test");
            check(AiAdmin.objects(AiAdmin.object(archive.read(0)).get("items"),100).size()==50 && archive.historySnapshot().size()==70,"archive grows without changing live-chat window");
            archive.stop();archive=new AppChat();archive.attach(chatFile);
            check(archive.historySnapshot().size()==70,"chat archive survives plugin restart");
            archive.clear(null,"test");archive.stop();
            archive=new AppChat();archive.attach(chatFile);
            check(archive.historySnapshot().isEmpty(),"clear removes assistant archive as well");
            archive.stop();
            PacketTrace trace=new PacketTrace();trace.packet(true,"ServerboundKeepAlivePacket",1000);trace.packet(false,"ClientboundKeepAlivePacket",1500);trace.failure("DecoderException");
            var meta=trace.snapshot(2000);
            check(AiAdmin.number(meta.get("keepaliveInAgeMs"))==1000&&"DecoderException".equals(meta.get("exception"))&&AiAdmin.objects(meta.get("recent"),20).size()==2,"packet metadata retains types and keepalive ages");
        }finally{worldTime.set(oldTime);plugin.aiAdmin.stop();plugin.aiAdmin=null;plugin.getConfig().set(AiAdmin.ROOT+"owner-api-key-id",null);}
    }


    private static String assistantChatAsk(String token,String chat,String question)throws Exception{
        var response=call("/v1/assistant/ask",token,json(Map.of("question",question,"chat",chat)));
        check(response.statusCode()==200,"threaded question accepted");
        String job=AiAdmin.text(object(DiscordBotManager.Json.parse(response.body())),"id");
        for(int attempt=0;attempt<40;attempt++){
            var row=object(DiscordBotManager.Json.parse(call("/v1/assistant/job?id="+job,token,null).body()));
            if("ready".equals(row.get("status")))return job;
            if("failed".equals(row.get("status")))break;
            Thread.sleep(25);
        }
        throw new AssertionError("Threaded job did not complete.");
    }
    private static HttpResponse<String> transcribe(String token,String type,byte[] audio)throws Exception{
        var builder=HttpRequest.newBuilder(base.resolve("/v1/assistant/transcribe")).timeout(java.time.Duration.ofSeconds(10))
            .header("Content-Type",type).POST(HttpRequest.BodyPublishers.ofByteArray(audio));
        if(token!=null)builder.header("Authorization","Bearer "+token);
        return client.send(builder.build(),HttpResponse.BodyHandlers.ofString());
    }
}
