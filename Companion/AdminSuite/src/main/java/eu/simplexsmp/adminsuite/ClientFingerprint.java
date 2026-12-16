package eu.simplexsmp.adminsuite;

import java.util.*;

/**
 * 10.35.0: combines every client signal the server can see into one verdict – without Bukkit, unit-tested.
 *
 * <p>Inputs are the reported brand, the registered plugin channels and the sign-probe results of this
 * connection (mod keybinds/translations plus two integrity probes). No single soft signal decides alone;
 * contradictions (brand "vanilla" + mod channels, forged probe replies) are treated as tampering because a
 * genuine vanilla client never produces them.</p>
 *
 * <ul>
 *   <li><b>Brand</b> – Fabric/Forge/Quilt/NeoForge/Lunar/Feather/LabyMod/Badlion… = modded; Meteor, Wurst,
 *   LiquidBounce… = cheat client; missing brand after the grace time = blocked/forged.</li>
 *   <li><b>Channels</b> – a vanilla client registers none. Known cheat namespaces (meteor-client, baritone …) =
 *   cheat; voicechat, fabric, xaero … = modded. Channels on the allow-list are ignored.</li>
 *   <li><b>Probes</b> – keybind/translation probes of the client catalogue (Meteor: raw key instead of the
 *   fallback = Meteor's own anti-probe mixin). Integrity: an unknown key must come back as its fallback
 *   ({@code sas-canary}), a vanilla key must be translated ({@code sas-vanilla}). Key-resolution blockers
 *   (OpSec, Hidden-Meteor, ExploitPreventer…) break one of the two and are reported as tampering.</li>
 * </ul>
 */
final class ClientFingerprint {
    enum Verdict { VANILLA, LIKELY_VANILLA, UNVERIFIED, MODDED, TAMPERED, CHEAT, NOT_APPLICABLE }
    enum Kind { CHEAT, TAMPER, MOD, INFO }
    record Signal(String id, Kind kind, int weight, String title, String detail) { }
    record Input(String brand, Collection<String> channels, Map<String, String> probes, Set<String> cheatProbes,
                 long connectedMillis, boolean bedrock, boolean integrityReliable) { }
    record Report(Verdict verdict, int score, List<Signal> signals, List<String> mods) {
        boolean vanillaCompatible() { return verdict == Verdict.VANILLA || verdict == Verdict.LIKELY_VANILLA || verdict == Verdict.NOT_APPLICABLE; }
        boolean verified() { return verdict == Verdict.VANILLA || verdict == Verdict.NOT_APPLICABLE; }
    }

    static final String CANARY = "sas-canary";
    static final String VANILLA_CONTROL = "sas-vanilla";
    static final long BRAND_GRACE_MILLIS = 10_000L;

    private static final List<String> CHEAT_WORDS = List.of("meteor", "wurst", "liquidbounce", "aristois", "impact", "future", "rusherhack",
            "thunderhack", "bleachhack", "inertia", "lambda", "salhack", "kami", "3arthh4ck", "konas", "phobos", "boze", "prestige", "coffee",
            "baritone", "doomsday", "vape", "novoline", "sigma", "trouser-streak", "trouserstreak", "lumina", "rise");
    private static final Map<String, String> MOD_BRANDS = new LinkedHashMap<>();
    private static final Map<String, String> CHANNEL_MODS = new LinkedHashMap<>();
    static {
        MOD_BRANDS.put("fabric", "Fabric"); MOD_BRANDS.put("quilt", "Quilt"); MOD_BRANDS.put("neoforge", "NeoForge"); MOD_BRANDS.put("forge", "Forge");
        MOD_BRANDS.put("fml", "Forge"); MOD_BRANDS.put("lunar", "Lunar Client"); MOD_BRANDS.put("feather", "Feather Client"); MOD_BRANDS.put("labymod", "LabyMod");
        MOD_BRANDS.put("badlion", "Badlion Client"); MOD_BRANDS.put("optifine", "OptiFine"); MOD_BRANDS.put("pvplounge", "PvPLounge"); MOD_BRANDS.put("salwyrr", "Salwyrr");
        MOD_BRANDS.put("essential", "Essential"); MOD_BRANDS.put("cheatbreaker", "CheatBreaker"); MOD_BRANDS.put("lunarclient", "Lunar Client");
        CHANNEL_MODS.put("fabric", "Fabric API"); CHANNEL_MODS.put("c", "Fabric API (Common)"); CHANNEL_MODS.put("forge", "Forge"); CHANNEL_MODS.put("fml", "Forge");
        CHANNEL_MODS.put("neoforge", "NeoForge"); CHANNEL_MODS.put("quilt", "Quilt"); CHANNEL_MODS.put("voicechat", "Simple Voice Chat"); CHANNEL_MODS.put("plasmo", "Plasmo Voice");
        CHANNEL_MODS.put("plasmovoice", "Plasmo Voice"); CHANNEL_MODS.put("xaerominimap", "Xaero's Minimap"); CHANNEL_MODS.put("xaeroworldmap", "Xaero's World Map");
        CHANNEL_MODS.put("journeymap", "JourneyMap"); CHANNEL_MODS.put("voxelmap", "VoxelMap"); CHANNEL_MODS.put("servux", "Servux (Litematica/MiniHUD)"); CHANNEL_MODS.put("litematica", "Litematica");
        CHANNEL_MODS.put("minihud", "MiniHUD"); CHANNEL_MODS.put("tweakeroo", "Tweakeroo"); CHANNEL_MODS.put("appleskin", "AppleSkin"); CHANNEL_MODS.put("jade", "Jade");
        CHANNEL_MODS.put("wthit", "WTHIT"); CHANNEL_MODS.put("jei", "JEI"); CHANNEL_MODS.put("rei", "REI"); CHANNEL_MODS.put("roughlyenoughitems", "REI"); CHANNEL_MODS.put("emi", "EMI");
        CHANNEL_MODS.put("axiom", "Axiom"); CHANNEL_MODS.put("worldedit", "WorldEdit CUI"); CHANNEL_MODS.put("noxesium", "Noxesium"); CHANNEL_MODS.put("replaymod", "ReplayMod");
        CHANNEL_MODS.put("flashback", "Flashback"); CHANNEL_MODS.put("figura", "Figura"); CHANNEL_MODS.put("essential", "Essential"); CHANNEL_MODS.put("lunar", "Lunar Client");
        CHANNEL_MODS.put("apollo", "Lunar Client"); CHANNEL_MODS.put("labymod", "LabyMod"); CHANNEL_MODS.put("labymod3", "LabyMod"); CHANNEL_MODS.put("badlion", "Badlion Client");
        CHANNEL_MODS.put("feather", "Feather Client"); CHANNEL_MODS.put("distanthorizons", "Distant Horizons"); CHANNEL_MODS.put("vivecraft", "Vivecraft");
        CHANNEL_MODS.put("carpet", "Carpet"); CHANNEL_MODS.put("emotecraft", "Emotecraft"); CHANNEL_MODS.put("worlddownloader", "World Downloader"); CHANNEL_MODS.put("wdl", "World Downloader");
        CHANNEL_MODS.put("freecam", "Freecam"); CHANNEL_MODS.put("ftbchunks", "FTB Chunks"); CHANNEL_MODS.put("modmenu", "Mod Menu"); CHANNEL_MODS.put("iris", "Iris"); CHANNEL_MODS.put("sodium", "Sodium");
    }

    private ClientFingerprint() { }

    static String namespace(String channel) {
        String value = channel == null ? "" : channel.strip().toLowerCase(Locale.ROOT);
        int colon = value.indexOf(':');
        return colon < 0 ? value : value.substring(0, colon);
    }
    static boolean cheatWord(String value) {
        String lower = value == null ? "" : value.toLowerCase(Locale.ROOT);
        for (String word : CHEAT_WORDS) {
            int at = lower.indexOf(word);
            // whole token only: "rise" must not hit "enterprise", "future" not "futureproof-lib"
            while (at >= 0) {
                boolean before = at == 0 || !Character.isLetterOrDigit(lower.charAt(at - 1));
                int end = at + word.length();
                boolean after = end >= lower.length() || !Character.isLetter(lower.charAt(end));
                if (before && after) return true;
                at = lower.indexOf(word, at + 1);
            }
        }
        return false;
    }
    static String modName(String channel) {
        String ns = namespace(channel);
        String known = CHANNEL_MODS.get(ns);
        if (known != null) return known;
        for (var entry : CHANNEL_MODS.entrySet()) if (entry.getKey().length() > 3 && ns.startsWith(entry.getKey())) return entry.getValue();
        return ns.isEmpty() ? channel : ns;
    }
    /** Channels any vanilla client may legitimately show (none today) plus the configured allow-list. */
    static boolean ignoredChannel(String channel, Collection<String> allowed) {
        String value = channel == null ? "" : channel.strip().toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.equals("minecraft:brand") || value.equals("minecraft:register") || value.equals("minecraft:unregister")) return true;
        for (String rule : allowed) {
            String r = rule.strip().toLowerCase(Locale.ROOT);
            if (r.isEmpty()) continue;
            if (r.endsWith(":*") ? namespace(value).equals(r.substring(0, r.length() - 2)) : value.equals(r)) return true;
        }
        return false;
    }

    static Report analyze(Input in, Collection<String> allowedChannels) {
        if (in.bedrock()) return new Report(Verdict.NOT_APPLICABLE, 0, List.of(new Signal("bedrock", Kind.INFO, 0, "Bedrock-Spieler", "Java-Client-Prüfungen gelten nicht für Bedrock (Geyser/Floodgate).")), List.of());
        List<Signal> signals = new ArrayList<>();
        LinkedHashSet<String> mods = new LinkedHashSet<>();
        String brand = in.brand() == null ? "" : in.brand().strip();
        String lowerBrand = brand.toLowerCase(Locale.ROOT);
        boolean vanillaBrand = lowerBrand.equals("vanilla");

        // Brand
        if (brand.isEmpty()) {
            if (in.connectedMillis() >= BRAND_GRACE_MILLIS)
                signals.add(new Signal("brand-missing", Kind.TAMPER, 60, "Kein Client-Brand", "Ein echter Client meldet seinen Brand sofort beim Verbinden. Er wurde blockiert oder entfernt."));
        } else if (cheatWord(lowerBrand)) {
            signals.add(new Signal("brand-cheat", Kind.CHEAT, 100, "Cheat-Client im Brand", "Gemeldeter Brand: " + clip(brand)));
            mods.add(clip(brand));
        } else if (!vanillaBrand) {
            String label = null;
            for (var entry : MOD_BRANDS.entrySet()) if (lowerBrand.contains(entry.getKey())) { label = entry.getValue(); break; }
            signals.add(new Signal("brand-modded", Kind.MOD, 80, label == null ? "Unbekannter Client-Brand" : "Modifizierter Client: " + label, "Gemeldeter Brand: " + clip(brand)));
            mods.add(label == null ? clip(brand) : label);
        }

        // Channels
        List<String> channels = new ArrayList<>();
        for (String channel : in.channels() == null ? List.<String>of() : in.channels()) if (!ignoredChannel(channel, allowedChannels)) channels.add(channel.strip().toLowerCase(Locale.ROOT));
        Set<String> cheatChannels = new TreeSet<>();
        Set<String> modChannels = new TreeSet<>();
        for (String channel : channels) {
            if (cheatWord(namespace(channel))) cheatChannels.add(channel);
            else { modChannels.add(channel); mods.add(modName(channel)); }
        }
        if (!cheatChannels.isEmpty()) {
            signals.add(new Signal("channel-cheat", Kind.CHEAT, 100, "Cheat-Kanal registriert", String.join(", ", limit(cheatChannels, 6))));
            for (String c : cheatChannels) mods.add(namespace(c));
        }
        if (!modChannels.isEmpty()) {
            Set<String> names = new TreeSet<>(); for (String c : modChannels) names.add(modName(c));
            signals.add(new Signal("channel-mod", Kind.MOD, 90, "Mod-Kanäle registriert (" + modChannels.size() + ")", String.join(", ", limit(names, 8))));
        }
        if (vanillaBrand && !channels.isEmpty())
            signals.add(new Signal("brand-spoof", Kind.TAMPER, 100, "Brand gefälscht", "Meldet „vanilla“, registriert aber " + channels.size() + " Mod-Kanäle – ein echter Vanilla-Client registriert keine."));

        // Probes
        Map<String, String> probes = in.probes() == null ? Map.of() : in.probes();
        int answered = 0, unanswered = 0;
        for (var entry : probes.entrySet()) {
            String id = entry.getKey(), result = String.valueOf(entry.getValue());
            if (id.equals(CANARY) || id.equals(VANILLA_CONTROL)) continue;
            switch (result) {
                case "DETECTED" -> {
                    answered++;
                    boolean cheat = in.cheatProbes() == null || in.cheatProbes().contains(id);
                    signals.add(new Signal("probe-" + id, cheat ? Kind.CHEAT : Kind.MOD, 100, (cheat ? "Cheat-Mod erkannt: " : "Mod erkannt: ") + id, "Schild-Probe: Der Client kennt den Tasten-/Übersetzungsschlüssel dieser Mod."));
                    mods.add(id);
                }
                case "NOT_DETECTED" -> answered++;
                case "PROTECTED" -> { answered++; if (in.integrityReliable()) signals.add(new Signal("probe-raw-" + id, Kind.TAMPER, 35, "Probe-Antwort verändert: " + id, "Der Client hat den Schlüssel unübersetzt statt des Fallbacks zurückgegeben (Erkennungsschutz)."));}
                case "TIMEOUT", "ERROR" -> unanswered++;
                default -> { }
            }
        }
        String canary = probes.get(CANARY), control = probes.get(VANILLA_CONTROL);
        if (in.integrityReliable()) {
            if ("DETECTED".equals(canary) || "PROTECTED".equals(canary))
                signals.add(new Signal("integrity-canary", Kind.TAMPER, 80, "Übersetzungs-Blocker", "Ein unbekannter Schlüssel kam nicht als Fallback zurück – typisch für OpSec, Hidden-Meteor oder ähnliche Anti-Erkennungs-Mods."));
            if ("DETECTED".equals(control))
                signals.add(new Signal("integrity-vanilla", Kind.TAMPER, 80, "Vanilla-Übersetzung blockiert", "Selbst ein Vanilla-Schlüssel wurde nicht übersetzt – die Probe wird vom Client verfälscht."));
        }
        if (unanswered > 0 && answered == 0)
            signals.add(new Signal("probe-unanswered", Kind.INFO, 20, "Schild-Probe unbeantwortet", unanswered + " Proben ohne Antwort (Lag, blockierte Pakete oder Verbindung beendet)."));
        boolean probed = answered > 0 || "NOT_DETECTED".equals(canary);

        int score = 0; boolean cheat = false, tamper = false, mod = false;
        for (Signal s : signals) {
            score += s.weight();
            if (s.kind() == Kind.CHEAT) cheat = true;
            if (s.kind() == Kind.MOD) mod = true;
        }
        int tamperScore = signals.stream().filter(s -> s.kind() == Kind.TAMPER).mapToInt(Signal::weight).sum();
        tamper = tamperScore >= 60;
        Verdict verdict;
        if (cheat) verdict = Verdict.CHEAT;
        else if (tamper) verdict = Verdict.TAMPERED;
        else if (mod) verdict = Verdict.MODDED;
        else if (brand.isEmpty()) verdict = Verdict.UNVERIFIED;
        else if (vanillaBrand && probed) verdict = Verdict.VANILLA;
        else if (vanillaBrand) verdict = Verdict.LIKELY_VANILLA;
        else verdict = Verdict.UNVERIFIED;
        return new Report(verdict, Math.min(100, score), List.copyOf(signals), List.copyOf(mods));
    }

    /**
     * Integrity probes are only trusted while most plain-vanilla players answer the canary correctly. Should
     * a future Minecraft change how signs resolve keys, every client would fail the canary – then the signal
     * switches itself off instead of flagging everyone.
     */
    static boolean reliable(int vanillaSamples, int vanillaCanaryFailures) {
        if (vanillaSamples < 5) return true;
        return vanillaCanaryFailures * 100 < vanillaSamples * 40;
    }

    static String verdictTitle(Verdict verdict) {
        return switch (verdict) {
            case VANILLA -> "Vanilla (geprüft)";
            case LIKELY_VANILLA -> "Vermutlich Vanilla";
            case UNVERIFIED -> "Nicht geprüft";
            case MODDED -> "Modifizierter Client";
            case TAMPERED -> "Manipulierter Client";
            case CHEAT -> "Cheat-Client";
            case NOT_APPLICABLE -> "Bedrock";
        };
    }
    private static String clip(String value) { String v = value.replaceAll("[\\p{Cntrl}\\p{Cf}]", ""); return v.length() > 64 ? v.substring(0, 64) + "…" : v; }
    private static List<String> limit(Collection<String> values, int max) {
        List<String> out = new ArrayList<>(); for (String v : values) { if (out.size() == max) { out.add("+" + (values.size() - max)); break; } out.add(v); } return out;
    }
}
