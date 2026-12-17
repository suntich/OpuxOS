package io.github.lengsukq.opalcast.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lengsukq.opaldesk.l10n.AndroidLanguageSnapshot
import io.github.lengsukq.opaldesk.l10n.AndroidPackLocale
import io.github.lengsukq.opaldesk.l10n.LanguagePriority
import io.github.lengsukq.opaldesk.resourcepacks.AndroidResourcePacks
import io.github.lengsukq.opaldesk.resourcepacks.InstalledResourcePack
import io.github.lengsukq.opaldesk.resourcepacks.ResourceCatalogEntry
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackDownloads
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackState
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackStore
import io.github.lengsukq.opaldesk.resourcepacks.ResourcePackVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TARGET = "android-cast"
private val builtin = linkedMapOf("en" to "English", "zh-CN" to "简体中文")
private data class ReceiverResourceLibrary(
    val store: ResourcePackStore,
    val samples: List<ResourceCatalogEntry>,
    val downloads: ResourcePackDownloads?,
)

internal fun buildReceiverLanguagePacksView(activity: Activity, palette: OpalCastPalette): LinearLayout {
    val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val language = AndroidPackLocale.current() ?: return container
    container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        private var job: Job? = null
        override fun onViewAttachedToWindow(view: View) {
            job?.cancel()
            job = CoroutineScope(Dispatchers.Main.immediate).launch {
                try {
                    val library = withContext(Dispatchers.IO) {
                        val store = AndroidResourcePacks.get(activity, TARGET)
                        store.load()
                        ReceiverResourceLibrary(store, AndroidResourcePacks.samples(activity, TARGET),
                            AndroidResourcePacks.getDownloads(activity, TARGET))
                    }
                    ReceiverLanguageEditor(activity, palette, container, this, language, library).observe()
                } catch (canceled: CancellationException) { throw canceled }
                catch (_: Exception) {
                    container.addView(TextView(activity).apply { text = "Language packs unavailable · 语言包不可用" })
                }
            }
        }
        override fun onViewDetachedFromWindow(view: View) { job?.cancel(); job = null }
    })
    return container
}

private class ReceiverLanguageEditor(
    private val activity: Activity,
    private val palette: OpalCastPalette,
    private val view: LinearLayout,
    private val scope: CoroutineScope,
    private val language: AndroidPackLocale,
    private val library: ReceiverResourceLibrary,
) {
    private var busy = false
    private var status: TextView? = null
    private var zh = false

    suspend fun observe() {
        combine(language.state, library.store.state) { locale, packs -> locale to packs }.collect { (locale, packs) ->
            draw(locale, packs)
        }
    }

    private fun draw(snapshot: AndroidLanguageSnapshot, state: ResourcePackState) {
        val installed = state.installed.filter { it.pack.metadata.type == "language" }
        zh = snapshot.lookup.primaryTag.startsWith("zh")
        view.removeAllViews()
        view.layoutDirection = if (snapshot.isRightToLeft) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val names = builtin + snapshot.dictionaries.associate { it.tag to it.name }
        val priority = snapshot.priority
        addSpaced(line(language.text("language.fallback_help", "Set up to three languages; missing text falls through in order.",
            "最多选择三种语言，某条缺翻译时会按顺序回退。")), 2)
        addSpaced(button(language.text("language.follow_system", "Follow System", "跟随系统")) {
            applyPriority(LanguagePriority.of(emptyList()))
        }, 8)
        priority.requested(snapshot.systemTags).forEachIndexed { index, tag ->
            val name = names[tag] ?: LanguagePriority.variants(tag).firstNotNullOfOrNull {
                names[it] ?: LanguagePriority.builtin(it)?.let(names::get)
            } ?: "$tag · " + label("尚未安装", "Not installed")
            addSpaced(line((index + 1).toString() + " · " + name), 10)
            if (!priority.followsSystem) drawPriorityControls(priority, index)
        }
        if (priority.tags.size < LanguagePriority.MAX) names.filterKeys { it !in priority.tags }.forEach { (tag, name) ->
            addSpaced(button(language.text("language.add", "Add {name}", "添加 {name}", mapOf("name" to name))) {
                applyPriority(priority.add(tag))
            }, 6)
        }
        val locals = installed.associateBy { it.pack.metadata.id }
        library.samples.filter { it.metadata.type == "language" &&
            it.metadata.versionCode > (locals[it.metadata.id]?.pack?.metadata?.versionCode ?: 0L) }.forEach { pack ->
            addSpaced(button(label("安装内置语言包", "Install bundled language") + " · " + pack.metadata.title) {
                change { AndroidResourcePacks.installSample(activity, TARGET, pack.metadata.id) }
            }, 8)
        }
        drawRemote(state, locals)
        installed.forEach(::drawInstalled)
        status = line("").apply { visibility = View.GONE }.also { addSpaced(it, 8) }
    }

    private fun addSpaced(child: View, topDp: Int) {
        view.addView(child, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = OpalCastTheme.dp(activity, topDp)
        })
    }

    private fun drawRemote(state: ResourcePackState, installed: Map<String, InstalledResourcePack>) {
        val downloads = library.downloads ?: return
        addSpaced(button(label("刷新已审核语言目录", "Refresh verified catalog")) { change { downloads.refresh() } }, 8)
        val catalog = state.catalog ?: return
        catalog.entries.filter { row ->
            val meta = row.metadata
            TARGET in meta.targets && meta.type == "language" && meta.channel == "stable" &&
                ResourcePackVersion(meta.id, meta.versionCode) !in catalog.revoked &&
                meta.versionCode > (installed[meta.id]?.pack?.metadata?.versionCode ?: 0L)
        }.forEach { entry ->
            addSpaced(line(entry.metadata.title + " · " + entry.metadata.publisher), 10)
            addSpaced(button(label("验证并安装", "Verify & install")) {
                change { downloads.install(entry, "stable") }
            }, 6)
        }
    }

    private fun drawPriorityControls(priority: LanguagePriority, index: Int) {
        val actions = mutableListOf<View>()
        if (index > 0) actions += button(label("上移", "Move up")) { applyPriority(priority.move(index, -1)) }
        if (index < priority.tags.lastIndex)
            actions += button(label("下移", "Move down")) { applyPriority(priority.move(index, 1)) }
        actions += button(label("移除", "Remove")) { applyPriority(priority.remove(priority.tags[index])) }
        addSpaced(OpalCastTheme.buildActionStrip(activity, *actions.toTypedArray()), 6)
    }

    private fun drawInstalled(pack: InstalledResourcePack) {
        val meta = pack.pack.metadata
        val count = pack.pack.content.getJSONObject("messages").keys().asSequence().count { it.startsWith("$TARGET.") }
        addSpaced(line(meta.title + " · " + label("$count 条译文", "$count translations")), 10)
        val active = if (pack.enabled) label("停用", "Disable") else label("启用", "Enable")
        addSpaced(OpalCastTheme.buildActionStrip(activity,
            button(active) { change { library.store.setEnabled(meta.id, !pack.enabled) } },
            button(label("卸载…", "Uninstall…")) { confirmUninstall(meta.id) }), 6)
        if (pack.canRollback) addSpaced(button(label("恢复上一已验证版本", "Restore last verified version")) {
            change { library.store.rollback(meta.id) }
        }, 6)
    }

    private fun confirmUninstall(id: String) {
        OpalCastTheme.dialogBuilder(activity)
            .setTitle(label("卸载语言包", "Uninstall language pack"))
            .setMessage(label("卸载语言包？语言优先级会保留。", "Uninstall this pack? Language order will be kept."))
            .setPositiveDanger(true)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(label("卸载", "Uninstall")) { _, _ -> change { library.store.uninstall(id) } }
            .show()
    }

    private fun applyPriority(priority: LanguagePriority) {
        if (busy || language.state.value.priority == priority) return
        language.setPriority(priority)
        // Receiver settings are an Activity. Native views rebuild from the new app preference.
        activity.recreate()
    }

    private fun button(title: String, click: () -> Unit): TextView =
        OpalCastTheme.buildPillButton(activity, title, palette.chipBg, palette.inkPrimary, palette.border, bold = false, onClick = click)

    private fun line(value: String): TextView = TextView(activity).apply {
        text = value
        setTextColor(palette.inkPrimary)
        textSize = 12.5f
    }

    private fun setStatusText(value: String) {
        status?.apply {
            text = value
            visibility = if (value.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun change(action: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            setStatusText(label("正在验证资源…", "Verifying resources…"))
            try {
                withContext(Dispatchers.IO) { action() }
                setStatusText("")
            } catch (canceled: CancellationException) { throw canceled }
            catch (_: Exception) { setStatusText(label("操作失败，原有文本保留。", "Could not finish. Existing text is kept.")) }
            finally { busy = false }
        }
    }

    private fun label(chinese: String, english: String): String = if (zh) chinese else english
}
