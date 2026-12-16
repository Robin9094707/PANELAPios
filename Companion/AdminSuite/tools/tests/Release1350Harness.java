package eu.simplexsmp.adminsuite;

import java.util.*;

/** 10.35.0: client fingerprint, integrity probes, Vanilla-Pflicht inputs, IP limit 10, NBT backups. */
final class Release1350Harness {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static ClientFingerprint.Report run(String brand, List<String> channels, Map<String, String> probes, long millis, boolean reliable) {
        return ClientFingerprint.analyze(new ClientFingerprint.Input(brand, channels, probes, Set.of("meteor-client", "freecam"), millis, false, reliable), List.of());
    }
    static ClientFingerprint.Report run(String brand, List<String> channels, Map<String, String> probes) { return run(brand, channels, probes, 60_000, true); }

    public static void main(String[] args) {
        check(ClientProbeManager.DEFAULT_JOIN.equals(java.util.List.of("meteor-client", "liquidbounce", "wurst", "freecam", "xray-fabric", "chestesp")), "10.35.1 default join probes match shipped config");
        var clean = Map.of("meteor-client", "NOT_DETECTED", "freecam", "NOT_DETECTED", ClientFingerprint.CANARY, "NOT_DETECTED", ClientFingerprint.VANILLA_CONTROL, "NOT_DETECTED");
        // Plain vanilla client with answered probes is verified vanilla.
        var vanilla = run("vanilla", List.of(), clean);
        check(vanilla.verdict() == ClientFingerprint.Verdict.VANILLA && vanilla.verified() && vanilla.vanillaCompatible(), "vanilla verified");
        check(run("vanilla", List.of(), Map.of()).verdict() == ClientFingerprint.Verdict.LIKELY_VANILLA, "vanilla without probes is only likely");
        // Brand alone: Fabric = modded, Meteor in brand = cheat.
        check(run("fabric", List.of(), clean).verdict() == ClientFingerprint.Verdict.MODDED, "fabric modded");
        check(run("Meteor Client", List.of(), clean).verdict() == ClientFingerprint.Verdict.CHEAT, "meteor brand cheat");
        check(run("lunarclient:1.2", List.of(), clean).mods().contains("Lunar Client"), "lunar named");
        // Spoofed brand: says vanilla but registers voice chat later.
        var spoof = run("vanilla", List.of("voicechat:request_secret", "voicechat:secret"), clean);
        check(spoof.verdict() == ClientFingerprint.Verdict.TAMPERED, "vanilla + channels = tampered");
        check(spoof.mods().contains("Simple Voice Chat"), "voice chat named");
        check(spoof.signals().stream().anyMatch(s -> s.id().equals("brand-spoof")), "spoof signal");
        // Allowed channels are ignored for Vanilla-Pflicht.
        var allowed = ClientFingerprint.analyze(new ClientFingerprint.Input("vanilla", List.of("voicechat:secret"), clean, Set.of(), 60_000, false, true), List.of("voicechat:*"));
        check(allowed.verdict() == ClientFingerprint.Verdict.VANILLA, "allowed channel ignored");
        // Cheat channels.
        check(run("fabric", List.of("baritone:main"), clean).verdict() == ClientFingerprint.Verdict.CHEAT, "baritone channel cheat");
        // Meteor's own anti-probe mixin echoes the raw key -> DETECTED by the existing METEOR mode.
        var meteor = new HashMap<>(clean); meteor.put("meteor-client", "DETECTED");
        check(run("vanilla", List.of(), meteor).verdict() == ClientFingerprint.Verdict.CHEAT, "meteor probe cheat");
        // Utility mod (not in cheat set) only counts as modded.
        var litematica = new HashMap<>(clean); litematica.put("litematica", "DETECTED");
        check(run("vanilla", List.of(), litematica).verdict() == ClientFingerprint.Verdict.MODDED, "utility probe modded");
        // Key-resolution blockers (OpSec etc.) fail the canary.
        var blocker = new HashMap<>(clean); blocker.put(ClientFingerprint.CANARY, "PROTECTED");
        check(run("vanilla", List.of(), blocker).verdict() == ClientFingerprint.Verdict.TAMPERED, "canary raw key = tampered");
        var forged = new HashMap<>(clean); forged.put(ClientFingerprint.VANILLA_CONTROL, "DETECTED");
        check(run("vanilla", List.of(), forged).verdict() == ClientFingerprint.Verdict.TAMPERED, "vanilla key untranslated = tampered");
        // ...unless the server-wide baseline says the integrity probes are unreliable.
        check(run("vanilla", List.of(), blocker, 60_000, false).verdict() == ClientFingerprint.Verdict.VANILLA, "unreliable integrity ignored");
        check(ClientFingerprint.reliable(4, 4), "too few samples stays reliable");
        check(!ClientFingerprint.reliable(20, 15), "most vanilla fail -> unreliable");
        check(ClientFingerprint.reliable(100, 3), "few failures stay reliable");
        // Missing brand: grace period first, then tampering.
        check(run("", List.of(), Map.of(), 2_000, true).verdict() == ClientFingerprint.Verdict.UNVERIFIED, "brand grace");
        check(run("", List.of(), Map.of(), 20_000, true).verdict() == ClientFingerprint.Verdict.TAMPERED, "missing brand tampered");
        // Timeouts never prove anything.
        var timeout = Map.of("meteor-client", "TIMEOUT", "freecam", "TIMEOUT");
        var t = run("vanilla", List.of(), timeout);
        check(t.verdict() == ClientFingerprint.Verdict.LIKELY_VANILLA && !t.verified(), "timeout = not verified");
        // Bedrock is never judged.
        check(ClientFingerprint.analyze(new ClientFingerprint.Input("Geyser", List.of("x:y"), Map.of(), Set.of(), 60_000, true, true), List.of()).verdict() == ClientFingerprint.Verdict.NOT_APPLICABLE, "bedrock n/a");
        // Cheat word matching is token based.
        check(ClientFingerprint.cheatWord("meteor-client") && ClientFingerprint.cheatWord("wurst") && !ClientFingerprint.cheatWord("enterprise") && !ClientFingerprint.cheatWord("lambdynlights"), "cheat tokens");
        check(ClientFingerprint.ignoredChannel("voicechat:secret", List.of("voicechat:*")) && !ClientFingerprint.ignoredChannel("voicechat:secret", List.of("voice:*")), "allow-list");

        // Integrity probe evaluation in the sign-probe engine.
        var canary = new ClientProbeManager.Definition(ClientFingerprint.CANARY, "c", "sas.check.abc", "TRANSLATE", "sas:abc");
        check(ClientProbeManager.evaluate(canary, "sas:abc", true) == ClientProbeManager.Result.NOT_DETECTED, "canary fallback ok");
        check(ClientProbeManager.evaluate(canary, "sas.check.abc", true) == ClientProbeManager.Result.PROTECTED, "canary raw");
        check(ClientProbeManager.evaluate(canary, "Something", true) == ClientProbeManager.Result.DETECTED, "canary forged");
        var control = new ClientProbeManager.Definition(ClientFingerprint.VANILLA_CONTROL, "v", "key.jump", "TRANSLATE", "sas:vabc");
        check(ClientProbeManager.evaluate(control, "Springen", true) == ClientProbeManager.Result.NOT_DETECTED, "vanilla key translated");
        check(ClientProbeManager.evaluate(control, "sas:vabc", true) == ClientProbeManager.Result.DETECTED, "vanilla key fallback = blocked");
        check(ClientProbeManager.evaluate(control, "key.jump", true) == ClientProbeManager.Result.DETECTED, "vanilla key raw = blocked");
        // Existing Meteor fallback logic unchanged.
        var meteorDef = new ClientProbeManager.Definition("meteor-client", "Meteor", "key.meteor-client.open-gui", "METEOR", "sas:meteor-client");
        check(ClientProbeManager.evaluate(meteorDef, "key.meteor-client.open-gui", true) == ClientProbeManager.Result.DETECTED, "meteor raw key");
        check(ClientProbeManager.evaluate(meteorDef, "sas:meteor-client", true) == ClientProbeManager.Result.NOT_DETECTED, "meteor fallback");

        // IP limit: untouched old default 5 becomes 10, admin choices stay.
        check(JoinShield.DEFAULT_MAX_PER_IP == 10, "default 10");
        check(JoinShield.migratedLimit(5, false) == 10 && JoinShield.migratedLimit(null, false) == 10, "old default migrated");
        check(JoinShield.migratedLimit(3, false) == 3 && JoinShield.migratedLimit(5, true) == 5, "explicit values stay");

        // NBT backups: only our own backup names are listed/restorable.
        String file = "069a79f4-44e9-4726-a5be-fca90e38aaf5.dat";
        check(PlayerNbtAccess.backupName(file, file + ".panel-1797378946739-7494ddbe-3de8-4538-bc5a-04fea9160b69.bak"), "backup name");
        check(!PlayerNbtAccess.backupName(file, file + ".panel-../../x.bak") && !PlayerNbtAccess.backupName(file, "other.dat.panel-1-7494ddbe-3de8-4538-bc5a-04fea9160b69.bak"), "foreign names rejected");
        System.out.println("Release1350Harness OK");
    }
}
