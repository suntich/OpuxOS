package io.github.lengsukq.opaldesk.extensions.iccoa

import java.io.*
import java.net.Socket
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/** Same authenticated CONTROL, RTSP and UIBC session for AP and accessory transports. */
internal class CarlinkSession(
    private val link:CarlinkLink,
    private val media:Media,
    private val failed: (String) -> Unit
) : Closeable {
    interface Media {
        fun start(config:IccoaVideoConfig, rtp:Socket):Boolean
        fun pause()
        fun resume()
        fun idr()
        fun touch(event:CarTouch)
        fun key(code:Int)
        fun cancel()
    }
    private val trust = IccoaTrustedCommitGate()
    private var commitTrust: () -> Unit = {}
    private val stopped = AtomicBoolean()
    private val pool = Executors.newFixedThreadPool(10)
    private val timer = ScheduledThreadPoolExecutor(2)
    private val audio = IccoaAudioPlayerState()
    private val sender = Any()
    private var sequence = 1000
    private lateinit var key:IccoaControl.Cipher
    @Volatile private var control:OutputStream? = null
    @Volatile private var config:IccoaVideoConfig? = null
    @Volatile private var writing = 0L
    @Volatile private var player:IccoaRtsp? = null
    @Volatile private var paused = false
    private var sound = false
    private val contacts = CarlinkTouchSequence()

    private fun worker(stage:String, action:()->Unit) {
        pool.execute {
            try { action() } catch (error: Exception) {
                if (!stopped.get()) failed(if (error is IOException && stage == "channel_57219") "control_closed" else stage)
            }
        }
    }
    fun start(auth:IccoaAuth, onTrusted:()->Unit = {}, negotiated:()->Unit) {
        commitTrust = onTrusted
        timer.scheduleAtFixedRate({
            val since = writing
            if (link.stalled() || (since != 0L && System.nanoTime()-since > 5_000_000_000L))
                failed("write_timeout")
        },1,1,TimeUnit.SECONDS)
        val listeners = mutableMapOf<Int,()->Socket>()
        authenticate(link,auth) { cipher ->
            key = cipher
            val ports = listOf(57219,57229,57239,57249,7236,4321)
            for (port in if (link.usb) ports else ports + 57259) listeners[port] = link.listen(port)
        }
        check(!stopped.get())
        if (trust.onConfirmSent()) commitTrust()
        negotiated()
        for ((port,accept) in listeners) worker("channel_" + port) {
            if (port == 4321) {
                do {
                    accept().use { input(it) }
                    cancelInput()
                } while (!stopped.get() && !link.usb)
            } else if (port == 7236) {
                accept().use { socket ->
                    val rtsp = IccoaRtsp(socket, ::play, ::pause, media::idr,
                        { _, cause ->
                            if (cause == IccoaCloseReason.PEER_CLOSED) failed("peer_closed")
                            else failed(if (cause == IccoaCloseReason.TRANSPORT_FAILURE) "link_lost" else "rtsp")
                        }, usb = link.usb)
                    player = rtsp
                    if (stopped.get()) rtsp.close() else rtsp.run()
                }
            } else {
                // Some receivers probe auxiliary listeners and only reconnect after RTSP setup.
                do {
                    accept().use { channel(port, it) }
                } while (port != 57219 && !link.usb && !stopped.get())
            }
        }
        timer.schedule({ if (control == null || config == null) failed("negotiation_timeout") },
            45,TimeUnit.SECONDS)
    }

    private fun send(method:Int, body:ByteArray = byteArrayOf()):Boolean = synchronized(sender) {
        val out = control ?: return false
        if (stopped.get()) return false
        writing = System.nanoTime()
        try {
            out.write(IccoaControl.frame(1,method,0,key.encrypt(body),sequence++))
            out.flush()
            true
        } catch (_:Exception) { failed("control_write"); false }
        finally { writing = 0 }
    }

    private fun channel(port:Int, socket:Socket) {
        if (port == 57219) {
            socket.soTimeout = 30000
            control = socket.getOutputStream()
            val beat = IccoaHeartbeat({ send(1,it) },{ delay,action ->
                timer.schedule({ action() },delay,TimeUnit.MILLISECONDS)
            })
            beat.start()
            updateAudio()
        }
        val input = socket.getInputStream()
        while (!stopped.get()) {
            val frame = IccoaControl.readOrNull(input) ?: break
            val decoded = IccoaInboundFrame.decode(port,frame,key)
            if (port != 57219 || frame.category != 1) continue
            if (decoded.authenticatedControl && trust.onAuthenticatedControl()) commitTrust()
            if (!link.usb && !decoded.authenticatedControl && frame.method != 23) continue
            when (frame.method) {
                2 -> IccoaPortNegotiation.responseFor(decoded.body)?.let { send(3,it) }
                4 -> config?.let { play(it) }
                5,41 -> pause()
                23 -> { failed("peer_closed"); return }
                26 -> send(27)
            }
        }
        if (port == 57219) failed("control_closed")
    }

    @Synchronized private fun play(video:IccoaVideoConfig) {
        check(!stopped.get())
        if (config == null) {
            sound = media.start(video,link.connect(video.rtpPort))
            config = video
            timer.schedule({ send(24) },3,TimeUnit.SECONDS)
        } else {
            require(video == config)
            if (paused) media.resume()
        }
        paused = false
        if (sound) { audio.play(); updateAudio() }
    }

    @Synchronized private fun updateAudio() { audio.flush { send(8,it) } }
    @Synchronized private fun pause() {
        if (config == null || paused) return
        paused = true
        contacts.reset()
        media.pause()
        audio.pause()
        updateAudio()
    }
    @Synchronized private fun cancelInput() {
        contacts.reset()
        media.cancel()
    }

    @Synchronized private fun dispatchInput(event: org.json.JSONObject) {
        val video = config ?: return
        if (paused || stopped.get()) return
        if (event.optInt("type") == 1) {
            val touch = contacts.next(event, video)
            if (touch != null) media.touch(touch) else cancelInput()
        } else if (event.optInt("action") == 0) media.key(event.optInt("keycode"))
    }

    private fun input(socket:Socket) {
        val json = IccoaInputJson(::dispatchInput)
        IccoaInputReader.read(socket.getInputStream(), key::decryptUibc, json, requireEncrypted = !link.usb)
    }

    override fun close() {
        if (!stopped.compareAndSet(false,true)) return
        trust.cancel()
        timer.shutdownNow()
        pool.shutdownNow()
        player?.close()
        link.close()
    }
}
