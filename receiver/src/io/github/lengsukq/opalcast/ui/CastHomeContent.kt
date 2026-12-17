package io.github.lengsukq.opalcast.ui

import io.github.lengsukq.opaldesk.l10n.packString

import io.github.lengsukq.opaldesk.l10n.packText

import io.github.lengsukq.opaldesk.net.Ipv6QrScanActivity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.text.TextWatcher
import android.text.Editable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.github.lengsukq.opalcast.BuildConfig
import io.github.lengsukq.opalcast.R
import io.github.lengsukq.opalcast.compat.AndroidApiCompat
import io.github.lengsukq.opalcast.net.OpalCastClient
import io.github.lengsukq.opalcast.net.BackgroundDevicePool
import io.github.lengsukq.opalcast.net.PeerDiscoveryManager
import io.github.lengsukq.opalcast.net.UsbTetherDiscovery
import io.github.lengsukq.opalcast.prefs.ReceiverPrefs
import kotlin.math.min
import io.github.lengsukq.opalcast.ui.CastHomeActivity.Companion.REQ_LOCAL_NET
import io.github.lengsukq.opalcast.ui.CastHomeActivity.Companion.REQ_IPV6_QR

internal fun CastHomeActivity.buildContent() {
    val pal = OpalCastTheme.resolve(this)
    val chinese = resources.configuration.locale.language == "zh"
    recentRenderKey = null
    discoveredRenderKey = null
    usbRenderKey = null

    rootScroll = ScrollView(this).apply {
        setBackgroundColor(Color.TRANSPARENT)
        isFillViewport = true
        clipToPadding = true
    }
    val wide = resources.configuration.screenWidthDp >= 720 * resources.configuration.fontScale.coerceAtLeast(1f)
    val shell: ViewGroup = if (wide) {
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = OpalCastTheme.ambientCanvasBackground(this@buildContent, pal)
        }
    } else {
        FrameLayout(this).apply {
            background = OpalCastTheme.ambientCanvasBackground(this@buildContent, pal)
        }
    }
    AndroidApiCompat.applySafeAreaPadding(shell)

    contentColumn = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), if (wide) dp(24) else dp(86))
    }

    // ---- OpalDesk-Style Compact Large Title Header ----
    val headerBlock = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.featureSurface(this@buildContent, pal)
        setPadding(dp(18), dp(17), dp(18), dp(16))
    }
    val headerTopRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val headerTitleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val headerTitleText = TextView(this).apply {
        text = packString(R.string.app_name)
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 31f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    val headerSubtitleText = TextView(this).apply {
        text = packString(R.string.home_subtitle)
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    }
    headerTitleCol.addView(headerTitleText)
    headerTitleCol.addView(
        headerSubtitleText,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(2)
        },
    )
    headerTopRow.addView(headerTitleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    headerTopRow.addView(
        OpalCastTheme.buildBadge(this, "v${BuildConfig.VERSION_NAME}", pal.chipBg, pal.inkSecondary, pal.border),
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        },
    )
    headerBlock.addView(headerTopRow)

    val hwSummary = AndroidApiCompat.probeLocalHardwareDecoders()
    val abiInfo = AndroidApiCompat.primaryAbiInfo()
    val abiLabel = when {
        abiInfo == null -> packString(R.string.home_abi_unknown)
        abiInfo.is64Bit -> packString(R.string.home_abi_64_fmt, abiInfo.abi)
        else -> packString(R.string.home_abi_32_fmt, abiInfo.abi)
    }
    val apiLabel = packString(R.string.home_api_badge_fmt, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
    val codecTag = when {
        hwSummary.hasHardwareHevc -> packString(R.string.home_codec_badge_hevc_h264)
        hwSummary.hasHardwareAvc -> packString(R.string.home_codec_badge_h264_fallback)
        else -> packString(R.string.home_codec_badge_sw)
    }

    val headerPillsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
    val headerPillsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val qqPill = OpalCastTheme.buildStatusPill(this, pal, packString(R.string.home_join_qq_badge), pal.accent) {
        joinCastCommunityQqChannel(this@buildContent)
    }
    val hwPills = listOf(
        OpalCastTheme.buildStatusPill(this, pal, codecTag, pal.emerald),
        OpalCastTheme.buildStatusPill(this, pal, abiLabel, pal.accent),
        OpalCastTheme.buildStatusPill(this, pal, apiLabel, pal.secondaryAccent),
    )
    headerPillsRow.addView(qqPill)
    hwPills.forEach { pill ->
        headerPillsRow.addView(
            pill,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6)
            },
        )
    }
    headerPillsScroll.addView(headerPillsRow)
    headerBlock.addView(
        headerPillsScroll,
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )
    contentColumn.addView(headerBlock)
    contentColumn.addView(buildFeedbackUnreadBanner(this, pal), cardMargins())

    // ---- Android 17 Local Network Permission Banner ----
    localNetBanner = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = OpalCastTheme.roundedDrawable(this@buildContent, pal.amberSoft, 16, pal.amber, 1f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        visibility = View.GONE
    }
    localNetBanner.addView(
        TextView(this).apply {
            text = packString(R.string.home_local_net_banner)
            setTextColor(pal.inkPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    localNetBanner.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.home_local_net_grant), pal.amber, Color.WHITE) {
            AndroidApiCompat.requestRuntimePermissions(
                this,
                arrayOf(AndroidApiCompat.PERMISSION_ACCESS_LOCAL_NETWORK),
                REQ_LOCAL_NET,
            )
        },
    )
    contentColumn.addView(localNetBanner, cardMargins())

    // ---- Active Floating Window Banner ----
    activeFloatingBanner = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = OpalCastTheme.roundedDrawable(this@buildContent, pal.accentSoft, 16, pal.accentBorder, 1f)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        visibility = View.GONE
    }
    activeFloatingTitle = TextView(this).apply {
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    activeFloatingBanner.addView(activeFloatingTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    activeFloatingBanner.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.home_floating_close), pal.dangerSoft, pal.danger, pal.danger) {
            FloatingCastService.stop(this)
        },
    )
    contentColumn.addView(activeFloatingBanner, cardMargins())

    // ---- Compact Floating Capsule Navigation Bar ----
    val workspaceTabs = LinearLayout(this).apply {
        orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        background = OpalCastTheme.floatingBarSurface(this@buildContent, pal, if (wide) 22 else 30)
        elevation = dp(if (pal.isDark) 22 else 18).toFloat()
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }

    val deviceWorkspace = LinearLayout(this).apply {
        orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
    }
    val deviceColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val connectionColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val settingsColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun workspaceColumnParams(first: Boolean) = if (wide) {
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (first) marginEnd = dp(10)
        }
    } else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    deviceWorkspace.addView(deviceColumn, workspaceColumnParams(true))
    deviceWorkspace.addView(connectionColumn, workspaceColumnParams(false))
    contentColumn.addView(deviceWorkspace)
    contentColumn.addView(settingsColumn)
    val diagnosticsColumn = buildCastDiagnosticsPanel(this, pal)
    contentColumn.addView(diagnosticsColumn)
    deviceDetail = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    contentColumn.addView(deviceDetail)

    val navSpecs = listOf(
        OpalCastTheme.CastIcon.DISCOVER to (packText("ui.cast_home_content.discover.6baebc87", "Discover", "发现", chinese)),
        OpalCastTheme.CastIcon.SETTINGS to (packText("ui.cast_home_content.settings.b274d785", "Settings", "设置", chinese)),
        OpalCastTheme.CastIcon.LOGS to (packText("ui.cast_home_content.logs.f33fc4af", "Logs", "日志", chinese)),
    )
    val tabViews = navSpecs.map { (icon, label) ->
        val iconHolder = LinearLayout(this).apply {
            orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            isClickable = true
            isFocusable = true
            setPadding(dp(if (wide) 10 else 3), dp(5), dp(if (wide) 10 else 3), dp(5))
        }
        val textView = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
        }
        Triple(iconHolder, icon, textView)
    }
    fun selectWorkspacePage(page: Int) {
        workspacePage = page
        headerTitleText.text = when (page) {
            0 -> packString(R.string.app_name)
            1 -> packString(R.string.home_settings_title)
            else -> packString(R.string.feedback_title)
        }
        headerSubtitleText.text = when (page) {
            0 -> packString(R.string.home_subtitle)
            1 -> packString(R.string.home_settings_subtitle)
            else -> packText("ui.cast_home_content.diagnostics_feedback_tracking.3be48ba5", "Diagnostics, feedback & tracking", "诊断、问题反馈与处理进度", chinese)
        }
        hwPills.forEach { it.visibility = if (page == 1) View.VISIBLE else View.GONE }
        headerBlock.visibility = if (page == 0 && selectedDevice != null) View.GONE else View.VISIBLE
        syncWorkspaceBackCallback()
        deviceWorkspace.visibility = if (page == 0 && selectedDevice == null) View.VISIBLE else View.GONE
        deviceDetail.visibility = if (page == 0 && selectedDevice != null) View.VISIBLE else View.GONE
        settingsColumn.visibility = if (page == 1) View.VISIBLE else View.GONE
        diagnosticsColumn.visibility = if (page == 2) View.VISIBLE else View.GONE
        tabViews.forEachIndexed { index, (container, icon, labelView) ->
            val selected = index == page
            val tint = if (selected) pal.accent else pal.inkMuted
            container.isSelected = selected
            container.removeAllViews()
            container.addView(
                OpalCastTheme.buildIconView(this, icon, tint, 18),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (wide) marginEnd = dp(6) else bottomMargin = dp(2)
                },
            )
            labelView.setTextColor(tint)
            labelView.typeface = Typeface.create("sans-serif-medium", if (selected) Typeface.BOLD else Typeface.NORMAL)
            container.addView(labelView)
            fun updateNavBackground(focused: Boolean) {
                val bg = if (selected) pal.accentSoft else Color.TRANSPARENT
                val border = if (focused) pal.accent else Color.TRANSPARENT
                container.background = if (selected && !focused) {
                    OpalCastTheme.featureSurface(this, pal, 20)
                } else {
                    OpalCastTheme.roundedDrawable(this, bg, 20, border, if (focused) 2f else 0f)
                }
            }
            container.setOnFocusChangeListener { _, focused -> updateNavBackground(focused) }
            updateNavBackground(container.hasFocus())
        }
    }
    tabViews.forEachIndexed { index, (container, _, _) ->
        val lp = if (wide) {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (index > 0) topMargin = dp(4)
            }
        } else {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = dp(4)
            }
        }
        workspaceTabs.addView(container, lp)
        container.setOnClickListener {
            if (index == workspacePage && index == 0 && selectedDevice != null) {
                navigateWorkspaceBack()
            } else {
                pageScroll[workspacePage] = rootScroll.scrollY
                selectWorkspacePage(index)
                rootScroll.post { rootScroll.scrollTo(0, pageScroll[index]) }
            }
        }
    }
    selectPage = ::selectWorkspacePage
    selectWorkspacePage(workspacePage)

    // ---- Discovered Nearby Host Devices Section ----
    val discoverCard = buildSectionCard(pal, packString(R.string.home_discover_title), packString(R.string.home_discover_subtitle)) { headerRow ->
        headerRow.addView(
            OpalCastTheme.buildIconButton(
                this,
                pal,
                OpalCastTheme.CastIcon.REFRESH,
                packString(R.string.common_refresh),
                bgColor = pal.chipBg,
                tintColor = pal.inkSecondary,
                borderColor = pal.border,
                sizeDp = 48,
                iconDp = 15,
            ) {
                PeerDiscoveryManager.restartBrowsing(this)
                Toast.makeText(this, packString(R.string.home_discover_rescan_toast), Toast.LENGTH_SHORT).show()
            },
        )
    }

    discoverCard.addView(EditText(this).apply {
        hint = packString(R.string.workspace_device_search)
        setTextColor(pal.inkPrimary)
        setHintTextColor(pal.inkMuted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        minHeight = dp(48)
        isSingleLine = true
        setText(deviceQuery)
        background = OpalCastTheme.roundedDrawable(this@buildContent, pal.inputBg, 99, pal.border, 1f)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                deviceQuery = s?.toString().orEmpty()
                refreshDevices()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(8)
    })

    val layoutItems = listOf(
        0 to packString(R.string.workspace_list),
        1 to packString(R.string.workspace_grid),
        2 to packString(R.string.workspace_large),
    )
    discoverCard.addView(
        OpalCastTheme.buildSegmentedTrack(this, pal, layoutItems, deviceLayout) { mode ->
            if (deviceLayout != mode) {
                deviceLayout = mode
                ReceiverPrefs.setWorkspaceLayout(this, mode)
                rebuildUi()
            }
        },
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        },
    )
    peersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    discoverCard.addView(peersContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(10)
    })
    recentContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    discoverCard.addView(recentContainer, discoverCard.indexOfChild(peersContainer), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(10)
    })
    deviceColumn.addView(discoverCard, tightCardMargins())

    val usbAdbCard = buildSectionCard(pal, packString(R.string.usb_adb_forward_title), packString(R.string.usb_adb_forward_hint)) { row ->
        row.addView(OpalCastTheme.buildPillButton(this, packText("ui.cast_home_content.connect.f9835d9c", "Connect", "连接", chinese), pal.accentSoft, pal.accent, bold = true) {
        io.github.lengsukq.opaldesk.net.UsbAdbForwardRoutes.choose(this,
            packString(R.string.usb_adb_forward_title), packString(R.string.usb_adb_forward_empty),
            object : io.github.lengsukq.opaldesk.net.UsbAdbForwardRoutes.Callback {
                override fun connected(host: String, label: String) {
                    if (!isFinishing && !isDestroyed) showDeviceWorkspace(label, host, 19878, "usb-adb")
                }
                override fun failed(reason: String) {
                    if (!isFinishing && !isDestroyed) Toast.makeText(this@buildContent, reason, Toast.LENGTH_LONG).show()
                }
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    deviceColumn.addView(usbAdbCard, cardMargins())

    // ---- Optional USB Tethering Beta Card ----
    usbSectionCard = buildSectionCard(pal, packString(R.string.home_usb_title), packString(R.string.home_usb_disclaimer)) { headerRow ->
        headerRow.addView(
            OpalCastTheme.buildIconButton(
                this,
                pal,
                OpalCastTheme.CastIcon.REFRESH,
                packString(R.string.home_usb_probe),
                bgColor = pal.chipBg,
                tintColor = pal.inkSecondary,
                borderColor = pal.border,
                sizeDp = 48,
                iconDp = 15,
            ) {
                UsbTetherDiscovery.triggerScanAsync()
            },
        )
    }
    usbScanStatus = TextView(this).apply {
        setTextColor(pal.inkMuted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
    }
    usbSectionCard.addView(usbScanStatus, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    })
    usbPeersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    usbSectionCard.addView(usbPeersContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    })
    usbSectionCard.visibility = View.GONE
    deviceColumn.addView(usbSectionCard, cardMargins())

    // ---- Manual IP:Port Connect Section (Clear Primary / Secondary Hierarchy) ----
    val manualCard = buildSectionCard(pal, packString(R.string.home_manual_title), packString(R.string.home_manual_subtitle))
    val manualInputRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    manualInput = EditText(this).apply {
        hint = packString(R.string.home_manual_hint)
        setHintTextColor(pal.inkMuted)
        setTextColor(pal.inkPrimary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        minHeight = dp(48)
        isSingleLine = true
        background = OpalCastTheme.roundedDrawable(this@buildContent, pal.inputBg, 99, pal.border, 1f)
        setPadding(dp(12), dp(9), dp(12), dp(9))
    }
    manualInputRow.addView(
        manualInput,
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
    )
    manualInputRow.addView(
        OpalCastTheme.buildIconButton(
            this,
            pal,
            OpalCastTheme.CastIcon.QR_SCAN,
            packString(R.string.home_ipv6_scan_qr),
            bgColor = pal.secondarySoft,
            tintColor = pal.secondaryAccent,
            borderColor = pal.secondaryAccent,
            sizeDp = 48,
            iconDp = 18,
        ) {
            startActivityForResult(Intent(this, Ipv6QrScanActivity::class.java).apply {
                putExtra(Ipv6QrScanActivity.EXTRA_HINT, packString(R.string.home_ipv6_scan_hint))
                putExtra(Ipv6QrScanActivity.EXTRA_ERROR, packString(R.string.home_ipv6_camera_error))
            }, REQ_IPV6_QR)
        },
    )
    manualCard.addView(manualInputRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(8)
    })

    val manualActions = OpalCastTheme.buildActionStrip(this,
        OpalCastTheme.buildPillButton(this, packString(R.string.home_action_cast_desktop), pal.accentSoft, pal.accent) {
            connectManual(OpalCastClient.DISPLAY_MODE_DEX)
        },
        OpalCastTheme.buildPillButton(this, packString(R.string.home_action_mirror), pal.chipBg, pal.inkPrimary, bold = false) {
            connectManual(OpalCastClient.DISPLAY_MODE_MIRROR)
        },
        OpalCastTheme.buildPillButton(this, packString(R.string.home_action_app_window), pal.chipBg, pal.inkPrimary, bold = false) {
            openManualAppPicker()
        },
    )
    manualCard.addView(manualActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(10)
    })
    connectionColumn.addView(manualCard, tightCardMargins())

    // ---- All Devices Tools Card (2-per-row) ----
    val allDevicesCard = buildSectionCard(pal, packString(R.string.cast_all_devices), packString(R.string.cast_all_devices_hint))
    val allDevicesBtns = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    allDevicesBtns.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.remote_files_all_tasks), pal.chipBg, pal.inkPrimary, pal.border, bold = false) {
            startActivity(Intent(this, RemoteTransfersActivity::class.java))
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) },
    )
    allDevicesBtns.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.device_notifications), pal.chipBg, pal.inkPrimary, pal.border, bold = false) {
            startActivity(Intent(this, DeviceNotificationsActivity::class.java))
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
    )
    allDevicesCard.addView(allDevicesBtns, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(10)
    })
    connectionColumn.addView(allDevicesCard, cardMargins())

    // ---- Settings Tab: Grouped OpalDesk-Style Glass Sections ----
    settingsSearch = EditText(this).apply {
        hint = packString(R.string.workspace_settings_search)
        setTextColor(pal.inkPrimary)
        setHintTextColor(pal.inkMuted)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        minHeight = dp(48)
        isSingleLine = true
        background = OpalCastTheme.roundedDrawable(this@buildContent, pal.inputBg, 99, pal.border, 1f)
        setPadding(dp(12), dp(9), dp(12), dp(9))
    }
    settingsColumn.addView(settingsSearch, cardMargins())

    // 1. Video & Decoding Card
    val videoSectionTitle = OpalCastTheme.buildSectionTitle(
        this,
        pal,
        packText("ui.cast_home_content.quality_performance.775460b1", "Quality & performance", "画质与性能", chinese),
    )
    val videoCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.homeSurface(this@buildContent, pal)
        elevation = dp(4).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    codecStatusText = TextView(this).apply {
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
    }
    videoCard.addView(codecStatusText)
    val codecSelector = if (ReceiverPrefs.isAv1ExperimentEnabled(this)) buildCastLabsLink(pal, CastLabTarget.AV1)
        else buildCodecSelectorRow(pal)
    videoCard.addView(codecSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(8)
    })
    val fpsSelector = buildCastFrameRateSelector(this, pal)
    videoCard.addView(fpsSelector, cardMargins())
    val rate = ReceiverPrefs.getPreferredBitrateKbps(this)
    val value = if (rate == 0) packString(R.string.workspace_auto) else "${rate / 1000} Mbps"
    val bitrateLabel = TextView(this).apply {
        text = packText("ui.cast_home_content.default_bitrate_arg1_applies_next.0d067a56", "Default bitrate · {arg1}\nApplies next session. Lower it on unstable networks.", "默认码率 · {arg1}\n下次投屏生效。网络不稳定时可降低码率。", chinese, mapOf("arg1" to io.github.lengsukq.opaldesk.l10n.packArgument(value)))
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
    }
    videoCard.addView(bitrateLabel, cardMargins())
    val bitrateSelector = buildCastBitrateSelectorRow(this, pal) { rebuildUi() }
    videoCard.addView(bitrateSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    })

    // 2. Appearance & Language Card
    val appearanceSectionTitle = OpalCastTheme.buildSectionTitle(
        this,
        pal,
        packText("ui.cast_home_content.appearance_language.67ce452d", "Appearance & Language", "外观与语言", chinese),
    )
    val appearanceCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.homeSurface(this@buildContent, pal)
        elevation = dp(4).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    val themeLabel = TextView(this).apply {
        text = packString(R.string.home_theme_label)
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
    }
    appearanceCard.addView(themeLabel, tightCardMargins())
    val themeSelector = buildThemeSelectorRow(pal)
    appearanceCard.addView(themeSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    })
    val languageLabel = TextView(this).apply {
        text = packString(R.string.home_language_label)
        setTextColor(pal.inkSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
    }
    appearanceCard.addView(languageLabel, tightCardMargins())
    val languageSelector = buildLanguageSelectorRow(pal)
    appearanceCard.addView(languageSelector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(6)
    })

    val toolbarSettings = buildCastHandleSettings(this, pal)
    appearanceCard.addView(toolbarSettings, tightCardMargins())

    // 3. Connection & Security Card
    val securitySectionTitle = OpalCastTheme.buildSectionTitle(
        this,
        pal,
        "${packString(R.string.workspace_connection_category)} · ${packString(R.string.workspace_security_category)}",
    )
    val securityCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = OpalCastTheme.homeSurface(this@buildContent, pal)
        elevation = dp(4).toFloat()
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }
    val footerRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val shortCert = BuildConfig.RECEIVER_CERT_SHA256.take(12).uppercase().ifBlank { "LOCAL" }
    footerRow.addView(
        TextView(this).apply {
            text = packString(R.string.home_footer_cert_fmt, BuildConfig.VERSION_NAME, shortCert)
            setTextColor(pal.inkMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        },
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) },
    )
    footerRow.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.home_clear_trusted), pal.chipBg, pal.inkSecondary, pal.border, bold = false) {
            OpalCastTheme.dialogBuilder(this)
                .setTitle(R.string.home_clear_trusted)
                .setMessage(if (chinese) "将断开全部后台连接，停止悬浮投屏，并清除所有配对。下次连接需要重新授权。"
                    else "Disconnect all background devices, stop floating casting and remove all pairings? You will need to pair again.")
                .setPositiveDanger(true)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.home_clear_trusted) { _, _ ->
                    BackgroundDevicePool.disconnectAll()
                    FloatingCastService.stop(this)
                    val n = ReceiverPrefs.clearAllPeerAuthTokens(this)
                    val msg = if (n > 0) packString(R.string.home_clear_trusted_done_fmt, n) else packString(R.string.home_clear_trusted_empty)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    refreshDevices()
                }.show()
        },
    )
    securityCard.addView(footerRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
        topMargin = dp(10)
    })

    // 4. About & Updates Card
    val aboutSectionTitle = OpalCastTheme.buildSectionTitle(this, pal, packString(R.string.home_about_title))
    val aboutCard = buildCastProjectAboutCard(this, pal)
    aboutCard.addView(
        OpalCastTheme.buildPillButton(this, packString(R.string.feedback_title), pal.chipBg, pal.inkSecondary, pal.border) {
            pageScroll[workspacePage] = rootScroll.scrollY
            selectWorkspacePage(2)
            rootScroll.post { rootScroll.scrollTo(0, pageScroll[2]) }
        },
        tightCardMargins(),
    )

    settingsColumn.addView(videoSectionTitle, tightCardMargins())
    settingsColumn.addView(videoCard, tightCardMargins())
    settingsColumn.addView(securitySectionTitle, cardMargins())
    settingsColumn.addView(securityCard, tightCardMargins())
    settingsColumn.addView(appearanceSectionTitle, cardMargins())
    settingsColumn.addView(appearanceCard, tightCardMargins())
    val labs = buildCastLabsLink(pal, CastLabTarget.OVERVIEW)
    val usbInLabs = buildCastLabsLink(pal, CastLabTarget.USB)
    val av1InLabs = buildCastLabsLink(pal, CastLabTarget.AV1)
    settingsColumn.addView(labs, cardMargins())
    settingsColumn.addView(usbInLabs, cardMargins())
    settingsColumn.addView(av1InLabs, cardMargins())
    settingsColumn.addView(aboutSectionTitle, cardMargins())
    settingsColumn.addView(aboutCard, tightCardMargins())

    val settingsEmpty = TextView(this).apply {
        text = packString(R.string.workspace_no_settings)
        setTextColor(pal.inkMuted)
        visibility = View.GONE
    }
    settingsColumn.addView(settingsEmpty, cardMargins())

    val rows = mapOf(
        CastSetting.CODEC to listOf(codecStatusText, codecSelector),
        CastSetting.FPS to listOf(fpsSelector),
        CastSetting.BITRATE to listOf(bitrateLabel, bitrateSelector),
        CastSetting.THEME to listOf(themeLabel, themeSelector),
        CastSetting.TOOLBAR to listOf(toolbarSettings),
        CastSetting.LANGUAGE to listOf(languageLabel, languageSelector),
        CastSetting.LABS to listOf(labs),
        CastSetting.USB to listOf(usbInLabs),
        CastSetting.AV1 to listOf(av1InLabs),
        CastSetting.TRUST to listOf(footerRow),
        CastSetting.ABOUT to listOf(aboutCard),
    )
    val groups = listOf(
        Triple(videoSectionTitle, videoCard, listOf(CastSetting.CODEC, CastSetting.FPS, CastSetting.BITRATE)),
        Triple(securitySectionTitle, securityCard, listOf(CastSetting.TRUST)),
        Triple(appearanceSectionTitle, appearanceCard, listOf(CastSetting.THEME, CastSetting.LANGUAGE, CastSetting.TOOLBAR)),
        Triple(aboutSectionTitle, aboutCard, listOf(CastSetting.ABOUT)),
    )
    settingsSearch.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            settingsQuery = s?.toString().orEmpty()
            val matches = rows.keys.filter { it.matches(settingsQuery) }
            rows.forEach { (item, views) ->
                views.forEach { it.visibility = if (item in matches) View.VISIBLE else View.GONE }
            }
            for ((title, card, items) in groups) {
                val visibility = if (items.any { it in matches }) View.VISIBLE else View.GONE
                title.visibility = visibility
                card.visibility = visibility
            }
            settingsEmpty.visibility = if (matches.isEmpty()) View.VISIBLE else View.GONE
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    settingsSearch.setText(settingsQuery)
    settingsSearch.setSelection(settingsSearch.length())

    rootScroll.addView(contentColumn)
    if (wide) {
        val railParams = LinearLayout.LayoutParams(dp(156), ViewGroup.LayoutParams.MATCH_PARENT).apply {
            setMargins(dp(10), dp(10), 0, dp(10))
        }
        shell.addView(workspaceTabs, railParams)
        shell.addView(rootScroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
    } else {
        shell.addView(rootScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val barWidth = min(resources.displayMetrics.widthPixels - dp(36), dp(320))
        val barParams = FrameLayout.LayoutParams(barWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(10)
        }
        shell.addView(workspaceTabs, barParams)
    }
    setContentView(shell)
    selectedDevice?.let { renderDeviceWorkspace(it) }
    AndroidApiCompat.applyHomeEdgeToEdge(this, pal.isDark, pal.bgCanvas)

    updateCodecStatusText()
    renderActiveFloatingBanner()
    refreshDevices()
}
