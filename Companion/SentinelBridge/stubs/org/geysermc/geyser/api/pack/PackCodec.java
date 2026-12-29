package org.geysermc.geyser.api.pack;
import java.nio.file.Path;
public abstract class PackCodec { public static PackCodec path(Path path){ return new PackCodec(){}; } }
