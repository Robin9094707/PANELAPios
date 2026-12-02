package eu.simplexsmp.adminsuite;

import java.nio.file.Files;
import java.util.*;

final class Release1260Harness {
    public static void main(String[] args) throws Exception {
        fixtureFormats();
        largeLocalStructure();
        discordLimits(new DiscordAdminController(null,null).guildCommands());
        try (var store = new EconomyStore(Files.createTempDirectory("suite-1260").resolve("existing.sqlite"))) {
            UUID owner = UUID.randomUUID();
            store.note(new EconomyStore.Note("legacy",owner,"test","DE","EN","de","en",1,true,1,0,0,"auto"));
            store.note(new EconomyStore.Note("timed",owner,"test","DE2","EN2","de","en",2,false,2,0,0,"auto",125));
            var notes = store.notes(owner,true);
            check(notes.get(0).delaySeconds()==125 && notes.get(1).delaySeconds()==-1, "persistent and default delays");
            check(store.pendingNotes(1).get(0).id().equals("timed"), "pending notes prioritized");
        }
        check(QuickDelivery.parseDelay("") == -1 && QuickDelivery.parseDelay("0") == 0 && QuickDelivery.parseDelay("3600") == 3600, "supported delays");
        try { QuickDelivery.parseDelay("3601"); throw new AssertionError("invalid delay accepted"); } catch (IllegalArgumentException expected) { }
        System.out.println("PASS: structure parser fixtures, air skipping, bounds and persistent Quick Delivery delay");
    }

    private static void discordLimits(List<?> commands) {
        for (Object value : commands) {
            if (!(value instanceof Map<?,?> command)) continue;
            if (command.get("choices") instanceof List<?> choices) check(choices.size() <= 25, "Discord choice limit");
            if (command.get("options") instanceof List<?> options) {
                check(options.size() <= 25, "Discord option limit for " + command.get("name"));
                discordLimits(options);
            }
        }
    }

    private static void fixtureFormats() throws Exception {
        var air = NbtTree.Tag.compound(Map.of("Name",NbtTree.Tag.of("minecraft:air")));
        var stone = NbtTree.Tag.compound(Map.of("Name",NbtTree.Tag.of("minecraft:stone")));
        var dirt = NbtTree.Tag.compound(Map.of("Name",NbtTree.Tag.of("minecraft:dirt")));
        Map<String, NbtTree.Tag> data = Map.of("size", vector(3,1,1), "palette", list(NbtTree.COMPOUND,air,stone,dirt),
            "blocks", list(NbtTree.COMPOUND,block(0,0),block(1,1),block(2,2)));
        var cells = StructureFiles.read("test.nbt",bytes(data));
        check(cells.stream().map(StructureFiles.Cell::x).toList().equals(List.of(1,2)), "NBT skips air");
        var palette = NbtTree.Tag.compound(Map.of("minecraft:air",NbtTree.Tag.of(0),"minecraft:dirt",NbtTree.Tag.of(1)));
        for (int version : List.of(2,3)) {
            Map<String, NbtTree.Tag> sponge = new HashMap<>(Map.of("Version",NbtTree.Tag.of(version),
                "Width",NbtTree.Tag.of(2),"Height",NbtTree.Tag.of(1),"Length",NbtTree.Tag.of(2)));
            var blockData = new NbtTree.Tag(NbtTree.BYTE_ARRAY,new byte[]{0,1,1,0});
            if (version == 2) { sponge.put("Palette",palette); sponge.put("BlockData",blockData); }
            else sponge.put("Blocks",NbtTree.Tag.compound(Map.of("Palette",palette,"Data",blockData)));
            var format = version == 2 ? sponge : Map.of("Schematic",NbtTree.Tag.compound(sponge));
            check(StructureFiles.read("fixture.schem",bytes(format)).equals(List.of(
                new StructureFiles.Cell(1,0,0,"minecraft:dirt"),new StructureFiles.Cell(0,0,1,"minecraft:dirt"))), "sponge v"+version);
        }
        try {
            StructureFiles.validate(List.of(new StructureFiles.Cell(0,0,0,"minecraft:command_block")));
            throw new AssertionError("command block accepted");
        } catch (java.io.IOException expected) { }
        check(StructureFiles.read("local.sasbuild",StructureFiles.encode(cells)).equals(cells), "suite round trip");
    }

    private static void largeLocalStructure() throws Exception {
        var cells = new ArrayList<StructureFiles.Cell>();
        for (int index = 0; index < 65_536; index++) {
            cells.add(new StructureFiles.Cell(index % 128, index / 16_384, index / 128 % 128, "minecraft:stone"));
        }
        cells.add(new StructureFiles.Cell(0, 4, 0, "minecraft:air"));
        check(StructureFiles.read("large.sasbuild", StructureFiles.encode(cells)).size() == 65_536,
            "full new limit, with air excluded");
        cells.add(new StructureFiles.Cell(1, 4, 0, "minecraft:stone"));
        try {
            StructureFiles.read("large.sasbuild", StructureFiles.encode(cells));
            throw new AssertionError("structure above hard limit was accepted");
        } catch (java.io.IOException expected) { }
    }

    private static NbtTree.Tag block(int x, int id) { return NbtTree.Tag.compound(Map.of("pos",vector(x,0,0),"state",NbtTree.Tag.of(id))); }
    private static NbtTree.Tag vector(int x,int y,int z) { return list(NbtTree.INT,NbtTree.Tag.of(x),NbtTree.Tag.of(y),NbtTree.Tag.of(z)); }
    private static NbtTree.Tag list(int type,NbtTree.Tag... tags) { return new NbtTree.Tag(NbtTree.LIST,new NbtTree.ListTag(type,List.of(tags))); }
    private static byte[] bytes(Map<String,NbtTree.Tag> data) throws Exception { return NbtTree.write(new NbtTree.Root("",data,true)); }
    private static void check(boolean okay,String message) { if(!okay)throw new AssertionError(message); }
}
