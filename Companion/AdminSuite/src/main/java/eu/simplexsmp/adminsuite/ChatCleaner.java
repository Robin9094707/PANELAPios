package eu.simplexsmp.adminsuite;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 10.30.0: macht aus jeder Spielernachricht eine normale Chatnachricht.
 *
 * Entfernt alles, womit sich Wort- und Linkfilter umgehen lassen, ohne normalen Text zu verändern:
 * unsichtbare Zeichen (Zero-Width, Bidi-Steuerzeichen, Hangul-/Braille-Füller, Tag-Zeichen), Privatbereich-Glyphen
 * aus Ressourcenpaketen, gestapelte Kombinationszeichen („Zalgo“), Zierschriften (Mathe-Fett, Vollbreite, eingekreist,
 * Kapitälchen, Hochstellungen …) und gemischte Lookalike-Buchstaben (kyrillisches „е“ in einem lateinischen Wort).
 * Reine Funktion ohne Bukkit – deshalb direkt testbar.
 */
final class ChatCleaner {
    private ChatCleaner() { }

    /** Was bereinigt wird. Standard: alles an, Emojis erlaubt. */
    record Options(boolean unicodeFonts, boolean invisible, boolean zalgo, boolean lookalikes, boolean privateUse, boolean emoji) {
        static final Options ALL = new Options(true, true, true, true, true, true);
        static final Options OFF = new Options(false, false, false, false, false, true);
    }

    /** Ergebnis inklusive der Arten, die entfernt bzw. umgewandelt wurden (für Protokoll und Testfeld). */
    record Result(String text, List<String> changes) {
        boolean changed() { return !changes.isEmpty(); }
    }

    static final int MAX_LENGTH = 512;
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");

    static String clean(String raw) { return clean(raw, Options.ALL).text(); }

    static Result clean(String raw, Options o) {
        Set<String> changes = new LinkedHashSet<>();
        String text = raw == null ? "" : raw;
        if (text.length() > MAX_LENGTH * 2) { text = text.substring(0, MAX_LENGTH * 2); changes.add("gekürzt"); }
        // Steuerzeichen, Zeilenumbrüche und Tabs ergeben im Minecraft-Chat nie etwas Sinnvolles.
        StringBuilder controls = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.getType(c) == Character.CONTROL) { controls.append(' '); changes.add("Steuerzeichen"); }
            else controls.append(c);
        }
        text = controls.toString();
        if (o.unicodeFonts()) {
            String before = text;
            text = fancyLetters(text);
            // NFKC: Vollbreite, Mathe-Alphabete, eingekreiste/geklammerte Zeichen, Hoch-/Tiefstellungen, Ligaturen …
            text = Normalizer.normalize(text, Normalizer.Form.NFKC);
            if (!text.equals(before)) changes.add("Zierschrift");
        } else {
            text = Normalizer.normalize(text, Normalizer.Form.NFC);
        }
        StringBuilder out = new StringBuilder(text.length());
        int marks = 0, base = ' ';
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int next = i + Character.charCount(cp);
            int type = Character.getType(cp);
            boolean mark = type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK;
            if (o.invisible() && invisibleFiller(cp)) { out.append(' '); changes.add("unsichtbare Zeichen"); i = next; continue; }
            if (o.invisible() && (type == Character.FORMAT || variationSelector(cp))) {
                // Zero-Width-Joiner nur zwischen zwei Emojis behalten (Familien-, Berufs-Emojis).
                if (cp == 0x200D && o.emoji() && i > 0 && next < text.length() && emoji(text.codePointBefore(i)) && emoji(text.codePointAt(next))) { out.appendCodePoint(cp); i = next; continue; }
                if (variationSelector(cp) && o.emoji() && i > 0 && emoji(text.codePointBefore(i))) { out.appendCodePoint(cp); i = next; continue; }
                changes.add("unsichtbare Zeichen"); i = next; continue;
            }
            if (o.privateUse() && (type == Character.PRIVATE_USE || type == Character.UNASSIGNED || type == Character.SURROGATE || cp == 0xFFFC || cp == 0xFFFD)) {
                changes.add("Sonderglyphen"); i = next; continue;
            }
            if (!o.emoji() && emoji(cp)) { changes.add("Emojis"); i = next; continue; }
            if (mark) {
                marks++;
                // Nach NFC sind Akzente auf lateinischen Buchstaben, Ziffern und Satzzeichen immer Deko (Durchstreichen, Zalgo).
                boolean latinBase = base < 0x250 || Character.UnicodeScript.of(base) == Character.UnicodeScript.LATIN || Character.UnicodeScript.of(base) == Character.UnicodeScript.COMMON;
                if (o.zalgo() && (marks > 2 || latinBase)) { changes.add("gestapelte Akzente"); i = next; continue; }
            } else { marks = 0; base = cp; }
            out.appendCodePoint(cp);
            i = next;
        }
        text = out.toString();
        if (o.lookalikes()) {
            String folded = foldMixedScriptWords(text);
            if (!folded.equals(text)) { changes.add("Lookalike-Buchstaben"); text = folded; }
        }
        String spaced = SPACES.matcher(text).replaceAll(" ").strip();
        if (!spaced.equals(text.strip()) && changes.isEmpty()) changes.add("Leerzeichen");
        text = spaced;
        if (text.length() > MAX_LENGTH) { text = text.substring(0, MAX_LENGTH); changes.add("gekürzt"); }
        return new Result(text, List.copyOf(changes));
    }

    // ------------------------------------------------------------------ Zeichenklassen

    /** Zeichen, die wie Buchstaben zählen, aber leer dargestellt werden (Hangul-Füller, Braille-Leerzeichen …). */
    static boolean invisibleFiller(int cp) {
        return cp == 0x115F || cp == 0x1160 || cp == 0x3164 || cp == 0xFFA0 || cp == 0x2800 || cp == 0x180E
                || cp == 0x2061 || cp == 0x2062 || cp == 0x2063 || cp == 0x2064 || cp == 0x034F || cp == 0x17B4 || cp == 0x17B5
                || cp == 0x1D159 || (cp >= 0x1D173 && cp <= 0x1D17A);
    }

    static boolean variationSelector(int cp) { return (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0100 && cp <= 0xE01EF); }

    static boolean emoji(int cp) {
        if (cp >= 0x1F000 && cp <= 0x1FAFF) return true;
        if (cp >= 0x2600 && cp <= 0x27BF) return true;
        if (cp >= 0x1F1E6 && cp <= 0x1F1FF) return true;
        return cp == 0x2764 || cp == 0x2B50 || cp == 0x2B55 || cp == 0x2705 || cp == 0x231A || cp == 0x231B || cp == 0x23F0 || cp == 0x2B06 || cp == 0x2B07;
    }

    /** Buchstaben-Varianten ohne Kompatibilitätszerlegung: Kapitälchen, negativ eingekreiste/quadratische Buchstaben. */
    static String fancyLetters(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            int mapped = fancy(cp);
            if (mapped > 0) out.append((char) mapped); else out.appendCodePoint(cp);
        }
        return out.toString();
    }

    private static final String SMALL_CAPS_FROM = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢ";
    private static final String SMALL_CAPS_TO = "abcdefghijklmnopqrstuvwyz";

    private static int fancy(int cp) {
        if (cp >= 0x1F150 && cp <= 0x1F169) return 'A' + (cp - 0x1F150);   // 🅐 negativ eingekreist
        if (cp >= 0x1F170 && cp <= 0x1F189) return 'A' + (cp - 0x1F170);   // 🅰 negativ quadratisch
        if (cp >= 0x1F130 && cp <= 0x1F149) return 'A' + (cp - 0x1F130);   // 🄰 quadratisch
        int index = cp <= 0xFFFF ? SMALL_CAPS_FROM.indexOf((char) cp) : -1;
        return index >= 0 ? SMALL_CAPS_TO.charAt(index) : -1;
    }

    // ------------------------------------------------------------------ Lookalikes

    /** Kyrillische, griechische und weitere Buchstaben, die wie lateinische aussehen. */
    static char confusable(char c) {
        return switch (c) {
            case 'а', 'α', 'ɑ' -> 'a';
            case 'А', 'Α' -> 'A';
            case 'в', 'β', 'ь', 'Ь' -> 'b';
            case 'В', 'Β' -> 'B';
            case 'с', 'ϲ', 'ⅽ' -> 'c';
            case 'С', 'Ϲ', 'Ⅽ' -> 'C';
            case 'ԁ', 'ⅾ' -> 'd';
            case 'е', 'ε', 'ё', 'ҽ' -> 'e';
            case 'Е', 'Ε', 'Ё' -> 'E';
            case 'ғ' -> 'f';
            case 'ɡ', 'ց' -> 'g';
            case 'һ', 'η', 'ћ' -> 'h';
            case 'Н', 'Η' -> 'H';
            case 'і', 'ι', 'ı', 'ⅰ', 'ї' -> 'i';
            case 'І', 'Ι', 'Ӏ', 'Ⅰ' -> 'I';
            case 'ј', 'ϳ' -> 'j';
            case 'Ј' -> 'J';
            case 'к', 'κ' -> 'k';
            case 'К', 'Κ' -> 'K';
            case 'ⅼ', 'ӏ' -> 'l';
            case 'м', 'ⅿ' -> 'm';
            case 'М', 'Μ', 'Ⅿ' -> 'M';
            case 'ո', 'п' -> 'n';
            case 'Ν' -> 'N';
            case 'о', 'ο', 'σ', 'օ' -> 'o';
            case 'О', 'Ο' -> 'O';
            case 'р', 'ρ' -> 'p';
            case 'Р', 'Ρ' -> 'P';
            case 'ԛ' -> 'q';
            case 'г' -> 'r';
            case 'ѕ' -> 's';
            case 'Ѕ' -> 'S';
            case 'т', 'τ' -> 't';
            case 'Т', 'Τ' -> 'T';
            case 'υ', 'ս' -> 'u';
            case 'ν', 'ѵ', 'ⅴ' -> 'v';
            case 'Ѵ', 'Ⅴ' -> 'V';
            case 'ѡ', 'ԝ', 'ω' -> 'w';
            case 'х', 'χ', 'ⅹ' -> 'x';
            case 'Х', 'Χ', 'Ⅹ' -> 'X';
            case 'у', 'γ', 'ү' -> 'y';
            case 'У', 'Υ', 'Ү' -> 'Y';
            case 'Ζ' -> 'Z';
            default -> c;
        };
    }

    static String foldAll(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) out.append(confusable(value.charAt(i)));
        return out.toString();
    }

    /** Faltet nur Wörter, die lateinische und fremde Lookalike-Buchstaben mischen – echter russischer oder griechischer Text bleibt. */
    static String foldMixedScriptWords(String value) {
        StringBuilder current = new StringBuilder();
        StringBuilder out = new StringBuilder(value.length());
        for (int i = 0; i <= value.length(); i++) {
            char c = i < value.length() ? value.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' || c == '/' || c == ':') { current.append(c); continue; }
            if (current.length() > 0) { out.append(foldWord(current.toString())); current.setLength(0); }
            if (i < value.length()) out.append(c);
        }
        return out.toString();
    }

    private static String foldWord(String word) {
        boolean latin = false, foreign = false;
        for (int i = 0; i < word.length(); i++) {
            char c = word.charAt(i);
            if (!Character.isLetter(c)) continue;
            Character.UnicodeScript script = Character.UnicodeScript.of(c);
            if (script == Character.UnicodeScript.LATIN) latin = true;
            else if (confusable(c) != c) foreign = true;
        }
        if (!foreign) return word;
        if (latin) return foldAll(word);
        // Ein Wort nur aus Lookalikes, das wie eine Adresse aussieht (enthält einen Punkt), ebenfalls falten.
        return word.indexOf('.') > 0 ? foldAll(word) : word;
    }

    static String describe(List<String> changes) { return changes.isEmpty() ? "" : String.join(", ", changes).toLowerCase(Locale.ROOT); }
}
