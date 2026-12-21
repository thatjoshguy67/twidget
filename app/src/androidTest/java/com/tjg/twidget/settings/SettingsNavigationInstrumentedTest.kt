package com.tjg.twidget.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.ListPreference
import androidx.preference.SeekBarPreference
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.env.BuildVars
import com.tjg.twidget.ui.AppAppearance
import com.tjg.twidget.ui.HapticFeedbackLevel
import com.tjg.twidget.ui.TwidgetFonts
import com.tjg.twidget.ui.TwidgetHaptics
import com.tjg.twidget.brief.BriefSettingsStore
import com.tjg.twidget.data.TwidgetStore
import com.tjg.twidget.widget.WidgetStyle
import com.tjg.twidget.widget.RefreshWorker
import dev.oneuiproject.oneui.preference.LayoutPreference
import dev.oneuiproject.oneui.widget.RadioItemViewGroup
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against real SESL views and the app's real stores. Restores existing emulator settings. */
@RunWith(AndroidJUnit4::class)
class SettingsNavigationInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val activities = mutableListOf<Activity>()
    private lateinit var preferences: SharedPreferences
    private lateinit var saved: Map<String, *>
    private lateinit var briefPreferences: SharedPreferences
    private lateinit var savedBrief: Map<String, *>

    @Before fun preserveSettings() {
        preferences = context.getSharedPreferences(TwidgetStore.PREFS, Context.MODE_PRIVATE)
        saved = preferences.all
        briefPreferences = context.getSharedPreferences("twidget_brief_settings", Context.MODE_PRIVATE)
        savedBrief = briefPreferences.all
    }

    @After fun restoreSettings() {
        instrumentation.runOnMainSync { activities.reversed().forEach { it.finish() } }
        instrumentation.waitForIdleSync()
        listOf(preferences to saved, briefPreferences to savedBrief).forEach { (store, snapshot) ->
            store.edit().clear().apply {
                snapshot.forEach { (key, value) -> when (value) {
                    is String -> putString(key, value)
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                } }
            }.commit()
        }
        RefreshWorker.schedule(context)
    }

    @Test fun preferenceScreensRespectNavigationAndKeyboardInsets() {
        val activity = launch(Intent(context, BriefSettingsActivity::class.java))
        onMain {
            val root = activity.findViewById<android.view.View>(R.id.preference_toolbar_layout)
            fun dispatch(bottom: Int, keyboard: Int) {
                val insets = androidx.core.view.WindowInsetsCompat.Builder()
                    .setInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars(), androidx.core.graphics.Insets.of(0, 0, 0, bottom))
                    .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(), androidx.core.graphics.Insets.of(0, 0, 0, keyboard))
                    .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), keyboard > 0)
                    .build()
                androidx.core.view.ViewCompat.dispatchApplyWindowInsets(root, insets)
                assertEquals(keyboard, root.paddingBottom)
                val list = fragment(activity).listView
                assertEquals((bottom - keyboard).coerceAtLeast(0), list.paddingBottom)
                assertFalse(list.clipToPadding)
            }
            dispatch(24, 0)
            dispatch(0, 0)
            dispatch(72, 0)
            dispatch(24, 300)
            dispatch(24, 0)
        }
    }

    @Test fun settingsBottomFadeDoesNotPaintOutsideLastCard() {
        TwidgetStore.setDebugMenuUnlocked(context, true)
        val scenario = ActivityScenario.launch<SettingsActivity>(Intent(context, SettingsActivity::class.java))
        lateinit var activity: SettingsActivity
        scenario.onActivity { activity = it }
        activities.add(activity)
        val list = fragment(activity).listView
        // Scroll the list directly so floating navigation controls cannot
        // consume a synthetic swipe and detach the screen under test.
        repeat(3) {
            onMain { list.smoothScrollBy(0, list.height) }
            android.os.SystemClock.sleep(650)
            instrumentation.waitForIdleSync()
        }
        // Sample the exposed trailing inset while the last card approaches the
        // viewport edge, where Samsung's transparent fading layer leaked colour.
        onMain { list.scrollToPosition(list.adapter!!.itemCount - 1) }
        instrumentation.waitForIdleSync()
        onMain { list.scrollBy(0, Int.MAX_VALUE) }
        instrumentation.waitForIdleSync()
        repeat(4) {
            onMain { list.scrollBy(0, -(4 * context.resources.displayMetrics.density).toInt()) }
            instrumentation.waitForIdleSync()
            android.os.SystemClock.sleep(300)
            var gap: android.graphics.Rect? = null
            var expected = 0
            var navigationBottom = 0
            onMain {
                val inset = list.findViewHolderForAdapterPosition(list.adapter!!.itemCount - 1)!!.itemView
                val position = IntArray(2).also { inset.getLocationOnScreen(it) }
                val listPosition = IntArray(2).also { list.getLocationOnScreen(it) }
                gap = android.graphics.Rect(position[0] + inset.width / 2, position[1] + 2,
                    position[0] + inset.width / 2 + 1,
                    minOf(position[1] + inset.height, listPosition[1] + list.height) - 2)
                val color = android.util.TypedValue()
                activity.theme.resolveAttribute(androidx.appcompat.R.attr.roundedCornerColor, color, true)
                expected = color.data
                navigationBottom = androidx.core.view.ViewCompat.getRootWindowInsets(list)
                    ?.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
            }
            val bounds = gap!!
            assertTrue("Trailing inset must remain visible", bounds.height() > 0)
            val screenshot = instrumentation.uiAutomation.takeScreenshot()!!
            try {
                assertTrue("Trailing inset must be on screen", bounds.top < screenshot.height)
                for (y in bounds.top until minOf(bounds.bottom, screenshot.height - navigationBottom)) {
                    val actual = screenshot.getPixel(bounds.left, y)
                    assertEquals("Fade overflow at y=$y", expected, actual)
                }
                // Sample away from the gesture handle, including the navigation
                // padding that previously escaped this test's trailing-inset bounds.
                val sampleX = (screenshot.width * .1f).toInt()
                for (y in screenshot.height - navigationBottom until screenshot.height - 2) {
                    assertEquals("Navigation background strip at y=$y", expected,
                        screenshot.getPixel(sampleX, y))
                }
            } finally {
                screenshot.recycle()
            }
        }
        capture("SettingsBottomFade")
    }

    @Test fun briefBadgeClearsOnlyAfterSetupAndViewingSettings() {
        briefPreferences.edit().remove("settings_viewed").apply()
        BriefSettingsStore.setOnboardingComplete(context, false)
        assertTrue(BriefSettingsStore.showSettingsBadge(context))
        BriefSettingsStore.setOnboardingComplete(context, true)
        assertTrue(BriefSettingsStore.showSettingsBadge(context))
        BriefSettingsStore.setOnboardingComplete(context, false)
        launch(Intent(context, BriefSettingsActivity::class.java))
        assertTrue(BriefSettingsStore.settingsViewed(context))
        assertTrue(BriefSettingsStore.showSettingsBadge(context))
        BriefSettingsStore.setOnboardingComplete(context, true)
        assertFalse(BriefSettingsStore.showSettingsBadge(context))
        BriefSettingsStore.setEnabled(context, false)
        assertFalse(BriefSettingsStore.showSettingsBadge(context))
    }

    @Test fun briefContentIconsShareOneColumnAndSwitchActionsRemainSeparate() {
        val activity = launch(Intent(context, BriefContentSettingsActivity::class.java))
        onMain {
            val content = fragment(activity)
            val list = content.listView
            val columns = (0 until list.childCount).mapNotNull { index ->
                list.getChildAt(index).findViewById<android.view.View>(android.R.id.icon)
                    ?.takeIf { it.visibility == android.view.View.VISIBLE }
                    ?.let { icon -> IntArray(2).also { icon.getLocationOnScreen(it) }[0] }
            }
            assertTrue(columns.size >= 4)
            assertEquals(1, columns.distinct().size)
            for (index in 0 until list.childCount) {
                val row = list.getChildAt(index)
                val icon = row.findViewById<android.view.View>(android.R.id.icon) ?: continue
                if (icon.visibility != android.view.View.VISIBLE) continue
                val title = row.findViewById<android.view.View>(android.R.id.title)
                val rowPosition = IntArray(2).also { row.getLocationOnScreen(it) }
                val titlePosition = IntArray(2).also { title.getLocationOnScreen(it) }
                val iconPosition = IntArray(2).also { icon.getLocationOnScreen(it) }
                assertEquals((rowPosition[0] + titlePosition[0]) / 2.0,
                    iconPosition[0] + icon.width / 2.0, 1.0)
            }
            val plain = content.findPreference<androidx.preference.SwitchPreferenceCompat>("brief_content_top_tweet")!!
            val before = plain.isChecked
            plain.performClick()
            assertEquals(!before, plain.isChecked)
            val navigable = content.findPreference<androidx.preference.SeslSwitchPreferenceScreen>("brief_content_tweet_activity")!!
            val selected = navigable.isChecked
            navigable.performClick()
            assertEquals(selected, navigable.isChecked)
            navigable.callChangeListener(!selected)
            assertEquals(!selected, BriefSettingsStore.contentEnabled(context, com.tjg.twidget.brief.BriefContentCategory.TWEET_ACTIVITY))
        }
    }

    @Test fun aboutKeepsHeaderActionsCreditsAndDebugUnlock() {
        val activity = launch(Intent(context, com.tjg.twidget.main.AboutActivity::class.java))
        onMain {
            val header = activity.findViewById<dev.oneuiproject.oneui.widget.CardItemView>(R.id.about_compact_header)
            assertTrue(header.summary.toString().contains(context.packageManager.getPackageInfo(context.packageName, 0).versionName!!))
            assertTrue(header.getEndImageView().hasOnClickListeners())
            assertTrue(activity.findViewById<android.view.View>(R.id.about_tjg_credit).findViewById<android.view.View>(dev.oneuiproject.oneui.design.R.id.cardview_container).hasOnClickListeners())
            assertNull(activity.findViewById<dev.oneuiproject.oneui.widget.CardItemView>(R.id.about_fxtwitter_credit).summary)
            val toolbar = activity.findViewById<androidx.appcompat.widget.Toolbar>(R.id.about_toolbar)
            assertEquals(if (BuildVars.IN_APP_UPDATES) 2 else 1, toolbar.menu.size())
            if (BuildVars.IN_APP_UPDATES) assertTrue(toolbar.menu.getItem(1).hasSubMenu())
            assertEquals("https://github.com/tribalfs/oneui-design", context.getString(R.string.link_oneui_project))
            TwidgetStore.setDebugMenuUnlocked(context, false)
            repeat(7) { header.getSummaryView().performClick() }
            assertTrue(TwidgetStore.debugMenuUnlocked(context))
            activity.findViewById<com.google.android.material.appbar.AppBarLayout>(R.id.about_app_bar).setExpanded(false, false)
        }
        instrumentation.waitForIdleSync()
        capture("AboutCollapsed")
    }

    @Test fun sharedWidgetOpacityRetainsCancelAndSaveBehaviour() {
        val original = TwidgetStore.widgetSettings(context)
        val cancelled = launch(Intent(context, com.tjg.twidget.widget.WidgetConfigActivity::class.java))
        onMain {
            val slider = cancelled.findViewById<androidx.appcompat.widget.SeslSeekBar>(R.id.opacity_slider)
            assertEquals(3, slider.max)
            slider.progress = 0
            cancelled.findViewById<android.view.View>(R.id.btn_cancel).performClick()
            assertEquals(original, TwidgetStore.widgetSettings(context))
        }
        val saved = launch(Intent(context, com.tjg.twidget.widget.WidgetConfigActivity::class.java))
        onMain {
            saved.findViewById<androidx.appcompat.widget.SeslSeekBar>(R.id.opacity_slider).progress = 3
            saved.findViewById<android.view.View>(R.id.btn_save).performClick()
            assertEquals(240, TwidgetStore.widgetSettings(context).tintAlpha)
        }
    }

    @Test fun mainPageOpensEveryCategoryAndKeepsAccountActions() {
        val activity = launch(Intent(context, SettingsActivity::class.java))
        onMain {
            val main = fragment(activity)
            val keys = (0 until main.preferenceScreen.preferenceCount).mapNotNull {
                main.preferenceScreen.getPreference(it).key
            }
            assertEquals(listOf("main_account", "accounts", "appearance", "widgets", "brief_settings_pref", "data_sources",
                "notifications", "app_language_pref", "report_problem", "about_twidget"),
                keys.filter { it != "bottom_inset" && it != "debug_menu" && it != "update_suggestion" })
            assertNull(main.findPreference<Preference>("refresh_interval_pref"))
            assertNull(main.findPreference<Preference>("data_source_pref"))
        }
        SettingsPage.entries.forEach { page ->
            val category = launch(SettingsCategoryActivity.intent(context, page))
            onMain {
                assertTrue(fragment(category).preferenceScreen.preferenceCount > 1)
                if (page == SettingsPage.ACCOUNTS) {
                    assertNotNull(fragment(category).findPreference<Preference>("analytics_import"))
                    assertNull(fragment(category).findPreference<Preference>("buffer_settings"))
                    assertNotNull(fragment(category).findPreference<Preference>("add_account"))
                    assertTrue(AccountPopupAction.DELETE in accountPopupActions(true))
                }
            }
        }
    }

    @Test fun movedDataControlsStillPersistAndClampRefreshInterval() {
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.DATA))
        onMain {
            val screen = fragment(activity)
            assertTrue(screen.findPreference<Preference>("refresh_interval_pref")!!.callChangeListener("1"))
            assertEquals(15, TwidgetStore.settings(context).refreshIntervalMinutes)
            assertTrue(screen.findPreference<Preference>("refresh_interval_pref")!!.callChangeListener("999"))
            assertEquals(240, TwidgetStore.settings(context).refreshIntervalMinutes)
            val old = TwidgetStore.settings(context).refreshOnLaunch
            screen.findPreference<Preference>("refresh_on_launch_pref")!!.callChangeListener(!old)
            assertEquals(!old, TwidgetStore.settings(context).refreshOnLaunch)
            screen.findPreference<Preference>("data_source_pref")!!.callChangeListener(TwidgetStore.DATA_SOURCE_SELF_HOSTED)
            assertEquals(TwidgetStore.DATA_SOURCE_SELF_HOSTED, TwidgetStore.settings(context).dataSource)
        }
    }

    @Test fun sourcePagesKeepOnlyTheirOwnCredentialControls() {
        listOf(TwidgetStore.DATA_SOURCE_SELF_HOSTED, TwidgetStore.DATA_SOURCE_TWITTERAPIS, TwidgetStore.DATA_SOURCE_X_API).forEach { source ->
            val activity = launch(Intent(context, SettingsAdvancedActivity::class.java).putExtra(SettingsAdvancedActivity.EXTRA_SOURCE, source))
            onMain {
                val screen = fragment(activity)
                assertEquals(source == TwidgetStore.DATA_SOURCE_SELF_HOSTED, screen.findPreference<Preference>("self_hosted_token_pref") != null)
                assertEquals(source == TwidgetStore.DATA_SOURCE_TWITTERAPIS, screen.findPreference<Preference>("twitterapis_api_key_pref") != null)
                assertEquals(source == TwidgetStore.DATA_SOURCE_X_API, screen.findPreference<Preference>("x_api_token_pref") != null)
            }
        }
    }

    @Test fun appLogoPreservesInheritedAndExplicitPlacedWidgetLogos() {
        val inheritedId = 987652
        val explicitId = 987653
        preferences.edit().putString("widget_logo", TwidgetStore.LOGO_X)
            .remove("widget_logo_$inheritedId")
            .putString("widget_logo_$explicitId", TwidgetStore.LOGO_TWITTER).commit()
        AppAppearance.setLogoForWidgets(context, TwidgetStore.LOGO_TWITTER, listOf(inheritedId, explicitId))
        assertEquals(TwidgetStore.LOGO_X, TwidgetStore.widgetSettings(context, inheritedId).logo)
        assertEquals(TwidgetStore.LOGO_TWITTER, TwidgetStore.widgetSettings(context, explicitId).logo)
        assertEquals(TwidgetStore.LOGO_TWITTER, TwidgetStore.widgetSettings(context, 987651).logo)
        AppAppearance.setLogoForWidgets(context, TwidgetStore.LOGO_X, listOf(inheritedId, explicitId))
        assertEquals(R.drawable.ic_logo_x, AppAppearance.logoDrawable(context))
        assertEquals(TwidgetStore.LOGO_X, TwidgetStore.widgetSettings(context, inheritedId).logo)
        assertEquals(TwidgetStore.LOGO_TWITTER, TwidgetStore.widgetSettings(context, explicitId).logo)
        assertEquals(TwidgetStore.LOGO_X, TwidgetStore.widgetSettings(context, 987651).logo)
    }

    @Test fun appearanceKeepsAppOptionsAndWidgetsHaveTheirOwnPage() {
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE))
        onMain {
            val screen = fragment(activity)
            val ordered = (0 until screen.preferenceScreen.preferenceCount).map {
                screen.preferenceScreen.getPreference(it)
            }
            assertEquals("settings_theme", ordered[0].key)
            assertEquals("settings_theme_system", ordered[1].key)
            assertEquals(context.getString(R.string.settings_app_icon), ordered[2].title)
            assertEquals("settings_app_icon", ordered[3].key)
            assertTrue(ordered[4] is dev.oneuiproject.oneui.preference.InsetPreferenceCategory)
            assertEquals(listOf("settings_app_font", "settings_app_logo", "settings_haptics_level"),
                ordered.subList(5, 8).map { it.key })
            assertTrue(ordered[8] is dev.oneuiproject.oneui.preference.InsetPreferenceCategory)
            assertEquals("settings_outline_effects", ordered[9].key)
            assertNull(screen.findPreference<Preference>("settings_widget_style"))
            assertNull(screen.findPreference<Preference>("settings_widget_opacity"))
            val showsFontTip = BuildVars.DISTRIBUTION.isGithub() && TwidgetFonts.hasSystemOneUiSans
            assertEquals(showsFontTip, ordered[5].widgetLayoutResource == R.layout.preference_font_tip)
            assertNull(screen.findPreference<Preference>("settings_app_font_tip"))
        }
        val widgets = launch(SettingsCategoryActivity.intent(context, SettingsPage.WIDGETS))
        onMain {
            val screen = fragment(widgets)
            for (kind in com.tjg.twidget.widget.WidgetKind.entries) {
                assertNotNull(screen.findPreference<LayoutPreference>("widget_card_${kind.name.lowercase()}"))
            }
        }
    }

    @Test fun expressiveActionsReplacePlatformFeedbackButKeepSingleSelectionTicks() {
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE))
        onMain {
            val view = object : android.view.View(activity) {
                var calls = 0
                override fun performHapticFeedback(feedbackConstant: Int): Boolean {
                    calls++
                    return true
                }
            }
            for (level in HapticFeedbackLevel.entries) {
                TwidgetHaptics.setFeedbackLevel(context, level)
                view.calls = 0
                TwidgetHaptics.confirm(view)
                TwidgetHaptics.refresh(view)
                TwidgetHaptics.reject(view)
                assertEquals(when (level) {
                    HapticFeedbackLevel.OFF, HapticFeedbackLevel.EXPRESSIVE -> 0
                    HapticFeedbackLevel.MINIMAL -> 1
                    HapticFeedbackLevel.SYSTEM -> 3
                }, view.calls)
                view.calls = 0
                TwidgetHaptics.segmentTick(view)
                assertEquals(if (level.value >= HapticFeedbackLevel.SYSTEM.value) 1 else 0, view.calls)
            }
        }
    }

    @Test fun hapticsSliderUsesSavedLevelAndUpdatesEachStep() {
        TwidgetHaptics.setFeedbackLevel(context, HapticFeedbackLevel.OFF)
        ActivityScenario.launch<SettingsCategoryActivity>(
            SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE)
        ).use { scenario ->
            fun withSlider(check: (SeekBarPreference) -> Unit) {
                scenario.onActivity { fragment(it).scrollToPreference("settings_haptics_level") }
                instrumentation.waitForIdleSync()
                scenario.onActivity { check(fragment(it).findPreference<SeekBarPreference>("settings_haptics_level")!!) }
            }
            withSlider { preference ->
                val slider = requireNotNull(preference.seekBar)
                val icon = slider.rootView.findViewById<android.widget.ImageView>(R.id.haptics_intensity_icon)
                assertTrue(icon.isShown)
                assertNotNull(icon.drawable)
                val iconPosition = IntArray(2).also(icon::getLocationInWindow)
                val sliderPosition = IntArray(2).also(slider::getLocationInWindow)
                assertEquals(iconPosition[1] + icon.height / 2, sliderPosition[1] + slider.height / 2)
                if (slider.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) {
                    assertTrue(sliderPosition[0] + slider.width <= iconPosition[0])
                } else {
                    assertTrue(iconPosition[0] + icon.width <= sliderPosition[0])
                }
                assertTrue(slider.height >= (48 * slider.resources.displayMetrics.density).toInt())
                assertNull(preference.summary)
                assertFalse(preference.showSeekBarValue)
                assertFalse(slider.isHapticFeedbackEnabled)
                assertEquals(context.getString(R.string.settings_haptics_off), ViewCompat.getStateDescription(slider))
                assertEquals(0, slider.progress)
                assertEquals(3, slider.max)
            }
            val steps = listOf(
                HapticFeedbackLevel.MINIMAL to R.string.settings_haptics_minimal,
                HapticFeedbackLevel.SYSTEM to R.string.settings_haptics_system,
                HapticFeedbackLevel.SYSTEM to R.string.settings_haptics_system, // replay the current stop
                HapticFeedbackLevel.EXPRESSIVE to R.string.settings_haptics_expressive,
            )
            steps.forEach { (level, label) ->
                withSlider { preference ->
                    val slider = requireNotNull(preference.seekBar)
                    val position = if (slider.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL)
                        slider.max - level.ordinal else level.ordinal
                    val x = slider.paddingLeft + (slider.width - slider.paddingLeft - slider.paddingRight) *
                        position.toFloat() / slider.max
                    val now = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(now, now, action, x, slider.height / 2f, 0)
                        try { assertTrue(slider.dispatchTouchEvent(event)) } finally { event.recycle() }
                    }
                    assertEquals(level, TwidgetHaptics.feedbackLevel(context))
                    assertEquals(level.ordinal, preference.value)
                    assertFalse("Only the selected preview should play", slider.isHapticFeedbackEnabled)
                    assertEquals(context.getString(label), ViewCompat.getStateDescription(slider))
                }
                // Give each sample time to finish before the next tap, even on a slow virtual motor.
                SystemClock.sleep(if (level == HapticFeedbackLevel.EXPRESSIVE) 550 else 350)
            }
            scenario.recreate()
            withSlider { preference ->
                val slider = requireNotNull(preference.seekBar)
                assertEquals(3, slider.progress)
                assertNull(preference.summary)
                assertEquals(context.getString(R.string.settings_haptics_expressive),
                    ViewCompat.getStateDescription(slider))
                val key = if (slider.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL)
                    KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                for (level in listOf(HapticFeedbackLevel.SYSTEM, HapticFeedbackLevel.MINIMAL, HapticFeedbackLevel.OFF)) {
                    assertTrue(slider.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
                    assertEquals(level, TwidgetHaptics.feedbackLevel(context))
                }
                assertFalse(slider.isHapticFeedbackEnabled)
            }
        }
    }

    @Test fun googleTypographyMatchesReferenceAndRestoresOtherFonts() {
        AppAppearance.setFont(context, AppAppearance.Font.GOOGLE_SANS_FLEX)
        TwidgetStore.saveWidgetSettings(context, 0, TwidgetStore.widgetSettings(context).copy(style = WidgetStyle.ONE_UI))
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE))
        onMain {
            fun labels(view: android.view.View): List<android.widget.TextView> = when (view) {
                is android.widget.TextView -> listOf(view)
                is android.view.ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
                else -> emptyList()
            }
            TwidgetFonts.applyTo(activity.window.decorView)
            val visible = labels(activity.window.decorView)
            val title = visible.first { it.text == context.getString(R.string.settings_app_font) }
            val section = activity.findViewById<android.widget.TextView>(com.google.android.material.R.id.collapsing_appbar_extended_title)
            assertEquals(500, title.typeface.weight)
            assertEquals(700, section.typeface.weight)
            val first = title.typeface
            repeat(3) { TwidgetFonts.applyTo(activity.window.decorView) }
            assertSame(first, title.typeface)
            val label = android.widget.TextView(activity).apply {
                id = android.R.id.title
                textSize = 17f
                typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 400, false)
            }
            val originalSize = label.textSize
            TwidgetFonts.applyTo(label)
            assertEquals(500, label.typeface.weight)
            assertEquals(originalSize, label.textSize, .1f)
            AppAppearance.setFont(context, AppAppearance.Font.SYSTEM)
            TwidgetFonts.applyTo(label)
            assertEquals(400, label.typeface.weight)
            assertEquals(originalSize, label.textSize, .1f)
            AppAppearance.setFont(context, AppAppearance.Font.GOOGLE_SANS_FLEX)
        }
        instrumentation.waitForIdleSync()
        instrumentation.uiAutomation.takeScreenshot().let { bitmap ->
            java.io.File(context.cacheDir, "appearance-google.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    @Test fun oneUiFlexKeepsEllipsizedNoticePreviewsAtNaturalWidth() {
        AppAppearance.setFont(context, AppAppearance.Font.ONE_UI_SANS_FLEX)
        onMain {
            val preview = android.widget.TextView(context).apply {
                text = "A dashboard you can make your own, and widgets that fit your device. ".repeat(5)
                textSize = 14f
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            val card = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(preview, -2, -2)
            }
            TwidgetFonts.applyTo(card)
            val natural = preview.typeface
            for (dp in listOf(320, 480, 320)) {
                val width = (dp * context.resources.displayMetrics.density).toInt()
                repeat(5) {
                    card.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY), 0)
                    card.layout(0, 0, width, card.measuredHeight)
                    assertTrue(preview.layout.getEllipsisCount(2) > 0)
                    TwidgetFonts.applyTo(card)
                    assertSame(natural, preview.typeface)
                }
            }
        }
    }

    @Test fun oneUiFlexUsesRegularRowsAndContrastingTitleWidths() {
        AppAppearance.setFont(context, AppAppearance.Font.ONE_UI_SANS_FLEX)
        ActivityScenario.launch<SettingsCategoryActivity>(
            SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE)
        ).use { scenario ->
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                TwidgetFonts.applyTo(activity.window.decorView)
                val label = activity.window.decorView.findViewById<android.widget.TextView>(android.R.id.title)
                assertEquals(400, label.paint.typeface.weight)
                assertFalse(label.paint.isFakeBoldText)
                val sample = "Appearance 123"
                val paint = android.graphics.Paint(label.paint)
                val width = paint.measureText(sample)
                paint.typeface = context.resources.getFont(R.font.one_ui_sans)
                paint.fontVariationSettings = "'wght' 400"
                assertEquals(paint.measureText(sample), width, 0.5f)
                val row = android.widget.TextView(activity).apply {
                    id = android.R.id.title
                    typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
                    this.paint.isFakeBoldText = true
                }
                TwidgetFonts.applyTo(row)
                assertEquals(400, row.typeface.weight)
                assertFalse(row.paint.isFakeBoldText)
                val category = android.widget.TextView(activity).apply { tag = "preferencecategory" }
                TwidgetFonts.applyTo(category)
                val title = activity.findViewById<android.widget.TextView>(com.google.android.material.R.id.collapsing_appbar_extended_title)
                fun measure(face: android.graphics.Typeface) = android.graphics.Paint(label.paint).apply {
                    typeface = face
                }.measureText(sample)
                val bold = measure(TwidgetFonts.forApp(activity, 700))
                val separator = dev.oneuiproject.oneui.widget.Separator(activity)
                TwidgetFonts.applyTo(separator)
                assertSame(category.typeface, separator.typeface)
                assertEquals(700, category.typeface.weight)
                val reference = android.graphics.Paint(label.paint).apply {
                    typeface = context.resources.getFont(R.font.one_ui_sans_flex)
                    fontVariationSettings = "'wght' 700, 'wdth' 96, 'opsz' 18"
                }
                assertEquals(reference.measureText(sample), measure(category.typeface), 0.5f)
                reference.fontVariationSettings = "'wght' 700, 'wdth' 110, 'opsz' 48"
                assertEquals(reference.measureText(sample), measure(title.typeface), 0.5f)
                val toolbar = androidx.appcompat.widget.Toolbar(activity).apply {
                    setTitle("@account")
                    setSubtitle("@account")
                }
                repeat(2) { TwidgetFonts.applyTo(toolbar) }
                assertSame(title.typeface, requireNotNull(toolbar.titleTextView).typeface)
                assertSame(TwidgetFonts.forApp(activity, 700), requireNotNull(toolbar.subtitleTextView).typeface)
                assertTrue(measure(title.typeface) > bold)
                val action = androidx.appcompat.widget.AppCompatButton(activity).apply {
                    text = "Save"
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                TwidgetFonts.applyTo(action)
                assertSame(TwidgetFonts.forApp(activity, 700), action.typeface)
            }
        }
    }

    @Test fun changingAppFontPreservesSystemScaledTextSizes() {
        onMain {
            for (scale in listOf(.85f, 1f, 1.5f, 2f)) {
                val configuration = android.content.res.Configuration(context.resources.configuration).apply {
                    fontScale = scale
                }
                val scaled = context.createConfigurationContext(configuration)
                for (size in listOf(11f, 14f, 17f, 32f)) {
                    for (id in listOf(android.R.id.title, android.R.id.summary, dev.oneuiproject.oneui.design.R.id.switch_card_title, android.view.View.NO_ID)) {
                        val label = android.widget.TextView(scaled).apply {
                            this.id = id
                            textSize = size
                        }
                        val expectedSize = label.textSize
                        for (font in listOf(AppAppearance.Font.DEFAULT, AppAppearance.Font.ONE_UI_SANS_FLEX, AppAppearance.Font.GOOGLE_SANS_FLEX,
                            AppAppearance.Font.SYSTEM, AppAppearance.Font.GOOGLE_SANS_FLEX)) {
                            AppAppearance.setFont(context, font)
                            repeat(3) { TwidgetFonts.applyTo(label) }
                            assertEquals("$font must preserve $size sp at system scale $scale", expectedSize, label.textSize, .01f)
                        }
                    }
                }
            }
        }
    }

    @Test fun googleAppWeightsMatchVariableOutlinesWithoutSyntheticBold() {
        checkFlexOutlines(AppAppearance.Font.GOOGLE_SANS_FLEX)
    }

    @Test fun oneUiFlexUsesUnroundedOutlinesEvenAtBoldWeights() {
        checkFlexOutlines(AppAppearance.Font.ONE_UI_SANS_FLEX)
    }

    private fun checkFlexOutlines(font: AppAppearance.Font) {
        AppAppearance.setFont(context, font)
        val oneUi = font == AppAppearance.Font.ONE_UI_SANS_FLEX
        onMain {
            for (weight in listOf(400, 500, 700)) {
                val reference = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = if (oneUi) context.resources.getFont(R.font.one_ui_sans_flex) else TwidgetFonts.googleSansFlex(context)
                    textSize = 48f
                    fontVariationSettings = if (oneUi) "'wght' $weight, 'wdth' 100, 'ROND' 0, 'ital' 0"
                        else "'wght' $weight, 'wdth' 100, 'ROND' ${if (weight == 700) 100 else 0}, 'slnt' 0"
                }
                val actual = android.graphics.Paint(reference).apply { typeface = TwidgetFonts.forApp(context, weight) }
                fun render(paint: android.graphics.Paint) = android.graphics.Bitmap.createBitmap(600, 90, android.graphics.Bitmap.Config.ARGB_8888).apply {
                    android.graphics.Canvas(this).drawText("Appearance 123", 10f, 65f, paint)
                }
                val expected = render(reference)
                val result = render(actual)
                assertTrue("Weight $weight outlines must match the original variable axes", expected.sameAs(result))
                expected.recycle()
                result.recycle()
            }
        }
    }

    @Test fun forceBadgesIsReversibleAndIndependentOfUpdateEligibility() {
        TwidgetStore.setDebugMenuUnlocked(context, true)
        preferences.edit().remove(TwidgetStore.KEY_FORCE_BADGES).putBoolean("one_ui_sans_flex_new", false).commit()
        val update = TwidgetStore.updateAvailable(context)
        val activity = launch(Intent(context, SettingsDebugActivity::class.java))
        onMain {
            val toggle = fragment(activity).findPreference<androidx.preference.SwitchPreferenceCompat>(
                TwidgetStore.KEY_FORCE_BADGES)!!
            assertFalse(toggle.isChecked)
            toggle.performClick()
            assertTrue(TwidgetStore.forceShowBadges(context))
            assertTrue(AppAppearance.showFontBadge(context))
            assertTrue(BriefSettingsStore.showSettingsBadge(context))
            assertEquals(update, TwidgetStore.updateAvailable(context))
            AppAppearance.markFontSeen(context)
            assertTrue(AppAppearance.showFontBadge(context))
            toggle.performClick()
            assertFalse(AppAppearance.showFontBadge(context))
            preferences.edit().putBoolean("one_ui_sans_flex_new", true).apply()
            toggle.performClick()
            AppAppearance.markFontSeen(context)
            TwidgetStore.setDebugMenuUnlocked(context, false)
            assertFalse(TwidgetStore.forceShowBadges(context))
            assertTrue(AppAppearance.showFontBadge(context))
            assertFalse(preferences.contains(TwidgetStore.KEY_FORCE_BADGES))
        }
    }

    @android.annotation.SuppressLint("RestrictedApi")
    @Test fun samFontsHintAlignsWithLogoInBothDirections() {
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE))
        onMain {
            val screen = fragment(activity)
            val font = screen.findPreference<ListPreference>("settings_app_font")!!
            // Exercise the Samsung-only widget on stock Android too.
            font.widgetLayoutResource = R.layout.preference_font_tip
            val adapter = screen.listView.adapter as androidx.preference.PreferenceGroupAdapter
            val position = adapter.getPreferenceAdapterPosition(font)
            val holder = adapter.onCreateViewHolder(screen.listView, adapter.getItemViewType(position))
            font.onBindViewHolder(holder)
            val button = holder.itemView.findViewById<android.view.View>(R.id.settings_font_tip_button)
            val logo = screen.findPreference<LayoutPreference>("settings_app_logo")!!.getView() as dev.oneuiproject.oneui.widget.CardItemView
            val density = activity.resources.displayMetrics.density
            fun center(row: android.view.View, icon: android.view.View, direction: Int): Int {
                row.layoutDirection = direction
                row.measure(android.view.View.MeasureSpec.makeMeasureSpec((360 * density).toInt(), android.view.View.MeasureSpec.EXACTLY), 0)
                row.layout(0, 0, row.measuredWidth, row.measuredHeight)
                val rect = android.graphics.Rect()
                icon.getDrawingRect(rect)
                (row as android.view.ViewGroup).offsetDescendantRectToMyCoords(icon, rect)
                return rect.centerX()
            }
            for (direction in listOf(android.view.View.LAYOUT_DIRECTION_LTR, android.view.View.LAYOUT_DIRECTION_RTL)) {
                val target = center(logo, logo.getEndImageView(), direction)
                val actual = center(holder.itemView, button, direction)
                assertEquals("hint center in direction $direction", target.toDouble(), actual.toDouble(), density * 1.5)
                assertTrue(button.width >= 48 * density - 1 && button.height >= 48 * density - 1)
                assertTrue(button.hasOnClickListeners())
            }
        }
    }

    @Test fun flexRolloutPreservesImplicitAndExplicitFontsAndDismissal() {
        assertEquals(AppAppearance.Font.ONE_UI_SANS_FLEX, AppAppearance.initialFont(null, false))
        preferences.edit().remove("one_ui_sans_flex_new").remove("app_font_family").commit()
        onMain { AppAppearance.apply(context) }
        assertEquals(AppAppearance.Font.DEFAULT, AppAppearance.font(context))
        assertTrue(AppAppearance.showFontBadge(context))
        for (font in AppAppearance.Font.entries) {
            AppAppearance.setFont(context, font)
            preferences.edit().remove("one_ui_sans_flex_new").commit()
            onMain { AppAppearance.apply(context) }
            assertEquals(font, AppAppearance.font(context))
            assertTrue(AppAppearance.showFontBadge(context))
            AppAppearance.markFontSeen(context)
            onMain { AppAppearance.apply(context) }
            assertFalse(AppAppearance.showFontBadge(context))
        }
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 29)
    @Test fun fontPickerShowsFlexDotOnceWithoutRequiringAChange() {
        preferences.edit().putBoolean("one_ui_sans_flex_new", true).commit()
        AppAppearance.setFont(context, AppAppearance.Font.SYSTEM)
        val activity = launch(SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE))
        val screen = fragment(activity)
        onMain { screen.scrollToPreference("settings_app_font") }
        instrumentation.waitForIdleSync()
        fun badge() = screen.listView.findViewHolderForAdapterPosition(5)!!.itemView
            .findViewById<android.view.View>(androidx.preference.R.id.badge_frame)
        onMain {
            assertTrue(badge().isShown)
            screen.findPreference<ListPreference>("settings_app_font")!!.performClick()
        }
        instrumentation.waitForIdleSync()
        onMain {
            val list = android.view.inspector.WindowInspector.getGlobalWindowViews()
                .firstNotNullOf { it.findViewById<android.widget.ListView>(android.R.id.list) ?:
                    it.findViewById<android.view.View>(R.id.dropdown_label)?.parent?.parent as? android.widget.ListView }
            assertEquals(4, list.childCount)
            for (index in 0 until list.childCount) {
                val label = list.getChildAt(index).findViewById<android.widget.TextView>(R.id.dropdown_label)
                assertEquals(label.text.toString() == context.getString(R.string.widget_font_one_ui_flex),
                    label.compoundDrawablesRelative[2] != null)
            }
            list.performItemClick(list.getChildAt(3), 3, 3L)
        }
        instrumentation.waitForIdleSync()
        onMain { assertFalse(badge().isShown) }
        assertFalse(AppAppearance.showFontBadge(context))
        assertEquals(AppAppearance.Font.SYSTEM, AppAppearance.font(context))
    }

    @Test fun appFontSelectionPersistsAndKeepsWidgetFontsIndependent() {
        val widgets = TwidgetStore.widgetSettings(context)
        AppAppearance.setFont(context, AppAppearance.Font.DEFAULT)
        ActivityScenario.launch<SettingsCategoryActivity>(
            SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE)
        ).use { scenario ->
            listOf(AppAppearance.Font.ONE_UI_SANS_FLEX, AppAppearance.Font.GOOGLE_SANS_FLEX, AppAppearance.Font.SYSTEM,
                AppAppearance.Font.DEFAULT).forEach { font ->
                scenario.onActivity { activity ->
                    val preference = fragment(activity).findPreference<ListPreference>("settings_app_font")!!
                    assertEquals(listOf(context.getString(R.string.widget_font_one_ui),
                        context.getString(R.string.widget_font_one_ui_flex),
                        context.getString(R.string.widget_font_google), context.getString(R.string.widget_font_system)),
                        preference.entries.map { it.toString() })
                    assertTrue(preference.callChangeListener(font.value))
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(font, AppAppearance.font(activity))
                    assertEquals(font.value, fragment(activity).findPreference<ListPreference>("settings_app_font")!!.value)
                    assertEquals(widgets, TwidgetStore.widgetSettings(activity))
                    val title = activity.findViewById<android.widget.TextView>(
                        com.google.android.material.R.id.collapsing_appbar_extended_title)
                    assertEquals(TwidgetFonts.screenTitle(activity), title.typeface)
                }
                scenario.recreate()
                scenario.onActivity { assertEquals(font, AppAppearance.font(it)) }
            }
        }
    }

    @Test fun appFontsPreserveWeightsAndStyleInViewsAndDialogWindows() {
        ActivityScenario.launch<SettingsCategoryActivity>(
            SettingsCategoryActivity.intent(context, SettingsPage.APPEARANCE)
        ).use { scenario ->
            AppAppearance.Font.entries.forEach { font ->
                AppAppearance.setFont(context, font)
                scenario.recreate()
                lateinit var dialog: androidx.appcompat.app.AlertDialog
                scenario.onActivity { activity ->
                    val column = android.widget.LinearLayout(activity)
                    listOf(200, 400, 600, 700).forEach { weight ->
                        val label = android.widget.TextView(activity).apply {
                            text = "Weight $weight"
                            typeface = if (android.os.Build.VERSION.SDK_INT >= 28)
                                android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, weight, true)
                            else android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT,
                                if (weight >= 600) android.graphics.Typeface.BOLD_ITALIC else android.graphics.Typeface.ITALIC)
                        }
                        column.addView(label)
                        TwidgetFonts.applyTo(label)
                        if (android.os.Build.VERSION.SDK_INT >= 28) assertEquals(weight, label.typeface.weight)
                        assertTrue(label.typeface.isItalic)
                        val first = label.typeface
                        TwidgetFonts.applyTo(label)
                        assertEquals(first, label.typeface)
                    }
                    dialog = androidx.appcompat.app.AlertDialog.Builder(activity)
                        .setTitle("Font preview")
                        .setMessage("Dialog body")
                        .setView(column)
                        .setPositiveButton(android.R.string.ok, null).show()
                }
                instrumentation.waitForIdleSync()
                scenario.onActivity { activity ->
                    val body = dialog.findViewById<android.widget.TextView>(android.R.id.message)!!
                    val weight = if (android.os.Build.VERSION.SDK_INT >= 28) body.typeface.weight else 400
                    assertEquals(TwidgetFonts.forApp(activity, weight), body.typeface)
                    dialog.dismiss()
                }
            }
        }
    }



    @Test fun settingsCopyHasGermanResources() {
        val configuration = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.GERMAN) }
        val german = context.createConfigurationContext(configuration)
        assertEquals("Daten und Quellen", german.getString(R.string.settings_data_sources))
        assertEquals("Hauptaccount", german.getString(R.string.settings_main_account))
        assertEquals("Widget-Standardeinstellungen", german.getString(R.string.settings_widget_defaults))
    }

    @Test fun existingSubpagesRenderAndRetainTheirControls() {
        listOf(
            BriefSettingsActivity::class.java to "brief",
            BriefContentSettingsActivity::class.java to "brief-content",
            SettingsDebugActivity::class.java to "debug",
        ).forEach { (type, name) ->
            val activity = launch(Intent(context, type))
            onMain { assertTrue(fragment(activity).preferenceScreen.preferenceCount > 0) }
            capture(name)
        }
    }

    @Test fun languageOpensSystemPageAndLegacyDialogUsesSingleChoiceRows() {
        val activity = launch(Intent(context, SettingsActivity::class.java))
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            val filter = android.content.IntentFilter(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS).apply { addDataScheme("package") }
            val monitor = instrumentation.addMonitor(filter, null, true)
            try {
                onMain { SettingsLanguage.open(activity) }
                assertEquals(1, monitor.hits)
            } finally {
                instrumentation.removeMonitor(monitor)
            }
        }
        onMain {
            val dialog = SettingsLanguage.showLegacyDialog(activity)
            assertEquals(android.widget.ListView.CHOICE_MODE_SINGLE, dialog.listView.choiceMode)
            val choices = listOf(R.string.language_system, R.string.language_catalan, R.string.language_german,
                R.string.language_english, R.string.language_spanish, R.string.language_french, R.string.language_dutch,
                R.string.language_vietnamese)
            assertEquals(choices.map { activity.getString(it) },
                (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() })
            dialog.dismiss()
        }
    }

    private fun capture(name: String) {
        val directory = java.io.File(context.getExternalFilesDir(null), "settings-review").apply { mkdirs() }
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            java.io.File(directory, "$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    private fun launch(intent: Intent): AppCompatActivity {
        val activity = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as AppCompatActivity
        activities.add(activity)
        instrumentation.waitForIdleSync()
        val name = intent.getStringExtra(SettingsCategoryActivity.EXTRA_PAGE)
            ?: intent.getStringExtra(SettingsAdvancedActivity.EXTRA_SOURCE)
            ?: activity.javaClass.simpleName
        capture(name)
        return activity
    }

    private fun fragment(activity: AppCompatActivity) = activity.supportFragmentManager
        .findFragmentById(R.id.preference_fragment_container) as PreferenceFragmentCompat

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}
