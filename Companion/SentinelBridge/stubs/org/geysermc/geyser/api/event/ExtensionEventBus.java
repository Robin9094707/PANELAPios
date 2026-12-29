package org.geysermc.geyser.api.event;
import java.util.function.Consumer;
public interface ExtensionEventBus { <T> void subscribe(Class<T> type, Consumer<T> consumer); }
