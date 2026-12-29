package eu.simplexsmp.adminsuite;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** 11.0.0: update rules, restart bar, admin linking, setup codes, packs, staff chat reactions, bot settings, trimmer. */
final class Release1370Harness {
    static void fails(java.util.concurrent.Callable<?> run, String what) { try { run.call(); } catch (Exception expected) { return; } throw new AssertionError("Hätte abgelehnt werden müssen: " + what); }
    static Path zip(Path dir, String name, String... files) throws IOException {
        Path out = dir.resolve(name);
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(out))) { for (int i = 0; i < files.length; i += 2) { z.putNextEntry(new ZipEntry(files[i])); z.write(files[i + 1].getBytes(StandardCharsets.UTF_8)); z.closeEntry(); } }
        return out;
    }
    public static void main(String[] args) throws Exception {
        // Versions
        assert UpdateLogic.compare("5.10.0", "5.9.9") > 0 && UpdateLogic.compare("v2.0", "2.0.0") == 0;
        assert UpdateLogic.compare("2.0.0", "2.0.0-beta.3") > 0 && UpdateLogic.compare("2.0-rc2", "2.0-rc1") > 0;
        assert UpdateLogic.compare("7.4.1+mc26.3", "7.4.1") == 0 && UpdateLogic.compare("mc26.3-2.2", "2.1") > 0;
        assert UpdateLogic.step("1.9", "2.0") == UpdateLogic.Step.MAJOR && UpdateLogic.step("1.9.1", "1.9.2") == UpdateLogic.Step.PATCH && UpdateLogic.step("2", "1") == UpdateLogic.Step.NONE;
        assert UpdateLogic.importance(UpdateLogic.Step.PATCH, "Fixes a dupe exploit", true).equals("critical");
        assert UpdateLogic.importance(UpdateLogic.Step.PATCH, "", false).equals("important") && UpdateLogic.importance(UpdateLogic.Step.MAJOR, "Neu", true).equals("major");
        assert Boolean.TRUE.equals(UpdateLogic.supports(List.of("26.1-26.4"), "26.3")) && Boolean.TRUE.equals(UpdateLogic.supports(List.of("26.x"), "26.4"));
        assert Boolean.FALSE.equals(UpdateLogic.supports(List.of("26.2"), "26.3")) && UpdateLogic.supports(List.of(), "26.3") == null;
        assert UpdateLogic.sameName("ViaVersion", "Via Version") && !UpdateLogic.sameName("Vault", "VaultUnlocked") && !UpdateLogic.sameName("AB", "ab");
        // Sources: only the known hosts over HTTPS are ever downloaded from.
        assert "modrinth".equals(PluginSources.parseLink("https://modrinth.com/plugin/viaversion")[0]) && "github".equals(PluginSources.parseLink("https://github.com/owner/repo/releases")[0]);
        for (String bad : List.of("http://modrinth.com/a", "https://modrinth.com.evil.example/a", "https://user@modrinth.com/a", "https://modrinth.com:8443/a")) assert !PluginSources.allowedHost(java.net.URI.create(bad)) : bad;
        // LuckPerms: copy, rename, tracks and the reason behind a permission.
        assert LuckPermsAdmin.command(Map.of("operation", "group-clone", "group", "mod", "value", "SeniorMod")).equals("lp group mod clone seniormod");
        assert LuckPermsAdmin.command(Map.of("operation", "track-insert", "track", "team", "group", "mod", "value", "2")).equals("lp track team insert mod 2");
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("operation", "group-rename", "group", "default", "value", "x"), Map.of("operation", "group-clone", "group", "mod", "value", "a b"), Map.of("operation", "track-append", "track", "team;stop", "group", "mod"))) fails(() -> LuckPermsAdmin.command(bad), String.valueOf(bad));
        assert LuckPermsAdmin.specificity("essentials.fly", "Essentials.Fly") > LuckPermsAdmin.specificity("essentials.*", "essentials.fly") && LuckPermsAdmin.specificity("essentials.*", "essentials.fly") > LuckPermsAdmin.specificity("*", "essentials.fly");
        assert LuckPermsAdmin.specificity("essentials.*", "essentialsx.fly") == 0 && LuckPermsAdmin.specificity("essentials.fl", "essentials.fly") == 0;
        // Restart notice
        assert RestartBar.time(300).equals("5:00") && RestartBar.time(3661).equals("1:01:01") && RestartBar.span(true, 60).equals("einer Minute") && RestartBar.span(false, 120).equals("2 minutes");
        assert RestartBar.title(true, 30, "Update").contains("Serverneustart") && RestartBar.title(false, 30, "").contains("restart") && RestartBar.progress(300, 1800) == 1 && RestartBar.progress(0, 60) == 0;
        assert RestartBar.pick(true, "Hallo", "Hello").equals("Hallo") && RestartBar.pick(false, "Hallo", "Hello").equals("Hello");
        // Admin linking
        assert AdminTeam.missing(AdminTeam.Mode.FULL, true, false, false, true).equals(List.of("Discord", "Panel"));
        assert AdminTeam.missing(AdminTeam.Mode.FULL, true, false, true, false).isEmpty() : "Ohne Bot darf Discord niemanden aussperren";
        assert AdminTeam.missing(AdminTeam.Mode.INGAME, true, true, false, true).isEmpty() && AdminTeam.missing(AdminTeam.Mode.FREE, false, false, false, true).isEmpty();
        Path dir = Files.createTempDirectory("suite-1100-");
        // Setup link from the console works for the main admin and exactly once.
        Path file = dir.resolve("users.properties"); Files.writeString(file, "u.chief.hash=existing\nu.chief.permissions=*\nu.chief.owner=true\nu.chief.totp=JBSWY3DPEHPK3PXP\n");
        AppUsers users = new AppUsers(file); long now = System.currentTimeMillis();
        fails(() -> users.setupCode("chief", 30, now), "Setup-Link trotz Zwei-Faktor-Schutz ohne Konsole");
        String code = users.setupCode("chief", 30, now, true);
        assert users.redeem(code, now + 1000, new LinkedHashMap<>())[0].equals("chief");
        fails(() -> { String[] again = users.redeem(code, now + 2000, new LinkedHashMap<>()); if (again == null) throw new IllegalStateException(); return again; }, "Zweites Einlösen");
        // Packs
        Path java = zip(dir, "java.zip", "pack.mcmeta", "{\"pack\":{\"pack_format\":80,\"description\":\"Test\"}}", "assets/minecraft/lang/de_de.json", "{\"a\":\"b\"}");
        assert PackFiles.inspect(java).type().equals("java");
        Path next = dir.resolve("next.zip"); PackFiles.replaceText(java, next, "assets/minecraft/lang/de_de.json", "{\"a\":\"c\"}");
        assert PackFiles.readText(next, "assets/minecraft/lang/de_de.json").contains("c") && PackFiles.inspect(next).entries() == 2;
        fails(() -> { PackFiles.replaceText(java, dir.resolve("x.zip"), "pack.mcmeta", "{kaputt"); return 1; }, "Ungültiges JSON");
        fails(() -> PackFiles.inspect(zip(dir, "slip.zip", "pack.mcmeta", "{\"pack\":{\"pack_format\":80}}", "../evil.txt", "x")), "Pfad außerhalb");
        fails(() -> PackFiles.inspect(zip(dir, "none.zip", "a.txt", "x")), "Kein Paket");
        Path bedrock = zip(dir, "b.mcpack", "manifest.json", "{\"format_version\":2,\"header\":{\"name\":\"B\",\"uuid\":\"5bd0e6a4-8f2a-4b0e-9f4a-0f6f0e0a1b2c\",\"version\":[1,0,4]},\"modules\":[{\"type\":\"resources\"}]}");
        assert PackFiles.inspect(bedrock).type().equals("bedrock") && PackFiles.inspect(bedrock).version().equals("1.0.4") && PackFiles.bumped(bedrock).replace(" ", "").contains("[1,0,5]") : PackFiles.bumped(bedrock);
        // Staff chat reactions, bot settings, trimmer
        assert StaffChat.emoji("👍") && StaffChat.emoji("❤️") && !StaffChat.emoji("abc") && !StaffChat.emoji("") && !StaffChat.emoji("👍 @everyone");
        var number = new DiscordBotAdmin.Field("g", "k", "t", "", "number", 5, 1, 10);
        assert DiscordBotAdmin.check(number, 7.0).equals(7); fails(() -> DiscordBotAdmin.check(number, 11), "Zahl außerhalb");
        fails(() -> DiscordBotAdmin.check(new DiscordBotAdmin.Field("g", "k", "t", "", "channel", "", 0, 0), "abc"), "Kanal");
        assert WorldTrimManager.family("26.3").equals("26.3") && WorldTrimManager.family("26.3.1").equals("26.3") && !WorldTrimManager.family("26.4").equals("26.3");
        System.out.println("11.0.0: updates, restart bar, admin linking, setup link, packs, staff chat, bot settings and trimmer passed");
    }
}
