package org.geysermc.geyser.api.extension;
import java.nio.file.Path;
public interface Extension {
    default Path dataFolder(){ return Path.of("."); }
    default org.geysermc.geyser.api.event.ExtensionEventBus eventBus(){ return new org.geysermc.geyser.api.event.ExtensionEventBus(){ public <T> void subscribe(Class<T> type, java.util.function.Consumer<T> consumer){} }; }
    default ExtensionLogger logger(){ return new ExtensionLogger(){ public void info(String text){} public void warning(String text){} public void error(String text){} }; }
}
