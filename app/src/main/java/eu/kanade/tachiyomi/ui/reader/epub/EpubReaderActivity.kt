package eu.kanade.tachiyomi.ui.reader.epub

import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import chimahon.novel.ui.reader.ReaderController
import chimahon.novel.ui.reader.ReaderListener
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import tachiyomi.core.common.Constants
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.injectLazy

class EpubReaderActivity : BaseActivity(), ReaderListener {

    private val viewModel by viewModels<EpubReaderViewModel>()
    private val preferences: BasePreferences by injectLazy()
    private val readerPreferences: ReaderPreferences by injectLazy()
    private val controller = ReaderController()
    private val insetsController by lazy { WindowInsetsControllerCompat(window, window.decorView) }

    override fun onCreate(savedInstanceState: Bundle?) {
        registerSecureActivity(this)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
        insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        super.onCreate(savedInstanceState)

        val mangaId = intent.getLongExtra(MANGA_ID, -1)
        val chapterId = intent.getLongExtra(CHAPTER_ID, -1)
        NotificationReceiver.dismissNotification(this, mangaId.hashCode(), Notifications.ID_NEW_CHAPTERS)

        viewModel.onViewCreated()
        setComposeContent {
            val isFullscreen by readerPreferences.fullscreen().collectAsState()
            val showPageNumber by readerPreferences.showPageNumber().collectAsState()
            val state by viewModel.state.collectAsStateWithLifecycle()
            EpubReaderScreen(
                state = state,
                isFullscreen = isFullscreen,
                showPageNumber = showPageNumber,
                controller = controller,
                listener = this,
                navigateUp = onBackPressedDispatcher::onBackPressed,
                onClickTitle = ::openMangaScreen,
                onSeek = viewModel::seek,
                onClickNextChapter = viewModel::openNextChapter,
                onClickPreviousChapter = viewModel::openPreviousChapter,
            )
        }

        viewModel.open(mangaId, chapterId)
        viewModel.events
            .onEach(::onEvent)
            .launchIn(lifecycleScope)
        readerPreferences.keepScreenOn().changes()
            .onEach { window.decorView.keepScreenOn = it }
            .launchIn(lifecycleScope)
        viewModel.state
            .map { it.isMenuVisible }
            .distinctUntilChanged()
            .onEach(::showSystemBars)
            .launchIn(lifecycleScope)
        preferences.incognitoMode().changes()
            .drop(1)
            .onEach { if (!it) finish() }
            .launchIn(lifecycleScope)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onResume()
        showSystemBars(viewModel.state.value.isMenuVisible)
    }

    override fun onPause() {
        viewModel.onPause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showSystemBars(viewModel.state.value.isMenuVisible)
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                R.anim.shared_axis_x_pop_enter,
                R.anim.shared_axis_x_pop_exit,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.shared_axis_x_pop_enter, R.anim.shared_axis_x_pop_exit)
        }
    }

    private fun onEvent(event: EpubReaderViewModel.Event) {
        when (event) {
            is EpubReaderViewModel.Event.OpenManga -> {
                startActivity(ReaderActivity.newIntent(this, event.mangaId, event.chapterId))
                finish()
            }
            is EpubReaderViewModel.Event.NoAdjacentChapter ->
                toast(if (event.step > 0) MR.strings.transition_no_next else MR.strings.transition_no_previous)
            is EpubReaderViewModel.Event.OpenFailed -> {
                toast(event.message)
                if (viewModel.state.value.book == null) finish()
            }
        }
    }

    private fun showSystemBars(visible: Boolean) {
        if (visible) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else if (readerPreferences.fullscreen().get()) {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun openMangaScreen() {
        val mangaId = viewModel.state.value.manga?.id ?: return
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                action = Constants.SHORTCUT_MANGA
                putExtra(Constants.MANGA_EXTRA, mangaId)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> true
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> false
            KeyEvent.KEYCODE_DPAD_LEFT -> viewModel.state.value.settings.verticalWriting
            KeyEvent.KEYCODE_DPAD_RIGHT -> !viewModel.state.value.settings.verticalWriting
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_UP) controller.commands?.paginate(forward)
        return true
    }

    override fun onNextSection() = viewModel.nextSection()

    override fun onPreviousSection() = viewModel.previousSection()

    override fun onPositionChanged(section: Int, progress: Double, page: Int, pageCount: Int, atEnd: Boolean) =
        viewModel.onPositionChanged(section, progress, page, pageCount, atEnd)

    override fun onPageTurned() = viewModel.onPageTurned()

    override fun onScrollMoved() = Unit

    override fun onTap() = viewModel.showMenu(false)

    override fun onToggleMenu() = viewModel.showMenu(!viewModel.state.value.isMenuVisible)

    override fun onLookup(word: String, sentence: String, anchor: RectF) = Unit

    override fun onSelection(text: String, anchor: RectF) = Unit

    override fun onSelectionCleared() = Unit

    override fun onDismissPopup() = Unit

    override fun onLinkClicked(href: String) = viewModel.openLink(href)

    override fun onImageClicked(path: String) = Unit

    companion object {
        private const val MANGA_ID = "manga"
        private const val CHAPTER_ID = "chapter"

        fun newIntent(context: Context, mangaId: Long, chapterId: Long): Intent =
            Intent(context, EpubReaderActivity::class.java)
                .putExtra(MANGA_ID, mangaId)
                .putExtra(CHAPTER_ID, chapterId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
