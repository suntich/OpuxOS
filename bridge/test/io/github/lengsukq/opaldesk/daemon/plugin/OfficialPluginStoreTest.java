package io.github.lengsukq.opaldesk.daemon.plugin;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import static org.junit.Assert.*;
import static io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.*;

public class OfficialPluginStoreTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private static final byte[] CONTENT = {97, 98, 99};
    private static final String HASH = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private static KeyPair key() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    @Test public void signedVersionIndexNeedsNoPayloadAndRejectsTampering() throws Exception {
        KeyPair key = key();
        byte[] full = pack(key, 1010002);
        byte[] header = java.util.Arrays.copyOf(full, full.length - CONTENT.length);
        var stable = OfficialPluginPackage.readManifest(header, key.getPublic(), Id.MOONLIGHT, "arm64-v8a");
        assertEquals(1010002, stable.version);
        assertFalse(stable.beta);

        byte[] rebranded = header.clone();
        rebranded[2] = 'B';
        assertThrows(GeneralSecurityException.class, () -> OfficialPluginPackage.readManifest(
                rebranded, key.getPublic(), Id.MOONLIGHT, "arm64-v8a"));
        byte[] impossibleMagic = header.clone();
        impossibleMagic[2] = '?';
        assertThrows(IOException.class, () -> OfficialPluginPackage.readManifest(
                impossibleMagic, key.getPublic(), Id.MOONLIGHT, "arm64-v8a"));
        assertThrows(IOException.class, () -> OfficialPluginPackage.readManifest(full, key.getPublic(),
                Id.MOONLIGHT, "arm64-v8a"));
        assertThrows(GeneralSecurityException.class, () -> OfficialPluginPackage.readManifest(
                header, key.getPublic(), Id.IPV6, "arm64-v8a"));
        assertThrows(GeneralSecurityException.class, () -> OfficialPluginPackage.readManifest(
                header, key().getPublic(), Id.MOONLIGHT, "arm64-v8a"));
        header[header.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> OfficialPluginPackage.readManifest(
                header, key.getPublic(), Id.MOONLIGHT, "arm64-v8a"));
    }

    private static byte[] pack(KeyPair key, long version) throws Exception {
        return pack(key, version, Id.MOONLIGHT);
    }

    private static byte[] pack(KeyPair key, long version, Id id) throws Exception {
        return pack(key, version, id, id.hostApi);
    }

    private static byte[] pack(KeyPair key, long version, Id id, int api) throws Exception {
        Manifest m = new Manifest(id, version, api, id.abi, CONTENT.length, HASH);
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(key.getPrivate());
        sig.update(m.signedBytes());
        byte[] signature = sig.sign();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(0x4f504c31);
            ascii(out, m.id.value);
            out.writeLong(m.version);
            out.writeInt(m.hostApi);
            ascii(out, m.abi);
            out.writeLong(m.size);
            ascii(out, m.sha256);
            out.writeShort(signature.length);
            out.write(signature);
            out.write(CONTENT);
        }
        return bytes.toByteArray();
    }

    private static void ascii(DataOutputStream out, String value) throws IOException {
        byte[] b = value.getBytes(StandardCharsets.US_ASCII);
        out.writeByte(b.length);
        out.write(b);
    }

    @Test public void signedLegacyInstallCanBeReplacedWithoutResettingVersionFloor() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        var store = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        byte[] legacy = pack(key, 5, Id.MOONLIGHT, 3);
        Files.write(dir.resolve("moonlight.oplugin"), legacy);
        Files.writeString(dir.resolve("moonlight.version-floor"), "5 " + HASH);
        assertThrows(GeneralSecurityException.class, () -> store.read(Id.MOONLIGHT, 1));
        assertThrows(GeneralSecurityException.class, () ->
                store.install(Id.MOONLIGHT, new ByteArrayInputStream(legacy), 1));
        assertThrows(GeneralSecurityException.class, () ->
                store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 4)), 1));
        store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 6)), 1);
        assertEquals(4, store.read(Id.MOONLIGHT, 1).manifest.hostApi);
    }

    @Test public void exportsOnlyExactCommittedIpv6VersionAndRejectsTamperedOrRemovedPackage() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        var store = new OfficialPluginStore(dir,key.getPublic(),"arm64-v8a");
        byte[] signed = pack(key,2,Id.IPV6);
        assertThrows(IOException.class, () -> store.exportIpv6(2));
        store.install(Id.IPV6,new ByteArrayInputStream(signed),1);
        assertArrayEquals(signed,store.exportIpv6(2));
        assertThrows(GeneralSecurityException.class, () -> store.exportIpv6(1));
        assertThrows(GeneralSecurityException.class, () -> store.exportIpv6(3));
        byte[] damaged = signed.clone();
        damaged[damaged.length-1] ^= 1;
        Files.write(dir.resolve("ipv6.oplugin"),damaged);
        assertThrows(GeneralSecurityException.class, () -> store.exportIpv6(2));
        store.install(Id.IPV6,new ByteArrayInputStream(signed),1);
        assertTrue(store.uninstall(Id.IPV6));
        assertThrows(IOException.class, () -> store.exportIpv6(2));
    }

    @Test public void carPluginsInstallUpgradeAndUninstallIndependently() throws Exception {
        var key = key();
        var store = new OfficialPluginStore(temp.newFolder().toPath(),key.getPublic(),"arm64-v8a");
        byte[] carPlay = pack(key,1000,Id.CARPLAY);
        byte[] iccoa = pack(key,1000,Id.ICCOA);
        store.install(Id.ICCOA,new ByteArrayInputStream(iccoa),1);
        assertArrayEquals(iccoa,store.exportPackage(Id.ICCOA,1000));
        assertFalse(store.exists(Id.CARPLAY));
        assertThrows(GeneralSecurityException.class, () ->
                store.install(Id.CARPLAY,new ByteArrayInputStream(iccoa),1));
        store.install(Id.CARPLAY,new ByteArrayInputStream(carPlay),1);
        store.install(Id.ICCOA,new ByteArrayInputStream(pack(key,2000,Id.ICCOA)),1);
        assertArrayEquals(carPlay,store.exportPackage(Id.CARPLAY,1000));
        assertThrows(GeneralSecurityException.class, () -> store.exportPackage(Id.ICCOA,1000));
        assertTrue(store.uninstall(Id.ICCOA));
        assertArrayEquals(carPlay,store.exportPackage(Id.CARPLAY,1000));
        assertThrows(GeneralSecurityException.class, () ->
                store.install(Id.ICCOA,new ByteArrayInputStream(iccoa),1));
        assertTrue(store.uninstall(Id.CARPLAY));
        assertFalse(store.exists(Id.ICCOA));
    }

    @Test public void installUpdateReadAndUninstall() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        OfficialPluginStore store = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        assertEquals(1, store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 1)), 1).version);
        assertEquals(2, store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 2)), 2).version);
        assertArrayEquals(CONTENT, store.read(Id.MOONLIGHT, 1).openPayload().readAllBytes());
        assertThrows(GeneralSecurityException.class, () -> store.install(Id.MOONLIGHT,
                new ByteArrayInputStream(pack(key, 1)), 1));
        assertEquals(2, store.read(Id.MOONLIGHT, 1).manifest.version);
        assertTrue(store.uninstall(Id.MOONLIGHT));
        assertThrows(IOException.class, () -> store.read(Id.MOONLIGHT, 1));
        OfficialPluginStore reopened = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        assertThrows(GeneralSecurityException.class, () -> reopened.install(Id.MOONLIGHT,
                new ByteArrayInputStream(pack(key, 1)), 1));
        assertEquals(2, reopened.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 2)), 1).version);
    }

    @Test public void badUpdatePreservesOldPackageAndDoesNotLeaveStaging() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        OfficialPluginStore store = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 1)), 1);
        byte[] bad = pack(key, 2);
        bad[bad.length - 1] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> store.install(Id.MOONLIGHT, new ByteArrayInputStream(bad), 1));
        assertEquals(1, store.read(Id.MOONLIGHT, 1).manifest.version);
        try (var files = Files.list(dir)) { assertEquals(2, files.count()); }
        Files.write(dir.resolve("moonlight.oplugin"), bad);
        assertThrows(GeneralSecurityException.class, () -> store.read(Id.MOONLIGHT, 1));
    }

    @Test public void damagedPackageCanBeRepairedWithoutDowngrade() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        OfficialPluginStore store = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        byte[] v2 = pack(key, 2);
        store.install(Id.MOONLIGHT, new ByteArrayInputStream(v2), 1);
        Files.write(dir.resolve("moonlight.oplugin"), new byte[]{1, 2, 3});
        assertThrows(IOException.class, () -> store.read(Id.MOONLIGHT, 1));
        assertThrows(GeneralSecurityException.class, () -> store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 1)), 1));
        Manifest repaired = store.install(Id.MOONLIGHT, new ByteArrayInputStream(v2), 1);
        assertEquals(2, repaired.version);
        assertFalse(repaired.beta);
        Path record = dir.resolve("moonlight.version-floor");
        assertEquals("2 " + HASH + " " + manifestDigest(repaired), Files.readString(record));
        // A verified beta commit would leave a distinct metadata fingerprint, even if payload matches.
        Manifest beta = new Manifest(repaired.id, repaired.version, repaired.hostApi, repaired.abi,
                repaired.size, repaired.sha256, true);
        Files.writeString(record, "2 " + HASH + " " + manifestDigest(beta));
        Files.write(dir.resolve("moonlight.pending"), v2);
        assertThrows(GeneralSecurityException.class, () -> store.read(Id.MOONLIGHT, 1));
        assertFalse(Files.exists(dir.resolve("moonlight.pending")));
        assertThrows(GeneralSecurityException.class, () ->
                store.install(Id.MOONLIGHT, new ByteArrayInputStream(v2), 1));
        assertTrue(store.uninstall(Id.MOONLIGHT));
        assertThrows(GeneralSecurityException.class, () -> store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 1)), 1));
    }

    @Test public void recoversCommittedPendingPackageButNotUncommittedUpdate() throws Exception {
        KeyPair key = key();
        Path dir = temp.newFolder().toPath();
        OfficialPluginStore store = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        store.install(Id.MOONLIGHT, new ByteArrayInputStream(pack(key, 1)), 1);
        Files.write(dir.resolve("moonlight.pending"), pack(key, 2));
        assertEquals(1, store.read(Id.MOONLIGHT, 1).manifest.version);
        assertFalse(Files.exists(dir.resolve("moonlight.pending")));
        Files.write(dir.resolve("moonlight.pending"), pack(key, 2));
        Files.writeString(dir.resolve("moonlight.version-floor"), "2 " + HASH);
        OfficialPluginStore reopened = new OfficialPluginStore(dir, key.getPublic(), "arm64-v8a");
        assertEquals(2, reopened.read(Id.MOONLIGHT, 1).manifest.version);
        assertFalse(Files.exists(dir.resolve("moonlight.pending")));
    }

    @Test public void rejectsTruncatedTrailingAndUntrustedContainers() throws Exception {
        KeyPair key = key();
        byte[] bytes = pack(key, 1);
        assertThrows(IOException.class, () -> OfficialPluginPackage.read(
                new ByteArrayInputStream(java.util.Arrays.copyOf(bytes, bytes.length - 1)),
                key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
        assertThrows(IOException.class, () -> OfficialPluginPackage.read(
                new ByteArrayInputStream(java.util.Arrays.copyOf(bytes, bytes.length + 1)),
                key.getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
        assertThrows(GeneralSecurityException.class, () -> OfficialPluginPackage.read(
                new ByteArrayInputStream(bytes), key().getPublic(), Id.MOONLIGHT, "arm64-v8a", 1));
    }
}
