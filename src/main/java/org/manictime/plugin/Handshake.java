package org.manictime.plugin;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

// The plugin's side of one connection, as the browser extensions do it (BrowserPlugins/Chromium/app/scripts/
// serverManager.js in manictime/manictime, protocol in Documentation/browser-extensions.md, section Handshake).
// Only a ManicTime that holds the private key of the public-key file can prove it, and only that ManicTime can open
// the pages.
final class Handshake {
    static final int VERSION = 1;

    private static final int POINT_SIZE = 65;
    private static final int COORDINATE_SIZE = 32;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String trustedKey;
    private final KeyPair clientKeys;
    private final String clientNonce;
    private final String clientKey;
    private SecretKeySpec pageKey;
    private long pageCounter;
    private String serverPath;

    Handshake(String trustedKey) throws GeneralSecurityException {
        this(trustedKey, newKeyPair(), randomNonce());
    }

    // The tests give a fixed key pair and nonce.
    Handshake(String trustedKey, KeyPair clientKeys, String clientNonce) {
        this.trustedKey = trustedKey;
        this.clientKeys = clientKeys;
        this.clientNonce = clientNonce;
        this.clientKey = encodePoint((ECPublicKey) clientKeys.getPublic());
    }

    // The first message on the connection. ManicTime closes the connection on a version it doesn't know.
    String request() {
        return "{\"ClientNonce\":" + Json.quote(clientNonce)
                + ",\"Version\":" + VERSION
                + ",\"ClientKey\":" + Json.quote(clientKey) + "}";
    }

    // True when the answer comes from a ManicTime that proves the trusted key. Only then can pages be sealed.
    boolean accept(String answerText) {
        Map<String, Object> answer = Json.parseObject(answerText);
        if (answer == null
                || !(answer.get("ServerNonce") instanceof String serverNonce)
                || !(answer.get("PublicKey") instanceof String publicKey)
                || !(answer.get("Path") instanceof String path)
                || !(answer.get("ServerProof") instanceof String serverProof)
                || !trustedKey.equals(publicKey)) {
            return false;
        }

        try {
            String transcript = String.join(":", String.valueOf(VERSION), clientNonce, clientKey, serverNonce, publicKey);
            byte[] sharedSecret = deriveSharedSecret(publicKey);
            byte[] proofKey = deriveKey(sharedSecret, transcript, "manictime-proof");
            byte[] expectedProof = hmac(proofKey, "manictime-server:" + transcript + ":" + path);
            if (!MessageDigest.isEqual(expectedProof, Base64.getDecoder().decode(serverProof))) {
                return false;
            }

            pageKey = new SecretKeySpec(deriveKey(sharedSecret, transcript, "manictime-pages"), "AES");
            serverPath = path;
            return true;
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    boolean isProven() {
        return pageKey != null;
    }

    String serverPath() {
        return serverPath;
    }

    // The nonce is the page's number on the connection, so the caller sends pages in the order it seals them.
    String seal(String page) throws GeneralSecurityException {
        if (pageKey == null) {
            throw new IllegalStateException("The server did not prove the key.");
        }

        byte[] nonce = ByteBuffer.allocate(12).putLong(4, pageCounter++).array();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, pageKey, new GCMParameterSpec(TAG_BITS, nonce));
        // Java appends the tag to the ciphertext, as ManicTime expects.
        byte[] sealedPage = cipher.doFinal(page.getBytes(StandardCharsets.UTF_8));
        return "{\"Sealed\":" + Json.quote(Base64.getEncoder().encodeToString(sealedPage)) + "}";
    }

    // The format of the public-key file: base64 of the uncompressed P-256 point.
    static boolean isPublicKey(String text) {
        try {
            byte[] point = Base64.getDecoder().decode(text);
            return point.length == POINT_SIZE && point[0] == 0x04;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static KeyPair newKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
        return generator.generateKeyPair();
    }

    static PublicKey decodePoint(String text, ECParameterSpec curve) throws GeneralSecurityException {
        byte[] point = Base64.getDecoder().decode(text);
        if (point.length != POINT_SIZE || point[0] != 0x04) {
            throw new GeneralSecurityException("Not an uncompressed P-256 point.");
        }

        BigInteger x = new BigInteger(1, point, 1, COORDINATE_SIZE);
        BigInteger y = new BigInteger(1, point, 1 + COORDINATE_SIZE, COORDINATE_SIZE);
        return KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), curve));
    }

    private static String randomNonce() {
        byte[] nonce = new byte[32];
        RANDOM.nextBytes(nonce);
        return Base64.getEncoder().encodeToString(nonce);
    }

    private static String encodePoint(ECPublicKey key) {
        byte[] point = new byte[POINT_SIZE];
        point[0] = 0x04;
        writeCoordinate(key.getW().getAffineX(), point, 1);
        writeCoordinate(key.getW().getAffineY(), point, 1 + COORDINATE_SIZE);
        return Base64.getEncoder().encodeToString(point);
    }

    // BigInteger gives fewer bytes for a small value and a sign byte for a large one; the point needs exactly 32.
    private static void writeCoordinate(BigInteger value, byte[] point, int offset) {
        byte[] bytes = value.toByteArray();
        int length = Math.min(bytes.length, COORDINATE_SIZE);
        System.arraycopy(bytes, bytes.length - length, point, offset + COORDINATE_SIZE - length, length);
    }

    private byte[] deriveSharedSecret(String serverKey) throws GeneralSecurityException {
        ECParameterSpec curve = ((ECPublicKey) clientKeys.getPublic()).getParams();
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(clientKeys.getPrivate());
        agreement.doPhase(decodePoint(serverKey, curve), true);
        return agreement.generateSecret();
    }

    // HKDF-SHA256 (RFC 5869) for one 32-byte key: the JDK for the platform's Java 17 has no HKDF.
    static byte[] deriveKey(byte[] sharedSecret, byte[] salt, byte[] info) throws GeneralSecurityException {
        byte[] pseudoRandomKey = hmac(salt, sharedSecret);
        byte[] block = Arrays.copyOf(info, info.length + 1);
        block[info.length] = 1;
        return hmac(pseudoRandomKey, block);
    }

    private static byte[] deriveKey(byte[] sharedSecret, String transcript, String purpose)
            throws GeneralSecurityException {
        return deriveKey(
                sharedSecret,
                transcript.getBytes(StandardCharsets.UTF_8),
                purpose.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmac(byte[] key, String text) throws GeneralSecurityException {
        return hmac(key, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }
}
