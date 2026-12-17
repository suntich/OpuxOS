package io.github.lengsukq.opaldesk.daemon.security;

import io.github.lengsukq.opaldesk.daemon.util.CryptoHex;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class HotspotAuthenticator {
    private HotspotAuthenticator() {}
    private static final String HOTSPOT_HMAC_DOMAIN = "OPAL_HOTSPOT_V1:";
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int HMAC_HEX_LENGTH = 64;

    /**
     * Computes {@code HMAC-SHA256(key = UTF8(sha256HexLower(authToken)),
     * msg = UTF8("OPAL_HOTSPOT_V1:" + clientId.trim() + ":" + nonceHex.trim().toLowerCase()))}
     * as lowercase 64-char hex. Returns empty string on blank input.
     */
    public static String computeHotspotHmacHex(String authToken, String clientId, String nonceHex) {
        if (authToken == null || authToken.isEmpty()) {
            return "";
        }
        String tokenSha256 = CryptoHex.sha256Hex(authToken);
        return computeHotspotHmacFromTokenHashHex(tokenSha256, clientId, nonceHex);
    }

    /**
     * Computes {@code HMAC-SHA256(key = UTF8(tokenSha256Lower),
     * msg = UTF8("OPAL_HOTSPOT_V1:" + clientId.trim() + ":" + nonceHex.trim().toLowerCase()))}
     * directly from a trusted peer's persisted {@code tokenSha256}.
     */
    public static String computeHotspotHmacFromTokenHashHex(
            String tokenSha256, String clientId, String nonceHex) {
        if (tokenSha256 == null || clientId == null || nonceHex == null) {
            return "";
        }
        String normalizedKey = tokenSha256.trim().toLowerCase(Locale.ROOT);
        String normalizedClientId = clientId.trim();
        String normalizedNonce = nonceHex.trim().toLowerCase(Locale.ROOT);
        if (normalizedKey.isEmpty() || normalizedClientId.isEmpty() || normalizedNonce.isEmpty()) {
            return "";
        }
        String message = HOTSPOT_HMAC_DOMAIN + normalizedClientId + ":" + normalizedNonce;
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(normalizedKey.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return CryptoHex.toHex(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /**
     * Constant-time HMAC verification against a raw {@code authToken}.
     */
    public static boolean verifyHotspotHmac(
            String authToken, String clientId, String nonceHex, String providedHmacHex) {
        if (authToken == null || authToken.isEmpty()) {
            return false;
        }
        return verifyHotspotHmacWithTokenHash(
                CryptoHex.sha256Hex(authToken), clientId, nonceHex, providedHmacHex);
    }

    /**
     * Constant-time HMAC verification directly against a persisted {@code tokenSha256} from
     * {@code TrustStoreManager} using {@link MessageDigest#isEqual(byte[], byte[])}.
     */
    public static boolean verifyHotspotHmacWithTokenHash(
            String tokenSha256, String clientId, String nonceHex, String providedHmacHex) {
        if (providedHmacHex == null) {
            return false;
        }
        String normalizedProvided = providedHmacHex.trim().toLowerCase(Locale.ROOT);
        if (normalizedProvided.length() != HMAC_HEX_LENGTH) {
            return false;
        }
        String expected = computeHotspotHmacFromTokenHashHex(tokenSha256, clientId, nonceHex);
        if (expected.length() != HMAC_HEX_LENGTH) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                normalizedProvided.getBytes(StandardCharsets.UTF_8));
    }
}
