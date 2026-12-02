package eu.simplexsmp.adminsuite;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded little-endian NBT reader for uncompressed Bedrock structure files. */
final class LittleStructureNbt {
    private final ByteBuffer input;
    private int budget = 650_000;

    private LittleStructureNbt(byte[] bytes) { input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); }

    static Map<String, Object> read(byte[] bytes) throws IOException {
        try {
            var reader = new LittleStructureNbt(bytes);
            if (reader.input.get() != NbtTree.COMPOUND) throw new IOException("Ungültige Bedrock-Struktur.");
            reader.string();
            var root = reader.compound(0);
            if (reader.input.hasRemaining()) throw new IOException("Unerwartete Daten hinter Bedrock-NBT.");
            return root;
        } catch (java.nio.BufferUnderflowException invalid) { throw new EOFException("Bedrock-Struktur ist abgeschnitten."); }
    }

    private String string() {
        int len = Short.toUnsignedInt(input.getShort());
        byte[] raw = new byte[len];
        input.get(raw);
        return new String(raw, StandardCharsets.UTF_8);
    }

    private Map<String, Object> compound(int depth) throws IOException {
        Map<String, Object> entries = new LinkedHashMap<>();
        for (int tag; (tag = Byte.toUnsignedInt(input.get())) != 0;) entries.put(string(), payload(tag, depth + 1));
        return entries;
    }

    private int size() throws IOException {
        int n = input.getInt();
        if (n < 0 || n > budget) throw new IOException("Bedrock-NBT-Liste ist zu groß.");
        return n;
    }

    private Object payload(int tag, int depth) throws IOException {
        if (--budget < 0 || depth > 64) throw new IOException("Bedrock-NBT ist zu komplex.");
        return switch (tag) {
            case NbtTree.BYTE -> input.get();
            case NbtTree.SHORT -> input.getShort();
            case NbtTree.INT -> input.getInt();
            case NbtTree.LONG -> input.getLong();
            case NbtTree.FLOAT -> input.getFloat();
            case NbtTree.DOUBLE -> input.getDouble();
            case NbtTree.STRING -> string();
            case NbtTree.COMPOUND -> compound(depth);
            case NbtTree.LIST -> {
                int type = Byte.toUnsignedInt(input.get()), count = size();
                List<Object> values = new ArrayList<>(Math.min(count, 4096));
                for (int i = 0; i < count; i++) values.add(payload(type, depth + 1));
                yield values;
            }
            case NbtTree.BYTE_ARRAY, NbtTree.INT_ARRAY, NbtTree.LONG_ARRAY -> {
                int count = size(), bytes = count * (tag == NbtTree.BYTE_ARRAY ? 1 : tag == NbtTree.INT_ARRAY ? 4 : 8);
                if (bytes > input.remaining()) throw new EOFException("Bedrock-NBT-Array ist abgeschnitten.");
                input.position(input.position() + bytes);
                yield 0;
            }
            default -> throw new IOException("Ungültiger Bedrock-NBT-Typ " + tag);
        };
    }
}
