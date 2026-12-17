package io.github.lengsukq.opaldesk.daemon.plugin;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import static org.junit.Assert.assertThrows;
import static io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.*;

public class OfficialPluginVerifierTest {
    private static final byte[] CONTENT = {97, 98, 99};
    private static final String DIGEST = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private static Manifest record(Id id, long version, int api, String abi) {
        return new Manifest(id, version, api, abi, CONTENT.length, DIGEST);
    }

    @Test public void carPlayRequiresProjectionApiAndOwnIdentity() throws Exception {
        KeyPair key=key();
        Manifest candidate=record(Id.CARPLAY,1,PROJECTION_API,"any");
        verifyManifest(candidate,sign(candidate,key),key.getPublic(),Id.CARPLAY,"arm64-v8a",1);
        Manifest old=record(Id.CARPLAY,1,HOST_API,"any");
        assertThrows(GeneralSecurityException.class,()->verifyManifest(old,sign(old,key),key.getPublic(),Id.CARPLAY,"arm64-v8a",1));
        assertThrows(GeneralSecurityException.class,()->verifyManifest(candidate,sign(candidate,key),key.getPublic(),Id.MOONLIGHT,"arm64-v8a",1));
    }

    @Test public void narrowSdkNeedsNewSignedHostApiAndRejectsOldMoonlight() throws Exception {
        var plugin = new io.github.lengsukq.opaldesk.extensions.moonlight.MoonlightExtensionImpl();
        org.junit.Assert.assertEquals(4, plugin.apiVersion());
        org.junit.Assert.assertEquals(Id.MOONLIGHT.hostApi, plugin.apiVersion());
        org.junit.Assert.assertTrue(plugin.apiVersion() > PROJECTION_API);
        KeyPair keys = key();
        var current = record(Id.MOONLIGHT, 4, plugin.apiVersion(), "arm64-v8a");
        verifyManifest(current, sign(current, keys), keys.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1);
        for (int api = 1; api < 4; api++) {
            var older = record(Id.MOONLIGHT, 4, api, "arm64-v8a");
            assertThrows(GeneralSecurityException.class, () ->
                    verifyManifest(older, sign(older, keys), keys.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
            org.junit.Assert.assertFalse(Id.MOONLIGHT.matchesEntryApi(4, api));
        }
        org.junit.Assert.assertFalse(supportsApi(Id.IPV6, plugin.apiVersion()));
        org.junit.Assert.assertTrue(supportsApi(Id.CARPLAY, 3));
        org.junit.Assert.assertFalse(supportsApi(Id.CARPLAY, 4));
        assertThrows(GeneralSecurityException.class, () ->
                verifyManifest(current, sign(current, keys), keys.getPublic(), Id.CARPLAY, "arm64-v8a", 1));
    }

    private static KeyPair key() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    private static byte[] sign(Manifest record, KeyPair key) throws Exception {
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(key.getPrivate());
        signature.update(record.signedBytes());
        return signature.sign();
    }

    @Test public void acceptsAuthenticCompatibleArtifact() throws Exception {
        KeyPair key = key();
        Manifest record = record(Id.MOONLIGHT, 2, Id.MOONLIGHT.hostApi, "arm64-v8a");
        verifyManifest(record, sign(record, key), key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 2);
        verifyArtifact(record, new ByteArrayInputStream(CONTENT));
    }

    @Test public void rejectsWrongSignerAndModifiedManifest() throws Exception {
        KeyPair key = key();
        Manifest record = record(Id.MOONLIGHT, 2, Id.MOONLIGHT.hostApi, "arm64-v8a");
        byte[] sig = sign(record, key);
        Manifest beta = new Manifest(record.id, record.version, record.hostApi, record.abi,
                record.size, record.sha256, true);
        String stableCanonical = new String(record.signedBytes(), java.nio.charset.StandardCharsets.US_ASCII);
        String betaCanonical = new String(beta.signedBytes(), java.nio.charset.StandardCharsets.US_ASCII);
        org.junit.Assert.assertEquals(stableCanonical.replace("OpalDeskPlugin/1\n", "OpalDeskPlugin/1/beta\n"),
                betaCanonical);
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                beta, sig, key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                record, sig, key().getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                record(Id.MOONLIGHT, 3, Id.MOONLIGHT.hostApi, "arm64-v8a"),
                sig, key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
    }

    @Test public void rejectsWrongIdentityApiAbiAndDowngrade() throws Exception {
        KeyPair key = key();
        Manifest record = record(Id.MOONLIGHT, 2, Id.MOONLIGHT.hostApi, "arm64-v8a");
        byte[] sig = sign(record, key);
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                record, sig, key.getPublic(), Id.IPV6, "arm64-v8a", 1));
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                record, sig, key.getPublic(), Id.MOONLIGHT, "x86_64", 1));
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                record, sig, key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 3));
        Manifest future = record(Id.MOONLIGHT, 2, Id.MOONLIGHT.hostApi + 1, "arm64-v8a");
        assertThrows(GeneralSecurityException.class, () -> verifyManifest(
                future, sign(future, key), key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
    }

    @Test public void rejectsAlteredTruncatedAndOversizedBytes() {
        Manifest record = record(Id.IPV6, 1, HOST_API, "any");
        assertThrows(GeneralSecurityException.class, () -> verifyArtifact(record, new ByteArrayInputStream(new byte[]{97, 98, 100})));
        assertThrows(GeneralSecurityException.class, () -> verifyArtifact(record, new ByteArrayInputStream(new byte[]{97})));
        assertThrows(IOException.class, () -> verifyArtifact(record, new ByteArrayInputStream(new byte[]{97, 98, 99, 100})));
    }

    @Test public void signedApiMustMatchLoadedEntryWithinRegisteredRange() {
        for (Id id : Id.values()) {
            for (int api = id.minApi; api <= id.hostApi; api++) {
                org.junit.Assert.assertTrue(id.matchesEntryApi(api, api));
                org.junit.Assert.assertFalse(id.matchesEntryApi(api, api + 1));
            }
            org.junit.Assert.assertFalse(id.matchesEntryApi(id.hostApi + 1, id.hostApi + 1));
            org.junit.Assert.assertFalse(id.matchesEntryApi(0, 0));
        }
    }
}
