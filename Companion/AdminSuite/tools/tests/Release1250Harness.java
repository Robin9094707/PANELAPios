package eu.simplexsmp.adminsuite;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

final class Release1250Harness {
    public static void main(String[] args) throws Exception {
        Path file = Files.createTempDirectory("suite-1250").resolve("users.properties");
        AppUsers users = new AppUsers(file);
        users.createOwner("robin", "a-strong-fixture-password");
        users.save("admina", "fixture-password-a", Set.of("data.staff-chat", "data.bans", "data.players"), true);
        users.save("adminb", "fixture-password-b", Set.of("data.profile", "data.bans"), true);
        String session = users.login("adminb", "fixture-password-b", System.currentTimeMillis());
        var policy = new AppUsers.AdminPolicy("admina", Set.of("data.staff-chat", "data.bans"), true, true, true);
        users.setAdminPolicy("adminb", policy);
        check(users.adminPolicy("adminb").equals(policy), "stored policy");
        rejects(() -> users.setAdminPolicy("admina", new AppUsers.AdminPolicy("adminb", Set.of(), true, false, false)));
        rejects(() -> users.setAdminPolicy("robin", policy));
        rejects(() -> users.setAdminPolicy("adminb", new AppUsers.AdminPolicy("admina", Set.of("data.inventory"), true, false, false)));
        rejects(() -> users.setDelegatedRights("admina", "adminb", Set.of("data.players")));
        rejects(() -> users.setDelegatedRights("adminb", "admina", Set.of("data.bans")));
        users.setDelegatedRights("admina", "adminb", Set.of("data.staff-chat"));
        check(users.permissions("adminb").equals(Set.of("data.profile", "data.staff-chat")), "preserved rights outside delegation");
        check(users.authenticate(session) == null, "changed rights revoke sessions");
        users.save("admina", "", Set.of("data.players"), true);
        check(users.editableDelegatedRights("admina", "adminb").isEmpty(), "lost parent rights immediately limit delegation");
        users.setPausedUntil("adminb", System.currentTimeMillis() + 180_000);
        check(users.pausedUntil("adminb") > 0, "paused");
        users.setPausedUntil("adminb", 0);
        check(users.pausedUntil("adminb") == 0, "manually resumed");
        users.setPausedUntil("adminb", System.currentTimeMillis() - 1);
        check(users.pausedUntil("adminb") == 0, "elapsed pause expires automatically");
        rejects(() -> users.setPausedUntil("robin", Long.MAX_VALUE));
        UUID minecraft = UUID.randomUUID();
        users.setMinecraft("adminb", minecraft);
        rejects(() -> users.setMinecraft("admina", minecraft));
        users.rename("admina", "adminnew");
        check(users.adminPolicy("adminb").manager().equals("adminnew"), "renaming updates managed accounts");
        AppUsers reloaded = new AppUsers(file);
        check(reloaded.minecraft("adminb").equals(minecraft), "Minecraft link persisted");
        check(reloaded.userForMinecraft(minecraft).equals("adminb"), "one-to-one reverse lookup");
        check(reloaded.adminPolicy("adminb").requireDiscord(), "Discord requirement persisted");
        reloaded.delete("adminnew");
        check(reloaded.adminPolicy("adminb").manager().isEmpty(), "deleting supervisor removes assignment");
        reloaded.setMinecraft("adminb", null);
        check(reloaded.userForMinecraft(minecraft).isEmpty(), "link can be removed");
        check(!AdminDelegation.delegable("action.accounts.update") && !AdminDelegation.delegable("action.suite.command")
            && AdminDelegation.delegable("action.player.punish"), "administrative bypasses are excluded from delegation");
        check(SimplexAdminSuite.DurationValue.parse("3m").toMillis() == 180_000, "three minutes stays exactly 180 seconds");
        check(SimplexAdminSuite.DurationValue.parse("5m").toMillis() == 300_000, "five minutes stays exactly 300 seconds");
        System.out.println("PASS Admin delegation persistence, permission bounds, account linking and exact time-ban duration");
    }
    private static void check(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
    }
    private interface Operation { void run() throws Exception; }
    private static void rejects(Operation operation) throws Exception {
        try {
            operation.run();
        } catch (IllegalArgumentException | AppApiManager.ApiError expected) { return; }
        throw new AssertionError("Operation was accepted");
    }
}
