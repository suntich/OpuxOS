package io.github.lengsukq.opaldesk

import android.os.Parcel
import android.os.ParcelFileDescriptor
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginStatus
import io.github.lengsukq.opaldesk.daemon.plugin.OfficialPluginVerifier.Id
import io.github.lengsukq.opaldesk.protocol.BridgeProtocol
import java.io.File

internal data class OfficialPluginState(private val entries: Map<Id, OfficialPluginStatus> = emptyMap()) {
    operator fun get(id: Id) = entries[id] ?: OfficialPluginStatus.ABSENT
    val supported get() = get(Id.MOONLIGHT).supported
    val restartRequired get() = get(Id.MOONLIGHT).restartRequired
    val ipv6Supported get() = get(Id.IPV6).supported
    val ipv6Version get() = get(Id.IPV6).version
    val ipv6Bundled get() = get(Id.IPV6).bundled
}

// An older running daemon ignores the request marker until reactivation.
private fun Parcel.readPluginState(requireChannels: Boolean): OfficialPluginState? {
    if (dataAvail() < 4) return OfficialPluginState()
    val first = readInt()
    if (first == OfficialPluginStatus.FORMAT) {
        if (dataAvail() !in 4..(OfficialPluginStatus.MAX_BYTES + 4)) return OfficialPluginState()
        return try {
            val statuses = OfficialPluginStatus.decode(createByteArray())
            if (dataAvail() == 0) OfficialPluginState(statuses) else OfficialPluginState()
        } catch (_: java.io.IOException) { OfficialPluginState() }
    }
    // A pre-channel daemon answers an unfamiliar request with its legacy shape.
    if (requireChannels && first in 0..1) return null
    if (first !in 0..1 || dataAvail() !in setOf(32, 44)) return OfficialPluginState()
    val moonVersion = readLong()
    val restart = readInt() != 0
    val ipv6Supported = readInt() != 0
    val ipv6Version = readLong()
    val moonBundled = readInt() != 0
    val ipv6Bundled = readInt() != 0
    val entries = mutableMapOf(
        Id.MOONLIGHT to OfficialPluginStatus(moonVersion, first != 0, moonBundled, restart),
        Id.IPV6 to OfficialPluginStatus(ipv6Version, ipv6Supported, ipv6Bundled, false),
    )
    if (dataAvail() == 12) {
        val labSupported = readInt() != 0
        entries[Id.CARPLAY] = OfficialPluginStatus(readLong(), labSupported, false, false)
    }
    return OfficialPluginState(entries)
}

internal fun BridgeClient.officialPluginState(): OfficialPluginState {
    val svc = getService() ?: return OfficialPluginState()
    fun query(channels: Boolean) = transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_STATE, false, {
        it.writeInt(OfficialPluginStatus.FORMAT)
        if (channels) it.writeInt(OfficialPluginStatus.CHANNEL_CAPABILITY)
    }) { it.readPluginState(channels) }
    return query(true) ?: query(false) ?: OfficialPluginState()
}

internal data class PluginSettingChoice(val value: String, val zh: String, val en: String)

internal data class PluginSettingOption(
    val id: String, val kind: String, val titleZh: String, val titleEn: String,
    val descriptionZh: String, val descriptionEn: String,
    val value: String = "", val min: Int = 0, val max: Int = 0, val step: Int = 0,
    val choices: List<PluginSettingChoice> = emptyList(),
) {
    fun title(zh: Boolean) = if (zh) titleZh else titleEn
    fun description(zh: Boolean) = if (zh) descriptionZh else descriptionEn
}

internal fun BridgeClient.readOfficialPluginSettings(id: String, version: Long): List<PluginSettingOption>? {
    val svc = getService() ?: return null
    return transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_SETTINGS, false, { it.writeString(id); it.writeLong(version) }) { r ->
        val count = r.readInt()
        if (count !in 0..16) null else List(count) {
            val base = PluginSettingOption(r.readString().orEmpty(), r.readString().orEmpty(),
                r.readString().orEmpty(), r.readString().orEmpty(), r.readString().orEmpty(), r.readString().orEmpty())
            val value = r.readString().orEmpty()
            val min = r.readInt()
            val max = r.readInt()
            val step = r.readInt()
            val choiceCount = r.readInt()
            require(choiceCount in 0..8)
            base.copy(value = value, min = min, max = max, step = step, choices = List(choiceCount) {
                PluginSettingChoice(r.readString().orEmpty(), r.readString().orEmpty(), r.readString().orEmpty())
            })
        }.takeIf { list -> list.map { it.id }.distinct().size == list.size &&
            list.all { it.id.matches(Regex("[a-z][a-z0-9_]{0,47}")) &&
                it.kind in setOf("INFO", "SECTION", "HOST_PANEL", "SWITCH", "SELECT", "SLIDER", "INPUT", "ACTION") &&
                it.titleZh.length in 1..80 && it.titleEn.length in 1..80 &&
                it.descriptionZh.length <= 300 && it.descriptionEn.length <= 300 &&
                it.value.length <= 256 && when (it.kind) {
                    "SWITCH" -> it.value in setOf("true","false")
                    "SELECT" -> it.choices.isNotEmpty() && it.choices.map { c -> c.value }.distinct().size == it.choices.size &&
                        it.choices.any { c -> c.value == it.value } && it.choices.all { c ->
                            c.value.length in 1..48 && c.zh.length in 1..48 && c.en.length in 1..48 }
                    "SLIDER" -> it.min >= -100000 && it.max <= 100000 && it.min < it.max && it.step > 0 &&
                        (it.max-it.min)%it.step == 0 && (it.max-it.min)/it.step <= 1000 &&
                        it.value.toIntOrNull()?.let { n -> n in it.min..it.max && (n-it.min)%it.step == 0 } == true
                    "INPUT" -> it.max in 1..256 && it.value.length <= it.max
                    "ACTION" -> it.id == "reset_settings"
                    else -> true
                } } }
    }
}

internal fun BridgeClient.changeOfficialPluginSetting(id: String, version: Long, option: String, value: String): String {
    if (value.length > 256) return "invalid_setting"
    val svc = getService() ?: return "unavailable"
    return transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_SETTING_CHANGE, false, {
        it.writeString(id); it.writeLong(version); it.writeString(option); it.writeString(value)
    }) { it.readString() ?: "unavailable" } ?: "unavailable"
}

internal fun BridgeClient.exportOfficialIpv6(version: Long): ByteArray? {
    if (version <= 0) return null
    val svc = getService() ?: return null
    return transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_EXPORT_IPV6, false, { it.writeLong(version) }) {
        if (it.dataAvail() > 256 * 1024 + 8) null
        else it.createByteArray()?.takeIf { bytes -> bytes.size in 1..256 * 1024 }
    }
}

internal fun BridgeClient.verifyOfficialPluginManifest(id: String, header: ByteArray): Long {
    if (header.size > 2048) return -1
    val svc = getService() ?: return -1
    return transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_VERIFY_MANIFEST, false, {
        it.writeString(id)
        it.writeByteArray(header)
    }) { it.readLong() } ?: -1
}

internal fun BridgeClient.installOfficialPlugin(id: String, file: File, expectedHeader: ByteArray): String {
    if (expectedHeader.isEmpty() || expectedHeader.size > 2048) return "invalid_package"
    val svc = getService() ?: return "unavailable"
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_INSTALL, false, {
            it.writeString(id)
            it.writeByteArray(expectedHeader)
            it.writeFileDescriptor(descriptor.fileDescriptor)
        }) { it.readString() ?: "unavailable" } ?: "unavailable"
    }
}

internal fun BridgeClient.uninstallOfficialPlugin(id: String): String {
    val svc = getService() ?: return "unavailable"
    return transact(svc, BridgeProtocol.Tx.OFFICIAL_PLUGIN_UNINSTALL, false, { it.writeString(id) }) {
        it.readString() ?: "unavailable"
    } ?: "unavailable"
}

internal fun BridgeClient.connectorBytes(id:Id, version:Long):ByteArray {
    require(id.connector != null)
    val svc = checkNotNull(getService())
    val (length, reader) = checkNotNull(transact(svc,BridgeProtocol.Tx.PROJECTION_CONNECTOR,false,{
        it.writeString(id.value)
        it.writeLong(version)
    }) {
        val size = it.readInt()
        require(size in 1..id.maxDownloadBytes)
        size to checkNotNull(it.readFileDescriptor())
    })
    return java.io.DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(reader)).use {
        ByteArray(length).also { bytes -> it.readFully(bytes); check(it.read() == -1) }
    }
}

internal fun BridgeClient.project(id:Id, version:Long, width:Int, height:Int, fps:Int,
                                  media:ParcelFileDescriptor):ParcelFileDescriptor? {
    val svc = getService() ?: return null
    val pair = ParcelFileDescriptor.createSocketPair()
    val started = pair[1].use { control ->
        transact(svc, BridgeProtocol.Tx.PROJECTION_START,false,{
            it.writeString(id.value)
            it.writeLong(version)
            it.writeInt(width)
            it.writeInt(height)
            it.writeInt(fps)
            it.writeFileDescriptor(media.fileDescriptor)
            it.writeFileDescriptor(control.fileDescriptor)
        }) { it.readInt() == 1 }
    }
    if (started == true) return pair[0]
    pair[0].close()
    return null
}
