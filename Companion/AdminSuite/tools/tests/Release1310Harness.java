package eu.simplexsmp.adminsuite;

import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** 10.31.0: SimplexHomes im Account-Transfer – kopieren/verschieben, behalten/ersetzen, Einzelauswahl, Journal. */
final class Release1310Harness {
    static final UUID OLD = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID NEW = UUID.fromString("22222222-2222-2222-2222-222222222222");

    public static void main(String[] args) throws Exception {
        options();
        mergeCopy();
        replaceMove();
        selection();
        names();
        journal();
        resources();
        System.out.println("PASS 10.31.0 home transfer: copy/move, merge/replace, single homes, journal rollback, compatible options");
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static byte[] homes(String owner, String[][] rows, String... favorites) {
        var yaml = new YamlConfiguration();
        List<String> order = new ArrayList<>();
        for (String[] row : rows) {
            String base = "homes." + row[0] + ".";
            yaml.set(base + "world", row[1]);
            yaml.set(base + "x", Double.parseDouble(row[2]));
            yaml.set(base + "y", 64.0);
            yaml.set(base + "z", -5.5);
            yaml.set(base + "yaw", 90.0);
            yaml.set(base + "pitch", 0.0);
            yaml.set(base + "created-at", 1000L);
            yaml.set(base + "owner-uuid", owner);
            order.add(row[0]);
        }
        yaml.set("meta.order", order);
        yaml.set("meta.favorites", List.of(favorites));
        return yaml.saveToString().getBytes(StandardCharsets.UTF_8);
    }

    static HomeTransfer.Request request(String mode, String target, String... names) { return new HomeTransfer.Request(mode, target, List.of(names)); }

    static void options() {
        var legacy = AccountTransfer.Options.from(new HashMap<>(Map.of("points", true, "homes", true)));
        check(legacy.playerData() && legacy.points() && legacy.homes(), "older clients keep the classic swap");
        check(!legacy.simplexHomes().active(), "older clients never transfer SimplexHomes");
        var homesOnly = AccountTransfer.Options.from(new HashMap<>(Map.of("playerData", false, "points", true, "luckPerms", true,
            "homeMode", "move", "homeTarget", "replace", "homeNames", List.of("base", "farm", "base"))));
        check(!homesOnly.playerData() && !homesOnly.points() && !homesOnly.luckPerms(), "homes only never touches player data integrations");
        check(homesOnly.simplexHomes().mode().equals("move") && homesOnly.simplexHomes().target().equals("replace"), "mode and target parsed");
        check(homesOnly.simplexHomes().names().equals(List.of("base", "farm")), "names deduplicated");
        var json = homesOnly.json();
        var again = AccountTransfer.Options.from(json);
        check(again.equals(homesOnly), "options survive the confirmation ticket round trip");
        var odd = new HomeTransfer.Request("delete-all", "nonsense", null);
        check(odd.mode().equals("off") && odd.target().equals("merge") && odd.names().isEmpty(), "unknown values fall back safely");
    }

    static void mergeCopy() {
        byte[] source = homes(OLD.toString(), new String[][]{{"base", "world", "10"}, {"Farm", "world_nether", "20"}, {"mine", "world", "30"}}, "Farm");
        byte[] target = homes(NEW.toString(), new String[][]{{"farm", "world", "1"}, {"spawn", "world", "2"}}, "spawn");
        var plan = HomeTransfer.plan(source, target, NEW, "NeuerName", OLD, request("copy", "merge"));
        check(plan.sourceAfter() == source, "copy leaves the old homes untouched");
        var result = HomeTransfer.yaml(plan.targetAfter());
        check(HomeTransfer.names(result).equals(List.of("farm", "spawn", "base", "Farm_2", "mine")), "merge keeps own homes first and renames clashes: " + HomeTransfer.names(result));
        check(plan.renamed() == 1 && plan.transferred() == 3 && plan.resultCount() == 5 && plan.removed() == 0, "merge counts");
        check(result.getString("homes.Farm_2.world").equals("world_nether") && result.getDouble("homes.Farm_2.x") == 20, "home data copied");
        check(result.getString("homes.base.owner-uuid").equals(NEW.toString()) && result.getString("homes.base.owner-name").equals("NeuerName"), "owner rewritten");
        check(result.getString("homes.base.transferred-from").equals(OLD.toString()) && result.getLong("homes.base.created-at") == 1000L, "origin kept");
        check(result.getDouble("homes.farm.x") == 1, "own home with the same name stays unchanged");
        check(new HashSet<>(result.getStringList("meta.favorites")).equals(Set.of("spawn", "Farm_2")), "favorites merged");
        check(plan.target().size() == 2 && Boolean.TRUE.equals(plan.target().get(0).get("kept")), "preview lists existing homes as kept");
        var farm = plan.source().stream().filter(row -> row.get("name").equals("Farm")).findFirst().orElseThrow();
        check(farm.get("result").equals("Farm_2") && Boolean.TRUE.equals(farm.get("renamed")), "preview shows the new name");
    }

    static void replaceMove() {
        byte[] source = homes(OLD.toString(), new String[][]{{"base", "world", "10"}, {"mine", "world", "30"}}, "mine");
        byte[] target = homes(NEW.toString(), new String[][]{{"base", "world", "1"}, {"spawn", "world", "2"}});
        var plan = HomeTransfer.plan(source, target, NEW, "Neu", OLD, request("move", "replace"));
        var result = HomeTransfer.yaml(plan.targetAfter());
        check(HomeTransfer.names(result).equals(List.of("base", "mine")) && result.getDouble("homes.base.x") == 10, "replace keeps only transferred homes");
        check(plan.removed() == 2 && plan.renamed() == 0, "replace counts removed homes");
        check(Boolean.FALSE.equals(plan.target().get(0).get("kept")), "preview marks replaced homes");
        var old = HomeTransfer.yaml(plan.sourceAfter());
        check(HomeTransfer.names(old).isEmpty() && old.getStringList("meta.favorites").isEmpty(), "move empties the old account");
        check(old.isConfigurationSection("homes"), "old file stays a valid SimplexHomes file");
        var fresh = HomeTransfer.plan(source, null, NEW, "Neu", OLD, request("copy", "merge"));
        check(HomeTransfer.names(HomeTransfer.yaml(fresh.targetAfter())).equals(List.of("base", "mine")) && fresh.target().isEmpty(), "target without any file");
    }

    static void selection() {
        byte[] source = homes(OLD.toString(), new String[][]{{"base", "world", "10"}, {"farm", "world", "20"}, {"mine", "world", "30"}});
        var plan = HomeTransfer.plan(source, null, NEW, "Neu", OLD, request("move", "merge", "FARM"));
        check(HomeTransfer.names(HomeTransfer.yaml(plan.targetAfter())).equals(List.of("farm")), "single home chosen case-insensitively");
        check(HomeTransfer.names(HomeTransfer.yaml(plan.sourceAfter())).equals(List.of("base", "mine")), "unselected homes stay on the old account");
        check(plan.source().stream().filter(row -> Boolean.TRUE.equals(row.get("selected"))).count() == 1, "preview marks the selection");
        expectFailure(() -> HomeTransfer.plan(source, null, NEW, "Neu", OLD, request("copy", "merge", "gone")), "vanished home rejected");
        expectFailure(() -> HomeTransfer.plan(null, null, NEW, "Neu", OLD, request("copy", "merge")), "no homes rejected");
        expectFailure(() -> HomeTransfer.plan(source, null, NEW, "Neu", OLD, request("off", "merge")), "off is no transfer");
        expectFailure(() -> HomeTransfer.plan("homes: [".getBytes(StandardCharsets.UTF_8), null, NEW, "Neu", OLD, request("copy", "merge")), "broken yaml rejected");
    }

    static void names() {
        check(HomeTransfer.free("base", List.of("BASE", "base_2")).equals("base_3"), "case-insensitive numbering");
        String long32 = "a".repeat(32);
        String renamed = HomeTransfer.free(long32, List.of(long32));
        check(renamed.length() == 32 && renamed.endsWith("_2"), "renamed homes stay valid SimplexHomes names");
        check(HomeTransfer.free("Mein Haus!", List.of()).equals("Mein_Haus_"), "invalid characters replaced");
    }

    static void expectFailure(Runnable action, String what) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError(what);
    }

    static void journal() throws Exception {
        Path root = Files.createTempDirectory("home-transfer").toRealPath();
        Path oldFile = root.resolve("plugins/SimplexHomes/player-homes/Alt_" + OLD + "/homes.yml");
        Path newDir = root.resolve("plugins/SimplexHomes/player-homes/Neu_" + NEW);
        Files.createDirectories(oldFile.getParent());
        Files.createDirectories(newDir);
        byte[] source = homes(OLD.toString(), new String[][]{{"base", "world", "10"}});
        Files.write(oldFile, source);
        var plan = HomeTransfer.plan(source, null, NEW, "Neu", OLD, request("move", "merge"));
        var files = new AccountTransferFiles(root, root.resolve("plugins/SimplexAdminSuite/account-transfers"));
        var journal = new AccountTransferFiles.Plan(List.of(
            new AccountTransferFiles.Change(newDir.resolve("homes.yml"), null, plan.targetAfter()),
            new AccountTransferFiles.Change(oldFile, source, plan.sourceAfter())), List.of(), "rev");
        var accounts = new AccountTransferFiles.Account[]{new AccountTransferFiles.Account(OLD, "Alt"), new AccountTransferFiles.Account(NEW, "Neu")};
        Path backup = files.backup(UUID.randomUUID(), accounts[0], accounts[1], journal);
        files.commit(backup, journal);
        check(Arrays.equals(Files.readAllBytes(newDir.resolve("homes.yml")), plan.targetAfter()), "target written");
        check(HomeTransfer.names(HomeTransfer.yaml(Files.readAllBytes(oldFile))).isEmpty(), "source emptied");
        Files.delete(backup.resolve("files.completed"));
        files.restore(backup);
        check(!Files.exists(newDir.resolve("homes.yml")), "rollback removes the new target file");
        check(Arrays.equals(Files.readAllBytes(oldFile), source), "rollback restores the old homes");
        Files.write(oldFile, "changed".getBytes(StandardCharsets.UTF_8));
        Path second = files.backup(UUID.randomUUID(), accounts[0], accounts[1], journal);
        try { files.commit(second, journal); throw new AssertionError("stale homes file must be refused"); }
        catch (java.io.IOException expected) { check(!Files.exists(newDir.resolve("homes.yml")), "nothing written when stale"); }
    }

    static void resources() throws Exception {
        Path root = Path.of(".").toAbsolutePath().normalize();
        String web = Files.readString(root.resolve("src/main/resources/web/account-transfer.js"));
        check(web.contains("homeMode") && web.contains("homeTarget") && web.contains("homeNames") && web.contains("Komplett ersetzen"), "web page offers the home transfer");
        String source = Files.readString(root.resolve("src/main/java/eu/simplexsmp/adminsuite/AccountTransfer.java"));
        check(source.contains("transferLock()") && source.contains("journal(actual)"), "homes commit under the SimplexHomes lock with the file journal");
        String changelog = Files.readString(root.resolve("src/main/resources/changelog.json"));
        check(changelog.contains("10.31.0"), "web changelog lists 10.31.0");
    }
}
