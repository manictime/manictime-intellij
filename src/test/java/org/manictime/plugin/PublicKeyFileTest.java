package org.manictime.plugin;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class PublicKeyFileTest {
    private static final String KEY =
            "BIWE4ghSXcYbwIyDvrYSUqJtO1rjuSPITGM+3oXis3F3Aewy/CZ5sNA+clUvS0P6oeRsJ8dkrzcTl5JZkfMLtgY=";

    @Test
    public void readsTheKey() throws Exception {
        assertEquals(KEY, PublicKeyFile.read(write(KEY + "\n")));
    }

    @Test
    public void readsNothingWithoutAKey() throws Exception {
        assertNull(PublicKeyFile.read(Files.createTempDirectory("manictime-key").resolve("public-key")));
        assertNull(PublicKeyFile.read(write("")));
        assertNull(PublicKeyFile.read(write("not a key")));
        assertNull(PublicKeyFile.read(write(KEY.repeat(20))));
    }

    @Test
    public void findsTheFileOfManicTime() {
        Path home = Paths.get("/home/user");

        assertEquals(Paths.get("/home/user/Library/Application Support/ManicTime/PluginPairing/public-key"),
                PublicKeyFile.defaultPath("Mac OS X", home.toString(), Map.<String, String>of()::get));
        assertEquals(Paths.get("/home/user/.local/share/manictime/PluginPairing/public-key"),
                PublicKeyFile.defaultPath("Linux", home.toString(), Map.<String, String>of()::get));
        assertEquals(Paths.get("/data/manictime/PluginPairing/public-key"),
                PublicKeyFile.defaultPath("Linux", home.toString(), Map.of("XDG_DATA_HOME", "/data")::get));
        assertEquals(Paths.get("/home/user/.local/share/manictime/PluginPairing/public-key"),
                PublicKeyFile.defaultPath("Linux", home.toString(), Map.of("XDG_DATA_HOME", "data")::get));
        assertEquals(home.resolve("AppData").resolve("Local").resolve("ManicTime").resolve("PluginPairing")
                        .resolve("public-key"),
                PublicKeyFile.defaultPath("Windows 11", home.toString(), Map.<String, String>of()::get));
    }

    private static Path write(String text) throws Exception {
        Path path = Files.createTempDirectory("manictime-key").resolve("public-key");
        Files.write(path, text.getBytes(StandardCharsets.UTF_8));
        return path;
    }
}
