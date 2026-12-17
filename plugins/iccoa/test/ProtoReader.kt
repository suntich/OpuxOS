package io.github.lengsukq.opaldesk.extensions.iccoa
internal class ProtoReader(data:ByteArray) {
    private val body = IccoaControl.Fields(data)
    fun int(field:Int) = body.number(field).toInt()
    fun string(field:Int) = body.bytes(field).decodeToString()
}
