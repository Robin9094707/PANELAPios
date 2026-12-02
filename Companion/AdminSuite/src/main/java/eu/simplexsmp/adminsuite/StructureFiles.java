package eu.simplexsmp.adminsuite;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Decodes block states only. Entities, commands and block-entity payloads are never imported. */
final class StructureFiles {
    static final int MAX_BYTES = 8 * 1024 * 1024, MAX_BLOCKS = 65_536, MAX_VOLUME = 262_144, MAX_AXIS = 192;
    static final Set<String> EXTENSIONS = Set.of("nbt", "schem", "schematic", "litematic", "mcstructure", "sasbuild");
    private static final Set<String> AIR = Set.of("minecraft:air", "minecraft:cave_air", "minecraft:void_air", "minecraft:structure_void");
    private static final Set<String> UNSUPPORTED = Set.of("minecraft:command_block", "minecraft:chain_command_block", "minecraft:repeating_command_block",
        "minecraft:structure_block", "minecraft:jigsaw", "minecraft:spawner", "minecraft:trial_spawner");
    private static final java.util.regex.Pattern BLOCK_STATE = java.util.regex.Pattern.compile("[a-z0-9_:./,=\\[\\]-]{1,512}");
    record Cell(int x, int y, int z, String state) { }
    private record Pos(int x, int y, int z) { }

    private StructureFiles() { }

    static String extension(String name) {
        return name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    }

    static boolean air(String state) {
        return AIR.contains(state);
    }

    static boolean dangerous(String state) {
        int bracket = state.indexOf('[');
        return UNSUPPORTED.contains(bracket < 0 ? state : state.substring(0, bracket));
    }

    static List<Cell> read(String name, byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("Datei muss zwischen 1 Byte und 8 MiB groß sein.");
        String format = extension(name);
        if (format.equals("sasbuild")) return local(bytes);
        if (format.equals("mcstructure")) return bedrock(bytes);
        var root = NbtTree.read(bytes).compound();
        List<Cell> result = switch (format) {
            case "nbt" -> vanilla(root);
            case "schem" -> sponge(root);
            case "litematic" -> litematica(root);
            default -> throw new IOException("Dieses Format benötigt WorldEdit oder FAWE.");
        };
        return validate(result);
    }

    private static List<Cell> vanilla(Map<String, NbtTree.Tag> root) throws IOException {
        List<NbtTree.Tag> size = list(root.get("size"));
        if (size.size() != 3) throw new IOException("Ungültige Vanilla-Strukturgröße.");
        int w = positive(size.get(0).number()), h = positive(size.get(1).number()), d = positive(size.get(2).number());
        volume(w, h, d);
        List<NbtTree.Tag> palette = list(root.get("palette"));
        if (palette.isEmpty() && !list(root.get("palettes")).isEmpty()) palette = list(list(root.get("palettes")).get(0));
        List<String> states = palette.stream().map(StructureFiles::state).toList();
        List<Cell> result = new ArrayList<>();
        for (var entry : list(root.get("blocks"))) {
            var block = compound(entry);
            List<NbtTree.Tag> pos = list(block.get("pos"));
            int index = intTag(block, "state");
            if (pos.size() != 3 || index < 0 || index >= states.size()) throw new IOException("Ungültiger Vanilla-Block.");
            int x = pos.get(0).number(), y = pos.get(1).number(), z = pos.get(2).number();
            if (x < 0 || y < 0 || z < 0 || x >= w || y >= h || z >= d) throw new IOException("Vanilla-Block liegt außerhalb der Struktur.");
            if (!air(states.get(index))) result.add(new Cell(x, y, z, states.get(index)));
        }
        return result;
    }

    private static List<Cell> sponge(Map<String, NbtTree.Tag> raw) throws IOException {
        Map<String, NbtTree.Tag> root = raw.containsKey("Schematic") ? compound(raw.get("Schematic")) : raw;
        int version = intTag(root, "Version");
        if (version < 1 || version > 3) throw new IOException("Sponge-Schematic-Version " + version + " wird nicht unterstützt.");
        int w = positive(intTag(root, "Width")), h = positive(intTag(root, "Height")), d = positive(intTag(root, "Length"));
        int volume = volume(w, h, d);
        var blocks = version == 3 ? compound(root.get("Blocks")) : root;
        Map<Integer, String> palette = new HashMap<>();
        compound(blocks.get("Palette")).forEach((state, index) -> palette.put(index.number(), state));
        var data = blocks.get(version == 3 ? "Data" : "BlockData");
        if (data == null || !(data.value() instanceof byte[] bytes)) throw new IOException("Schematic-Blockdaten fehlen.");
        ByteArrayInputStream stream = new ByteArrayInputStream(bytes);
        List<Cell> result = new ArrayList<>();
        for (int i = 0; i < volume; i++) {
            String state = palette.get(varInt(stream));
            if (state == null) throw new IOException("Unbekannter Schematic-Paletteneintrag.");
            if (!air(state)) result.add(new Cell(i % w, i / (w * d), i / w % d, state));
        }
        if (stream.available() != 0) throw new IOException("Schematic enthält überschüssige Blockdaten.");
        return result;
    }

    private static int varInt(ByteArrayInputStream stream) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int b = stream.read();
            if (b < 0 || shift == 28 && (b & 0xF0) != 0) throw new IOException("Defekte Schematic-Blockdaten.");
            value |= (b & 127) << shift;
            if ((b & 128) == 0) return value;
        }
        throw new IOException("Defekte Schematic-Blockdaten.");
    }

    private static List<Cell> litematica(Map<String, NbtTree.Tag> root) throws IOException {
        Map<String, NbtTree.Tag> regions = compound(root.get("Regions"));
        List<Cell> result = new ArrayList<>();
        int total = 0;
        for (var entry : regions.values()) {
            var region = compound(entry);
            var position = compound(region.get("Position"));
            var size = compound(region.get("Size"));
            int sw = intTag(size, "x"), sh = intTag(size, "y"), sd = intTag(size, "z");
            int w = positive(Math.abs(sw)), h = positive(Math.abs(sh)), d = positive(Math.abs(sd));
            int volume = volume(w, h, d);
            total += volume;
            if (total > MAX_VOLUME) throw new IOException("Litematica-Struktur ist zu groß.");
            int x0 = boundedOrigin(intTag(position, "x")) + Math.min(sw + 1, 0);
            int y0 = boundedOrigin(intTag(position, "y")) + Math.min(sh + 1, 0);
            int z0 = boundedOrigin(intTag(position, "z")) + Math.min(sd + 1, 0);
            var palette = list(region.get("BlockStatePalette")).stream().map(StructureFiles::state).toList();
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(0, palette.size() - 1)));
            var blockData = region.get("BlockStates");
            if (blockData == null || !(blockData.value() instanceof long[] data) || data.length < ((long) bits * volume + 63) / 64) {
                throw new IOException("Litematica-Blockdaten fehlen oder sind abgeschnitten.");
            }
            for (int i = 0; i < volume; i++) {
                long firstBit = (long) i * bits;
                int word = (int) (firstBit / 64), shift = (int) (firstBit % 64);
                long id = data[word] >>> shift;
                if (shift + bits > 64) id |= data[word + 1] << (64 - shift);
                id &= (1L << bits) - 1;
                if (id >= palette.size()) throw new IOException("Ungültige Litematica-Palette.");
                String state = palette.get((int) id);
                if (!air(state)) result.add(new Cell(x0 + i % w, y0 + i / (w * d), z0 + i / w % d, state));
            }
        }
        if (result.isEmpty()) return result;
        int x = result.stream().mapToInt(Cell::x).min().orElse(0);
        int y = result.stream().mapToInt(Cell::y).min().orElse(0);
        int z = result.stream().mapToInt(Cell::z).min().orElse(0);
        return result.stream().map(cell -> new Cell(cell.x() - x, cell.y() - y, cell.z() - z, cell.state())).toList();
    }

    private static int boundedOrigin(int value) throws IOException {
        if (value < -MAX_VOLUME || value > MAX_VOLUME) throw new IOException("Positionsoffset ist zu groß.");
        return value;
    }

    private static List<Cell> bedrock(byte[] bytes) throws IOException {
        var root = LittleStructureNbt.read(bytes);
        var size = root.get("size") instanceof List<?> s ? s : List.of();
        if (size.size() != 3) throw new IOException("Ungültige Bedrock-Strukturgröße.");
        int w = positive(asInt(size.get(0))), h = positive(asInt(size.get(1))), d = positive(asInt(size.get(2)));
        int volume = volume(w, h, d);
        var structure = object(root.get("structure"));
        var layers = structure.get("block_indices") instanceof List<?> values ? values : List.of();
        if (layers.isEmpty() || !(layers.get(0) instanceof List<?> primary) || primary.size() != volume) throw new IOException("Bedrock-Blockdaten fehlen.");
        var palette = object(object(structure.get("palette")).get("default")).get("block_palette");
        if (!(palette instanceof List<?> states)) throw new IOException("Bedrock-Palette fehlt.");
        List<Cell> result = new ArrayList<>();
        for (int i = 0; i < volume; i++) {
            int index = asInt(primary.get(i));
            if (index == -1) continue;
            if (index < 0 || index >= states.size()) throw new IOException("Ungültige Bedrock-Palette.");
            String name = Objects.toString(object(states.get(index)).get("name"), "");
            if (!air(name)) result.add(new Cell(i / (h * d), i / d % h, i % d, name));
        }
        return validate(result);
    }

    private static Map<?, ?> object(Object value) { return value instanceof Map<?, ?> map ? map : Map.of(); }
    private static int asInt(Object value) throws IOException {
        if (value instanceof Integer number) return number;
        throw new IOException("Ungültige Bedrock-Zahl.");
    }

    private static List<Cell> local(byte[] bytes) throws IOException {
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        List<Cell> result = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (line.isBlank()) continue;
            String[] fields = line.split(" ", 4);
            if (fields.length != 4) throw new IOException("Ungültige Suite-Struktur.");
            if (air(fields[3])) continue;
            result.add(new Cell(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]), Integer.parseInt(fields[2]), fields[3]));
            if (result.size() > MAX_BLOCKS) throw new IOException("Zu viele Blöcke.");
        }
        return validate(result);
    }

    static byte[] encode(List<Cell> blocks) {
        StringBuilder text = new StringBuilder();
        for (var block : blocks) text.append(block.x()).append(' ').append(block.y()).append(' ').append(block.z()).append(' ').append(block.state()).append('\n');
        return text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    static List<Cell> validate(List<Cell> blocks) throws IOException {
        Map<Pos, Cell> unique = new LinkedHashMap<>();
        for (Cell block : blocks) {
            if (air(block.state())) continue;
            if (block.x() < 0 || block.y() < 0 || block.z() < 0 || block.x() >= MAX_AXIS || block.y() >= MAX_AXIS || block.z() >= MAX_AXIS
                || !BLOCK_STATE.matcher(block.state()).matches() || dangerous(block.state())) {
                throw new IOException("Ungültiger oder nicht zulässiger Blockzustand: " + block.state());
            }
            unique.put(new Pos(block.x(), block.y(), block.z()), block);
            if (unique.size() > MAX_BLOCKS) throw new IOException("Maximal " + MAX_BLOCKS + " nicht-leere Blöcke pro Struktur.");
        }
        if (unique.isEmpty()) throw new IOException("Diese Struktur enthält keine platzierbaren Blöcke.");
        return List.copyOf(unique.values());
    }

    static int volume(int w, int h, int d) throws IOException {
        long volume = w * (long) h * d;
        if (volume > MAX_VOLUME) throw new IOException("Auswahlvolumen ist zu groß.");
        return (int) volume;
    }

    static int positive(int size) throws IOException {
        if (size < 1 || size > MAX_AXIS) throw new IOException("Strukturachsen müssen zwischen 1 und " + MAX_AXIS + " Blöcken liegen.");
        return size;
    }

    private static Map<String, NbtTree.Tag> compound(NbtTree.Tag tag) {
        return tag == null || tag.compound() == null ? Map.of() : tag.compound();
    }
    private static List<NbtTree.Tag> list(NbtTree.Tag tag) {
        return tag == null || tag.list() == null ? List.of() : tag.list().items();
    }
    private static int intTag(Map<String, NbtTree.Tag> entry, String key) {
        return entry.containsKey(key) ? entry.get(key).number() : 0;
    }
    private static String state(NbtTree.Tag tag) {
        var data = compound(tag);
        var name = data.get("Name");
        if (name == null) return "";
        var properties = compound(data.get("Properties"));
        if (properties.isEmpty()) return name.text();
        List<String> values = new ArrayList<>();
        properties.forEach((key, value) -> values.add(key + "=" + value.text()));
        return name.text() + "[" + String.join(",", values) + "]";
    }
}
