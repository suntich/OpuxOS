package io.github.lengsukq.opaldesk.extensions.carplay.protocol

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.mcarplay.app.iap2.Iap2SenderSession
import com.mcarplay.app.iap2.PinnedAccessoryAuthenticator
import com.mcarplay.app.iap2.AccessoryAuthenticator
import com.mcarplay.app.transport.DuplexStream
import com.mcarplay.app.transport.Iap2LinkChannel
import io.github.lengsukq.opaldesk.extensions.carplay.CarPlayExtension
import io.github.lengsukq.opaldesk.extensions.carplay.Iap2Diagnostics
import io.github.lengsukq.opaldesk.extensions.carplay.Iap2LinkFailure
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/** Plugin owns the authenticated iAP2 link, including late endpoint events. No silent Bluetooth pairing. */
internal object CarPlayBluetoothLink {
    fun begin(socket:BluetoothSocket,selected:BluetoothDevice,initiator:Boolean,pin:ByteArray,algorithm:String,
        bluetoothMac:String,deviceName:String,onWifi:Consumer<Iap2SenderSession.WifiConfiguration>,
        onEndpoint:Consumer<Iap2SenderSession.CarPlayEndpoint>):CarPlayExtension.BluetoothLink =
        begin(socket,selected,initiator,PinnedAccessoryAuthenticator(pin,algorithm),bluetoothMac,deviceName,onWifi,onEndpoint)

    fun begin(socket:BluetoothSocket,selected:BluetoothDevice,initiator:Boolean,trust:AccessoryAuthenticator,
        bluetoothMac:String,deviceName:String,onWifi:Consumer<Iap2SenderSession.WifiConfiguration>,
        onEndpoint:Consumer<Iap2SenderSession.CarPlayEndpoint>):CarPlayExtension.BluetoothLink {
        var link:Iap2LinkChannel?=null
        val diagnostics = Iap2Diagnostics()
        try{
            require(bluetoothMac.matches(Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}"))&&bluetoothMac !in setOf("02:00:00:00:00:00","00:00:00:00:00:00"))
            require(deviceName.isNotBlank()&&deviceName.length<=80)
            if(!socket.isConnected||socket.remoteDevice!=selected||selected.bondState!=BluetoothDevice.BOND_BONDED)throw IOException("selected bonded RFCOMM peer required")
            val input=socket.inputStream;val output=socket.outputStream
            val channel=Iap2LinkChannel(object:DuplexStream{
                override fun read(buffer:ByteArray)=input.read(buffer)
                override fun write(bytes:ByteArray){output.write(bytes);output.flush()}
                override fun close(){socket.close()}
            },role=if(initiator)Iap2LinkChannel.Role.INITIATOR else Iap2LinkChannel.Role.RESPONDER)
            link=channel
            diagnostics.negotiatingLink()
            val closed=AtomicBoolean()
            val session=Iap2SenderSession(channel,log={},bluetoothMac=bluetoothMac,deviceName=deviceName,
                onWifiCredentials={if(!closed.get())onWifi.accept(it)},onEndpointUpdate={if(!closed.get())onEndpoint.accept(it)},
                accessoryAuthenticator=trust,rememberMfi=false,onMilestone=diagnostics::reached)
            // A single, correlated re-identification is allowed for optional HID / EA only.
            // The upstream allowlist rejects any attempt to omit identity or challenge proof.
            val result = session.run(allowIdentificationDowngrade = true)
            result.requireHandoff(channel.isAlive)
            val worker=Thread({try{session.pumpIncomingForever()}finally{closed.set(true);channel.close()}},"carplay-iap2-control").apply{isDaemon=true}
            worker.start()
            return object:CarPlayExtension.BluetoothLink {
                override fun endpoint()=result
                override fun isAlive()=!closed.get()&&channel.isAlive
                override fun close(){if(closed.compareAndSet(false,true)){try{session.stopEaSessions("local close")}finally{channel.close();worker.interrupt()}}}
            }
        } catch (failure: Exception) {
            val failureCode = diagnostics.failureCode(failure, link?.isAlive == false)
            runCatching { link?.close() ?: socket.close() }
            throw Iap2LinkFailure(failureCode)
        }
    }
}
