package io.github.lengsukq.opaldesk.carplay

import com.mcarplay.app.iap2.*
import com.mcarplay.app.iap2.Iap2MessageIds.START_IDENTIFICATION
import com.mcarplay.app.iap2.Iap2MessageIds.IDENTIFICATION_INFORMATION
import com.mcarplay.app.iap2.Iap2MessageIds.IDENTIFICATION_ACCEPTED
import com.mcarplay.app.iap2.Iap2MessageIds.MFI_REQUEST_CERTIFICATE
import com.mcarplay.app.iap2.Iap2MessageIds.MFI_CERTIFICATE
import com.mcarplay.app.iap2.Iap2MessageIds.MFI_REQUEST_CHALLENGE
import com.mcarplay.app.iap2.Iap2MessageIds.MFI_RESPONSE
import com.mcarplay.app.iap2.Iap2MessageIds.MFI_AUTHENTICATION_SUCCEEDED
import com.mcarplay.app.iap2.Iap2MessageIds.WIRELESS_CARPLAY_UPDATE
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_LANGUAGE_UPDATE
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_INFORMATION_UPDATE
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_TIME_UPDATE
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_UUID_UPDATE
import com.mcarplay.app.iap2.Iap2MessageIds.START_HID
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_HID_REPORT
import com.mcarplay.app.iap2.Iap2MessageIds.REQUEST_ACCESSORY_WIFI_CONFIGURATION
import com.mcarplay.app.iap2.Iap2MessageIds.ACCESSORY_WIFI_CONFIGURATION
import com.mcarplay.app.iap2.Iap2MessageIds.CARPLAY_AVAILABILITY
import com.mcarplay.app.iap2.Iap2MessageIds.CARPLAY_START_SESSION
import com.mcarplay.app.iap2.Iap2MessageIds.DEVICE_TRANSPORT_IDENTIFIER
import io.github.lengsukq.opaldesk.extensions.carplay.protocol.requireHandoff
import com.mcarplay.app.transport.InMemoryStreamPair
import com.mcarplay.app.transport.Iap2LinkChannel
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class Iap2AuthenticatedSessionTest {
    @Test fun noProvisionedTrustCannotStartSession() {
        val pair=InMemoryStreamPair()
        Iap2LinkChannel(pair.sideA).use { phone ->
            Iap2LinkChannel(pair.sideB).use { car ->
                assertTrue(phone.awaitReady(5000)); assertTrue(car.awaitReady(5000))
                val error=assertThrows(IOException::class.java) { Iap2SenderSession(phone, log={}).run(1000) }
                assertTrue(error.message.orEmpty().contains("trust"))
                assertNull(car.recvControl(100))
            }
        }
    }
    @Test fun validSignatureEnablesActualUpstreamWifiHandoff() = exchange(false)
    @Test fun invalidSignatureCannotReportAuthenticationOrRequestWifi() = exchange(true)

    @Test fun optionalRejectionCanRetryOnceAndStillAuthenticate() = exchange(false, retry = true)
    @Test fun retryCannotBypassChallengeProof() = exchange(true, retry = true)

    @Test fun requiredFieldOrRepeatedRejectionFailsClosed() {
        fun reject(field: Int) = Iap2Csm.Frame(Iap2MessageIds.IDENTIFICATION_REJECTED, Iap2Csm.param(field, byteArrayOf()))
        for (field in listOf(0, 10)) {
            var requests = 0
            assertThrows(IOException::class.java) {
                readAccessoryIdentification(100, { _, _ -> requests++; reject(field) }, {})
            }
            assertEquals(if (field == 0) 1 else 2, requests)
        }
    }

    @Test fun wifiOfferSurvivesAReceiverRetiringTheControlTransport() = exchange(false, retireEarly = true)

    private fun exchange(tamper: Boolean, retry: Boolean = false, retireEarly: Boolean = false) {
        val pair=InMemoryStreamPair()
        val identity=KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val certificateFixture=identity.public.encoded
        // Lab trust provider: a generated public key pinned in advance. Not an Apple certificate.
        val trust=object : AccessoryAuthenticator {
            override fun validateCertificate(certificate: ByteArray): AccessoryAuthenticator.VerifiedAccessory {
                if(!certificate.contentEquals(certificateFixture)) throw IOException("wrong lab identity")
                return AccessoryAuthenticator.VerifiedAccessory { challenge, signature ->
                    Signature.getInstance("SHA256withECDSA").run { initVerify(identity.public); update(challenge); verify(signature) }
                }
            }
        }
        val worker=Executors.newSingleThreadExecutor()
        try {
            Iap2LinkChannel(pair.sideA).use { phone ->
                Iap2LinkChannel(pair.sideB).use { car ->
                    val task=worker.submit<Unit> {
                        assertTrue(car.awaitReady(5000))
                        val parser=Iap2Csm.Parser(); val pending=ArrayDeque<Iap2Csm.Frame>()
                        fun receive():Iap2Csm.Frame? {
                            val deadline=System.nanoTime()+5_000_000_000L
                            while(pending.isEmpty() && System.nanoTime()<deadline) {
                                val bytes=car.recvControl(200) ?: continue
                                pending.addAll(parser.offer(bytes))
                            }
                            return pending.removeFirstOrNull()
                        }
                        fun expect(id:Int):Iap2Csm.Frame { val frame=checkNotNull(receive());assertEquals(id,frame.messageId);return frame }
                        fun send(id:Int,vararg parts:ByteArray) {
                            val body=parts.fold(ByteArray(0)){a,b->a+b}; assertTrue(car.sendControl(Iap2Csm.encode(id,body)))
                        }
                        expect(START_IDENTIFICATION)
                        if (retry) {
                            send(Iap2MessageIds.IDENTIFICATION_REJECTED, Iap2Csm.param(10, byteArrayOf()))
                            expect(START_IDENTIFICATION)
                        }
                        send(IDENTIFICATION_INFORMATION, Iap2Csm.string(0,"LabReceiver"), Iap2Csm.string(1,"LabModel"),
                            Iap2Csm.string(2,"Lab"), Iap2Csm.string(3,"Unit"), Iap2Csm.string(4,"1"), Iap2Csm.string(5,"1"))
                        expect(IDENTIFICATION_ACCEPTED); expect(MFI_REQUEST_CERTIFICATE)
                        send(MFI_CERTIFICATE,Iap2Csm.param(0,certificateFixture))
                        val challenge=Iap2Csm.parseParams(expect(MFI_REQUEST_CHALLENGE).body).single().value
                        val proof=Signature.getInstance("SHA256withECDSA").run { initSign(identity.private);update(if(tamper) challenge+byteArrayOf(1) else challenge);sign() }
                        send(MFI_RESPONSE,Iap2Csm.param(0,proof))
                        if(tamper) { assertNull(car.recvControl(500)); return@submit }
                        expect(MFI_AUTHENTICATION_SUCCEEDED)
                        listOf(WIRELESS_CARPLAY_UPDATE,DEVICE_LANGUAGE_UPDATE,DEVICE_INFORMATION_UPDATE,DEVICE_TIME_UPDATE,DEVICE_UUID_UPDATE).forEach{expect(it)}
                        send(START_HID,Iap2Csm.u16(0,0),Iap2Csm.u16(1,2),Iap2Csm.u16(2,1),Iap2Csm.param(4,byteArrayOf(5,12)))
                        expect(DEVICE_HID_REPORT);expect(REQUEST_ACCESSORY_WIFI_CONFIGURATION)
                        send(ACCESSORY_WIFI_CONFIGURATION,Iap2Csm.string(1,"LabAP"),Iap2Csm.string(2,"lab-password"),Iap2Csm.u8(3,2),Iap2Csm.u8(4,36))
                        if (retireEarly) return@submit
                        expect(CARPLAY_AVAILABILITY)
                        send(CARPLAY_START_SESSION,Iap2Csm.group(1,Iap2Csm.string(0,"LabAP"),Iap2Csm.string(1,"lab-password"),Iap2Csm.u8(2,36),Iap2Csm.string(3,"192.168.49.1"),Iap2Csm.u8(4,2)),Iap2Csm.u32(2,49152),Iap2Csm.string(3,"lab-peer"))
                        expect(DEVICE_TRANSPORT_IDENTIFIER)
                    }
                    var delivered=false
                    val session = Iap2SenderSession(phone, log={}, bluetoothMac="12:34:56:78:9A:BC", deviceName="LabPhone",
                        accessoryAuthenticator=trust, onWifiCredentials={
                            delivered = true
                            if (retireEarly) phone.close()
                        })
                    if(tamper) { assertThrows(IOException::class.java){session.run(10000, allowIdentificationDowngrade = true)};assertFalse(delivered) }
                    else {
                        val endpoint = session.run(10000, allowIdentificationDowngrade = true)
                        if (retireEarly) assertFalse(phone.isAlive)
                        endpoint.requireHandoff(phone.isAlive)
                        assertEquals("LabAP", endpoint.ssid)
                        assertEquals(if (retireEarly) 0 else 49152, endpoint.airPlayPort)
                        assertTrue(delivered)
                    }
                    task.get(12,TimeUnit.SECONDS)
                }
            }
        } finally {worker.shutdownNow()}
    }
}
