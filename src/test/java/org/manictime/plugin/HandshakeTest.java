package org.manictime.plugin;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

// The vector comes from ManicTime's own PairingHandshake and BrowserPairingStore (Client/Plugins.Socket in
// manictime/manictime): its answer to this client key and nonce, and two pages that PairingHandshake.Open opened.
public class HandshakeTest {
    private static final String SERVER_KEY =
            "BIWE4ghSXcYbwIyDvrYSUqJtO1rjuSPITGM+3oXis3F3Aewy/CZ5sNA+clUvS0P6oeRsJ8dkrzcTl5JZkfMLtgY=";
    private static final String CLIENT_PRIVATE_KEY =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgeoX3j1ECqcvK02Jx2Xh9W1EiN+ZGy5domXOLvbBIjpOhRANCAATEh959Hn7NQovcNWKZ9rgAiBkGfGcjFpgQnCe95Edw6/1YW3R+gDYdfAxdMtqVxneWVmku8U/p/lsvnEGOG2Jc";
    private static final String CLIENT_KEY =
            "BMSH3n0efs1Ci9w1Ypn2uACIGQZ8ZyMWmBCcJ73kR3Dr/VhbdH6ANh18DF0y2pXGd5ZWaS7xT+n+Wy+cQY4bYlw=";
    private static final String CLIENT_NONCE = "icYKx+nC2YVQkS22TVaUPpLZgMkEGKcDGEpBNLeQGEw=";
    private static final String ANSWER =
            "{\"ServerNonce\":\"y6cmgL/FYLMBvxKwEmW5o0VJT+zK7zhA3G/YEko8X1Q=\",\"PublicKey\":\"BIWE4ghSXcYbwIyDvrYSUqJtO1rjuSPITGM+3oXis3F3Aewy/CZ5sNA+clUvS0P6oeRsJ8dkrzcTl5JZkfMLtgY=\",\"Path\":\"C:\\\\Program Files\\\\ManicTime\\\\ManicTime.exe\",\"ServerProof\":\"05EJGQKamas808i1hfJGgi/11/OraLE9AocS6eQCIvs=\"}";
    private static final String[] PAGES = {
            "{\"ProcessName\":\"IntelliJ IDEA\",\"ProcessId\":1234,\"DocumentType\":\"ManicTime/Files\",\"Document\":\"C:\\\\Users\\\\a\\\\Main.java\",\"DocumentGroup\":\"Main.java\"}",
            "{\"ProcessName\":\"IntelliJ IDEA\",\"ProcessId\":1234,\"DocumentType\":\"ManicTime/Files\",\"Document\":\"/home/\u010d/\u00fc.txt\",\"DocumentGroup\":\"\u00fc.txt\"}"
    };
    private static final String[] SEALED_PAGES = {
            "XWJvCEGwCkqlrDb1QzncEEQZKZwRQu2uFHlNl4EMt3n24+3ktUzx43ipdZZh7iTzJXn8T+Lks185jDPXdlXLjgmhUSfmVGPS0/ruL7tEZg4eJH2BoAn/fikMsnGtQnLh3uYFQblPNypAAdMDy15jPVbrJAivaH8Ggz2DE8iHbAkvq+0WbbqC6e+wCc9qX6ZtPGOeBIHwnKcYlx6bCdNk9LdC",
            "Ag2VPn554jWltUOKUPKvv120+dZwi2OpDXZU3cktfhUz9OQ8vEdI8l9EzCVkNruvREYmvDubYDCuoZQeuY876HG5mSFc3SWS9DgSGvRyJ40Btindr0PuSuskGM2NrrUO4b5z1cxbEF3fRWeYeC9dLmXcYEsWVx1gM4ttCFTkLypXteqS8soQEBI3HgumzGYuA1J2WpAlQg=="
    };

    @Test
    public void acceptsTheAnswerOfManicTime() throws Exception {
        Handshake handshake = new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE);

        assertTrue(handshake.accept(ANSWER));
        assertTrue(handshake.isProven());
        assertEquals("C:\\Program Files\\ManicTime\\ManicTime.exe", handshake.serverPath());
    }

    @Test
    public void sealsPagesAsManicTimeOpensThem() throws Exception {
        Handshake handshake = new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE);
        handshake.accept(ANSWER);

        for (int i = 0; i < PAGES.length; i++) {
            assertEquals("{\"Sealed\":\"" + SEALED_PAGES[i] + "\"}", handshake.seal(PAGES[i]));
        }
    }

    @Test
    public void sendsItsKeyNonceAndVersion() throws Exception {
        Map<String, Object> request = Json.parseObject(new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE).request());

        assertEquals(CLIENT_KEY, request.get("ClientKey"));
        assertEquals(CLIENT_NONCE, request.get("ClientNonce"));
        assertEquals("1", request.get("Version"));
    }

    @Test
    public void refusesAListenerWithAnotherKey() throws Exception {
        Handshake handshake = new Handshake(CLIENT_KEY, clientKeys(), CLIENT_NONCE);

        assertFalse(handshake.accept(ANSWER));
        assertFalse(handshake.isProven());
        assertThrows(IllegalStateException.class, () -> handshake.seal(PAGES[0]));
    }

    @Test
    public void refusesAChangedPath() throws Exception {
        assertFalse(new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE)
                .accept(ANSWER.replace("ManicTime.exe", "Other.exe")));
    }

    @Test
    public void refusesAChangedProof() throws Exception {
        assertFalse(new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE)
                .accept(ANSWER.replace("\"ServerProof\":\"0", "\"ServerProof\":\"1")));
    }

    @Test
    public void refusesAProofForAnotherClientNonce() throws Exception {
        assertFalse(new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE.replace('i', 'j')).accept(ANSWER));
    }

    @Test
    public void refusesAnAnswerThatIsNotComplete() throws Exception {
        Handshake handshake = new Handshake(SERVER_KEY, clientKeys(), CLIENT_NONCE);

        assertFalse(handshake.accept("not JSON"));
        assertFalse(handshake.accept("{}"));
        assertFalse(handshake.accept(ANSWER.replace("\"Path\":\"C:\\\\Program Files\\\\ManicTime\\\\ManicTime.exe\"",
                "\"Path\":1")));
        assertFalse(handshake.accept(ANSWER.replace("\"ServerProof\":\"", "\"ServerProof\":\"!")));
        assertFalse(handshake.isProven());
    }

    // A coordinate can have leading zero bytes, and the point must still have 65 bytes.
    @Test
    public void sendsAnUncompressedPointForEachNewKey() throws Exception {
        for (int i = 0; i < 200; i++) {
            Map<String, Object> request = Json.parseObject(new Handshake(SERVER_KEY).request());
            assertTrue(Handshake.isPublicKey((String) request.get("ClientKey")));
        }
    }

    // RFC 5869, test case 1: the first 32 bytes of the output.
    @Test
    public void derivesKeysWithHkdf() throws Exception {
        HexFormat hex = HexFormat.of();
        byte[] key = Handshake.deriveKey(
                hex.parseHex("0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b0b"),
                hex.parseHex("000102030405060708090a0b0c"),
                hex.parseHex("f0f1f2f3f4f5f6f7f8f9"));

        assertArrayEquals(hex.parseHex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf"), key);
    }

    @Test
    public void acceptsOnlyAnUncompressedPointAsKey() {
        assertTrue(Handshake.isPublicKey(SERVER_KEY));
        assertFalse(Handshake.isPublicKey(""));
        assertFalse(Handshake.isPublicKey("not base64"));
        assertFalse(Handshake.isPublicKey(Base64.getEncoder().encodeToString(new byte[65])));
        assertFalse(Handshake.isPublicKey(Base64.getEncoder().encodeToString("short".getBytes(StandardCharsets.UTF_8))));
    }

    private static KeyPair clientKeys() throws Exception {
        PrivateKey privateKey = KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(CLIENT_PRIVATE_KEY)));
        PublicKey publicKey = Handshake.decodePoint(CLIENT_KEY, ((ECPrivateKey) privateKey).getParams());
        return new KeyPair(publicKey, privateKey);
    }
}
