package io.github.lengsukq.opaldesk.plugins

import dalvik.system.InMemoryDexClassLoader
import io.github.lengsukq.opaldesk.BuildConfig
import io.github.lengsukq.opaldesk.daemon.plugin.*
import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Independently verifies the committed package before resolving any Helper entry. */
internal fun verifiedPluginLoader(id:OfficialPluginVerifier.Id, version:Long, bytes:ByteArray, parent:ClassLoader):ClassLoader {
    require(version > 0 && id.nativeLibrary == null && bytes.size in 1..id.maxDownloadBytes)
    val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(
        Base64.getDecoder().decode(BuildConfig.OFFICIAL_PLUGIN_PUBLIC_KEY)))
    val pkg = OfficialPluginPackage.read(ByteArrayInputStream(bytes),key,id,id.abi,version)
    require(pkg.manifest.version == version && pkg.manifest.abi == id.abi &&
        pkg.manifest.size <= OfficialPluginCodePayload.maxPayload(id))
    val payload = pkg.openPayload().use { OfficialPluginCodePayload.read(it,false) }
    return InMemoryDexClassLoader(payload.dexBuffer(),parent)
}
