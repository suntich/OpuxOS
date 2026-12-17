package io.github.lengsukq.opaldesk.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import io.github.lengsukq.opaldesk.BridgeClient
import io.github.lengsukq.opaldesk.diagnostics.OpalLogStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Imperative controller for summoning / hiding the host device's native system IME (Xiaomi / Sogou /
 * Gboard / Baidu / handwriting / voice) directly onto a SurfaceView cast stream or VirtualDisplay canvas.
 */
class NativeImeHostController {
    internal var bridgeView: NativeImeBridgeView? = null
    private val _pendingShowFlow = MutableStateFlow(false)
    val pendingShowFlow: StateFlow<Boolean> = _pendingShowFlow.asStateFlow()

    val isHardwareImeFocused: Boolean
        get() = bridgeView?.isHardwareImeFocused == true

    internal fun setPendingShow(pending: Boolean) {
        if (_pendingShowFlow.value != pending) {
            _pendingShowFlow.value = pending
        }
    }

    fun showKeyboard(inputType: Int = 0) {
        bridgeView?.showIme(inputType)
    }

    fun focusForHardwareIme(inputType: Int = 0) {
        setPendingShow(false)
        bridgeView?.focusForHardwareIme(inputType)
    }

    fun hideSoftKeyboardOnly() {
        setPendingShow(false)
        bridgeView?.hideSoftKeyboardOnly()
    }

    fun hideKeyboard() {
        setPendingShow(false)
        bridgeView?.hideIme()
    }

    fun toggleKeyboard(currentlyVisible: Boolean) {
        if (currentlyVisible) hideKeyboard() else showKeyboard()
    }
}

@Composable
fun rememberNativeImeHostController(): NativeImeHostController = remember { NativeImeHostController() }

/**
 * Invisible 1dp native [InputConnection] host that summons the device's built-in IME and routes
 * ASCII keys, Chinese/Unicode phrases, backspace, and Enter/Search actions seamlessly.
 */
@Composable
fun NativeImeBridgeHost(
    controller: NativeImeHostController,
    onSendKey: (action: Int, keyCode: Int, metaState: Int) -> Unit,
    onCommitText: (String) -> Unit,
    onComposingChanged: (String) -> Unit = {},
    onImeVisibilityChanged: (Boolean) -> Unit = {},
    hostWindow: android.view.Window? = null,
    notifyLocalBridgeFocus: Boolean = true,
    preferDirectCommitForAscii: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val curSendKey by rememberUpdatedState(onSendKey)
    val curCommitText by rememberUpdatedState(onCommitText)
    val curComposing by rememberUpdatedState(onComposingChanged)
    val curVisibility by rememberUpdatedState(onImeVisibilityChanged)
    val curHostWindow by rememberUpdatedState(hostWindow)

    DisposableEffect(controller) {
        onDispose {
            controller.hideKeyboard()
            controller.bridgeView = null
        }
    }

    AndroidView(
        modifier = modifier.size(1.dp),
        factory = { ctx ->
            NativeImeBridgeView(
                ctx = ctx,
                hostWindowProvider = { curHostWindow },
                onSendKey = { a, k, m -> curSendKey(a, k, m) },
                onCommitText = { txt -> curCommitText(txt) },
                onComposingChanged = { comp -> curComposing(comp) },
                onImeVisibilityChanged = { vis -> curVisibility(vis) },
                onPendingShowChanged = { pending -> controller.setPendingShow(pending) },
                notifyLocalBridgeFocus = notifyLocalBridgeFocus,
                preferDirectCommitForAscii = preferDirectCommitForAscii,
            ).also { v ->
                controller.bridgeView = v
            }
        },
        update = { v ->
            v.notifyLocalBridgeFocus = notifyLocalBridgeFocus
            v.preferDirectCommitForAscii = preferDirectCommitForAscii
            controller.bridgeView = v
        },
    )
}

@SuppressLint("ViewConstructor")
internal class NativeImeBridgeView(
    ctx: Context,
    private val hostWindowProvider: () -> android.view.Window?,
    private val onSendKey: (Int, Int, Int) -> Unit,
    private val onCommitText: (String) -> Unit,
    private val onComposingChanged: (String) -> Unit,
    private val onImeVisibilityChanged: (Boolean) -> Unit,
    private val onPendingShowChanged: (Boolean) -> Unit = {},
    @Volatile var notifyLocalBridgeFocus: Boolean = true,
    @Volatile var preferDirectCommitForAscii: Boolean = false,
) : View(ctx) {

    companion object {
        private const val DEFAULT_INPUT_TYPE =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE

        /**
         * Pure JVM-testable routing decision for committed IME segments:
         * - Remote cast viewers set [preferDirectCommitForAscii] = true so committed ASCII words/phrases
         *   flow as one atomic `TEXT_MODE_COMMIT_PASTE` frame instead of per-character `KEY_DOWN/UP` bursts.
         * - Local compositor hosts keep per-character key synthesis for short printable ASCII (<=64 chars)
         *   and use direct commit for Unicode / long segments.
         */
        internal fun shouldCommitSegmentDirectly(
            segment: String,
            preferDirectCommitForAscii: Boolean,
        ): Boolean {
            if (segment.isEmpty()) return false
            if (preferDirectCommitForAscii) return true
            return segment.length > 64 || !segment.all { it.code in 0x20..0x7E }
        }
    }

    private val keyCharMap: KeyCharacterMap? by lazy {
        try {
            KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        } catch (_: Throwable) {
            null
        }
    }
    private var lastImeVisible = false
    private var pendingShowAfterFocus = false
    private var keepHardwareImeFocus = false
    private var claimedLocalImeFocus = false
    private var showAttemptGen = 0L
    private var lastRestartGeneration = -1L
    private var inputConnectionGeneration = 0L
    private var activeInputType = DEFAULT_INPUT_TYPE

    val isHardwareImeFocused: Boolean
        get() = keepHardwareImeFocus && hasFocus()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val visible = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (visible != lastImeVisible) {
                lastImeVisible = visible
                logImeState("visibility")
                if (visible) {
                    pendingShowAfterFocus = false
                    onPendingShowChanged(false)
                }
                onImeVisibilityChanged(visible)
                if (!visible) {
                    onComposingChanged("")
                    if (!pendingShowAfterFocus && !keepHardwareImeFocus) {
                        onPendingShowChanged(false)
                        clearFocus()
                        if (claimedLocalImeFocus) {
                            claimedLocalImeFocus = false
                            if (notifyLocalBridgeFocus) {
                                BridgeClient.setLocalTextFieldFocusedOneway(false, resolveHostDisplayId())
                            }
                        }
                    }
                }
            }
            insets
        }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        logImeState("window_focus")
        if (hasWindowFocus && pendingShowAfterFocus && isAttachedToWindow) {
            pendingShowAfterFocus = false
            triggerShowNow()
        }
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = activeInputType
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_ACTION_SEND
        val generation = ++inputConnectionGeneration
        logImeState("connection_created")
        val composition = ImeCompositionBuffer()
        return object : BaseInputConnection(this, false) {
            private fun isCurrent() = generation == inputConnectionGeneration

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!isCurrent()) return false
                onComposingChanged("")
                val str = composition.commit(text)
                if (str.isNotEmpty()) {
                    dispatchCommittedString(str)
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!isCurrent()) return false
                composition.update(text)
                onComposingChanged(composition.pending)
                return true
            }

            override fun finishComposingText(): Boolean {
                if (!isCurrent()) return false
                val pending = composition.finish()
                onComposingChanged("")
                if (pending.isNotEmpty()) dispatchCommittedString(pending)
                return true
            }

            override fun closeConnection() {
                logImeState("connection_closed current=${isCurrent()}")
                composition.discard()
                if (isCurrent()) {
                    inputConnectionGeneration++
                    onComposingChanged("")
                }
                super.closeConnection()
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (!isCurrent()) return false
                repeat(beforeLength.coerceIn(0, 16)) {
                    sendTap(KeyEvent.KEYCODE_DEL)
                }
                repeat(afterLength.coerceIn(0, 16)) {
                    sendTap(KeyEvent.KEYCODE_FORWARD_DEL)
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (!isCurrent()) return false
                if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                    onSendKey(event.action, event.keyCode, event.metaState)
                    return true
                }
                return super.sendKeyEvent(event)
            }

            override fun performEditorAction(editorAction: Int): Boolean {
                if (!isCurrent()) return false
                composition.discard()
                onComposingChanged("")
                sendTap(KeyEvent.KEYCODE_ENTER)
                return true
            }
        }
    }

    @Suppress("DEPRECATION")
    fun showIme(inputType: Int = 0) {
        activeInputType = if (inputType != 0) inputType else DEFAULT_INPUT_TYPE
        val gen = ++showAttemptGen
        pendingShowAfterFocus = true
        logImeState("show_requested")
        onPendingShowChanged(true)
        WorkstationKeyDispatcher.applyCompositorWindowFocusFlags(
            window = resolveOwnDisplayWindow(),
            flags = CompositorWindowFocusFlags(notFocusable = false, altFocusableIm = false),
        )
        requestFocus()
        if (notifyLocalBridgeFocus) {
            // Focus THIS view's hosting display in system_server (via synchronous Binder ack) BEFORE
            // calling showSoftInput() so Android 14-17 IMMS never rejects or misroutes the IME onto a
            // previously focused OpalWin-* VirtualDisplay or Display 0.
            val hostDispId = resolveHostDisplayId()
            claimedLocalImeFocus = true
            BridgeClient.setLocalTextFieldFocusedAndAwaitAck(true, hostDispId) {
                if (!isAttachedToWindow || showAttemptGen != gen) return@setLocalTextFieldFocusedAndAwaitAck
                if (!lastImeVisible) {
                    triggerShowNow()
                }
            }
        } else {
            claimedLocalImeFocus = false
            post {
                if (!isAttachedToWindow || showAttemptGen != gen) return@post
                if (!lastImeVisible) {
                    triggerShowNow()
                }
            }
        }
        postDelayed({
            if (!isAttachedToWindow || showAttemptGen != gen) return@postDelayed
            if (!lastImeVisible) {
                triggerShowNow()
            }
        }, 140L)
        postDelayed({
            if (!isAttachedToWindow || showAttemptGen != gen) return@postDelayed
            pendingShowAfterFocus = false
            onPendingShowChanged(false)
            if (!lastImeVisible) {
                logImeState("show_timeout")
                // Soft IME stayed hidden (e.g. a physical keyboard suppresses soft input): release
                // focus and daemon localImeActive lock so window keyboard input never gets stranded.
                clearFocus()
                if (claimedLocalImeFocus) {
                    claimedLocalImeFocus = false
                    if (notifyLocalBridgeFocus && !OpalImeFocusTracker.localComposeTextFieldFocused) {
                        BridgeClient.setLocalTextFieldFocusedOneway(false, resolveHostDisplayId())
                    }
                }
            }
        }, 650L)
    }

    @Suppress("DEPRECATION")
    private fun triggerShowNow() {
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        // The acknowledgement, focus callback and delayed retry can all reach this method.
        // Restarting again while the keyboard is opening destroys the active composing buffer.
        if (hasFocus() && lastRestartGeneration != showAttemptGen) {
            lastRestartGeneration = showAttemptGen
            imm?.restartInput(this)
        }
        resolveOwnDisplayWindow()?.let { win ->
            WindowCompat.getInsetsController(win, this).show(WindowInsetsCompat.Type.ime())
        }
        val accepted = imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        logImeState("show_dispatched accepted=$accepted")
    }

    // Transition-only metadata: never log typed text, composing text, key codes or editor contents.
    private fun logImeState(stage: String) {
        OpalLogStore.i("NativeImeDiag", "stage=$stage display=${resolveHostDisplayId()} " +
            "showGen=$showAttemptGen connectionGen=$inputConnectionGeneration " +
            "attached=$isAttachedToWindow focused=${hasFocus()} windowFocused=${hasWindowFocus()} " +
            "visible=$lastImeVisible pending=$pendingShowAfterFocus hardware=$keepHardwareImeFocus " +
            "localBridge=$notifyLocalBridgeFocus claimed=$claimedLocalImeFocus")
    }

    fun focusForHardwareIme(inputType: Int = 0) {
        showAttemptGen++
        pendingShowAfterFocus = false
        onPendingShowChanged(false)
        activeInputType = if (inputType != 0) inputType else DEFAULT_INPUT_TYPE
        keepHardwareImeFocus = true
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.restartInput(this)
        if (lastImeVisible) {
            hideSoftKeyboardOnly()
        }
    }

    fun hideSoftKeyboardOnly() {
        showAttemptGen++
        pendingShowAfterFocus = false
        onPendingShowChanged(false)
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        resolveOwnDisplayWindow()?.let { win ->
            WindowCompat.getInsetsController(win, this).hide(WindowInsetsCompat.Type.ime())
        }
    }

    fun hideIme() {
        showAttemptGen++
        pendingShowAfterFocus = false
        keepHardwareImeFocus = false
        onPendingShowChanged(false)
        onComposingChanged("")
        val shouldNotifyDaemon = claimedLocalImeFocus && notifyLocalBridgeFocus
        claimedLocalImeFocus = false
        if (shouldNotifyDaemon) {
            BridgeClient.setLocalTextFieldFocusedOneway(false, resolveHostDisplayId())
        }
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(windowToken, 0)
        resolveOwnDisplayWindow()?.let { win ->
            WindowCompat.getInsetsController(win, this).hide(WindowInsetsCompat.Type.ime())
        }
        clearFocus()
    }

    private fun resolveHostDisplayId(): Int {
        return display?.displayId
            ?: hostWindowProvider()?.decorView?.display?.displayId
            ?: android.view.Display.DEFAULT_DISPLAY
    }

    /**
     * Resolves the Window that actually owns this view's Display. Never falls back to a Display 0
     * Activity Window when this view is hosted inside a secondary-display Presentation.
     */
    private fun resolveOwnDisplayWindow(): android.view.Window? {
        hostWindowProvider()?.let { return it }
        val actWin = findHostActivity(context)?.window ?: return null
        val myDispId = display?.displayId ?: return actWin
        val actDispId = actWin.decorView.display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
        return if (myDispId == actDispId) actWin else null
    }

    private fun dispatchCommittedString(raw: String) {
        val lines = raw.split('\n')
        lines.forEachIndexed { idx, segment ->
            if (segment.isNotEmpty()) {
                if (shouldCommitSegmentDirectly(segment, preferDirectCommitForAscii)) {
                    onCommitText(segment)
                } else {
                    val events = keyCharMap?.getEvents(segment.toCharArray())
                    if (events != null && events.isNotEmpty()) {
                        for (ev in events) {
                            onSendKey(ev.action, ev.keyCode, ev.metaState)
                        }
                    } else {
                        onCommitText(segment)
                    }
                }
            }
            if (idx < lines.lastIndex) {
                sendTap(KeyEvent.KEYCODE_ENTER)
            }
        }
    }

    private fun sendTap(keyCode: Int, metaState: Int = 0) {
        onSendKey(KeyEvent.ACTION_DOWN, keyCode, metaState)
        onSendKey(KeyEvent.ACTION_UP, keyCode, metaState)
    }

    private tailrec fun findHostActivity(ctx: Context?): Activity? = when (ctx) {
        is Activity -> ctx
        is ContextWrapper -> findHostActivity(ctx.baseContext)
        else -> null
    }
}
