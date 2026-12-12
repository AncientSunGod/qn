package com.lagradost.quicknovel

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.OpenableColumns
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.Voice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.animation.doOnEnd
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.children
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import com.jaredrummler.android.colorpicker.ColorPickerDialog
import com.jaredrummler.android.colorpicker.ColorPickerDialogListener
import com.lagradost.quicknovel.CommonActivity.showToast
import com.lagradost.quicknovel.DataStore.getKey
import com.lagradost.quicknovel.DataStore.setKey
import com.lagradost.quicknovel.TTSNotifications.TTS_NOTIFICATION_ID
import com.lagradost.quicknovel.databinding.ColorRoundCheckmarkBinding
import com.lagradost.quicknovel.databinding.ReadBottomSettingsBinding
import com.lagradost.quicknovel.databinding.ReadMainBinding
import com.lagradost.quicknovel.databinding.SingleOverscrollChapterBinding
import com.lagradost.quicknovel.mvvm.Resource
import com.lagradost.quicknovel.mvvm.observe
import com.lagradost.quicknovel.mvvm.observeNullable
import com.lagradost.quicknovel.ui.CONFIG_COLOR
import com.lagradost.quicknovel.ui.CONFIG_FONT
import com.lagradost.quicknovel.ui.CONFIG_FONT_BOLD
import com.lagradost.quicknovel.ui.OrientationType
import com.lagradost.quicknovel.ui.ReadingType
import com.lagradost.quicknovel.ui.ScrollIndex
import com.lagradost.quicknovel.ui.ScrollVisibilityIndex
import com.lagradost.quicknovel.ui.ScrollVisibilityItem
import com.lagradost.quicknovel.ui.TextAdapter
import com.lagradost.quicknovel.ui.TextConfig
import com.lagradost.quicknovel.ui.TextVisualLine
import com.lagradost.quicknovel.ui.ViewHolderState
import com.lagradost.quicknovel.util.Coroutines.ioSafe
import com.lagradost.quicknovel.util.SingleSelectionHelper.showDialog
import com.lagradost.quicknovel.util.UIHelper.colorFromAttribute
import com.lagradost.quicknovel.util.UIHelper.fixPaddingStatusbar
import com.lagradost.quicknovel.util.UIHelper.getStatusBarHeight
import com.lagradost.quicknovel.util.UIHelper.popupMenu
import com.lagradost.quicknovel.util.UIHelper.systemFonts
import com.lagradost.quicknovel.util.divCeil
import com.lagradost.quicknovel.util.toPx
import java.io.File
import java.lang.Integer.max
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.roundToInt
import kotlin.properties.Delegates
import com.google.android.material.tabs.TabLayout
import com.lagradost.quicknovel.ReadActivityViewModel.MLSettings.Companion.AUTO_LANG
import com.lagradost.quicknovel.util.SubtitleHelper
import com.lagradost.quicknovel.util.UIHelper.fixSystemBarsPadding
import kotlin.collections.map
import com.lagradost.quicknovel.util.translation.models.TranslationEngineMode
import com.lagradost.quicknovel.util.translation.models.TranslatorAgents
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun shouldSkipTtsAutoScroll(
    ttsLock: Boolean,
    isUserTouchingReader: Boolean,
): Boolean {
    return !ttsLock || isUserTouchingReader
}

internal fun shouldSkipTtsAutoScroll(
    scrollMode: TtsScrollMode,
    isUserTouchingReader: Boolean,
    isUserScrollingReader: Boolean = false,
): Boolean {
    return scrollMode == TtsScrollMode.MANUAL || isUserTouchingReader || isUserScrollingReader
}

internal fun shouldSyncTtsAfterUserDrag(scrollMode: TtsScrollMode): Boolean {
    return scrollMode == TtsScrollMode.STICKY_LOCK
}

internal fun computeClassicTopTtsScrollDelta(
    lineTop: Int,
    lineBottom: Int,
    viewportTop: Int,
    viewportBottom: Int,
    comfortMargin: Int,
    topAnchorOffset: Int,
): Int {
    val safeTop = viewportTop + comfortMargin
    val safeBottom = viewportBottom - comfortMargin
    val lineHeight = (lineBottom - lineTop).coerceAtLeast(0)
    val maxAnchorTop = (safeBottom - lineHeight).coerceAtLeast(safeTop)
    val anchorTop = (viewportTop + topAnchorOffset).coerceIn(safeTop, maxAnchorTop)
    val delta = lineTop - anchorTop
    return if (delta.absoluteValue <= 2) 0 else delta
}

internal fun resolveTtsLockTargetTop(
    currentLockTop: Int?,
    lineTop: Int,
    lineBottom: Int,
    viewportTop: Int,
    viewportBottom: Int,
    comfortMargin: Int,
    fallbackAnchorOffset: Int,
): Int {
    val safeTop = viewportTop + comfortMargin
    val safeBottom = viewportBottom - comfortMargin
    val lineHeight = (lineBottom - lineTop).coerceAtLeast(0)
    val maxAnchorTop = (safeBottom - lineHeight).coerceAtLeast(safeTop)
    if (currentLockTop != null) {
        return currentLockTop.coerceIn(safeTop, maxAnchorTop)
    }
    if (lineTop in safeTop..maxAnchorTop) {
        return lineTop
    }
    return (viewportTop + fallbackAnchorOffset).coerceIn(safeTop, maxAnchorTop)
}

internal fun computeTtsScrollDelta(
    lineTop: Int,
    lineBottom: Int,
    viewportTop: Int,
    viewportBottom: Int,
    comfortMargin: Int,
    readingAnchorOffset: Int,
): Int {
    val safeTop = viewportTop + comfortMargin
    val safeBottom = viewportBottom - comfortMargin
    val lineHeight = (lineBottom - lineTop).coerceAtLeast(0)
    val maxAnchorTop = (safeBottom - lineHeight).coerceAtLeast(safeTop)
    val targetTop = (viewportTop + readingAnchorOffset).coerceIn(safeTop, maxAnchorTop)
    val delta = lineTop - targetTop
    return if (delta.absoluteValue <= 2) 0 else delta
}

class ReadActivity2 : AppCompatActivity(), ColorPickerDialogListener {
    companion object {
        private var _readActivity: WeakReference<ReadActivity2>? = null
        var readActivity
            get() = _readActivity?.get()
            private set(value) {
                _readActivity = WeakReference(value)
            }
    }

    private var isSystemUiVisible: Boolean = false
    private var bottomNavAnimator: ObjectAnimator? = null
    private var progressBarAnimator: ObjectAnimator? = null
    private var toolbarAnimator: ObjectAnimator? = null
    private var pendingBottomNavShowRunnable: Runnable? = null

    private fun cancelSystemUiTransitions() {
        pendingBottomNavShowRunnable?.let { runnable ->
            binding.readerBottomViewHolder.removeCallbacks(runnable)
        }
        pendingBottomNavShowRunnable = null
        bottomNavAnimator?.cancel()
        bottomNavAnimator = null
        progressBarAnimator?.cancel()
        progressBarAnimator = null
        toolbarAnimator?.cancel()
        toolbarAnimator = null
    }

    private fun hideSystemUI() {
        isSystemUiVisible = false
        cancelSystemUiTransitions()

        WindowInsetsControllerCompat(window, binding.readerContainer).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val bottomView = binding.readerBottomViewHolder
        val bottomParams = bottomView.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val bottomMargin = bottomParams?.bottomMargin?.toFloat() ?: 0f
        bottomView.translationY = 0f
        bottomNavAnimator = ObjectAnimator.ofFloat(
            bottomView,
            "translationY",
            bottomView.height.toFloat() + bottomMargin
        ).apply {
            duration = 200
            doOnEnd {
                if (!isSystemUiVisible) {
                    bottomView.isVisible = false
                }
            }
            start()
        }

        progressBarAnimator = ObjectAnimator.ofFloat(binding.readerProgressContainer, "translationY", 0f).apply {
            duration = 250
            start()
        }

        val topParams = binding.readToolbarHolder.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val topMargin = topParams?.topMargin?.toFloat() ?: (12 * resources.displayMetrics.density)
        binding.readToolbarHolder.translationY = 0f
        toolbarAnimator = ObjectAnimator.ofFloat(
            binding.readToolbarHolder,
            "translationY",
            -(binding.readToolbarHolder.height.toFloat() + topMargin)
        ).apply {
            duration = 200
            doOnEnd {
                if (!isSystemUiVisible) {
                    binding.readToolbarHolder.isVisible = false
                }
            }
            start()
        }
    }

    private fun showSystemUI() {
        isSystemUiVisible = true
        cancelSystemUiTransitions()

        WindowInsetsControllerCompat(
            window,
            binding.readerContainer
        ).show(WindowInsetsCompat.Type.systemBars())

        binding.readToolbarHolder.isVisible = true

        val bottomView = binding.readerBottomViewHolder
        bottomView.isVisible = true
        val runnable = Runnable {
            if (!isSystemUiVisible || !bottomView.isAttachedToWindow) return@Runnable
            pendingBottomNavShowRunnable = null
            val params = bottomView.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            val margin = params?.bottomMargin?.toFloat() ?: 0f
            bottomView.translationY = bottomView.height.toFloat() + margin
            bottomNavAnimator = ObjectAnimator.ofFloat(bottomView, "translationY", 0f).apply {
                duration = 250
                start()
            }
            val progressParams = binding.readerProgressContainer.layoutParams as? android.view.ViewGroup.MarginLayoutParams
            val progressBottomMargin = progressParams?.bottomMargin?.toFloat() ?: 0f
            val targetProgressY = -((bottomView.height.toFloat() + margin - progressBottomMargin) + 10.toPx)
                .coerceAtLeast(0f)
            progressBarAnimator = ObjectAnimator.ofFloat(
                binding.readerProgressContainer,
                "translationY",
                targetProgressY
            ).apply {
                duration = 250
                start()
            }
        }
        pendingBottomNavShowRunnable = runnable
        bottomView.post(runnable)

        val topParams = binding.readToolbarHolder.layoutParams as? android.view.ViewGroup.MarginLayoutParams
        val topMargin = topParams?.topMargin?.toFloat() ?: (12 * resources.displayMetrics.density)
        binding.readToolbarHolder.translationY = -(binding.readToolbarHolder.height.toFloat() + topMargin)

        toolbarAnimator = ObjectAnimator.ofFloat(binding.readToolbarHolder, "translationY", 0f).apply {
            duration = 250
            start()
        }
    }

    lateinit var binding: ReadMainBinding
    private val viewModel: ReadActivityViewModel by viewModels()

    private val importFontLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            val displayName = contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: "custom-font.ttf"
            val safeName = displayName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_")
            val extension = safeName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (extension !in setOf("ttf", "otf", "ttc", "otc")) {
                showToast("Choose a .ttf, .otf, .ttc or .otc font file")
                return@registerForActivityResult
            }
            val directory = File(filesDir, "reader-fonts").apply { mkdirs() }
            val destination = File(directory, safeName)
            contentResolver.openInputStream(uri)?.use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Unable to open selected font")
            // Validate the font before making it the active reader typeface.
            android.graphics.Typeface.createFromFile(destination)
            viewModel.textFont = destination.name
            updateTextAdapterConfig()
            showToast("Font imported: " + destination.name)
        } catch (error: Exception) {
            showToast("Could not import font: " + (error.message ?: "unknown error"))
        }
    }


    private var _imageHolder: WeakReference<LinearLayout>? = null
    var imageHolder
        get() = _imageHolder?.get()
        set(value) {
            _imageHolder = WeakReference(value)
        }

    override fun onColorSelected(dialog: Int, color: Int) {
        when (dialog) {
            0 -> setBackgroundColor(color)
            1 -> setTextColor(color)
            2 -> viewModel.progressColor = color
        }
    }

    private fun setBackgroundColor(color: Int) {
        viewModel.backgroundColor = color
    }

    private fun setTextColor(color: Int) {
        viewModel.textColor = color
    }

    override fun onDialogDismissed(dialog: Int) {
        if (dialog == 2 && ::textAdapter.isInitialized) {
            updateOtherTextConfig(textAdapter.config)
        }
        updateImages()
    }

    private fun updateImages() {
        val bgColors = resources.getIntArray(R.array.readerBgColors)
        val textColors = resources.getIntArray(R.array.readerTextColors)
        val color = viewModel.backgroundColor
        val colorPrimary = colorFromAttribute(R.attr.colorPrimary)
        val colorPrim = ColorStateList.valueOf(colorPrimary)
        val colorTrans = ColorStateList.valueOf(Color.TRANSPARENT)
        var foundCurrentColor = false
        val fullAlpha = 200
        val fadedAlpha = 50

        for ((index, imgHolder) in imageHolder?.children?.withIndex() ?: return) {
            val img = imgHolder.findViewById<ImageView>(R.id.image1) ?: return

            if (index == bgColors.size) { // CUSTOM COLOR
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    img.foregroundTintList = colorPrim
                    img.foreground = ContextCompat.getDrawable(
                        this,
                        if (foundCurrentColor) R.drawable.ic_baseline_add_24 else R.drawable.ic_baseline_check_24
                    )
                }
                img.imageAlpha = if (foundCurrentColor) fadedAlpha else fullAlpha
                img.backgroundTintList =
                    ColorStateList.valueOf(if (foundCurrentColor) Color.parseColor("#161616") else color)
                continue
            }

            if ((color == bgColors[index] && viewModel.textColor == textColors[index])) {
                foundCurrentColor = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    img.foregroundTintList = colorPrim
                }
                img.imageAlpha = fullAlpha
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    img.foregroundTintList = colorTrans
                }
                img.imageAlpha = fadedAlpha
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if ((keyCode != KeyEvent.KEYCODE_VOLUME_DOWN && keyCode != KeyEvent.KEYCODE_VOLUME_UP)) {
            return super.onKeyDown(keyCode, event)
        }

        // if we have the bottom bar up then we ignore the override functionality
        if (viewModel.bottomVisibility.isInitialized && viewModel.bottomVisibility.value == true) return false

        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (viewModel.isTTSRunning()) {
                    viewModel.forwardsTTS()
                    return true
                } else if (viewModel.scrollWithVolume) {
                    val bottomY = getBottomY()
                    val lines = getAllLines()
                    val line = lines.firstOrNull {
                        it.bottom >= bottomY
                    } ?: lines.lastOrNull() ?: return true
                    binding.realText.scrollBy(0, line.top - getTopY())
                    binding.realText.post { onScroll() }

                    return true
                }
            }

            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (viewModel.isTTSRunning()) {
                    viewModel.backwardsTTS()
                    return true
                } else if (viewModel.scrollWithVolume) {
                    binding.realText.scrollBy(0, getTopY() - getBottomY())
                    binding.realText.post {
                        val lines = getAllLines()
                        val topY = getTopY()
                        val line = lines.firstOrNull {
                            it.top >= topY
                        } ?: return@post
                        binding.realText.scrollBy(0, line.top - getTopY())
                        onScroll()
                    }

                    return true
                }
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    private fun kill() {
        with(NotificationManagerCompat.from(this)) { // KILLS NOTIFICATION
            cancel(TTS_NOTIFICATION_ID)
        }
        finish()
    }

    val mBatInfoReceiver: BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctxt: Context?, intent: Intent) {
            val batteryPct: Float = run {
                val level: Int = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale: Int = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                level * 100 / scale.toFloat()
            }
            binding.readBattery.text =
                binding.readBattery.context?.getString(R.string.battery_format)
                    ?.format(batteryPct.toInt())
        }
    }

    private fun registerBattery() {
        this.registerReceiver(mBatInfoReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    fun parseAction(input: TTSHelper.TTSActionType): Boolean {
        return viewModel.parseAction(input)
    }

    private lateinit var textAdapter: TextAdapter
    private lateinit var textLayoutManager: LinearLayoutManager

    private fun transformIndexToScrollVisibilityItem(adapterPosition: Int): ScrollVisibilityItem {
        return ScrollVisibilityItem(
            adapterPosition = adapterPosition,
            viewHolder = binding.realText.findViewHolderForAdapterPosition(adapterPosition),
        )
    }

    private fun getTopY(): Int {
        val outLocation = IntArray(2)
        binding.readTopItem.getLocationInWindow(outLocation)
        val (_, topY) = outLocation
        return topY + binding.realText.paddingTop
    }

    private var lastOverlayBottomInset: Int = 0
    private var lastOverlayLeftInset: Int = 0
    private var lastOverlayRightInset: Int = 0
    private var isProgressVisibleInOverlay: Boolean = false
    private var autoScrollJob: Job? = null
    private var isUserTouchingReader: Boolean = false
    private var isUserScrollingReader: Boolean = false
    private var lastUserManualScrollMs: Long = 0L
    private var sessionStartMs: Long = 0L

    private fun syncOverlayPadding() {
        val baseHorizontal = maxOf(20.toPx, lastOverlayLeftInset)
        val baseRight = maxOf(20.toPx, lastOverlayRightInset)
        val extraTop = 2.toPx
        val targetBottom = lastOverlayBottomInset + 2.toPx
        if (binding.readOverlay.paddingLeft != baseHorizontal ||
            binding.readOverlay.paddingTop != extraTop ||
            binding.readOverlay.paddingRight != baseRight ||
            binding.readOverlay.paddingBottom != targetBottom
        ) {
            binding.readOverlay.setPadding(
                baseHorizontal,
                extraTop,
                baseRight,
                targetBottom,
            )
        }
    }

    private fun syncProgressBarBounds() {
        val targetLeftMargin = maxOf(20.toPx, lastOverlayLeftInset)
        val targetRightMargin = maxOf(20.toPx, lastOverlayRightInset)
        val targetHeight = viewModel.progressHeightDp.coerceIn(2, 8).toPx
        val targetBottomMargin = calculateProgressTrackBottomMargin(
            isOverlayVisible = binding.readOverlay.isVisible,
            measuredOverlayHeight = binding.readOverlay.height,
            minOverlayHeight = 25.toPx,
            bottomInset = lastOverlayBottomInset,
            progressGapPx = 6.toPx,
        )

        val lp = binding.readerProgressContainer.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.height != targetHeight ||
            lp.leftMargin != targetLeftMargin ||
            lp.rightMargin != targetRightMargin ||
            lp.bottomMargin != targetBottomMargin
        ) {
            lp.height = targetHeight
            lp.leftMargin = targetLeftMargin
            lp.rightMargin = targetRightMargin
            lp.bottomMargin = targetBottomMargin
            binding.readerProgressContainer.layoutParams = lp
        }
    }

    private fun syncBottomReaderInset() {
        syncOverlayPadding()
        syncProgressBarBounds()
        val progressHeightPx = viewModel.progressHeightDp.coerceIn(2, 8).toPx
        val overlayHeight = calculateReaderBottomOverlayHeight(
            isOverlayVisible = binding.readOverlay.isVisible,
            measuredOverlayHeight = binding.readOverlay.height,
            minOverlayHeight = 25.toPx,
            bottomInset = lastOverlayBottomInset,
            isProgressBarVisible = binding.readerProgressContainer.isVisible,
            progressExtraPaddingPx = if (binding.readerProgressContainer.isVisible) progressHeightPx + 12.toPx else 2.toPx,
            progressOnlyHeightPx = progressHeightPx + 12.toPx,
            topSafetyGapPx = 10.toPx,
        )
        val params = binding.readBottomItem.layoutParams
        if (params != null && params.height != overlayHeight) {
            params.height = overlayHeight
            binding.readBottomItem.layoutParams = params
        }
    }

    private fun updateBottomOverlayVisibility() {
        val canShowInReader = binding.readNormalLayout.isVisible
        val showTimeOrBattery = viewModel.showTime || viewModel.showBattery
        val showProgressPref = viewModel.showReaderProgressLive.value != false
        val showProgress = canShowInReader && isProgressVisibleInOverlay && showProgressPref
        binding.readOverflowProgress.isVisible = false
        binding.readOverlay.isVisible = canShowInReader && showTimeOrBattery
        binding.readerProgressContainer.isVisible = showProgress
        if (!isSystemUiVisible && progressBarAnimator?.isRunning != true && binding.readerProgressContainer.translationY != 0f) {
            binding.readerProgressContainer.translationY = 0f
        }
        syncBottomReaderInset()
    }

    private fun getBottomY(): Int {
        val outLocation = IntArray(2)
        binding.readBottomItem.getLocationInWindow(outLocation)
        val (_, bottomY) = outLocation
        // readBottomItem already sits immediately above readOverlay/readerProgressContainer;
        // only fall back to subtracting readOverlay height if readBottomItem has not laid out yet.
        val unreservedOverlayHeight =
            if (binding.readOverlay.isVisible && binding.readBottomItem.height == 0) {
                binding.readOverlay.height
            } else {
                0
            }
        return bottomY - max(binding.realText.paddingBottom, unreservedOverlayHeight)
    }

    /**

    ________________
    [ hello ]
    -- screen cut --
    [ world ]
    [ ! ]
    [ From kotlin ]
    ________________

    here the first index of "world" would be stored as it is the first whole line visible,
    while "hello" would be stored as the first invisible line, this is used to scroll the exact char
    you are on. so while rotating you would rotate to the first line that contains "world"

    This is also used for TTS because TTS *must* start at the first visible whole sentence,
    so in this case it would start at "From kotlin" because hello is not visible.
     */

    private fun getAllLines(): ArrayList<TextVisualLine> {
        val lines: ArrayList<TextVisualLine> = arrayListOf()
        val firstVisible = textLayoutManager.findFirstVisibleItemPosition()
        val lastVisible = textLayoutManager.findLastVisibleItemPosition()
        if (firstVisible == RecyclerView.NO_POSITION ||
            lastVisible == RecyclerView.NO_POSITION ||
            lastVisible < firstVisible
        ) return lines

        for (i in firstVisible..lastVisible) {
            lines.addAll(textAdapter.getLines(transformIndexToScrollVisibilityItem(i)))
        }
        return lines
    }

    private fun postLines(lines: ArrayList<TextVisualLine>) {
        // RecyclerView can dispatch its initial layout callbacks before the async book
        // loader has constructed the book and renderer. Ignore those callbacks safely.
        if (!viewModel.isReaderReady() || lines.isEmpty()) {
            return
        }

        val topY = getTopY()
        val bottomY = getBottomY()

        viewModel.onScroll(
            ScrollVisibilityIndex(
                firstInMemory = lines.first(),
                lastInMemory = lines.last(),
                firstFullyVisible = lines.firstOrNull {
                    it.top >= topY
                },
                firstFullyVisibleUnderLine = lines.firstOrNull {
                    it.top >= topBarHeight
                },
                lastHalfVisible = lines.firstOrNull {
                    it.bottom >= bottomY
                },
            )
        )
    }

    private fun chapterRenderedLength(chapterIndex: Int): Int {
        // TextSpan.start/end are offsets in the complete rendered chapter, not offsets
        // within an adapter row. The maximum end therefore gives a stable chapter length.
        return textAdapter.immutableCurrentList
            .asSequence()
            .filterIsInstance<TextSpan>()
            .filter { it.index == chapterIndex }
            .maxOfOrNull { it.end }
            ?: 0
    }

    private fun updateChapterReadingProgress() {
        if (!::textAdapter.isInitialized || !::textLayoutManager.isInitialized) return
        if (!viewModel.isReaderReady()) {
            isProgressVisibleInOverlay = false
            updateBottomOverlayVisibility()
            return
        }

        val fill = binding.readerReadingProgressFill
        fill.pivotX = 0f

        val items = textAdapter.immutableCurrentList
        val firstVisible = textLayoutManager.findFirstVisibleItemPosition()
        val lastVisible = textLayoutManager.findLastVisibleItemPosition()
        val firstChild = if (firstVisible != RecyclerView.NO_POSITION) {
            textLayoutManager.findViewByPosition(firstVisible)
        } else null
        val firstVisibleFraction = if (firstChild != null && firstChild.height > 0) {
            ((-firstChild.top).toFloat() / firstChild.height.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        val itemIndices = items.map { it.index }
        val activeChapterIndex = resolveActiveProgressChapterIndex(
            itemIndices = itemIndices,
            firstVisiblePosition = firstVisible,
            fallbackChapterIndex = viewModel.currentIndex,
        )
        val withinChapterProgress = calculateNeoQnChapterProgress(
            itemIndices = itemIndices,
            currentChapterIndex = activeChapterIndex,
            firstVisiblePosition = firstVisible,
            lastVisiblePosition = lastVisible,
            canScrollDown = binding.realText.canScrollVertically(1),
            firstVisibleScrolledFraction = firstVisibleFraction,
        )
        val progress = if (viewModel.progressWholeBook) {
            calculateWholeBookReadingProgress(
                currentChapterIndex = activeChapterIndex,
                chapterCount = viewModel.getTotalChapterCount(),
                withinChapterProgress = withinChapterProgress,
            )
        } else {
            withinChapterProgress
        }
        if (progress != null) {
            fill.scaleX = progress
            binding.readOverflowProgress.progress = (progress * 1000f).roundToInt()
        }
        isProgressVisibleInOverlay = true
        updateBottomOverlayVisibility()
    }

    fun onScroll() {
        if (!viewModel.isReaderReady()) {
            isProgressVisibleInOverlay = false
            updateBottomOverlayVisibility()
            return
        }
        postLines(getAllLines())
        updateChapterReadingProgress()
    }

    private var cachedChapter: List<SpanDisplay> = emptyList()
    private fun scrollToDesired() {
        val desired: ScrollIndex = viewModel.desiredIndex ?: return
        val adapterPosition =
            cachedChapter.indexOfFirst { display -> display.index == desired.index && display.innerIndex == desired.innerIndex }
        if (adapterPosition == -1) return

        //val offset = 7.toPx
        textLayoutManager.scrollToPositionWithOffset(adapterPosition, 1)

        // don't inner-seek if zero because that is chapter break
        if (desired.innerIndex == 0) return

        binding.realText.post {
            getAllLines().also { postLines(it) }.firstOrNull { line ->
                line.index == desired.index && line.endChar >= desired.char
            }?.let { line ->
                //binding.tmpTtsStart2.fixLine(line.top)
                //binding.tmpTtsEnd2.fixLine(line.bottom)
                binding.realText.scrollBy(0, line.top - getTopY())
            }
        }

        /*desired.firstVisibleChar?.let { visible ->
                binding.realText.post {
                    binding.realText.scrollBy(
                        0,
                        (textAdapter.getViewOffset(
                            transformIndexToScrollVisibilityItem(adapterPosition),
                            visible
                        ) ?: 0) + offset
                    )
                }
            }*/

    }

    private fun View.fixLine(offset: Int) {
        // this.setPadding(0, 200, 0, 0)
        val layoutParams =
            this.layoutParams as FrameLayout.LayoutParams// FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,offset)
        layoutParams.setMargins(0, offset, 0, 0)
        this.layoutParams = layoutParams
    }

    var lockTop: Int? = null
    var lockBottom: Int? = null
    var currentScroll: Int = 0
    private var needsTtsResyncAfterDrag: Boolean = false

    private fun updateTTSLine(line: TTSHelper.TTSLine?, depth: Int = 0) {
        textAdapter.updateTTSLine(line)
        val first = textLayoutManager.findFirstVisibleItemPosition()
        val last = textLayoutManager.findLastVisibleItemPosition()
        if (first != RecyclerView.NO_POSITION && last != RecyclerView.NO_POSITION && last >= first) {
            textAdapter.notifyItemRangeChanged(first, last + 1 - first, TextAdapter.TTS_HIGHLIGHT_PAYLOAD)
        }

        val scrollMode = viewModel.ttsScrollMode
        if (line == null || shouldSkipTtsAutoScroll(scrollMode, isUserTouchingReader, isUserScrollingReader)) {
            lockTop = null
            lockBottom = null
            return
        }

        val viewportTop = getTopY()
        val viewportBottom = getBottomY()
        val comfortMargin = 20.toPx
        val viewportHeight = (viewportBottom - viewportTop).coerceAtLeast(1)
        val classicTopOffset = (viewportHeight * 0.14f).roundToInt().coerceIn(comfortMargin, 88.toPx)
        val fallbackAnchorOffset = if (scrollMode == TtsScrollMode.CLASSIC_TOP) {
            classicTopOffset
        } else {
            (viewportHeight * 0.24f).roundToInt().coerceIn(comfortMargin, 120.toPx)
        }

        val lines = getAllLines()
        postLines(lines)

        val top = lines.firstOrNull { it.index == line.index && it.endChar > line.startChar }
        val bottom =
            lines.firstOrNull { it.index == line.index && it.startChar <= line.endChar && line.endChar <= it.endChar }

        if (top == null || bottom == null) {
            val savedOffset = if (scrollMode == TtsScrollMode.CLASSIC_TOP) {
                classicTopOffset
            } else {
                lockTop?.let { (it - viewportTop).coerceAtLeast(comfortMargin) } ?: fallbackAnchorOffset
            }

            val innerIndex = viewModel.innerCharToIndex(line.index, line.startChar) ?: return
            val adapterPosition =
                cachedChapter.indexOfFirst { display -> display.index == line.index && display.innerIndex == innerIndex }

            if (adapterPosition == -1) {
                viewModel.scrollToDesired(
                    ScrollIndex(
                        index = line.index,
                        innerIndex = innerIndex,
                        line.startChar
                    )
                )
                return
            }

            if (depth < 4) {
                textLayoutManager.scrollToPositionWithOffset(adapterPosition, savedOffset)
                binding.realText.post {
                    if (shouldSkipTtsAutoScroll(viewModel.ttsScrollMode, isUserTouchingReader)) return@post
                    val refreshedLines = getAllLines()
                    val matchedLine = refreshedLines.firstOrNull {
                        it.index == line.index && it.endChar > line.startChar
                    }
                    if (matchedLine != null) {
                        val targetOffset = if (viewModel.ttsScrollMode == TtsScrollMode.CLASSIC_TOP) {
                            classicTopOffset
                        } else {
                            lockTop?.let { (it - getTopY()).coerceAtLeast(comfortMargin) }
                                ?: fallbackAnchorOffset
                        }
                        val lineOffset = matchedLine.top - (getTopY() + targetOffset)
                        if ((lineOffset > 0 && binding.realText.canScrollVertically(1)) ||
                            (lineOffset < 0 && binding.realText.canScrollVertically(-1))
                        ) {
                            binding.realText.scrollBy(0, lineOffset)
                        }
                    }
                    updateTTSLine(line, depth = depth + 1)
                }
            }
            return
        }

        val delta = if (scrollMode == TtsScrollMode.CLASSIC_TOP) {
            lockTop = null
            lockBottom = null
            computeClassicTopTtsScrollDelta(
                lineTop = top.top,
                lineBottom = bottom.bottom,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                topAnchorOffset = classicTopOffset,
            )
        } else {
            val targetTop = resolveTtsLockTargetTop(
                currentLockTop = lockTop,
                lineTop = top.top,
                lineBottom = bottom.bottom,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                fallbackAnchorOffset = fallbackAnchorOffset,
            )
            lockTop = targetTop
            lockBottom = targetTop + (bottom.bottom - top.top)

            computeTtsScrollDelta(
                lineTop = top.top,
                lineBottom = bottom.bottom,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                comfortMargin = comfortMargin,
                readingAnchorOffset = targetTop - viewportTop,
            )
        }
        if ((delta > 0 && binding.realText.canScrollVertically(1)) ||
            (delta < 0 && binding.realText.canScrollVertically(-1))
        ) {
            binding.realText.stopScroll()
            if (delta.absoluteValue > viewportHeight) {
                binding.realText.scrollBy(0, delta)
            } else {
                binding.realText.smoothScrollBy(0, delta)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        // we save this just in case the user fucks it up somehow
        postDesired(binding.realText)
        super.onConfigurationChanged(newConfig)
    }

    private fun updateOtherTextConfig(config: TextConfig) {
        config.setArgs(binding.loadingText, CONFIG_FONT or CONFIG_COLOR)
        config.setArgs(binding.readBattery, CONFIG_FONT or CONFIG_COLOR or CONFIG_FONT_BOLD)
        config.setArgs(binding.readTimeClock, CONFIG_FONT or CONFIG_COLOR or CONFIG_FONT_BOLD)
        config.setArgs(binding.readLoadingBar)
        val primary = ContextCompat.getColor(this, R.color.colorPrimary)
        val configuredColor = viewModel.progressColor
        val indicatorColor = when {
            configuredColor == 1 -> androidx.core.graphics.ColorUtils.setAlphaComponent(config.textColor, 220)
            configuredColor != 0 -> configuredColor
            androidx.core.graphics.ColorUtils.calculateContrast(primary, config.backgroundColor) >= 2.5 -> primary
            else -> androidx.core.graphics.ColorUtils.setAlphaComponent(config.textColor, 220)
        }
        val trackColor = androidx.core.graphics.ColorUtils.setAlphaComponent(config.textColor, 60)
        binding.readOverflowProgress.progressTintList = ColorStateList.valueOf(indicatorColor)
        binding.readOverflowProgress.progressBackgroundTintList = ColorStateList.valueOf(trackColor)
        val pillRadius = if (viewModel.progressRounded) {
            (viewModel.progressHeightDp.coerceIn(2, 8) / 2f).toPx
        } else {
            0f
        }
        binding.readerReadingProgressFill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = pillRadius
            setColor(indicatorColor)
        }
        binding.readerProgressContainer.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = pillRadius
            setColor(trackColor)
        }
        binding.readerProgressContainer.clipToOutline = viewModel.progressRounded
    }

    private fun updatePadding() {
        val h = viewModel.paddingHorizontal.toPx
        val v = viewModel.paddingVertical.toPx
        binding.realText.apply {
            if (paddingLeft == h && paddingRight == h && paddingBottom == v && paddingTop == v) return
            setPadding(
                h,
                v,
                h,
                v
            )
            scrollToDesired()
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun updateTextAdapterConfig() {
        // this did not work so I just rebind everything, it does not happend often so idc
        textAdapter.notifyDataSetChanged()
        updateOtherTextConfig(textAdapter.config)
        /* binding.realText.apply {
             for (idx in 0..childCount) {//textLayoutManager.findFirstVisibleItemPosition()..textLayoutManager.findLastVisibleItemPosition()) {
                 val viewHolder = getChildViewHolder(getChildAt(idx) ?: continue) ?: continue
                 if (viewHolder !is TextAdapter.TextAdapterHolder) continue
                 viewHolder.setConfig(textAdapter.config)
             }
         }*/
    }

    private fun postDesired(view: View) {
        val currentDesired = viewModel.desiredIndex
        view.post {
            viewModel.desiredIndex = currentDesired
            scrollToDesired()
            updateTTSLine(viewModel.ttsLine.value)
        }
    }

    private fun updateAutoScrollLoop() {
        autoScrollJob?.cancel()
        if (viewModel.autoScrollEnabledLive.value != true) return
        autoScrollJob = lifecycleScope.launch {
            var accumulator = 0f
            val density = resources.displayMetrics.density
            while (isActive && viewModel.autoScrollEnabledLive.value == true) {
                delay(16L)
                if (!isUserTouchingReader &&
                    !viewModel.isTTSRunning() &&
                    viewModel.bottomVisibility.value != true &&
                    binding.readNormalLayout.isVisible
                ) {
                    if (!binding.realText.canScrollVertically(1)) {
                        viewModel.autoScrollEnabledLive.postValue(false)
                        break
                    }
                    val speed = viewModel.autoScrollSpeed.coerceIn(1f, 10f)
                    accumulator += speed * density * 0.45f
                    val step = accumulator.toInt()
                    if (step >= 1) {
                        accumulator -= step
                        binding.realText.scrollBy(0, step)
                    }
                }
            }
        }
    }

    private fun formatReadingDuration(totalMs: Long): String {
        val totalMinutes = (totalMs / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) "${hours}h ${minutes}m" else "${minutes}m"
    }

    override fun onResume() {
        sessionStartMs = System.currentTimeMillis()
        viewModel.resumedApp()
        if (::binding.isInitialized) {
            applyLiquidGlassChrome(viewModel.backgroundColor)
        }
        super.onResume()
    }

    private fun applyLiquidGlassChrome(bgColor: Int = viewModel.backgroundColor) {
        val uiPrefs = com.lagradost.cloudstream4.AppSettings(this).ui
        val isLightBar = androidx.core.graphics.ColorUtils.calculateLuminance(bgColor) > 0.45
        val opacityPercent = uiPrefs.glassOpacity.get().coerceIn(25, 95)
        val alphaFraction = if (uiPrefs.performanceMode.get()) {
            (opacityPercent / 100f).coerceIn(0.65f, 0.92f)
        } else {
            (opacityPercent / 100f * 0.68f).coerceIn(0.24f, 0.74f)
        }
        val baseSurface = if (uiPrefs.customSurfaceEnabled.get()) {
            uiPrefs.customSurfaceColor.get()
        } else if (isLightBar) {
            androidx.core.graphics.ColorUtils.blendARGB(bgColor, 0xFFF4F6FA.toInt(), 0.55f)
        } else {
            androidx.core.graphics.ColorUtils.blendARGB(bgColor, 0xFF141824.toInt(), 0.48f)
        }
        val glassFill = androidx.core.graphics.ColorUtils.setAlphaComponent(
            baseSurface,
            (alphaFraction * 255f).roundToInt().coerceIn(48, 220),
        )

        val borderStyle = uiPrefs.cardBorderStyle.get()
        val borderAlpha = (uiPrefs.glassBorderIntensity.get().coerceIn(0, 45) / 100f)
        val accentTint = if (uiPrefs.customAccentEnabled.get()) {
            uiPrefs.customAccentColor.get()
        } else {
            colorFromAttribute(R.attr.colorPrimary)
        }
        val baseStrokeColor = if (
            uiPrefs.glassAccentGlow.get() ||
            borderStyle == "glow" ||
            borderStyle == "neon" ||
            borderStyle == "gradient"
        ) {
            androidx.core.graphics.ColorUtils.setAlphaComponent(
                accentTint,
                (maxOf(borderAlpha, 0.28f) * 255f).roundToInt().coerceIn(32, 220),
            )
        } else {
            val neutralBorder = if (isLightBar) 0xFF0F172A.toInt() else Color.WHITE
            androidx.core.graphics.ColorUtils.setAlphaComponent(
                neutralBorder,
                (maxOf(borderAlpha, 0.16f) * 255f).roundToInt().coerceIn(24, 160),
            )
        }
        val strokeWidthPx = if (borderStyle == "none") 0 else 1.toPx
        val cornerRadiusPx = uiPrefs.glassCornerRadius.get().coerceIn(8, 28).toPx.toFloat()

        fun createGlassDrawable() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(glassFill)
            if (strokeWidthPx > 0) {
                setStroke(strokeWidthPx, baseStrokeColor)
            }
        }

        binding.readToolbarHolder.apply {
            background = createGlassDrawable()
            elevation = 0f
            clipToOutline = true
        }
        binding.readToolbar.setBackgroundColor(Color.TRANSPARENT)

        binding.readerBottomViewHolder.apply {
            background = createGlassDrawable()
            elevation = 0f
            clipToOutline = true
        }

        val foregroundTint = if (isLightBar) 0xFF111827.toInt() else Color.WHITE
        val subtitleTint = if (isLightBar) 0xFF475569.toInt() else 0xB3FFFFFF.toInt()
        binding.readToolbar.apply {
            setTitleTextColor(foregroundTint)
            setSubtitleTextColor(subtitleTint)
            setNavigationIconTint(foregroundTint)
        }
        binding.readTranslateToggle.imageTintList = ColorStateList.valueOf(foregroundTint)
        binding.ttsStopTime.setTextColor(foregroundTint)
        val tintList = ColorStateList.valueOf(foregroundTint)
        listOf(
            binding.readActionRotate,
            binding.readActionTts,
            binding.readActionChapters,
            binding.readActionSettings,
            binding.ttsActionBack,
            binding.ttsActionStop,
            binding.ttsActionPausePlay,
            binding.ttsActionForward,
        ).forEach { button ->
            button.imageTintList = tintList
        }
    }

    override fun onPause() {
        if (sessionStartMs > 0L) {
            val elapsed = (System.currentTimeMillis() - sessionStartMs).coerceIn(0L, 43_200_000L)
            sessionStartMs = 0L
            if (elapsed > 0L) {
                val previous = getKey<Long>(TOTAL_READING_TIME_MS, 0L) ?: 0L
                setKey(TOTAL_READING_TIME_MS, previous + elapsed)
            }
        }
        viewModel.leftApp()
        super.onPause()
    }

    /*private fun pendingPost() {
        binding.readToolbarHolder.post {
            val height = binding.readToolbarHolder.height
            // height cant be 0
            if(height == 0) {
                pendingPost()
                return@post
            }

            if(textAdapter.changeHeight(binding.readToolbarHolder.height + getStatusBarHeight())) {
                updateTextAdapterConfig()
            }
        }
    }*/

    private fun showTextReplacements() {
        fun editRule(existingIndex: Int? = null) {
            val current = viewModel.getTextReplacements()
            val existing = existingIndex?.let(current::getOrNull)
            val findInput = EditText(this).apply {
                hint = "Word or phrase to find"
                setSingleLine(false)
                minLines = 1
                setText(existing?.find.orEmpty())
            }
            val replaceInput = EditText(this).apply {
                hint = "Replace it with"
                setSingleLine(false)
                minLines = 1
                setText(existing?.replace.orEmpty())
            }
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val side = 20.toPx
                setPadding(side, 4.toPx, side, 0)
                addView(findInput, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
                addView(replaceInput, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ))
            }
            val dialog = AlertDialog.Builder(this, R.style.AlertDialogCustom)
                .setTitle(if (existing == null) "Add text replacement" else "Edit text replacement")
                .setView(container)
                .setPositiveButton(if (existing == null) "Add" else "Save", null)
                .setNegativeButton("Cancel", null)
                .apply {
                    if (existing != null) setNeutralButton("Delete", null)
                }
                .create()
            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val find = findInput.text?.toString().orEmpty()
                    val replacement = replaceInput.text?.toString().orEmpty()
                    if (find.isBlank()) {
                        findInput.error = "Enter a word or phrase"
                        return@setOnClickListener
                    }
                    val updated = current.toMutableList()
                    if (existingIndex == null) {
                        updated.add(TextReplacementRule(find, replacement))
                    } else {
                        updated[existingIndex] = TextReplacementRule(find, replacement)
                    }
                    viewModel.saveTextReplacements(updated)
                    dialog.dismiss()
                }
                if (existing != null) {
                    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                        viewModel.saveTextReplacements(current.filterIndexed { index, _ -> index != existingIndex })
                        dialog.dismiss()
                    }
                }
            }
            dialog.show()
        }

        val rules = viewModel.getTextReplacements()
        val labels = rules.map { it.find + "  →  " + it.replace }.toTypedArray()
        AlertDialog.Builder(this, R.style.AlertDialogCustom)
            .setTitle("Custom text replacements")
            .setItems(labels) { _, which -> editRule(which) }
            .setPositiveButton("Add new") { _, _ -> editRule() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showFonts() {
        val builder =
            AlertDialog.Builder(this, R.style.AlertDialogCustom).setView(R.layout.font_bottom_sheet)

        val dialog = builder.create()
        dialog.show()

        val res = dialog.findViewById<RecyclerView>(R.id.sort_click)!!

        val customFonts = File(filesDir, "reader-fonts").listFiles()
            ?.filter { it.isFile && it.extension.lowercase(Locale.ROOT) in setOf("ttf", "otf", "ttc", "otc") }
            .orEmpty()
        val fonts = systemFonts.toList() + customFonts
        val items = listOf(FontFile(null)) + fonts.map { FontFile(it) }

        val currentName = getKey(EPUB_FONT) ?: ""
        val storingIndex = items.indexOfFirst { (it.file?.name ?: "") == currentName }

        val adapter = FontAdapter(this, storingIndex) { file ->
            viewModel.textFont = file.file?.name ?: ""
            dialog.dismiss()
        }
        res.adapter = adapter
        adapter.submitIncomparableList(items)
        res.scrollToPosition(storingIndex)
    }

    /*  private fun updateTimeText() {
          val string = if (viewModel.time12H) "hh:mm a" else "HH:mm"

          val currentTime: String = SimpleDateFormat(string, Locale.getDefault()).format(Date())

          binding.readTime.text = currentTime
          binding.readTime.postDelayed({ -> updateTimeText() }, 1000)
      }*/
    private var topBarHeight by Delegates.notNull<Int>()


    private var currentOverScrollValue = 0.0f

    private fun setProgressOfOverscroll(index: Int, progress: Float) {
        val id = generateId(5, index, 0, 0)
        ((binding.realText.findViewHolderForItemId(id) as? ViewHolderState<*>)?.view as? SingleOverscrollChapterBinding)?.let {
            it.progress.max = 10000
            it.progress.progress = (progress.absoluteValue * 10000.0f).toInt()
            it.progress.alpha = if (progress.absoluteValue > 0.05f) 1.0f else 0.0f
        }
    }

    private var currentOverScroll: Float
        get() = currentOverScrollValue
        set(value) {
            currentOverScrollValue = if (viewModel.readerType != ReadingType.OVERSCROLL_SCROLL) {
                0.0f
            } else {
                val setTo = value.coerceIn(-1.0f, 1.0f)
                if (setTo == 0.0f) {
                    setProgressOfOverscroll(viewModel.currentIndex + 1, setTo)
                    setProgressOfOverscroll(viewModel.currentIndex - 1, setTo)
                    if (currentOverScrollValue > 0.9) {
                        viewModel.seekToChapter(viewModel.currentIndex - 1)
                    } else if (currentOverScrollValue < -0.9) {
                        viewModel.seekToChapter(viewModel.currentIndex + 1)
                    }
                } else {
                    setProgressOfOverscroll(
                        viewModel.currentIndex + if (setTo < 0.0f) 1 else -1,
                        setTo
                    )
                }
                setTo
            }
            // binding.realText.alpha = (1.0f - currentOverScrollValue.absoluteValue)


            //  val nextId = generateId(5, viewModel.currentIndex+1,0,0)
            //  val prevId = generateId(5, viewModel.currentIndex-1,0,0)


            // binding.realText.translationY =
            //     overscrollMaxTranslation * currentOverScrollValue //alpha = (1.0f - currentOverScrollValue.absoluteValue)
        }

    override fun onDestroy() {
        viewModel.stopTTS()
        if (isFinishing) {
            QuickStreamSessionStore.release(
                intent?.getStringExtra(QUICK_STREAM_SESSION_EXTRA),
                applicationContext
            )
        }
        this.unregisterReceiver(mBatInfoReceiver)
        super.onDestroy()
    }

    fun Slider.setValueRounded(value: Float) {
        this.value = (value.coerceIn(this.valueFrom, this.valueTo) / this.stepSize).roundToInt()
            .toFloat() * this.stepSize
    }


    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        CommonActivity.loadThemes(this)
        super.onCreate(savedInstanceState)
        readActivity = this
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ReadMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    kill()
                }
            },
        )

        val baseOverlayHorizontalPadding = 20.toPx
        ViewCompat.setOnApplyWindowInsetsListener(binding.readerContainer) { _, insets ->
            val topCutout = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.displayCutout()
            ).top
            binding.readTopItem.layoutParams?.let { topParams ->
                if (topParams.height != topCutout) {
                    topParams.height = topCutout
                    binding.readTopItem.layoutParams = topParams
                }
            }

            val bottomAndSideInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            lastOverlayBottomInset = bottomAndSideInsets.bottom
            lastOverlayLeftInset = bottomAndSideInsets.left
            lastOverlayRightInset = bottomAndSideInsets.right
            syncBottomReaderInset()
            insets
        }
        binding.readToolbarHolder.clipToOutline = true
        binding.readerBottomViewHolder.clipToOutline = true
        applyLiquidGlassChrome(viewModel.backgroundColor)
        binding.readOverlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncBottomReaderInset()
        }
        binding.readerProgressContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncBottomReaderInset()
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.readToolbarHolder) { v, insets ->
            val barInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val params = v.layoutParams as android.view.ViewGroup.MarginLayoutParams
            val targetTop = barInsets.top + 12.toPx
            val targetLeft = 16.toPx + barInsets.left
            val targetRight = 16.toPx + barInsets.right
            if (params.topMargin != targetTop ||
                params.leftMargin != targetLeft ||
                params.rightMargin != targetRight
            ) {
                params.topMargin = targetTop
                params.leftMargin = targetLeft
                params.rightMargin = targetRight
                v.layoutParams = params
            }
            insets
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.readerBottomViewHolder) { v, insets ->
            val barInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val params = v.layoutParams as android.view.ViewGroup.MarginLayoutParams
            val targetBottom = 24.toPx + barInsets.bottom
            val targetLeft = 24.toPx + barInsets.left
            val targetRight = 24.toPx + barInsets.right
            if (params.bottomMargin != targetBottom ||
                params.leftMargin != targetLeft ||
                params.rightMargin != targetRight
            ) {
                params.bottomMargin = targetBottom
                params.leftMargin = targetLeft
                params.rightMargin = targetRight
                v.layoutParams = params
            }
            insets
        }

        ViewCompat.requestApplyInsets(binding.root)

        binding.readOverflowProgress.apply {
            isIndeterminate = false
            isVisible = false
            max = 1000
            progress = 0
        }

        registerBattery()

        // Reader loading is started after all views, adapters, layout managers and
        // observers have been installed. Previously a very fast cached chapter could
        // finish while onCreate was still assembling the RecyclerView.
        topBarHeight = 64.toPx + getStatusBarHeight() + 12.toPx
        textAdapter = TextAdapter(
            viewModel,
            TextConfig(
                toolbarHeight = topBarHeight,
                defaultFont = binding.readText.typeface,
                textColor = viewModel.textColor,
                textSize = viewModel.textSize,
                textFont = viewModel.textFont,
                customFontsDirectory = File(filesDir, "reader-fonts"),
                backgroundColor = viewModel.backgroundColor,
                bionicReading = viewModel.bionicReading,
                isTextSelectable = viewModel.isTextSelectable,
                verticalPadding = viewModel.textVerticalPadding,
            ).also { config ->
                updateOtherTextConfig(config)
            }
        ).apply {
            setHasStableIds(true)
        }

        // List diffs can finish after the loading observer's first visibility update.
        // Recalculate once the RecyclerView has applied the new chapter rows.
        textAdapter.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            private fun refreshProgressAfterLayout() {
                binding.realText.post { updateChapterReadingProgress() }
            }

            override fun onChanged() = refreshProgressAfterLayout()
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) =
                refreshProgressAfterLayout()
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
                refreshProgressAfterLayout()
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
                refreshProgressAfterLayout()
        })

        binding.readToolbar.apply {
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationOnClickListener {
                this@ReadActivity2.onBackPressed()
            }
        }

        observe(viewModel.paddingHorizontalLive) {
            updatePadding()
        }

        observe(viewModel.paddingVerticalLive) {
            updatePadding()
        }


        //observe(viewModel.time12HLive) { time12H ->
        //    binding.readTimeClock.is24HourModeEnabled = !time12H
        //}

        observe(viewModel.backgroundColorLive) { color ->
            binding.root.setBackgroundColor(color)
            binding.readOverlay.setBackgroundColor(color)
            applyLiquidGlassChrome(color)
            if (textAdapter.changeBackgroundColor(color)) {
                updateTextAdapterConfig()
            }
        }

        observe(viewModel.textVerticalPaddingLive) { padding ->
            if (textAdapter.changeTextVerticalPadding(padding)) {
                updateTextAdapterConfig()
            }
        }


        observe(viewModel.bionicReadingLive) { color ->
            if (textAdapter.changeBionicReading(color)) {
                updateTextAdapterConfig()
            }
        }
        observe(viewModel.isTextSelectableLive) { isTextSelectable ->
            if (textAdapter.changeTextSelectable(isTextSelectable)) {
                updateTextAdapterConfig()
            }
        }

        observe(viewModel.showBatteryLive) { show ->
            binding.readBattery.isVisible = show
            updateBottomOverlayVisibility()
        }

        observe(viewModel.showTimeLive) { show ->
            binding.readTimeClock.isVisible = show
            updateBottomOverlayVisibility()
        }

        observe(viewModel.showReaderProgressLive) {
            updateBottomOverlayVisibility()
        }

        observe(viewModel.progressWholeBookLive) {
            updateChapterReadingProgress()
        }

        observe(viewModel.progressHeightDpLive) {
            syncBottomReaderInset()
            if (::textAdapter.isInitialized) {
                updateOtherTextConfig(textAdapter.config)
            }
        }

        observe(viewModel.progressRoundedLive) {
            if (::textAdapter.isInitialized) {
                updateOtherTextConfig(textAdapter.config)
            }
        }

        observe(viewModel.progressColorLive) {
            if (::textAdapter.isInitialized) {
                updateOtherTextConfig(textAdapter.config)
            }
        }

        observe(viewModel.autoScrollEnabledLive) {
            updateAutoScrollLoop()
        }

        observe(viewModel.isTranslationActiveLive) { active ->
            binding.readTranslateToggle.isVisible = active == true
        }

        observe(viewModel.isShowingOriginalLive) { isOriginal ->
            binding.readTranslateToggle.alpha = if (isOriginal == true) 0.55f else 1.0f
        }

        binding.readTranslateToggle.setOnClickListener {
            viewModel.toggleShowOriginal()
        }

        observe(viewModel.screenAwakeLive) { awake ->
            if (awake)
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        observe(viewModel.textSizeLive) { size ->
            if (textAdapter.changeSize(size)) {
                updateTextAdapterConfig()
                postDesired(binding.realText)
            }
        }

        observe(viewModel.textColorLive) { color ->
            if (textAdapter.changeColor(color)) {
                updateTextAdapterConfig()
            }
        }

        observe(viewModel.textFontLive) { font ->
            if (textAdapter.changeFont(font)) {
                updateTextAdapterConfig()
            }
        }

        textLayoutManager = LinearLayoutManager(binding.realText.context)

        binding.ttsActionPausePlay.setOnClickListener {
            viewModel.pausePlayTTS()
        }

        binding.ttsActionStop.setOnClickListener {
            viewModel.stopTTS()
        }

        binding.readActionTts.setOnClickListener {
            //scrollToDesired()
            viewModel.startTTS()
        }

        binding.ttsActionForward.setOnClickListener {
            viewModel.forwardsTTS()
        }

        binding.ttsActionBack.setOnClickListener {
            viewModel.backwardsTTS()
        }

        observe(viewModel.orientationLive) { position ->
            val org = OrientationType.fromSpinner(position)
            requestedOrientation = org.flag
            binding.readActionRotate.setImageResource(org.iconRes)

            binding.readActionRotate.apply {
                setOnClickListener {
                    popupMenu(
                        items = OrientationType.entries.map { it.prefValue to it.stringRes },
                        selectedItemId = org.prefValue
                    ) {
                        viewModel.orientation = itemId
                    }
                }
            }
        }

        observeNullable(viewModel.ttsLine) { line ->
            updateTTSLine(line)
        }

        observe(viewModel.title) { title ->
            binding.readToolbar.title = title
        }

        observe(viewModel.chapterTile) { title ->
            binding.readToolbar.subtitle = title.asString(binding.readToolbar.context)
        }

        observe(viewModel.chaptersTitles) { titles ->
            binding.readActionChapters.setOnClickListener {
                val builderSingle: AlertDialog.Builder = AlertDialog.Builder(this)
                //builderSingle.setIcon(R.drawable.ic_launcher)
                val currentChapter = viewModel.desiredIndex?.index
                // cant be too safe here
                val validChapter =
                    currentChapter != null && currentChapter >= 0 && currentChapter < titles.size
                if (validChapter) {
                    builderSingle.setTitle(titles[currentChapter].asString(this)) //  "Select Chapter"
                } else {
                    builderSingle.setTitle(R.string.select_chapter)
                }

                val arrayAdapter = ArrayAdapter<String>(this, R.layout.chapter_select_dialog)

                arrayAdapter.addAll(titles.map { it.asString(this) })

                builderSingle.setNegativeButton(R.string.cancel) { dialog, _ -> dialog.dismiss() }

                builderSingle.setAdapter(arrayAdapter) { _, which ->
                    viewModel.seekToChapter(which)
                }

                val dialog = builderSingle.create()
                dialog.show()

                dialog.listView.choiceMode = AbsListView.CHOICE_MODE_SINGLE
                if (validChapter) {
                    dialog.listView.setSelection(currentChapter)
                    dialog.listView.setItemChecked(currentChapter, true)
                }
            }
        }

        /*binding.readToolbar.setOnMenuItemClickListener {
            TimePickerDialog(
                binding.readToolbar.context,
                { _, hourOfDay, minute -> println("TIME PICKED: $hourOfDay , $minute") },
                Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                Calendar.getInstance().get(Calendar.MINUTE),
                true
            )
            true
        }*/

        observe(viewModel.ttsStatus) { status ->
            val isTTSRunning = status != TTSHelper.TTSStatus.IsStopped

            /*if (isTTSRunning) {
                binding.readToolbar.inflateMenu(R.menu.sleep_timer)
            } else {
                binding.readToolbar.menu.clear()
            }*/

            binding.readerBottomView.isGone = isTTSRunning
            binding.readerBottomViewTts.isVisible = isTTSRunning
            binding.ttsActionPausePlay.setImageResource(
                when (status) {
                    TTSHelper.TTSStatus.IsPaused -> R.drawable.ic_baseline_play_arrow_24
                    TTSHelper.TTSStatus.IsRunning -> R.drawable.ic_baseline_pause_24
                    TTSHelper.TTSStatus.IsStopped -> R.drawable.ic_baseline_play_arrow_24
                }
            )
            if (status == TTSHelper.TTSStatus.IsRunning && viewModel.ttsScrollMode != TtsScrollMode.MANUAL) {
                binding.realText.post {
                    updateTTSLine(viewModel.ttsLine.value)
                }
            } else if (status != TTSHelper.TTSStatus.IsRunning) {
                lockTop = null
                lockBottom = null
            }
        }

        binding.apply {
            realText.setOnClickListener {
                viewModel.switchVisibility()
            }
            readToolbar.setOnClickListener {
                viewModel.switchVisibility()
            }
            readerLinContainer.setOnClickListener {
                viewModel.switchVisibility()
            }
        }

        observe(viewModel.bottomVisibility) { visibility ->
            if (visibility) {
                showSystemUI()
                // here we actually do not want to fix the tts bug, as it will cause a bad behavior
                // when the text is very low
            } else {
                hideSystemUI()
                // otherwise we have a shitty bug with tts locking range
                binding.root.post {
                    updateTTSLine(viewModel.ttsLine.value)
                }
            }
        }

        var last: Resource<Boolean> = Resource.Loading() // very dirty
        observe(viewModel.loadingStatus) { loading ->
            val different = last != loading
            last = loading
            when (loading) {
                is Resource.Success -> {
                    binding.readLoading.isVisible = false
                    binding.readFail.isVisible = false

                    binding.readNormalLayout.isVisible = true
                    // Show the progress indicator immediately on a successful chapter load;
                    // the first progress calculation may return early while the adapter
                    // or layout manager is still initializing.
                    isProgressVisibleInOverlay = true
                    updateBottomOverlayVisibility()
                    // The reader can become visible without another RecyclerView scroll
                    // event (initial chapter load, restore, or retry). Initialize the
                    // position indicator after layout has measured the first visible item.
                    binding.realText.post { updateChapterReadingProgress() }

                    if (different) {
                        binding.readNormalLayout.alpha = 0.01f

                        ObjectAnimator.ofFloat(binding.readNormalLayout, "alpha", 1f).apply {
                            duration = 300
                            start()
                        }
                    } else {
                        binding.readNormalLayout.alpha = 1.0f
                    }
                }

                is Resource.Loading -> {
                    isProgressVisibleInOverlay = false
                    binding.readNormalLayout.isVisible = false
                    updateBottomOverlayVisibility()
                    binding.readFail.isVisible = false
                    binding.readLoading.isVisible = true
                    binding.loadingText.apply {
                        isGone = loading.url.isNullOrBlank()
                        text = loading.url ?: ""
                    }
                }

                is Resource.Failure -> {
                    isProgressVisibleInOverlay = false
                    binding.readNormalLayout.isVisible = false
                    updateBottomOverlayVisibility()
                    binding.readLoading.isVisible = false
                    binding.readFail.isVisible = true
                    binding.failText.text = loading.errorString

                    val cfChallenge = com.lagradost.quicknovel.network.CloudflareChallengeManager
                        .findCloudflareChallenge(loading.cause)
                    val chapterUrl = viewModel.getCurrentChapterUrl()
                    val verifyUrl = cfChallenge?.url?.takeIf { it.isNotBlank() }

                    binding.readFailRetry.setOnClickListener {
                        viewModel.retryCurrentOrReinit(intent, this@ReadActivity2)
                    }
                    binding.readFailVerify.apply {
                        isVisible = cfChallenge != null && !verifyUrl.isNullOrBlank()
                        setOnClickListener {
                            val target = verifyUrl ?: return@setOnClickListener
                            lifecycleScope.launch {
                                com.lagradost.quicknovel.network.CloudflareChallengeManager.verify(
                                    this@ReadActivity2,
                                    target,
                                )
                                viewModel.retryCurrentOrReinit(intent, this@ReadActivity2)
                            }
                        }
                    }
                    binding.readFailOpenBrowser.apply {
                        isVisible = cfChallenge == null && !chapterUrl.isNullOrBlank()
                        setOnClickListener {
                            chapterUrl?.let { com.lagradost.quicknovel.util.AppUtils.openInBrowser(it) }
                        }
                    }
                }
            }
        }

        binding.realText.apply {
            layoutManager = textLayoutManager
            adapter = textAdapter
            itemAnimator = null
            // testing overscroll
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        isUserTouchingReader = true
                        isUserScrollingReader = true
                        lockTop = null
                        lockBottom = null
                        needsTtsResyncAfterDrag = true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        isUserTouchingReader = true
                        isUserScrollingReader = true
                        lockTop = null
                        lockBottom = null
                        needsTtsResyncAfterDrag = true
                        lastUserManualScrollMs = System.currentTimeMillis()
                        if (event.historySize <= 1) return@setOnTouchListener false
                        val start = event.getHistoricalY(0, event.historySize - 1)
                        val end = event.getY(0)
                        val dy = (end - start).div(Resources.getSystem().displayMetrics.density)
                            .coerceIn(-1.5f, 1.5f)
                        // if cant scroll in the direction then translate Y with the dy
                        val translated = !canScrollVertically(-1) || !canScrollVertically(1)
                        if (translated) {
                            // * (maxScrollOver - currentOverScroll.absoluteValue))
                            currentOverScroll += dy * 0.1f
                        }

                        // if we can scroll down then we cant translate down
                        if (canScrollVertically(1) && currentOverScroll < 0.0f) {
                            currentOverScroll = 0.0f
                            return@setOnTouchListener false
                        }

                        // if we can scroll up then we cant translate up
                        if (canScrollVertically(-1) && currentOverScroll > 0.0f) {
                            currentOverScroll = 0.0f
                            return@setOnTouchListener false
                        }

                        return@setOnTouchListener false
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isUserTouchingReader = false
                        currentOverScroll = 0.0f
                        if (scrollState == RecyclerView.SCROLL_STATE_IDLE) {
                            isUserScrollingReader = false
                        }
                        if (shouldSyncTtsAfterUserDrag(viewModel.ttsScrollMode) &&
                            viewModel.isTTSRunning() &&
                            viewModel.ttsLine.value != null
                        ) {
                            binding.realText.stopScroll()
                            binding.realText.post {
                                if (!isUserTouchingReader &&
                                    shouldSyncTtsAfterUserDrag(viewModel.ttsScrollMode) &&
                                    viewModel.isTTSRunning()
                                ) {
                                    updateTTSLine(viewModel.ttsLine.value)
                                }
                            }
                        }
                    }

                    else -> {}
                }
                return@setOnTouchListener false
            }


            addOnScrollListener(object :
                RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy != 0) {
                        currentScroll += dy
                        if (isUserTouchingReader) {
                            lastUserManualScrollMs = System.currentTimeMillis()
                        }
                    } else {
                        onScroll()
                    }

                    // Update on every scroll frame, not only when dy == 0 or scrolling
                    // becomes idle. Otherwise the indicator appears frozen while reading.
                    updateChapterReadingProgress()

                    super.onScrolled(recyclerView, dx, dy)
                }

                //this is to reduce onScroll calls
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    super.onScrollStateChanged(recyclerView, newState)
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        isUserScrollingReader = true
                        lockTop = null
                        lockBottom = null
                        needsTtsResyncAfterDrag = true
                        lastUserManualScrollMs = System.currentTimeMillis()
                    }
                    if (newState == RecyclerView.SCROLL_STATE_SETTLING || newState == RecyclerView.SCROLL_STATE_IDLE) {
                        onScroll()
                    }
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        isUserScrollingReader = false
                        if (needsTtsResyncAfterDrag &&
                            !isUserTouchingReader &&
                            shouldSyncTtsAfterUserDrag(viewModel.ttsScrollMode) &&
                            viewModel.isTTSRunning() &&
                            viewModel.ttsLine.value != null
                        ) {
                            needsTtsResyncAfterDrag = false
                            updateTTSLine(viewModel.ttsLine.value)
                        } else {
                            needsTtsResyncAfterDrag = false
                        }
                    }
                }
            })

        }

        //here inserted novel chapter text into recyclerview
        observe(viewModel.chapter) { chapter ->
            cachedChapter = chapter.data

            if (chapter.seekToDesired) {
                textAdapter.submitIncomparableList(chapter.data) {
                    viewModel._loadingStatus.postValue(Resource.Success(true))
                    scrollToDesired()
                    onScroll()
                }
            } else {
                textAdapter.submitList(chapter.data) {
                    viewModel._loadingStatus.postValue(Resource.Success(true))
                    onScroll()
                }
            }
        }

        observeNullable(viewModel.ttsTimeRemaining) { time ->
            if (time == null) {
                binding.ttsStopTime.isVisible = false
            } else {
                binding.ttsStopTime.isVisible = true
                binding.ttsStopTime.text =
                    binding.ttsStopTime.context.getString(R.string.sleep_format_stop)
                        .format(time.divCeil(60_000L))
            }
        }

        binding.readActionSettings.setOnClickListener {
            val bottomSheetDialog = BottomSheetDialog(this)
            bottomSheetDialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

            val binding = ReadBottomSettingsBinding.inflate(layoutInflater, null, false)
            bottomSheetDialog.setContentView(binding.root)
            (binding.root.parent as? View)?.setBackgroundColor(Color.TRANSPARENT)

            //Create and Order tabs
            val tabsToViews = listOf(
                R.string.read_display_settings to binding.tabSettingsContainer,     // Tab 0 — Settings
                R.string.tab_translation to binding.tabTranslationContainer,  // Tab 1 — Translation
                R.string.tts_voice to binding.tabVoiceContainer,        // Tab 2 — Voice
                R.string.read_text_size to binding.tabTextContainer,         // Tab 3 — Text
            )
            tabsToViews.forEachIndexed { index, (resId, view) ->
                binding.readSettingsTabs.addTab(binding.readSettingsTabs.newTab().setText(resId))
                view.isVisible = index == 0
            }

            // Show specific tab
            binding.readSettingsTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    tabsToViews.forEachIndexed { index, (_, view) ->
                        view.isVisible = index == tab.position
                    }
                }
                override fun onTabUnselected(tab: TabLayout.Tab) {}
                override fun onTabReselected(tab: TabLayout.Tab) {}
            })

            binding.readReadingType.setText(viewModel.readerType.stringRes)
            binding.readReadingType.setOnLongClickListener {
                it.popupMenu(items = listOf(1 to R.string.reset_value), selectedItemId = null) {
                    if (itemId == 1) {
                        binding.readReadingType.setText(ReadingType.DEFAULT.stringRes)
                        viewModel.readerType = ReadingType.DEFAULT
                    }
                }
                return@setOnLongClickListener true
            }
            binding.readReadingType.setOnClickListener {
                it.popupMenu(
                    items = ReadingType.entries.map { v -> v.prefValue to v.stringRes },
                    selectedItemId = viewModel.readerType.prefValue
                ) {
                    val set = ReadingType.fromSpinner(itemId)
                    binding.readReadingType.setText(set.stringRes)
                    viewModel.readerType = set
                }
            }

            binding.readSettingsTextSizeText.setOnClickListener {
                it.popupMenu(items = listOf(1 to R.string.reset_value), selectedItemId = null) {
                    if (itemId == 1) {
                        viewModel.textSize = DEF_FONT_SIZE
                        binding.readSettingsTextSize.setValueRounded(
                            DEF_FONT_SIZE.toFloat()
                        )
                    }
                }
            }

            binding.readSettingsTextSize.apply {
                valueTo = 30.0f
                valueFrom = 10.0f
                setValueRounded((viewModel.textSize).toFloat())
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.textSize = value.roundToInt()
                }
            }

            binding.readSettingsTtsPitchText.setOnClickListener {
                it.popupMenu(
                    items = listOf(1 to R.string.reset_value),
                    selectedItemId = null
                ) {
                    if (itemId == 1) {
                        viewModel.ttsPitch = 1.0f
                        binding.readSettingsTtsPitch.setValueRounded(viewModel.ttsPitch)
                    }
                }
            }

            binding.readSettingsTtsSpeedText.setOnClickListener {
                it.popupMenu(
                    items = listOf(1 to R.string.reset_value),
                    selectedItemId = null
                ) {
                    if (itemId == 1) {
                        viewModel.ttsSpeed = 1.0f
                        binding.readSettingsTtsSpeed.setValueRounded(viewModel.ttsSpeed)
                    }
                }
            }

            binding.readSettingsTextVerticalPaddingText.setOnClickListener {
                it.popupMenu(
                    items = listOf(1 to R.string.reset_value),
                    selectedItemId = null
                ) {
                    if (itemId == 1) {
                        viewModel.textVerticalPadding = 7.5f
                        binding.readSettingsTextVerticalPadding.setValueRounded(viewModel.textVerticalPadding)
                    }
                }
            }

            binding.readSettingsTtsPitch.apply {
                setValueRounded(viewModel.ttsPitch)
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.ttsPitch = value
                }
            }

            binding.readSettingsTtsSpeed.apply {
                setValueRounded(viewModel.ttsSpeed)
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.ttsSpeed = value
                }
            }

            binding.readSettingsTextPaddingText.setOnClickListener {
                it.popupMenu(
                    items = listOf(1 to R.string.reset_value),
                    selectedItemId = null
                ) {
                    if (itemId == 1) {
                        viewModel.paddingHorizontal = DEF_HORIZONTAL_PAD
                        binding.readSettingsTextPadding.setValueRounded(DEF_HORIZONTAL_PAD.toFloat())
                    }
                }
            }

            binding.readSettingsTextPaddingTextTop.setOnClickListener {
                it.popupMenu(
                    items = listOf(1 to R.string.reset_value),
                    selectedItemId = null
                ) {
                    if (itemId == 1) {
                        viewModel.paddingVertical = DEF_VERTICAL_PAD
                        binding.readSettingsTextPaddingTop.setValueRounded(DEF_VERTICAL_PAD.toFloat())
                    }
                }
            }

            binding.readSettingsTextPadding.apply {
                valueTo = 50.0f
                setValueRounded(viewModel.paddingHorizontal.toFloat())
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.paddingHorizontal = value.roundToInt()
                }
            }

            binding.readSettingsTextPaddingTop.apply {
                valueTo = 50.0f
                setValueRounded(viewModel.paddingVertical.toFloat())
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.paddingVertical = value.roundToInt()
                }
            }

            binding.readSettingsTextVerticalPadding.apply {
                setValueRounded(viewModel.textVerticalPadding)
                addOnChangeListener { slider, value, fromUser ->
                    viewModel.textVerticalPadding = value
                }
            }


            binding.readShowFonts.apply {
                //text = UIHelper.parseFontFileName(getKey(EPUB_FONT))
                setOnClickListener {
                    showFonts()
                }
            }

            binding.readImportFont.setOnClickListener {
                importFontLauncher.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream", "*/*"))
            }

            binding.readTextReplacements.setOnClickListener {
                showTextReplacements()
            }

            binding.readSettingsTextFontText.setOnClickListener {
                it.popupMenu(items = listOf(1 to R.string.reset_value), selectedItemId = null) {
                    if (itemId == 1) {
                        viewModel.textFont = ""
                    }
                }
            }

            binding.readMlTo.setOnClickListener { view ->
                if (view == null) return@setOnClickListener
                val context = view.context

                val items = ReadActivityViewModel.MLSettings.mapList

                context.showDialog(
                    items.map { (key,value) ->
                        "${SubtitleHelper.getFlagFromIso(key)} $value"
                    },
                    items.map { it.first }.indexOf(viewModel.mlToLanguage),
                    context.getString(R.string.translate_to), false, {}
                ) { index ->
                    viewModel.mlToLanguage = items[index].first
                    binding.readMlTo.text =
                        ReadActivityViewModel.MLSettings.fromShortToDisplay(viewModel.mlToLanguage)
                }
            }

            fun refreshEngineModeUi() {
                val isOnline = viewModel.currentAgent != TranslatorAgents.OFFLINE
                val mode = viewModel.currentTranslationEngineMode
                binding.readTranslationEngineLabel.visibility = if (isOnline) View.VISIBLE else View.GONE
                binding.readTranslationEngineMode.visibility = if (isOnline) View.VISIBLE else View.GONE
                binding.readTranslationEngineMode.text = when (mode) {
                    TranslationEngineMode.ORIGINAL -> getString(R.string.translation_engine_original)
                    TranslationEngineMode.IMPROVED -> getString(R.string.translation_engine_improved)
                }
            }

            refreshEngineModeUi()

            binding.readTranslationEngineMode.setOnClickListener { view ->
                val context = view?.context ?: return@setOnClickListener
                val modes = listOf(TranslationEngineMode.ORIGINAL, TranslationEngineMode.IMPROVED)
                val labels = listOf(
                    context.getString(R.string.translation_engine_original),
                    context.getString(R.string.translation_engine_improved),
                )
                context.showDialog(
                    labels,
                    modes.indexOf(viewModel.currentTranslationEngineMode).coerceAtLeast(0),
                    context.getString(R.string.translation_engine_mode),
                    false,
                    {}
                ) { index ->
                    val selected = modes.getOrNull(index) ?: TranslationEngineMode.ORIGINAL
                    viewModel.currentTranslationEngineMode = selected
                    refreshEngineModeUi()
                }
            }

            binding.readOnlineTranslationSwitch.isChecked = viewModel.currentAgent != TranslatorAgents.OFFLINE
            binding.readOnlineTranslationSwitch.setOnCheckedChangeListener { _, isChecked ->
                viewModel.mlTranslationAgent = if (isChecked) TranslatorAgents.ONLINE.name
                else TranslatorAgents.OFFLINE.name
                refreshEngineModeUi()

                //Do not allow automatic detection of the target language; the user should know that themselves (they should know the name of their own language).
                //It could probably be automated, but I have no idea.
                if (!isChecked && viewModel.mlFromLanguage == AUTO_LANG) {
                    viewModel.mlFromLanguage = "en"
                    binding.readMlFrom.text = ReadActivityViewModel.MLSettings.fromShortToDisplay("en")
                }
            }

            binding.readMlFrom.setOnClickListener { view ->
                if (view == null) return@setOnClickListener
                val context = view.context

                val items = if (viewModel.currentAgent != TranslatorAgents.OFFLINE) {
                    ReadActivityViewModel.MLSettings.mapOnlineList
                } else {
                    ReadActivityViewModel.MLSettings.mapList
                }


                context.showDialog(
                    items.map { (key,value) ->
                        "${SubtitleHelper.getFlagFromIso(key)} $value"
                    },
                    items.map { item -> item.first }.indexOf(viewModel.mlFromLanguage),
                    context.getString(R.string.translate_from), false, {}
                ) { index ->
                    viewModel.mlFromLanguage = items[index].first
                    binding.readMlFrom.text =
                        ReadActivityViewModel.MLSettings.fromShortToDisplay(viewModel.mlFromLanguage)
                }
            }

            binding.readApplyTranslation.setOnClickListener { view ->
                if (view == null) return@setOnClickListener
                ioSafe {
                    try {
                        if (!viewModel.requireMLDownload()) {
                            viewModel.applyMLSettings(false)
                            runOnUiThread { bottomSheetDialog.dismiss() }
                        } else {
                            runOnUiThread {
                                AlertDialog.Builder(view.context, R.style.AlertDialogCustom)
                                    .setTitle(R.string.download_ml)
                                    .setMessage(R.string.download_ml_long)
                                    .setPositiveButton(R.string.download) { _, _ ->
                                        viewModel.applyMLSettings(true)
                                        bottomSheetDialog.dismiss()
                                    }
                                    .setNegativeButton(R.string.cancel, null)
                                    .show()
                            }
                        }
                    } catch (t: Throwable) {
                        showToast(t.message ?: t.toString())
                    }
                }
            }

            binding.readMlTo.text =
                ReadActivityViewModel.MLSettings.fromShortToDisplay(viewModel.mlToLanguage)
            binding.readMlFrom.text =
                ReadActivityViewModel.MLSettings.fromShortToDisplay(viewModel.mlFromLanguage)

            val mlSettings = viewModel.mlSettings

            if (mlSettings.isInvalid()) {
                binding.readMlTitle.setText(R.string.google_translate)
            } else {
                val engineNote = if (mlSettings.agent == TranslatorAgents.ONLINE) {
                    val modeLabel = if (viewModel.currentTranslationEngineMode == TranslationEngineMode.IMPROVED) {
                        "Improved"
                    } else {
                        "Original"
                    }
                    " • $modeLabel"
                } else {
                    " • Offline"
                }
                binding.readMlTitle.text =
                    "${binding.readMlTitle.context.getString(R.string.google_translate)} (${mlSettings.fromDisplay} -> ${mlSettings.toDisplay}$engineNote)"
            }

            binding.readLanguage.setOnClickListener { _ ->
                ioSafe {
                    val tts = viewModel.ttsSession?.requireTTS() ?: return@ioSafe

                    runOnUiThread {
                        val languages = mutableListOf<Locale?>(null).apply {
                            addAll(tts.availableLanguages?.filterNotNull() ?: emptySet())
                        }
                        val ctx = binding.readLanguage.context ?: return@runOnUiThread
                        ctx.showDialog(
                            languages.map {
                                it?.displayName ?: ctx.getString(R.string.default_text)
                            },
                            languages.indexOf(tts.voice?.locale),
                            ctx.getString(R.string.tts_locale), false, {}
                        ) { index ->
                            viewModel.setTTSLanguage(languages.getOrNull(index))
                        }
                    }
                }
            }

            binding.readLanguage.setOnLongClickListener {
                it.popupMenu(items = listOf(1 to R.string.reset_value), selectedItemId = null) {
                    if (itemId == 1) {
                        viewModel.setTTSLanguage(null)
                    }
                }

                return@setOnLongClickListener true
            }

            binding.readVoice.setOnLongClickListener {
                it.popupMenu(items = listOf(1 to R.string.reset_value), selectedItemId = null) {
                    if (itemId == 1) {
                        viewModel.setTTSVoice(null)
                    }
                }

                return@setOnLongClickListener true
            }

            binding.readSleepTimer.setOnClickListener { view ->
                if (view == null) return@setOnClickListener
                val context = view.context

                val items =
                    mutableListOf(
                        context.getString(R.string.default_text) to 0L,
                    )

                for (i in 1L..120L) {
                    items.add(
                        context.getString(R.string.sleep_format).format(i.toInt()) to (i * 60000L)
                    )
                }

                context.showDialog(
                    items.map {
                        it.first
                    },
                    items.map { it.second }.indexOf(viewModel.ttsTimer),
                    context.getString(R.string.sleep_timer), false, {}
                ) { index ->
                    viewModel.ttsTimer = items[index].second
                }
            }

            binding.readVoice.setOnClickListener {
                ioSafe {
                    val tts = viewModel.ttsSession?.requireTTS() ?: return@ioSafe

                    runOnUiThread {
                        val matchAgainst = tts.voice.locale
                        val ctx = binding.readLanguage.context ?: return@runOnUiThread
                        val voices =
                            mutableListOf<Pair<String, Voice?>>(ctx.getString(R.string.default_text) to null).apply {
                                val voices =
                                    tts.voices.filter { it != null && it.locale == matchAgainst }
                                        .map {
                                            // ${"★".repeat(it.quality / 100) }
                                            ("${it.name} ${
                                                if (it.isNetworkConnectionRequired) {
                                                    "(☁)"
                                                } else {
                                                    ""
                                                }
                                            }") to it
                                        }

                                addAll(voices.sortedBy { (name, _) -> name })
                            }

                        ctx.showDialog(
                            voices.map { it.first },
                            voices.map { it.second }.indexOf(tts.voice),
                            ctx.getString(R.string.tts_locale), false, {}
                        ) { index ->
                            val voice = voices.getOrNull(index)?.second
                            viewModel.setTTSVoice(voice)
                        }
                    }
                }
            }

            binding.apply {
                hardResetStream.isVisible = viewModel.canReload()
                hardResetStream.setOnClickListener {
                    showToast(getString(R.string.reload_chapter_format).format(""))
                    viewModel.reloadChapter()
                }

                readSettingsScrollVol.isChecked = viewModel.scrollWithVolume
                readSettingsScrollVol.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.scrollWithVolume = isChecked
                }

                val appSettings = com.lagradost.cloudstream4.AppSettings(this@ReadActivity2)
                readSettingsAuthorNotes.isChecked = appSettings.reader.authorNotes.get()
                readSettingsAuthorNotes.setOnCheckedChangeListener { _, isChecked ->
                    appSettings.reader.authorNotes.set(isChecked)
                    viewModel.refreshChapters()
                }

                readSettingsShowBionic.isChecked = viewModel.bionicReading
                readSettingsShowBionic.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.bionicReading = isChecked
                }

                readSettingsIsTextSelectable.isChecked = viewModel.isTextSelectable
                readSettingsIsTextSelectable.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.isTextSelectable = isChecked
                }

                fun refreshTtsScrollModeUi() {
                    val mode = viewModel.ttsScrollMode
                    val modeText = "${getString(R.string.tts_scroll_mode)}: ${getString(mode.stringRes)}"
                    readSettingsLockTts.setOnCheckedChangeListener(null)
                    readSettingsLockTts.isChecked = mode != TtsScrollMode.MANUAL
                    readSettingsLockTts.setOnCheckedChangeListener { _, isChecked ->
                        viewModel.setTtsFollowEnabled(isChecked)
                        refreshTtsScrollModeUi()
                        if (isChecked) {
                            lockTop = null
                            lockBottom = null
                            updateTTSLine(viewModel.ttsLine.value)
                        }
                    }
                    readSettingsTtsScrollMode.text = modeText
                    readVoiceTtsScrollMode.text = modeText
                }

                val openTtsScrollModePicker: (View) -> Unit = { view ->
                    val ctx = view.context
                    val modes = TtsScrollMode.entries
                    val labels = modes.map { ctx.getString(it.stringRes) }
                    val currentIdx = modes.indexOf(viewModel.ttsScrollMode).coerceAtLeast(0)
                    ctx.showDialog(
                        labels,
                        currentIdx,
                        ctx.getString(R.string.tts_scroll_mode),
                        false,
                        {},
                    ) { which ->
                        val selected = modes.getOrNull(which) ?: TtsScrollMode.CLASSIC_TOP
                        viewModel.ttsScrollMode = selected
                        lockTop = null
                        lockBottom = null
                        refreshTtsScrollModeUi()
                        if (selected != TtsScrollMode.MANUAL) {
                            updateTTSLine(viewModel.ttsLine.value)
                        }
                    }
                }

                readSettingsTtsScrollMode.setOnClickListener(openTtsScrollModePicker)
                readVoiceTtsScrollMode.setOnClickListener(openTtsScrollModePicker)
                refreshTtsScrollModeUi()

                readSettingsShowTime.isChecked = viewModel.showTime
                readSettingsShowTime.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.showTime = isChecked
                }

                //readSettingsTwelveHourTime.isChecked = viewModel.time12H
                //readSettingsTwelveHourTime.setOnCheckedChangeListener { _, isChecked ->
                //    viewModel.time12H = isChecked
                //}

                readSettingsShowBattery.isChecked = viewModel.showBattery
                readSettingsShowBattery.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.showBattery = isChecked
                }

                readSettingsShowProgress.isChecked = viewModel.showReaderProgress
                readProgressOptionsContainer.isVisible = viewModel.showReaderProgress
                readSettingsShowProgress.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.showReaderProgress = isChecked
                    readProgressOptionsContainer.isVisible = isChecked
                }

                readSettingsProgressWholeBook.isChecked = viewModel.progressWholeBook
                readSettingsProgressWholeBook.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.progressWholeBook = isChecked
                }

                readSettingsProgressRounded.isChecked = viewModel.progressRounded
                readSettingsProgressRounded.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.progressRounded = isChecked
                }

                readSettingsProgressHeight.apply {
                    setValueRounded(viewModel.progressHeightDp.toFloat())
                    addOnChangeListener { _, value, _ ->
                        viewModel.progressHeightDp = value.roundToInt()
                    }
                }

                readSettingsProgressColor.setOnClickListener { view ->
                    val ctx = view?.context ?: return@setOnClickListener
                    val choices = listOf(
                        getString(R.string.theme_accent),
                        getString(R.string.reader_text_color),
                        getString(R.string.custom_color),
                    )
                    val selectedIndex = when (viewModel.progressColor) {
                        0 -> 0
                        1 -> 1
                        else -> 2
                    }
                    ctx.showDialog(
                        choices,
                        selectedIndex,
                        getString(R.string.progress_bar_color),
                        false,
                        {},
                    ) { which ->
                        when (which) {
                            0 -> viewModel.progressColor = 0
                            1 -> viewModel.progressColor = 1
                            2 -> {
                                val initial = viewModel.progressColor.takeIf { it != 0 && it != 1 }
                                    ?: ContextCompat.getColor(ctx, R.color.colorPrimary)
                                ColorPickerDialog.newBuilder()
                                    .setDialogId(2)
                                    .setColor(initial)
                                    .show(readActivity ?: return@showDialog)
                            }
                        }
                    }
                }

                readSettingsKeepScreenActive.isChecked = viewModel.screenAwake
                readSettingsKeepScreenActive.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.screenAwake = isChecked
                }

                readSettingsAutoScroll.isChecked = viewModel.autoScrollEnabledLive.value == true
                readSettingsAutoScroll.setOnCheckedChangeListener { _, isChecked ->
                    viewModel.autoScrollEnabledLive.postValue(isChecked)
                    if (isChecked) {
                        bottomSheetDialog.dismiss()
                        if (viewModel.bottomVisibility.value == true) {
                            viewModel.switchVisibility()
                        }
                    }
                }

                readSettingsAutoScrollSpeed.apply {
                    setValueRounded(viewModel.autoScrollSpeed)
                    addOnChangeListener { _, value, _ ->
                        viewModel.autoScrollSpeed = value
                    }
                }

                val savedTime = getKey<Long>(TOTAL_READING_TIME_MS, 0L) ?: 0L
                val activeTime = if (sessionStartMs > 0L) {
                    (System.currentTimeMillis() - sessionStartMs).coerceIn(0L, 43_200_000L)
                } else 0L
                readSettingsReadingTime.text =
                    getString(R.string.reading_timer_format, formatReadingDuration(savedTime + activeTime))

            }

            val bgColors = resources.getIntArray(R.array.readerBgColors)
            val textColors = resources.getIntArray(R.array.readerTextColors)

            imageHolder = binding.readSettingsColors
            for ((newBgColor, newTextColor) in bgColors zip textColors) {
                ColorRoundCheckmarkBinding.inflate(
                    layoutInflater,
                    binding.readSettingsColors,
                    true
                ).image1.apply {
                    backgroundTintList = ColorStateList.valueOf(newBgColor)
                    //foregroundTintList = ColorStateList.valueOf(newTextColor)
                    setOnClickListener {
                        viewModel.backgroundColor = newBgColor
                        viewModel.textColor = newTextColor
                        updateImages()
                    }
                }
            }

            ColorRoundCheckmarkBinding.inflate(
                layoutInflater,
                binding.readSettingsColors,
                true
            ).image1.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    foreground =
                        ContextCompat.getDrawable(this.context, R.drawable.ic_baseline_add_24)
                }

                setOnClickListener {
                    val builder: AlertDialog.Builder = AlertDialog.Builder(this.context)
                    builder.setTitle(getString(R.string.reading_color))

                    val colorAdapter =
                        ArrayAdapter<String>(this.context, R.layout.chapter_select_dialog)
                    val array = arrayListOf(
                        getString(R.string.background_color),
                        getString(R.string.text_color)
                    )
                    colorAdapter.addAll(array)

                    builder.setPositiveButton(R.string.ok) { dialog, _ ->
                        dialog.dismiss()
                        updateImages()
                    }

                    builder.setAdapter(colorAdapter) { _, which ->
                        ColorPickerDialog.newBuilder()
                            .setDialogId(which)
                            .setColor(
                                when (which) {
                                    0 -> viewModel.backgroundColor
                                    1 -> viewModel.textColor
                                    else -> 0
                                }
                            )
                            .show(readActivity ?: return@setAdapter)
                    }

                    builder.show()
                    updateImages()
                }
            }
            updateImages()

            bottomSheetDialog.show()
        }
        // Start asynchronous book loading only after the complete reader UI is ready.
        viewModel.init(intent, this)
    }

    fun openCloudflareVerification(chapterIndex: Int, url: String) {
        lifecycleScope.launch {
            com.lagradost.quicknovel.network.CloudflareChallengeManager.verify(this@ReadActivity2, url)
            viewModel.reloadChapter(chapterIndex)
        }
    }
}