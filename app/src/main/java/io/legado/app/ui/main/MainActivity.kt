@file:Suppress("DEPRECATION")

package io.legado.app.ui.main

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.core.animation.doOnEnd
import androidx.core.view.get
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.postDelayed
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentStatePagerAdapter
import androidx.fragment.app.commitNow
import androidx.lifecycle.lifecycleScope
import androidx.viewpager.widget.ViewPager
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.legado.app.BuildConfig
import io.legado.app.R
import io.legado.app.base.VMBaseActivity
import io.legado.app.constant.AppConst.appInfo
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.databinding.ActivityMainBinding
import io.legado.app.databinding.DialogEditTextBinding
import io.legado.app.help.AppWebDav
import io.legado.app.help.book.BookHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.LocalConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.storage.Backup
import io.legado.app.lib.dialogs.alert
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.elevation
import io.legado.app.service.BaseReadAloudService
import io.legado.app.ui.about.AnnualReadReportPrompt
import io.legado.app.ui.about.CrashLogsDialog
import io.legado.app.ui.book.agent.AgentChatFragment
import io.legado.app.ui.book.agent.AgentContact
import io.legado.app.ui.book.agent.AgentFragment
import io.legado.app.ui.main.bookshelf.BaseBookshelfFragment
import io.legado.app.ui.main.bookshelf.style1.BookshelfFragment1
import io.legado.app.ui.main.bookshelf.style2.BookshelfFragment2
import io.legado.app.ui.main.explore.ExploreFragment
import io.legado.app.ui.main.my.MyFragment
import io.legado.app.ui.main.rss.RssFragment
import io.legado.app.ui.rss.read.ReadRssFragment
import io.legado.app.ui.rss.read.RssTabManager
import io.legado.app.ui.rss.read.RssTabsDialog
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.ui.widget.text.BadgeView
import io.legado.app.utils.isCreated
import io.legado.app.utils.navigationBarHeight
import io.legado.app.utils.observeEvent
import io.legado.app.utils.dpToPx
import io.legado.app.utils.hideSoftInput
import io.legado.app.utils.setOnApplyWindowInsetsListenerCompat
import io.legado.app.utils.showDialogFragment
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import splitties.views.bottomPadding
import kotlin.coroutines.resume

/**
 * 主界面
 */
@Suppress("PrivatePropertyName")
class MainActivity : VMBaseActivity<ActivityMainBinding, MainViewModel>(),
    BottomNavigationView.OnNavigationItemSelectedListener,
    BottomNavigationView.OnNavigationItemReselectedListener, ReadRssFragment.TabHost {

    override val binding by viewBinding(ActivityMainBinding::inflate)
    override val viewModel by viewModels<MainViewModel>()
    private val idBookshelf = 0
    private val idBookshelf1 = 11
    private val idBookshelf2 = 12
    private val idExplore = 1
    private val idRss = 2
    private val idAgent = 3
    private val idMy = 4
    private var exitTime: Long = 0
    private var bookshelfReselected: Long = 0
    private var exploreReselected: Long = 0
    private var pagePosition = 0
    private val fragmentMap = hashMapOf<Int, Fragment>()
    private var bottomMenuCount = 4
    private val EXIT_INTERVAL = 2000L
    private val realPositions = arrayOf(idBookshelf, idExplore, idRss, idAgent, idMy)
    private val adapter by lazy {
        TabFragmentPageAdapter(supportFragmentManager)
    }
    private var onUpBooksBadgeView: BadgeView? = null
    private var startupReady = false
    private var activeAgentChatTag: String? = null
    private var agentChatAnimator: AnimatorSet? = null
    private var closingAgentChat = false
    val rssTabs by lazy {
        RssTabManager(this, binding.rssTabContainer, ::updateBottomNavigationVisibility)
    }

    override fun minimizeRssTab() = rssTabs.minimize()

    override fun closeRssTab(sourceKey: String) = rssTabs.close(sourceKey)

    override fun showRssTabs() {
        if (!supportFragmentManager.isStateSaved &&
            supportFragmentManager.findFragmentByTag("rss_tabs_dialog") == null
        ) {
            RssTabsDialog().show(supportFragmentManager, "rss_tabs_dialog")
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        upBottomMenu()
        initView()
        upHomePage()
        activeAgentChatTag = savedInstanceState?.getString("activeAgentChatTag")?.takeIf { tag ->
            supportFragmentManager.findFragmentByTag(tag)?.isAdded == true
        }
        rssTabs.restore(savedInstanceState)
        updateAgentChatVisibility()
        onBackPressedDispatcher.addCallback(this) {
            if (activeAgentChatTag != null) {
                closeAgentChat()
                return@addCallback
            }
            rssTabs.activeTab?.let {
                it.back()
                return@addCallback
            }
            if (pagePosition != 0) {
                binding.viewPagerMain.currentItem = 0
                return@addCallback
            }
            (fragmentMap[getFragmentId(0)] as? BookshelfFragment2)?.let {
                if (it.back()) {
                    return@addCallback
                }
            }
            if (System.currentTimeMillis() - exitTime > EXIT_INTERVAL) {
                toastOnUi(R.string.double_click_exit)
                exitTime = System.currentTimeMillis()
            } else {
                if (BaseReadAloudService.pause) {
                    finish()
                } else {
                    moveTaskToBack(true)
                }
            }
        }
    }

    internal fun openAgentChat(contact: AgentContact) {
        if (activeAgentChatTag != null || supportFragmentManager.isStateSaved) return
        val tag = contact.key.tag
        val existing = supportFragmentManager.findFragmentByTag(tag)
        val chat = existing ?: AgentChatFragment.newInstance(contact)
        activeAgentChatTag = tag
        val animate = canAnimateAgentChat()
        updateAgentChatVisibility(showBackdrop = animate)
        supportFragmentManager.commitNow {
            setReorderingAllowed(true)
            if (existing == null) add(R.id.agent_chat_container, chat, tag)
            else attach(chat)
        }
        val view = chat.view
        if (animate && view != null) {
            animateAgentChat(view, entering = true) { updateAgentChatVisibility() }
        } else {
            updateAgentChatVisibility()
        }
    }

    internal fun closeAgentChat() {
        val tag = activeAgentChatTag ?: return
        if (closingAgentChat || supportFragmentManager.isStateSaved) return
        currentFocus?.hideSoftInput()
        val chat = supportFragmentManager.findFragmentByTag(tag)
        val view = chat?.view
        cancelAgentChatAnimation()
        if (view != null && view.isLaidOut && canAnimateAgentChat()) {
            closingAgentChat = true
            updateAgentChatVisibility(showBackdrop = true)
            animateAgentChat(view, entering = false) { finishAgentChatClose(chat) }
        } else {
            finishAgentChatClose(chat)
        }
    }

    private fun finishAgentChatClose(chat: Fragment?) {
        // 保留会话 ViewModel，让生成和待发送附件在返回通讯录时继续保留。
        if (chat != null) {
            supportFragmentManager.beginTransaction().setReorderingAllowed(true)
                .detach(chat).commitNowAllowingStateLoss()
        }
        closingAgentChat = false
        activeAgentChatTag = null
        updateAgentChatVisibility()
    }

    private fun canAnimateAgentChat() = binding.root.isLaidOut && !AppConfig.isEInkMode &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())

    private fun animateAgentChat(view: View, entering: Boolean, onEnd: () -> Unit) {
        val rtl = binding.agentChatContainer.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val offset = minOf(binding.root.width * 0.15f, 64.dpToPx().toFloat()) * if (rtl) -1 else 1
        if (entering) {
            view.translationX = offset
            view.alpha = 0f
        }
        val animation = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.TRANSLATION_X, if (entering) 0f else offset),
                ObjectAnimator.ofFloat(view, View.ALPHA, if (entering) 1f else 0f)
            )
            duration = if (entering) 240L else 200L
            interpolator = AnimationUtils.loadInterpolator(this@MainActivity, android.R.interpolator.fast_out_slow_in)
        }
        animation.doOnEnd {
            if (agentChatAnimator === animation) {
                agentChatAnimator = null
                onEnd()
            }
        }
        agentChatAnimator = animation
        animation.start()
    }

    private fun cancelAgentChatAnimation() {
        val animation = agentChatAnimator
        agentChatAnimator = null
        animation?.cancel()
    }

    private fun updateAgentChatVisibility(showBackdrop: Boolean = false) {
        val inChat = activeAgentChatTag != null
        val showMain = !inChat || showBackdrop
        binding.agentChatContainer.isVisible = inChat
        binding.viewPagerMain.isInvisible = !showMain
        updateBottomNavigationVisibility(rssTabs.activeTab != null)
        val accessibility = if (inChat) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        binding.viewPagerMain.importantForAccessibility = accessibility
        binding.bottomNavigationContainer.importantForAccessibility = accessibility
    }

    private fun updateBottomNavigationVisibility(rssVisible: Boolean) {
        val show = !rssVisible && (activeAgentChatTag == null || closingAgentChat)
        binding.bottomNavigationContainer.apply {
            val restoring = show && !isVisible
            isInvisible = !show
            if (restoring) requestApplyInsets()
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        closingAgentChat || super.dispatchTouchEvent(ev)

    override fun onPause() {
        agentChatAnimator?.end()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        applyBottomNavigationTheme()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (startupReady) AnnualReadReportPrompt.showIfNeeded(this)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        lifecycleScope.launch {
            //隐私协议
            if (!privacyPolicy()) return@launch
            //版本更新
            upVersion()
            //设置本地密码
            setLocalPassword()
            startupReady = true
            AnnualReadReportPrompt.showIfNeeded(this@MainActivity)
            notifyAppCrash()
            //备份同步
            backupSync()
            //自动更新书籍
            val isAutoRefreshedBook = savedInstanceState?.getBoolean("isAutoRefreshedBook") ?: false
            if (AppConfig.autoRefreshBook && !isAutoRefreshedBook) {
                binding.viewPagerMain.postDelayed(1000) {
                    viewModel.upAllBookToc()
                }
            }
            binding.viewPagerMain.postDelayed(3000) {
                viewModel.postLoad()
            }
        }
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean = binding.run {
        when (item.itemId) {
            R.id.menu_bookshelf ->
                viewPagerMain.setCurrentItem(0, false)

            R.id.menu_discovery ->
                viewPagerMain.setCurrentItem(realPositions.indexOf(idExplore), false)

            R.id.menu_rss ->
                viewPagerMain.setCurrentItem(realPositions.indexOf(idRss), false)

            R.id.menu_ai ->
                viewPagerMain.setCurrentItem(realPositions.indexOf(idAgent), false)

            R.id.menu_my_config ->
                viewPagerMain.setCurrentItem(realPositions.indexOf(idMy), false)
        }
        return false
    }

    override fun onNavigationItemReselected(item: MenuItem) {
        when (item.itemId) {
            R.id.menu_bookshelf -> {
                if (System.currentTimeMillis() - bookshelfReselected > 300) {
                    bookshelfReselected = System.currentTimeMillis()
                } else {
                    (fragmentMap[getFragmentId(0)] as? BaseBookshelfFragment)?.gotoTop()
                }
            }

            R.id.menu_discovery -> {
                if (System.currentTimeMillis() - exploreReselected > 300) {
                    exploreReselected = System.currentTimeMillis()
                } else {
                    (fragmentMap[1] as? ExploreFragment)?.compressExplore()
                }
            }
        }
    }

    private fun initView() = binding.run {
        viewPagerMain.offscreenPageLimit = 3
        viewPagerMain.adapter = adapter
        viewPagerMain.addOnPageChangeListener(PageChangeCallback())
        bottomNavigationContainer.elevation = elevation
        //导航栏浮在页面上，垂直滑动透传给页面，避免底部出现滑不动的死区
        bottomNavigationContainer.gestureTarget = viewPagerMain
        bottomNavigationView.setOnNavigationItemSelectedListener(this@MainActivity)
        bottomNavigationView.setOnNavigationItemReselectedListener(this@MainActivity)
        applyBottomNavigationTheme()
        bottomNavigationContainer.setOnApplyWindowInsetsListenerCompat { view, windowInsets ->
            val height = windowInsets.navigationBarHeight
            view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = height + 10.dpToPx()
            }
            windowInsets.inset(0, 0, 0, height)
        }
    }

    private fun applyBottomNavigationTheme() = binding.run {
        upNavigationBarColor()
        bottomNavigationView.applyThemeColors()
        if (AppConfig.isEInkMode) {
            bottomNavigationContainer.backgroundTintList = null
            bottomNavigationContainer.setBackgroundResource(R.drawable.bg_eink_border_top)
        } else {
            bottomNavigationContainer.setBackgroundResource(R.drawable.bg_nav_bar)
            bottomNavigationContainer.backgroundTintList =
                ColorStateList.valueOf(bottomBackground)
        }
    }

    /**
     * 用户隐私与协议
     */
    private suspend fun privacyPolicy(): Boolean = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.privacyPolicyOk) {
            block.resume(true)
            return@sc
        }
        val privacyPolicy = String(assets.open("privacyPolicy.md").readBytes())
        alert(getString(R.string.privacy_policy), privacyPolicy) {
            positiveButton(R.string.agree) {
                LocalConfig.privacyPolicyOk = true
                block.resume(true)
            }
            negativeButton(R.string.refuse) {
                finish()
                block.resume(false)
            }
        }
    }

    /**
     * 版本更新日志
     */
    private suspend fun upVersion() = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.versionCode == appInfo.versionCode) {
            block.resume(null)
            return@sc
        }
        LocalConfig.versionCode = appInfo.versionCode
        if (LocalConfig.isFirstOpenApp) {
            val help = String(assets.open("web/help/md/appHelp.md").readBytes())
            val dialog = TextDialog(getString(R.string.help), help, TextDialog.Mode.MD)
            dialog.setOnDismissListener {
                block.resume(null)
            }
            showDialogFragment(dialog)
        } else if (!BuildConfig.DEBUG) {
            val log = String(assets.open("updateLog.md").readBytes())
            val dialog = TextDialog(getString(R.string.update_log), log, TextDialog.Mode.MD)
            dialog.setOnDismissListener {
                block.resume(null)
            }
            showDialogFragment(dialog)
        } else {
            block.resume(null)
        }
    }

    /**
     * 设置本地密码
     */
    private suspend fun setLocalPassword() = suspendCancellableCoroutine sc@{ block ->
        if (LocalConfig.password != null) {
            block.resume(null)
            return@sc
        }
        alert(R.string.set_local_password, R.string.set_local_password_summary) {
            val editTextBinding = DialogEditTextBinding.inflate(layoutInflater).apply {
                editView.hint = "password"
            }
            customView {
                editTextBinding.root
            }
            onDismiss {
                block.resume(null)
            }
            okButton {
                LocalConfig.password = editTextBinding.editView.text.toString()
            }
            cancelButton {
                LocalConfig.password = ""
            }
        }
    }

    private fun notifyAppCrash() {
        if (!LocalConfig.appCrash || BuildConfig.DEBUG) {
            return
        }
        LocalConfig.appCrash = false
        alert(getString(R.string.draw), "检测到阅读发生了崩溃，是否打开崩溃日志以便报告问题？") {
            yesButton {
                showDialogFragment<CrashLogsDialog>()
            }
            noButton()
        }
    }

    /**
     * 备份同步
     */
    private fun backupSync() {
        if (!AppConfig.autoCheckNewBackup) {
            return
        }
        lifecycleScope.launch {
            val lastBackupFile =
                withContext(IO) { AppWebDav.lastBackUp().getOrNull() } ?: return@launch
            if (lastBackupFile.lastModify - LocalConfig.lastBackup > DateUtils.MINUTE_IN_MILLIS) {
                LocalConfig.lastBackup = lastBackupFile.lastModify
                alert(R.string.restore, R.string.webdav_after_local_restore_confirm) {
                    cancelButton()
                    okButton {
                        viewModel.restoreWebDav(lastBackupFile.displayName)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        agentChatAnimator?.end()
        rssTabs.saveState(outState)
        outState.putString("activeAgentChatTag", activeAgentChatTag)
        super.onSaveInstanceState(outState)
        if (AppConfig.autoRefreshBook) {
            outState.putBoolean("isAutoRefreshedBook", true)
        }
    }

    override fun onDestroy() {
        cancelAgentChatAnimation()
        super.onDestroy()
        Coroutine.async {
            BookHelp.clearInvalidCache()
        }
        if (!BuildConfig.DEBUG) {
            Backup.autoBack(this)
        }
    }

    /**
     * 如果重启太快fragment不会重建,这里更新一下书架的排序
     */
    override fun recreate() {
        (fragmentMap[getFragmentId(0)] as? BaseBookshelfFragment)?.run {
            // 切到“我的”后书架视图可能已被 ViewPager 回收，不能访问它的 binding/viewLifecycleOwner。
            // 新视图创建时会重新加载排序，不能让旧视图的刷新中断 Activity 重建。
            if (view != null) upSort()
        }
        super.recreate()
    }

    override fun observeLiveBus() {
        viewModel.onUpBooksLiveData.observe(this) {
            if (onUpBooksBadgeView == null) {
                onUpBooksBadgeView = binding.bottomNavigationView.addBadgeView(0)
            }
            onUpBooksBadgeView!!.setBadgeCount(it)
        }
        observeEvent<String>(EventBus.RECREATE) {
            recreateForTheme()
        }
        observeEvent<Boolean>(EventBus.NOTIFY_MAIN) {
            binding.apply {
                if (it) {
                    bottomNavigationView.menu.clear()
                    bottomNavigationView.inflateMenu(R.menu.main_bnv)
                    onUpBooksBadgeView = null
                }
                upBottomMenu()
                if (it) {
                    viewPagerMain.setCurrentItem(bottomMenuCount - 1, false)
                }
            }
        }
        observeEvent<String>(PreferKey.threadCount) {
            viewModel.upPool()
        }
    }

    private fun upBottomMenu() {
        val showDiscovery = AppConfig.showDiscovery
        val showRss = AppConfig.showRSS
        val showAi = AppConfig.showAI
        binding.bottomNavigationView.menu.let { menu ->
            menu.findItem(R.id.menu_discovery).isVisible = showDiscovery
            menu.findItem(R.id.menu_rss).isVisible = showRss
            menu.findItem(R.id.menu_ai).isVisible = showAi
        }
        var index = 0
        if (showDiscovery) {
            index++
            realPositions[index] = idExplore
        }
        if (showAi) {
            index++
            realPositions[index] = idAgent
        }
        if (showRss) {
            index++
            realPositions[index] = idRss
        }
        index++
        realPositions[index] = idMy
        bottomMenuCount = index + 1
        adapter.notifyDataSetChanged()
    }

    private fun upHomePage() {
        when (AppConfig.defaultHomePage) {
            "bookshelf" -> {}
            "explore" -> if (AppConfig.showDiscovery) {
                binding.viewPagerMain.setCurrentItem(realPositions.indexOf(idExplore), false)
            }

            "rss" -> if (AppConfig.showRSS) {
                binding.viewPagerMain.setCurrentItem(realPositions.indexOf(idRss), false)
            }

            "agent" -> if (AppConfig.showAI) {
                binding.viewPagerMain.setCurrentItem(realPositions.indexOf(idAgent), false)
            }

            "my" -> binding.viewPagerMain.setCurrentItem(realPositions.indexOf(idMy), false)
        }
    }

    private fun getFragmentId(position: Int): Int {
        val id = realPositions[position]
        if (id == idBookshelf) {
            return if (AppConfig.bookGroupStyle == 1) idBookshelf2 else idBookshelf1
        }
        return id
    }

    private inner class PageChangeCallback : ViewPager.SimpleOnPageChangeListener() {

        override fun onPageSelected(position: Int) {
            pagePosition = position
            val menuId = when (getFragmentId(position)) {
                idBookshelf1, idBookshelf2 -> R.id.menu_bookshelf
                idExplore -> R.id.menu_discovery
                idRss -> R.id.menu_rss
                idAgent -> R.id.menu_ai
                else -> R.id.menu_my_config
            }
            binding.bottomNavigationView.menu.findItem(menuId)?.isChecked = true
        }

    }

    @Suppress("DEPRECATION")
    private inner class TabFragmentPageAdapter(fm: FragmentManager) :
        FragmentStatePagerAdapter(fm, BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT) {

        private fun getId(position: Int): Int {
            return getFragmentId(position)
        }

        override fun getItemPosition(any: Any): Int {
            val position = (any as MainFragmentInterface).position
                ?: return POSITION_NONE
            val fragmentId = getId(position)
            if ((fragmentId == idBookshelf1 && any is BookshelfFragment1)
                || (fragmentId == idBookshelf2 && any is BookshelfFragment2)
                || (fragmentId == idExplore && any is ExploreFragment)
                || (fragmentId == idRss && any is RssFragment)
                || (fragmentId == idAgent && any is AgentFragment)
                || (fragmentId == idMy && any is MyFragment)
            ) {
                return POSITION_UNCHANGED
            }
            return POSITION_NONE
        }

        override fun getItem(position: Int): Fragment {
            return when (getId(position)) {
                idBookshelf1 -> BookshelfFragment1(position)
                idBookshelf2 -> BookshelfFragment2(position)
                idExplore -> ExploreFragment(position)
                idRss -> RssFragment(position)
                idAgent -> AgentFragment(position)
                else -> MyFragment(position)
            }
        }

        override fun getCount(): Int {
            return bottomMenuCount
        }

        override fun instantiateItem(container: ViewGroup, position: Int): Any {
            var fragment = super.instantiateItem(container, position) as Fragment
            if (fragment.isCreated && getItemPosition(fragment) == POSITION_NONE) {
                destroyItem(container, position, fragment)
                fragment = super.instantiateItem(container, position) as Fragment
            }
            fragmentMap[getId(position)] = fragment
            return fragment
        }

    }

}
