package io.github.lengsukq.opaldesk.search

/** Local desktop UI commands only. This registry is not an automation or remote permission. */
internal enum class DesktopCommandSpec(val id: String, val afterOverlayExit: Boolean) {
    WINDOW(DexCommandIds.SCREENSHOT_WINDOW, false),
    DESKTOP(DexCommandIds.SCREENSHOT_DESKTOP, true),
    REGION(DexCommandIds.SCREENSHOT_REGION, true);

    fun available(hasFocusedWindow: Boolean) = this != WINDOW || hasFocusedWindow

    fun spotlightItem(hasFocusedWindow: Boolean): SpotlightItem? {
        if (!available(hasFocusedWindow)) return null
        return when (this) {
            WINDOW -> SpotlightItem(
                id = id, category = SpotlightCategory.DEX_ACTION,
                title = "截取当前焦点窗口", subtitle = "截取当前聚焦应用窗口，保存相册并复制剪贴板",
                badge = "焦点窗", pinned = true,
                keywords = listOf("screenshot", "capture", "snap", "window", "截图", "截屏", "窗口截图", "抓图"),
                pinyinInitials = "jqdqjdck,jt,jp,ckjt",
            )
            DESKTOP -> SpotlightItem(
                id = id, category = SpotlightCategory.DEX_ACTION,
                title = "截取整个 DeX 桌面", subtitle = "截取完整工作站全屏画面并保存到 Pictures/OpalDesk",
                badge = "全屏截图",
                keywords = listOf("screenshot", "full", "desktop", "capture", "全屏截图", "截屏", "桌面截图", "截图"),
                pinyinInitials = "jqzgdexzm,qpjt,zmjt,jp",
            )
            REGION -> SpotlightItem(
                id = id, category = SpotlightCategory.DEX_ACTION,
                title = "区域截图", subtitle = "在桌面框选要保存的区域，可取消",
                badge = "框选",
                keywords = listOf("screenshot", "region", "area", "capture", "crop", "截图", "截屏", "局部截图", "区域截屏", "框选"),
                pinyinInitials = "qyjt,qyjp,jbjt,kx",
            )
        }
    }

    companion object {
        fun find(id: String) = entries.firstOrNull { it.id == id }
    }
}
