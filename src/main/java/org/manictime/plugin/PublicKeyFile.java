package org.manictime.plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.function.Function;

// ManicTime 2027.1 and later writes the public key of the OS user to this file. The plugin runs as the user, so it
// reads the key instead of pairing with a code. Another user's ManicTime has another key and can't prove this one.
final class PublicKeyFile {
    private static final String FILE_NAME = "public-key";
    private static final long MAX_SIZE = 1024;

    private PublicKeyFile() {
    }

    // The same folder as BrowserPairingStore.GetDefaultFolder in ManicTime: the local application data folder.
    static Path defaultPath() {
        return defaultPath(System.getProperty("os.name", ""), System.getProperty("user.home"), System::getenv);
    }

    static Path defaultPath(String osName, String home, Function<String, String> environment) {
        String os = osName.toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            String localAppData = environment.apply("LOCALAPPDATA");
            Path folder = isAbsolute(localAppData) ? Paths.get(localAppData) : Paths.get(home, "AppData", "Local");
            return folder.resolve("ManicTime").resolve("PluginPairing").resolve(FILE_NAME);
        }
        if (os.startsWith("mac")) {
            return Paths.get(home, "Library", "Application Support", "ManicTime", "PluginPairing", FILE_NAME);
        }

        // .NET, like the XDG specification, ignores a relative XDG_DATA_HOME.
        String dataHome = environment.apply("XDG_DATA_HOME");
        Path folder = isAbsolute(dataHome) ? Paths.get(dataHome) : Paths.get(home, ".local", "share");
        return folder.resolve("manictime").resolve("PluginPairing").resolve(FILE_NAME);
    }

    // The key, or null when the file is missing, can't be read or doesn't hold a key. Then the plugin sends nothing.
    static String read(Path path) {
        try {
            if (Files.size(path) > MAX_SIZE) {
                return null;
            }

            String key = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            return Handshake.isPublicKey(key) ? key : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    private static boolean isAbsolute(String path) {
        try {
            return path != null && !path.isEmpty() && Paths.get(path).isAbsolute();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
