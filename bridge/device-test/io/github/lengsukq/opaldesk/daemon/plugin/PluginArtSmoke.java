package io.github.lengsukq.opaldesk.daemon.plugin;

import io.github.lengsukq.opaldesk.daemon.contract.BridgeBuildConfig;
import java.io.File;
import java.io.FileInputStream;
import java.security.KeyFactory;
import java.nio.file.Files;
import java.util.Arrays;
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Runs in a temporary app_process, with no daemon, installed package store or service activation. */
public final class PluginArtSmoke {
    private static void verifyIndependentPackages(File root, OfficialPluginStore store,
                                                   Id first, Id second) throws Exception {
        for (Id id : new Id[]{first, second}) {
            var file = new File(root, id.value + ".oplugin");
            try (var input = new FileInputStream(file)) {
                var manifest = store.install(id, input, 1);
                if (!Arrays.equals(Files.readAllBytes(file.toPath()), store.exportPackage(id, manifest.version)))
                    throw new IllegalStateException("Incorrect connector package for " + id);
            }
        }
        if (!store.uninstall(first) || store.exists(first) || store.read(second, 1).manifest.id != second
                || !store.uninstall(second) || store.exists(second))
            throw new IllegalStateException("Plugin store did not isolate " + first + " and " + second);
    }

    public static void main(String[] args) throws Exception {
        if(args.length!=1)throw new IllegalArgumentException("Temporary test directory required");
        var key=KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(
                Base64.getDecoder().decode(BridgeBuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY)));
        if (!BridgeBuildConfig.PLUGIN_STORE_SUFFIX.startsWith("-lab-"))
            throw new IllegalStateException("Expected an isolated verification build");
        var root = new File(args[0]);
        var store = new OfficialPluginStore(new File(root, "trial-store").toPath(), key, "arm64-v8a");
        verifyIndependentPackages(root, store, Id.ICCOA, Id.CARPLAY);
        verifyIndependentPackages(root, store, Id.CARPLAY, Id.ICCOA);
        System.out.println("ART_STORE_PASS iccoa carplay both orders");
        for(var id:OfficialPluginVerifier.Id.values()){
            var path=new File(args[0],id.value+".oplugin");
            try(var input=new FileInputStream(path)){
                var pkg=OfficialPluginPackage.read(input,key,id,"arm64-v8a",1);
                try(var payload=pkg.openPayload()){
                    var code=OfficialPluginCodePayload.read(payload,id==OfficialPluginVerifier.Id.MOONLIGHT);
                    var entry=PluginCodeRuntime.prepareRegistered(id,code,pkg.manifest.hostApi);
                    if(entry.apiVersion()!=pkg.manifest.hostApi||entry.settings()==null)throw new IllegalStateException("Bad entry");
                    if (id.connector != null) {
                        // Simulate the Helper class path. Connector initialization cannot rely on
                        // daemon-only SDK classes, or on the provider's static state.
                        var parent = new ClassLoader(PluginArtSmoke.class.getClassLoader()) {
                            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                                if (name.startsWith("io.github.lengsukq.opaldesk.daemon.") &&
                                        !name.startsWith("io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector") &&
                                        !name.startsWith("io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionTransport") &&
                                        !name.endsWith(".ProjectionPairStore")) throw new ClassNotFoundException(name);
                                return super.loadClass(name,resolve);
                            }
                        };
                        var loader = new dalvik.system.InMemoryDexClassLoader(code.dexBuffer(), parent);
                        var type = Class.forName(id.connector, false, loader);
                        var connector = (io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionConnector)
                                type.getDeclaredConstructor().newInstance();
                        if (type.getClassLoader() != loader || connector.apiVersion() != pkg.manifest.hostApi)
                            throw new IllegalStateException("Connector mismatch");
                    }
                    if (id.connector != null)
                        ProjectionArtSmoke.verify((io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.ProjectionProvider) entry, id);
                    System.out.println("ART_SMOKE_PASS "+id.value+" api="+entry.apiVersion()+" settings="+entry.settings().options.size());
                }
            }
        }
    }
}
