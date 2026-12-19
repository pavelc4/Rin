package com.rin.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.ContextMenu
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.rin.RinLib
import com.rin.ui.theme.TerminalColorScheme
import com.rin.ui.theme.rememberTerminalColorScheme
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import kotlin.math.abs

@Composable
fun TerminalSurface(
    engineHandle: Long,
    ctrlPressed: Boolean,
    cursorBlinkEnabled: Boolean = true,
    modifier: Modifier = Modifier,
    onInput: (ByteArray) -> Unit = {},
    onViewReady: (android.view.View) -> Unit = {},
    onClose: () -> Unit = {}
) {
    var fontSize by remember { mutableFloatStateOf(10f) }
    var ctrlState by remember { mutableStateOf(ctrlPressed) }
    var cursorVisible by remember { mutableStateOf(true) }
    val colorScheme = rememberTerminalColorScheme()

    var lastInputTime by remember { mutableStateOf(System.currentTimeMillis()) }
    var viewRef by remember { mutableStateOf<TerminalCanvasView?>(null) }

    DisposableEffect(ctrlPressed) {
        ctrlState = ctrlPressed
        onDispose { }
    }

    val currentBlinkEnabled by androidx.compose.runtime.rememberUpdatedState(cursorBlinkEnabled)

    androidx.compose.runtime.LaunchedEffect(lastInputTime) {
        cursorVisible = true
        viewRef?.invalidate()
        kotlinx.coroutines.delay(500)
        while (true) {
            cursorVisible = if (currentBlinkEnabled) !cursorVisible else true
            viewRef?.invalidate()
            kotlinx.coroutines.delay(500)
        }
    }

    androidx.compose.runtime.LaunchedEffect(cursorBlinkEnabled) {
        if (!cursorBlinkEnabled) {
            cursorVisible = true
            viewRef?.invalidate()
        }
    }

    val wrappedOnInput: (ByteArray) -> Unit = { data ->
        lastInputTime = System.currentTimeMillis()
        cursorVisible = true
        onInput(data)
    }

    val resetBlink: () -> Unit = {
        lastInputTime = System.currentTimeMillis()
        cursorVisible = true
    }

    AndroidView(
        factory = { context ->
            TerminalCanvasView(context).apply {
                this.engineHandle = engineHandle
                this.fontSize = fontSize
                this.onInputCallback = wrappedOnInput
                this.onActivityCallback = resetBlink
                this.ctrlPressedProvider = { ctrlState }
                this.cursorVisibleProvider = { cursorVisible }
                this.colorScheme = colorScheme
                this.onCloseCallback = onClose
                viewRef = this
                onViewReady(this)
            }
        },
        modifier = modifier,
        update = { view ->
            val prevHandle = view.engineHandle
            val prevScheme = view.colorScheme
            viewRef = view
            view.engineHandle = engineHandle
            view.fontSize = fontSize
            view.onInputCallback = wrappedOnInput
            view.onActivityCallback = resetBlink
            view.ctrlPressedProvider = { ctrlState }
            view.cursorVisibleProvider = { cursorVisible }
            view.colorScheme = colorScheme
            view.onCloseCallback = onClose
            if (engineHandle != 0L && engineHandle != prevHandle) {
                view.resetFrameCache()
                view.handleResize()
            }
            if (prevScheme != colorScheme) {
                view.onColorSchemeChanged()
            }
            view.invalidate()
        }
    )
}

private class BgSpan(val start: Int, val count: Int, val color: Int)

private class TextSpan(
    val startCol: Int,
    val text: String,
    val color: Int,
    val bold: Boolean,
    val italic: Boolean,
    val dim: Boolean,
)

private class RowRenderData {
    val bg = ArrayList<BgSpan>(8)
    val text = ArrayList<TextSpan>(16)

    fun clear() {
        bg.clear()
        text.clear()
    }
}

class TerminalCanvasView(context: Context) : View(context), View.OnCreateContextMenuListener {
    var engineHandle: Long = 0L
    var fontSize: Float = 8f
        set(value) {
            field = value
            updatePaint()
        }
    var onInputCallback: (ByteArray) -> Unit = {}
    var onActivityCallback: () -> Unit = {}
    var onCloseCallback: () -> Unit = {}
    var ctrlPressedProvider: () -> Boolean = { false }
    var cursorVisibleProvider: () -> Boolean = { true }
    var colorScheme: TerminalColorScheme? = null

    private var cols = 80
    private var rows = 24
    private var sentCols = 0
    private var sentRows = 0
    private var resizedHandle = 0L

    private val clipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    // Scrollback drag
    private var isScrolling = false
    private var scrollDownX = 0f
    private var scrollDownY = 0f
    private var scrollLastY = 0f
    private var scrollAccum = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    // Text selection
    private var isSelecting = false
    private var selectionStartX = 0
    private var selectionStartY = 0
    private var selectionEndX = 0
    private var selectionEndY = 0

    private val selectionPaint = Paint().apply {
        color = Color.argb(100, 100, 150, 255)
        style = Paint.Style.FILL
    }

    companion object {
        private const val MENU_COPY = 1
        private const val MENU_PASTE = 2
        private const val MENU_SELECT_ALL = 3
    }

    // Bundled Nerd Font so the starship/eza icon glyphs render instead of tofu.
    private val terminalTypeface: Typeface by lazy {
        try {
            Typeface.createFromAsset(context.assets, "fonts/JetBrainsMonoNerdFontMono-Regular.ttf")
        } catch (_: Exception) {
            Typeface.MONOSPACE
        }
    }

    private val textPaint = Paint().apply {
        color = Color.WHITE
        typeface = terminalTypeface
        isAntiAlias = true
        isSubpixelText = true
    }

    private val cursorPaint = Paint().apply {
        color = Color.WHITE
        alpha = 255
    }
    private val bgPaint = Paint()
    private val fgPaint = Paint().apply {
        typeface = terminalTypeface
        isAntiAlias = true
        isSubpixelText = true
    }

    // Measured once per font change, not once per cell per frame.
    private var cachedCharWidth = 0f
    private var cachedLineHeight = 0f

    // Decoded row cache + reusable direct frame buffer; only dirty rows are
    // refreshed over JNI, clean rows are redrawn from cached spans.
    private var frameBuffer: ByteBuffer? = null
    private var rowCache: Array<RowRenderData?> = arrayOfNulls(24)

    private val charWidth: Float
        get() = cachedCharWidth

    private val lineHeight: Float
        get() = cachedLineHeight

    private var needsResize = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val newSize = fontSize * detector.scaleFactor
            if (newSize in 4f..30f) {
                fontSize = newSize
                needsResize = true
                updatePaint()
                invalidate()
            }
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            if (needsResize) {
                needsResize = false
                handleResize()
            }
        }
    })

    private val dirtyPoller = object : Runnable {
        override fun run() {
            if (engineHandle != 0L && RinLib.hasDirtyRows(engineHandle)) {
                invalidate()
            }
            postDelayed(this, 16)
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setOnCreateContextMenuListener(this)
        updatePaint()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(dirtyPoller, 16)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(dirtyPoller)
        removeCallbacks(resizeRunnable)
        super.onDetachedFromWindow()
    }

    private fun updatePaint() {
        textPaint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            fontSize,
            resources.displayMetrics
        )
        fgPaint.textSize = textPaint.textSize
        cachedCharWidth = textPaint.measureText("W")
        val metrics = textPaint.fontMetrics
        cachedLineHeight = metrics.descent - metrics.ascent
    }

    fun resetFrameCache() {
        rowCache = arrayOfNulls(rows)
        frameBuffer = null
    }

    fun onColorSchemeChanged() {
        resetFrameCache()
        if (engineHandle != 0L) RinLib.markAllDirty(engineHandle)
        invalidate()
    }

    private fun ensureFrameBuffer(): ByteBuffer {
        val needed = (rows * (2 + cols * 3) + 16) * 4
        val existing = frameBuffer
        if (existing != null && existing.capacity() >= needed) return existing
        return ByteBuffer.allocateDirect(needed)
            .order(ByteOrder.nativeOrder())
            .also { frameBuffer = it }
    }

    private fun fetchDirtyFrame(schemeBg: Int) {
        var attempts = 0
        while (attempts < 4) {
            val buffer = ensureFrameBuffer()
            val written = RinLib.renderDirtyRows(engineHandle, buffer)
            if (written < 0) {
                val grown = maxOf(buffer.capacity() * 2, (rows * (2 + cols * 3) + 16) * 8)
                frameBuffer = ByteBuffer.allocateDirect(grown).order(ByteOrder.nativeOrder())
                attempts++
                continue
            }
            if (written == 0) return
            if (rowCache.size != rows) rowCache = arrayOfNulls(rows)
            val ints = buffer.asIntBuffer()
            var p = 0
            while (p + 1 < written) {
                val rowY = ints.get(p)
                val count = ints.get(p + 1)
                p += 2
                if (rowY in 0 until rows) {
                    val cached = rowCache[rowY] ?: RowRenderData().also { rowCache[rowY] = it }
                    decodeRow(ints, p, count, cached, schemeBg)
                }
                p += count * 3
            }
            return
        }
    }

    private fun decodeRow(ints: IntBuffer, start: Int, count: Int, row: RowRenderData, schemeBg: Int) {
        row.clear()
        var p = start
        var xPos = 0
        var bgStart = 0
        var bgCount = 0
        var bgAcc = 0
        val run = runBuilder
        var runX = 0
        var runFg = 0
        var runBold = false
        var runItalic = false
        var runDim = false
        run.setLength(0)

        fun flushRun() {
            if (run.isNotEmpty()) {
                row.text.add(TextSpan(runX, run.toString(), runFg, runBold, runItalic, runDim))
                run.setLength(0)
            }
        }

        fun flushBg() {
            if (bgCount > 0) {
                row.bg.add(BgSpan(bgStart, bgCount, bgAcc))
                bgCount = 0
            }
        }

        for (n in 0 until count) {
            val charFlags = ints.get(p)
            val fgColorPacked = ints.get(p + 1)
            val bgColorPacked = ints.get(p + 2)
            p += 3

            val charCode = charFlags and 0x001F_FFFF
            val isBold = (charFlags and (1 shl 21)) != 0
            val isItalic = (charFlags and (1 shl 22)) != 0
            val isDim = (charFlags and (1 shl 23)) != 0
            val isWide = (charFlags and (1 shl 24)) != 0
            val advance = if (isWide) 2 else 1

            val fgR = (fgColorPacked shr 16) and 0xFF
            val fgG = (fgColorPacked shr 8) and 0xFF
            val fgB = fgColorPacked and 0xFF
            val bgR = (bgColorPacked shr 16) and 0xFF
            val bgG = (bgColorPacked shr 8) and 0xFF
            val bgB = bgColorPacked and 0xFF

            val fgColor = rgbToAnsiIndex(fgR, fgG, fgB)?.let { getMonetColor(it) }
                ?: Color.rgb(fgR, fgG, fgB)
            val bgColor = rgbToAnsiIndex(bgR, bgG, bgB)?.let { getMonetColor(it) }
                ?: Color.rgb(bgR, bgG, bgB)

            if (bgColor != schemeBg && bgColor != Color.BLACK) {
                if (bgCount > 0 && bgAcc == bgColor) {
                    bgCount += advance
                } else {
                    flushBg()
                    bgStart = xPos
                    bgCount = advance
                    bgAcc = bgColor
                }
            } else {
                flushBg()
            }

            val canBatch = charCode in 0x20..0x7E && !isWide &&
                (run.isEmpty() || (fgColor == runFg && isBold == runBold &&
                    isItalic == runItalic && isDim == runDim))
            if (canBatch) {
                if (run.isEmpty()) {
                    runX = xPos
                    runFg = fgColor
                    runBold = isBold
                    runItalic = isItalic
                    runDim = isDim
                }
                run.append(charCode.toChar())
            } else {
                flushRun()
                if (charCode != 0 && charCode != ' '.code) {
                    row.text.add(
                        TextSpan(
                            startCol = xPos,
                            text = Character.toChars(charCode).concatToString(),
                            color = fgColor,
                            bold = isBold,
                            italic = isItalic,
                            dim = isDim,
                        )
                    )
                }
            }
            xPos += advance
        }
        flushBg()
        flushRun()
    }

    private val runBuilder = StringBuilder(256)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        handleResize()
    }

    private val resizeRunnable = Runnable {
        if (width > 0 && height > 0 && charWidth > 0 && lineHeight > 0) {
            val newCols = (width / charWidth).toInt().coerceAtLeast(1)
            val newRows = (height / lineHeight).toInt().coerceAtLeast(1)
            if (engineHandle != 0L &&
                (newCols != sentCols || newRows != sentRows || engineHandle != resizedHandle)
            ) {
                sentCols = newCols
                sentRows = newRows
                resizedHandle = engineHandle
                cols = newCols
                rows = newRows
                resetFrameCache()
                RinLib.resize(engineHandle, newCols, newRows)
                invalidate()
            }
        }
    }

    fun handleResize() {
        removeCallbacks(resizeRunnable)
        // The IME animates the window height over dozens of frames. Resizing the
        // PTY on every frame makes the shell repaint its prompt dozens of times
        // (fish redraws it at a shifted row each time), so only the settled size
        // is pushed to the native side.
        postDelayed(resizeRunnable, 120)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isScrolling = false
                scrollAccum = 0f
                scrollDownX = event.x
                scrollDownY = event.y
                scrollLastY = event.y

                val x = (event.x / charWidth).toInt().coerceIn(0, cols - 1)
                val y = (event.y / lineHeight).toInt().coerceIn(0, rows - 1)

                if (isSelecting) {
                    isSelecting = false
                    invalidate()
                } else {
                    selectionStartX = x
                    selectionStartY = y
                    selectionEndX = x
                    selectionEndY = y
                }

                requestFocus()
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = event.y - scrollDownY
                val dx = event.x - scrollDownX

                if (!isSelecting && !isScrolling && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                    // Vertical drag walks through the scrollback instead of
                    // sweeping a selection.
                    isScrolling = true
                    scrollLastY = event.y
                    scrollAccum = 0f
                }

                if (isScrolling) {
                    // Content follows the finger: dragging down reveals older
                    // lines, dragging up returns to the prompt.
                    scrollAccum += event.y - scrollLastY
                    scrollLastY = event.y
                    val lh = lineHeight
                    if (lh > 0f && abs(scrollAccum) >= lh) {
                        val lines = (scrollAccum / lh).toInt()
                        scrollAccum -= lines * lh
                        if (engineHandle != 0L) {
                            RinLib.scrollBy(engineHandle, lines)
                            invalidate()
                        }
                    }
                } else if (event.eventTime - event.downTime > 300) {
                    isSelecting = true
                    val x = (event.x / charWidth).toInt().coerceIn(0, cols - 1)
                    val y = (event.y / lineHeight).toInt().coerceIn(0, rows - 1)
                    selectionEndX = x
                    selectionEndY = y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (isScrolling) {
                    isScrolling = false
                } else if (isSelecting) {
                    showContextMenu()
                } else {
                    // Tap: back to the prompt, then show the keyboard. Done on
                    // release so a scroll gesture does not raise the IME.
                    if (engineHandle != 0L) {
                        val offset = RinLib.getScrollOffset(engineHandle)
                        if (offset > 0) {
                            RinLib.scrollBy(engineHandle, -offset)
                            invalidate()
                        }
                    }
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        }
        return true
    }

    override fun onCreateContextMenu(menu: ContextMenu, v: View, menuInfo: ContextMenu.ContextMenuInfo?) {
        menu.setHeaderTitle("Terminal")

        if (isSelecting) {
            menu.add(0, MENU_COPY, 0, "Copy").setOnMenuItemClickListener {
                copySelectedText()
                isSelecting = false
                invalidate()
                true
            }
        }

        menu.add(0, MENU_PASTE, 0, "Paste").setOnMenuItemClickListener {
            pasteFromClipboard()
            true
        }

        menu.add(0, MENU_SELECT_ALL, 0, "Select All").setOnMenuItemClickListener {
            selectAll()
            true
        }
    }

    private fun selectAll() {
        isSelecting = true
        selectionStartX = 0
        selectionStartY = 0
        selectionEndX = cols - 1
        selectionEndY = rows - 1
        invalidate()
        showContextMenu()
    }

    private fun copySelectedText() {
        if (engineHandle == 0L || !isSelecting) return

        val textBuilder = StringBuilder()
        val (startY, startX, endY, endX) = if (selectionStartY < selectionEndY ||
            (selectionStartY == selectionEndY && selectionStartX <= selectionEndX)) {
            listOf(selectionStartY, selectionStartX, selectionEndY, selectionEndX)
        } else {
            listOf(selectionEndY, selectionEndX, selectionStartY, selectionStartX)
        }

        for (y in startY..endY) {
            val line = RinLib.getLine(engineHandle, y)

            when {
                y == startY && y == endY -> {
                    val start = startX.coerceIn(0, line.length)
                    val end = (endX + 1).coerceIn(0, line.length)
                    textBuilder.append(line.substring(start, end))
                }
                y == startY -> {
                    val start = startX.coerceIn(0, line.length)
                    textBuilder.append(line.substring(start).trimEnd())
                    textBuilder.append("\n")
                }
                y == endY -> {
                    val end = (endX + 1).coerceIn(0, line.length)
                    textBuilder.append(line.substring(0, end))
                }
                else -> {
                    textBuilder.append(line.trimEnd())
                    textBuilder.append("\n")
                }
            }
        }

        val clip = ClipData.newPlainText("terminal", textBuilder.toString())
        clipboardManager.setPrimaryClip(clip)

        android.widget.Toast.makeText(context, "Copied to clipboard", android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun pasteFromClipboard() {
        val clip = clipboardManager.primaryClip
        if (clip != null && clip.itemCount > 0) {
            val text = clip.getItemAt(0).text?.toString() ?: return
            val bracketed = engineHandle != 0L && RinLib.isBracketedPaste(engineHandle)
            val payload = if (bracketed) "\u001b[200~$text\u001b[201~" else text
            onInputCallback(payload.toByteArray())
            invalidate()
        }
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN

        return object : BaseInputConnection(this, true) {
            private var composingText = StringBuilder()

            override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
                // Hold the composition until it is committed. Sending it as it
                // grows duplicates/garble CJK and predictive input.
                composingText.setLength(0)
                composingText.append(text)
                return true
            }

            override fun finishComposingText(): Boolean {
                if (composingText.isNotEmpty()) {
                    sendToTerminal(composingText.toString())
                    composingText.setLength(0)
                }
                return true
            }

            override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
                composingText.setLength(0)
                sendToTerminal(text.toString())
                return true
            }

            private fun sendToTerminal(text: String) {
                if (text.isEmpty()) return
                if (engineHandle != 0L && !RinLib.isAlive(engineHandle)) {
                    if (text.contains("\n") || text.contains("\r")) {
                        onCloseCallback()
                    }
                    return
                }
                val data = if (ctrlPressedProvider() && text.length == 1) {
                    val char = text[0].lowercaseChar()
                    if (char in 'a'..'z') {
                        byteArrayOf((char.code - 96).toByte())
                    } else {
                        text.toByteArray()
                    }
                } else {
                    text.toByteArray()
                }
                onInputCallback(data)
                invalidate()
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    onActivityCallback()
                    val bytes = encodeKey(event.keyCode, event)
                    if (bytes != null) {
                        onInputCallback(bytes)
                        invalidate()
                        return true
                    }
                    val unicodeChar = event.unicodeChar
                    if (unicodeChar != 0) {
                        sendToTerminal(unicodeChar.toChar().toString())
                        return true
                    }
                }
                return super.sendKeyEvent(event)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength) {
                    onInputCallback(byteArrayOf(0x7F))
                }
                invalidate()
                return true
            }
        }
    }

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (imm.isActive) {
                imm.hideSoftInputFromWindow(windowToken, 0)
                return true
            }
            onInputCallback(byteArrayOf(0x1B))
            invalidate()
            return true
        }
        return super.onKeyPreIme(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event == null) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) onActivityCallback()

        val bytes = encodeKey(keyCode, event)
        if (bytes != null) {
            onInputCallback(bytes)
            invalidate()
            return true
        }

        // Ctrl+letter produces no unicodeChar on a hardware keyboard.
        if (event.isCtrlPressed && keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            onInputCallback(byteArrayOf((keyCode - KeyEvent.KEYCODE_A + 1).toByte()))
            invalidate()
            return true
        }

        // Hardware keyboards deliver printable characters as key events, not
        // through the InputConnection. Without this, no letter ever reaches the
        // PTY from a physical keyboard or adb `input text`.
        val unicode = event.unicodeChar
        if (unicode != 0 && !event.isCtrlPressed && Character.isValidCodePoint(unicode)) {
            val encoded = String(Character.toChars(unicode)).toByteArray()
            onInputCallback(if (event.isAltPressed) byteArrayOf(0x1B) + encoded else encoded)
            invalidate()
            return true
        }

        return super.onKeyDown(keyCode, event)
    }

    private fun encodeKey(keyCode: Int, event: KeyEvent?): ByteArray? {
        val appCursor = engineHandle != 0L && RinLib.hasApplicationCursorKeys(engineHandle)
        val ctrl = event?.isCtrlPressed == true
        val alt = event?.isAltPressed == true
        val shift = event?.isShiftPressed == true
        val mod = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)

        val arrows = keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_MOVE_HOME ||
            keyCode == KeyEvent.KEYCODE_MOVE_END

        fun csi(final: Char): ByteArray = when {
            mod > 1 -> "\u001b[1;$mod$final".toByteArray()
            appCursor -> "\u001bO$final".toByteArray()
            else -> "\u001b[$final".toByteArray()
        }

        fun tilde(n: Int): ByteArray =
            if (mod > 1) "\u001b[$n;$mod~".toByteArray() else "\u001b[$n~".toByteArray()

        fun fn(final: Char, tildeN: Int = 0): ByteArray = when {
            tildeN > 0 -> tilde(tildeN)
            mod > 1 -> "\u001b[1;$mod$final".toByteArray()
            else -> "\u001bO$final".toByteArray()
        }

        val base = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> csi('A')
            KeyEvent.KEYCODE_DPAD_DOWN -> csi('B')
            KeyEvent.KEYCODE_DPAD_RIGHT -> csi('C')
            KeyEvent.KEYCODE_DPAD_LEFT -> csi('D')
            KeyEvent.KEYCODE_MOVE_HOME -> csi('H')
            KeyEvent.KEYCODE_MOVE_END -> csi('F')
            KeyEvent.KEYCODE_PAGE_UP -> tilde(5)
            KeyEvent.KEYCODE_PAGE_DOWN -> tilde(6)
            KeyEvent.KEYCODE_INSERT -> tilde(2)
            KeyEvent.KEYCODE_FORWARD_DEL -> tilde(3)
            KeyEvent.KEYCODE_TAB ->
                if (shift) byteArrayOf(0x1B, '['.code.toByte(), 'Z'.code.toByte())
                else byteArrayOf(0x09)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                byteArrayOf(0x0D)
            KeyEvent.KEYCODE_DEL -> byteArrayOf(0x7F)
            KeyEvent.KEYCODE_ESCAPE -> byteArrayOf(0x1B)
            KeyEvent.KEYCODE_F1 -> fn('P')
            KeyEvent.KEYCODE_F2 -> fn('Q')
            KeyEvent.KEYCODE_F3 -> fn('R')
            KeyEvent.KEYCODE_F4 -> fn('S')
            KeyEvent.KEYCODE_F5 -> fn('P', 15)
            KeyEvent.KEYCODE_F6 -> fn('Q', 17)
            KeyEvent.KEYCODE_F7 -> fn('R', 18)
            KeyEvent.KEYCODE_F8 -> fn('S', 19)
            KeyEvent.KEYCODE_F9 -> fn('P', 20)
            KeyEvent.KEYCODE_F10 -> fn('Q', 21)
            KeyEvent.KEYCODE_F11 -> fn('R', 23)
            KeyEvent.KEYCODE_F12 -> fn('S', 24)
            else -> null
        } ?: return null

        if (!alt || arrows) return base
        return byteArrayOf(0x1B) + base
    }

    private fun rgbToAnsiIndex(r: Int, g: Int, b: Int): Int? {
        return when {
            r == 0 && g == 0 && b == 0 -> 0
            r == 205 && g == 49 && b == 49 -> 1
            r == 13 && g == 188 && b == 121 -> 2
            r == 229 && g == 229 && b == 16 -> 3
            r == 36 && g == 114 && b == 200 -> 4
            r == 188 && g == 63 && b == 188 -> 5
            r == 17 && g == 168 && b == 205 -> 6
            r == 229 && g == 229 && b == 229 -> 7
            r == 102 && g == 102 && b == 102 -> 8
            r == 241 && g == 76 && b == 76 -> 9
            r == 35 && g == 209 && b == 139 -> 10
            r == 245 && g == 245 && b == 67 -> 11
            r == 59 && g == 142 && b == 234 -> 12
            r == 214 && g == 112 && b == 214 -> 13
            r == 41 && g == 184 && b == 219 -> 14
            r == 255 && g == 255 && b == 255 -> 15
            else -> null
        }
    }

    private fun getMonetColor(index: Int): Int {
        val scheme = colorScheme ?: return Color.WHITE
        return when (index) {
            0 -> scheme.black
            1 -> scheme.red
            2 -> scheme.green
            3 -> scheme.yellow
            4 -> scheme.blue
            5 -> scheme.magenta
            6 -> scheme.cyan
            7 -> scheme.white
            8 -> scheme.brightBlack
            9 -> scheme.brightRed
            10 -> scheme.brightGreen
            11 -> scheme.brightYellow
            12 -> scheme.brightBlue
            13 -> scheme.brightMagenta
            14 -> scheme.brightCyan
            15 -> scheme.brightWhite
            else -> scheme.foreground
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scheme = colorScheme
        val schemeBg = scheme?.background ?: 0xFF0D0D0D.toInt()
        canvas.drawColor(schemeBg)

        if (engineHandle == 0L) return

        fgPaint.textSize = textPaint.textSize

        val charW = cachedCharWidth
        val lh = cachedLineHeight
        if (charW <= 0f || lh <= 0f) return

        if (RinLib.hasDirtyRows(engineHandle)) {
            fetchDirtyFrame(schemeBg)
        }

        var selStartY = -1
        var selStartX = 0
        var selEndY = -1
        var selEndX = 0
        if (isSelecting) {
            if (selectionStartY < selectionEndY ||
                (selectionStartY == selectionEndY && selectionStartX <= selectionEndX)
            ) {
                selStartY = selectionStartY
                selStartX = selectionStartX
                selEndY = selectionEndY
                selEndX = selectionEndX
            } else {
                selStartY = selectionEndY
                selStartX = selectionEndX
                selEndY = selectionStartY
                selEndX = selectionStartX
            }
        }

        val baselineY = lh - fgPaint.descent()

        for (y in 0 until rows) {
            val row = rowCache.getOrNull(y) ?: continue

            for (span in row.bg) {
                bgPaint.color = span.color
                canvas.drawRect(
                    span.start * charW,
                    y * lh,
                    (span.start + span.count) * charW,
                    (y + 1) * lh,
                    bgPaint
                )
            }

            if (isSelecting && y in selStartY..selEndY) {
                val from = if (y == selStartY) selStartX else 0
                val to = (if (y == selEndY) selEndX else cols - 1).coerceAtMost(cols - 1)
                if (to >= from && from < cols) {
                    canvas.drawRect(
                        from * charW,
                        y * lh,
                        (to + 1) * charW,
                        (y + 1) * lh,
                        selectionPaint
                    )
                }
            }

            for (span in row.text) {
                fgPaint.color = span.color
                fgPaint.isFakeBoldText = span.bold
                fgPaint.textSkewX = if (span.italic) -0.25f else 0f
                fgPaint.alpha = if (span.dim) 150 else 255
                canvas.drawText(
                    span.text,
                    0,
                    span.text.length,
                    span.startCol * charW,
                    y * lh + baselineY,
                    fgPaint
                )
            }
        }

        if (cursorVisibleProvider() && !isSelecting && RinLib.getScrollOffset(engineHandle) == 0 &&
            RinLib.isCursorVisible(engineHandle)
        ) {
            val cx = RinLib.getCursorX(engineHandle)
            val cy = RinLib.getCursorY(engineHandle)
            if (cx < cols && cy < rows) {
                cursorPaint.color = scheme?.cursor ?: Color.WHITE
                cursorPaint.alpha = 255
                val cursorHeight = lh * 0.15f
                val baseY = (cy + 1) * lh
                canvas.drawRect(
                    cx * charW,
                    baseY - cursorHeight,
                    cx * charW + charW,
                    baseY,
                    cursorPaint
                )
            }
        }
    }
}