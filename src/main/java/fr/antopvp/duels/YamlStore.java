package fr.antopvp.duels;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class YamlStore {
    static YamlConfiguration read(Path path) throws IOException {
        YamlConfiguration data = new YamlConfiguration();
        if (Files.exists(path)) {
            try {
                data.load(path.toFile());
            } catch (InvalidConfigurationException exception) {
                throw new IOException("YAML invalide : " + path.getFileName(), exception);
            }
        }
        return data;
    }

    static void write(Path path, YamlConfiguration data) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), "duels-", ".tmp");
        try {
            Files.writeString(temporary, data.saveToString(), StandardCharsets.UTF_8);
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
