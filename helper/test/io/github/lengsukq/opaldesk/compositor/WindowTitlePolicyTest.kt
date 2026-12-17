package io.github.lengsukq.opaldesk.compositor

import org.junit.Assert.assertEquals
import org.junit.Test

class WindowTitlePolicyTest {
    @Test fun realLabelWinsOverPackageFallback() {
        assertEquals("微信", WindowTitlePolicy.resolve("com.tencent.mm","com.tencent.mm","微信"))
        assertEquals("WeChat", WindowTitlePolicy.resolve("com.tencent.mm","WeChat",null))
        assertEquals("WeChat", WindowTitlePolicy.resolve("com.tencent.mm","WeChat","com.tencent.mm"))
        assertEquals("com.tencent.mm", WindowTitlePolicy.resolve("com.tencent.mm"," ",null))
    }
}
