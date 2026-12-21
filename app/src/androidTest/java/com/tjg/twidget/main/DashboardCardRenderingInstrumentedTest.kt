package com.tjg.twidget.main

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tjg.twidget.data.DailyStreakStore
import com.tjg.twidget.data.ProfileStats
import androidx.test.platform.app.InstrumentationRegistry
import com.tjg.twidget.R
import com.tjg.twidget.data.StreakSnapshot
import com.tjg.twidget.ui.AppAppearance
import com.tjg.twidget.ui.TwidgetFonts
import com.tjg.twidget.ui.TwidgetFonts.FlexStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DashboardCardRenderingInstrumentedTest {
    @Test fun expandedStreakDistinguishesPostedMissedAndUnknownDays() = withDashboardTestLayout { context ->
        val account = "streakfixture" + System.nanoTime()
        val today = java.time.LocalDate.now()
        fun day(offset: Int) = today.minusDays(offset.toLong()).atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        val store = context.getSharedPreferences("twidget_daily_streak", android.content.Context.MODE_PRIVATE)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.delegate.localNightMode = androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                scenario.onActivity { activity ->
                    assertEquals(Configuration.UI_MODE_NIGHT_YES, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                    for (full in listOf(false, true)) {
                        val days = if (full) (0..55).toList() else listOf(0, 1, 3, 4)
                        DailyStreakStore.mergeOriginalActivity(activity, account, days.map(::day).toSet(),
                            day(if (full) 55 else 5), System.currentTimeMillis(), true)
                        val card = StreakCardFactory.create(activity, DailyStreakStore.snapshot(activity, account))
                        DashboardStatContext.bind(activity, DashboardCardType.DAILY_STREAK, card,
                            ProfileStats("Test", account, 100, 0, 0, 0), emptyList(), true)
                        TwidgetFonts.applyTo(card)
                        for (width in listOf(320, 440)) {
                            render(card, activity.dp(width), activity.dp(156),
                                File(context.cacheDir, "streak-week-$full-$width.png"))
                            // The card's material shader runs only on a hardware canvas.
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                renderMaterial(card, File(context.cacheDir, "streak-material-$full-$width.png"))
                                val brief = StreakCardFactory.createBrief(activity, DailyStreakStore.snapshot(activity, account))
                                TwidgetFonts.applyTo(brief)
                                brief.measure(View.MeasureSpec.makeMeasureSpec(card.width, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                                brief.layout(0, 0, brief.measuredWidth, brief.measuredHeight)
                                renderMaterial(brief, File(context.cacheDir, "brief-streak-material-$full-$width.png"))
                            }
                            val week = card.findViewById<android.widget.LinearLayout>(R.id.dashboard_stat_context)
                                .getChildAt(0) as android.view.ViewGroup
                            assertEquals(7, week.childCount)
                            for (index in 0..6) {
                                val icon = (week.getChildAt(index) as android.view.ViewGroup).getChildAt(0) as ImageView
                                val expected = when {
                                    6 - index in days -> R.string.streak_day_active
                                    index == 0 -> R.string.streak_day_unknown
                                    else -> R.string.streak_day_inactive
                                }
                                assertTrue(icon.contentDescription.toString().endsWith(activity.getString(expected)))
                                assertTrue(icon.drawable != null && icon.width > icon.paddingLeft + icon.paddingRight)
                            }
                        }
                    }
                }
            }
        } finally {
            store.edit().apply { store.all.keys.filter { it.startsWith(account) }.forEach(::remove) }.commit()
        }
    }

    @Test fun oneUiFlexFitsClippedCopyAndRestoresThePreferredWidth() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Twidget)
        val original = AppAppearance.font(context)
        try {
            AppAppearance.setFont(context, AppAppearance.Font.ONE_UI_SANS_FLEX)
            instrumentation.runOnMainSync {
                fun px(dp: Int) = (dp * context.resources.displayMetrics.density).toInt()
                val card = LayoutInflater.from(context).inflate(R.layout.brief_dashboard_card, null)
                val title = card.findViewById<TextView>(R.id.brief_dashboard_title)
                val body = card.findViewById<TextView>(R.id.brief_dashboard_message)
                title.text = "Progress brings your goal closer"
                body.setText(R.string.brief_home_description_audience)
                card.findViewById<ImageView>(R.id.brief_dashboard_icon).setImageBitmap(
                    com.tjg.twidget.widget.BriefWidgetArtworkRenderer.stateIcon(context,
                        com.tjg.twidget.brief.BriefCardType.GROWTH, "", px(48), android.graphics.Color.WHITE))
                fun checkCard(width: Int) {
                    render(card, px(width), px(164), File(context.cacheDir, "flex-fit-$width-${title.text.length}.png"))
                    TwidgetFonts.applyTo(card)
                    for (view in listOf(title, body)) {
                        assertTrue("Full copy visible at $width dp", (0 until view.lineCount).all {
                            view.layout.getEllipsisCount(it) == 0
                        })
                        assertTrue(view.layout.height <= view.height)
                    }
                }
                checkCard(400)
                val normal = FlexStyle.HEADING.face(context)
                val measure = android.graphics.Paint(title.paint).apply { typeface = normal }
                assertTrue(measure.measureText(title.text.toString()) > title.width)
                assertEquals(1, title.lineCount)
                assertEquals(700, title.typeface.weight)
                val size = title.textSize
                checkCard(600)
                assertTypefaceMatches(title, normal)
                assertEquals(size, title.textSize, 0f)
                checkCard(400)
                title.text = "Your Brief"
                checkCard(400)
                assertTypefaceMatches(title, normal)

                val row = TextView(context).apply {
                    text = "Manage alternate sources"
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(px(8), 0, px(8), 0)
                    TwidgetFonts.setRole(this, TwidgetFonts.Role.LABEL)
                }
                val preferred = row.typeface
                val naturalWidth = row.paint.measureText(row.text.toString())
                fun layoutRow(width: Int) {
                    repeat(3) {
                        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(px(48), View.MeasureSpec.EXACTLY))
                        row.layout(0, 0, width, row.measuredHeight)
                        TwidgetFonts.applyTo(row)
                    }
                    assertEquals(0, row.layout.getEllipsisCount(0))
                }
                layoutRow((naturalWidth * .88f).toInt() + px(16))
                assertTrue(row.paint.measureText(row.text.toString()) < naturalWidth)
                layoutRow(naturalWidth.toInt() + px(24))
                assertTypefaceMatches(row, preferred)

                val parent = android.widget.FrameLayout(context).apply {
                    addView(row, android.widget.FrameLayout.LayoutParams(-2, -2))
                }
                fun layoutParent(width: Int) {
                    repeat(4) {
                        parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(px(48), View.MeasureSpec.EXACTLY))
                        parent.layout(0, 0, width, parent.measuredHeight)
                        TwidgetFonts.applyTo(parent)
                    }
                    assertEquals(0, row.layout.getEllipsisCount(0))
                }
                val narrow = (naturalWidth * .88f).toInt() + px(16)
                layoutParent(narrow)
                assertTrue(row.paint.measureText(row.text.toString()) < naturalWidth)
                layoutParent(naturalWidth.toInt() + px(24))
                assertTypefaceMatches(row, preferred)
                layoutParent(narrow)
                row.text = "Refresh"
                layoutParent(narrow)
                assertTypefaceMatches(row, preferred)
            }
        } finally {
            AppAppearance.setFont(context, original)
        }
    }

    @Test fun oneUiFlexSeparatesBriefHeadingsAndTheEditActionFromRegularCopy() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val original = AppAppearance.font(context)
        try {
            AppAppearance.setFont(context, AppAppearance.Font.ONE_UI_SANS_FLEX)
            androidx.test.core.app.ActivityScenario.launch(com.tjg.twidget.brief.BriefCoachTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val density = activity.resources.displayMetrics.density
                    fun px(dp: Int) = (dp * density).toInt()
                    fun preview(view: View, name: String, height: Int) {
                        repeat(2) {
                            TwidgetFonts.applyTo(view)
                            view.measure(View.MeasureSpec.makeMeasureSpec(px(320), View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(px(height), View.MeasureSpec.EXACTLY))
                            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                        }
                        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                        view.draw(Canvas(bitmap))
                        File(activity.cacheDir, "flex-$name.png").outputStream().use {
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                        }
                        bitmap.recycle()
                    }
                    val intro = activity.layoutInflater.inflate(R.layout.activity_brief_onboarding, null)
                    val title = intro.findViewById<com.tjg.twidget.brief.NowBriefSubtitleMotionView>(R.id.brief_onboarding_title)
                    TwidgetFonts.applyTo(intro)
                    title.text = activity.getString(R.string.brief_onboarding_title, "Alex")
                    title.prepareNowBriefOnboardingTitleMotion()
                    assertTypefaceMatches(title, FlexStyle.HEADLINE.face(activity))
                    title.finishMotion()
                    preview(intro, "intro", 600)
                    assertTypefaceMatches(title, FlexStyle.HEADLINE.face(activity))
                    assertTypefaceMatches(intro.findViewById(R.id.brief_onboarding_subtitle), TwidgetFonts.forApp(activity))
                    assertTypefaceMatches(intro.findViewById(R.id.brief_onboarding_continue), TwidgetFonts.forApp(activity, 700))
                    val brief = activity.layoutInflater.inflate(R.layout.brief_dashboard_card, null)
                    val heading = brief.findViewById<TextView>(R.id.brief_dashboard_title)
                    assertTypefaceMatches(heading, FlexStyle.HEADING.face(activity))
                    heading.text = "Your Brief"
                    brief.findViewById<TextView>(R.id.brief_dashboard_message).text = "You gained 18 followers this week."
                    preview(brief, "dashboard-brief", 160)
                    assertTypefaceMatches(heading, FlexStyle.HEADING.face(activity))
                    assertTypefaceMatches(brief.findViewById(R.id.brief_dashboard_message), TwidgetFonts.forApp(activity))
                    assertTypefaceMatches(brief.findViewById(R.id.brief_dashboard_status), TwidgetFonts.forApp(activity))
                    val stat = activity.layoutInflater.inflate(R.layout.metric_card_small_stat, null)
                    val label = stat.findViewById<TextView>(R.id.metric_label)
                    label.text = "Engagements per post"
                    stat.findViewById<TextView>(R.id.followers_value).text = "9"
                    stat.findViewById<TextView>(R.id.stat_detail).text = "Posts and replies"
                    render(stat, px(172), px(160), File(activity.cacheDir, "flex-long-stat.png"))
                    TwidgetFonts.applyTo(stat)
                    assertEquals(0, label.layout.getEllipsisCount(0))
                    label.text = "Avg views"
                    render(stat, px(172), px(160), File(activity.cacheDir, "flex-short-stat.png"))
                    assertTypefaceMatches(label, FlexStyle.HEADING.face(activity))
                    val toolbar = activity.layoutInflater.inflate(R.layout.main_dashboard_toolbar, null)
                    val actions = toolbar.findViewById<View>(R.id.dashboard_edit_actions)
                    actions.visibility = View.VISIBLE
                    preview(actions, "add-card", 140)
                    val fab = actions.findViewById<TextView>(R.id.dashboard_add_card)
                    assertTypefaceMatches(fab, FlexStyle.PRIMARY_ACTION.face(activity))
                    assertEquals(1, fab.lineCount)
                    assertEquals(0, fab.layout.getEllipsisCount(0))
                    assertTrue(fab.width <= px(288))
                }
            }
        } finally {
            AppAppearance.setFont(context, original)
        }
    }

    @Test fun tweetFadeRevealsNormalAndPressedCardSurfaces() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val density = context.resources.displayMetrics.density
            val width = (200 * density).toInt()
            val height = (68 * density).toInt()
            fun draw(surface: Int, faded: Boolean): Bitmap {
                val root = android.widget.FrameLayout(context).apply { setBackgroundColor(surface) }
                val body = if (faded) com.tjg.twidget.ui.DashboardFadingTextView(context) else TextView(context)
                body.apply {
                    text = List(20) { "Tweet body" }.joinToString("\n")
                    textSize = 13f
                    typeface = TwidgetFonts.forApp(context, 400)
                    setTextColor(android.graphics.Color.WHITE)
                    includeFontPadding = false
                    setPadding(0, 0, 0, 0)
                    androidx.core.widget.TextViewCompat.setLineHeight(this, (18 * density).toInt())
                }
                root.addView(body, android.widget.FrameLayout.LayoutParams(-1, -1))
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                root.layout(0, 0, width, height)
                return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            }
            for (surface in listOf(0xff17171a.toInt(), 0xff47474a.toInt())) {
                val plain = draw(surface, false)
                val faded = draw(surface, true)
                try {
                    assertTrue("The fade does not paint over the active card surface", faded.getPixel(width - 2, height - 2) == surface)
                    assertTrue("The visible cutoff is fully transparent", (0 until width).all { x -> faded.getPixel(x, height - 1) == surface })
                    val textStillFades = (height * 2 / 3 until height).any { y ->
                        (0 until width / 2).any { x ->
                            plain.getPixel(x, y) == android.graphics.Color.WHITE &&
                                android.graphics.Color.red(faded.getPixel(x, y)) < 245
                        }
                    }
                    assertTrue("Overflowing body text retains its fade", textStillFades)
                } finally { plain.recycle(); faded.recycle() }
            }
        }
    }

    @Test fun dashboardTypographyFollowsEachAppFontSetting() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (font in com.tjg.twidget.ui.AppAppearance.Font.entries) {
                val context = object : ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Twidget) {
                    override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                        val preferences = super.getSharedPreferences(name, mode)
                        return object : android.content.SharedPreferences by preferences {
                            override fun getString(key: String?, defValue: String?): String? =
                                if (key == "app_font_family") font.value else preferences.getString(key, defValue)
                        }
                    }
                }
                val density = context.resources.displayMetrics.density
                val root = LayoutInflater.from(context).inflate(R.layout.metric_card_small_stat, null, false)
                val heading = root.findViewById<TextView>(R.id.metric_label).apply { text = "Avg views" }
                val value = root.findViewById<com.tjg.twidget.ui.CardValueTextView>(R.id.followers_value).apply { text = "9.22k" }
                render(root, (189 * density).toInt(), (160 * density).toInt(), File(context.filesDir, "font-${font.value}.png"))
                TwidgetFonts.applyTo(root)
                val flex = font == AppAppearance.Font.ONE_UI_SANS_FLEX
                assertTypefaceMatches(heading, if (flex) FlexStyle.HEADING.face(context) else TwidgetFonts.forApp(context, 700))
                val actionHeading = TextView(context).apply { text = heading.text }
                TwidgetFonts.dashboardHeading(actionHeading)
                assertTypefaceMatches(heading, actionHeading.paint.typeface)
                assertTypefaceMatches(value, if (flex) FlexStyle.STAT.face(context, value.fittedWidth)
                    else TwidgetFonts.cardValueTypeface(context, value.fittedWidth))
                val brief = TextView(context)
                TwidgetFonts.setRole(brief, TwidgetFonts.Role.DASHBOARD_EDITORIAL)
                assertTypefaceMatches(brief, TwidgetFonts.forApp(context, 400))
            }
        }
    }

    @Test fun narrowCardsKeepReadableHeadingsAndDropSecondaryClutter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (fontScale in listOf(1f, 1.4f)) {
                val config = Configuration(instrumentation.targetContext.resources.configuration).apply { this.fontScale = fontScale }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Twidget)
                val density = context.resources.displayMetrics.density
                val root = LayoutInflater.from(context).inflate(R.layout.metric_card_small_stat, null, false)
                val label = root.findViewById<TextView>(R.id.metric_label).apply { text = "Engagement rate" }
                val number = root.findViewById<TextView>(R.id.followers_value).apply { text = "12.02%" }
                root.findViewById<TextView>(R.id.stat_detail).text = "6,406 more followers"
                TwidgetFonts.applyTo(root)
                for (widthDp in listOf(140, 189, 392, 140)) {
                    render(root, (widthDp * density).toInt(), (160 * density).toInt(),
                        File(context.filesDir, "density-$fontScale-$widthDp.png"))
                    val nativeLabel = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
                    assertTrue("Headings stay readable at every width and system font size", kotlin.math.abs(label.textSize - nativeLabel) < 1f)
                    TwidgetFonts.applyTo(root)
                    if (AppAppearance.font(context) == AppAppearance.Font.ONE_UI_SANS_FLEX) {
                        assertEquals(700, label.typeface.weight)
                        if (widthDp >= 189 || fontScale > 1f) assertTypefaceMatches(label, FlexStyle.HEADING.face(context))
                        if (fontScale == 1f) assertEquals(0, label.layout.getEllipsisCount(0))
                    } else assertTypefaceMatches(label, TwidgetFonts.forApp(context, 700))
                    assertTrue("Headings keep their complete line height", label.layout.height <= label.height + 1)
                    assertTrue("Primary values remain complete", number.paint.measureText(number.text.toString()) <=
                        number.width - number.compoundPaddingLeft - number.compoundPaddingRight + 1f)
                    val detail = root.findViewById<TextView>(R.id.stat_detail)
                    if (detail.visibility == View.VISIBLE) {
                        assertTrue("Secondary copy wraps within two complete lines", detail.lineCount <= 2)
                        assertTrue("Secondary lines retain their full height", detail.layout.height <= detail.height + 1)
                        assertTrue("Secondary copy stays inside the card inset", detail.bottom <= root.height - root.paddingBottom + 1)
                    }
                    assertTrue("Stats no longer carry a redundant platform mark", root.findViewById<View>(R.id.metric_platform_icon).visibility == View.GONE)
                }
                val identity = com.tjg.twidget.ui.DashboardFollowerIdentityLayout(context).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    addView(TextView(context).apply { text = "Ramin Nasibov"; textSize = 16f; typeface = TwidgetFonts.forApp(context, 700) },
                        android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * density).toInt() })
                    addView(TextView(context).apply { text = "@RaminNasibov"; textSize = 12f },
                        android.widget.LinearLayout.LayoutParams(0, -2, 1f))
                }
                for (widthDp in listOf(140, 340, 140)) {
                    render(identity, (widthDp * density).toInt(), (40 * density).toInt(),
                        File(context.filesDir, "identity-$fontScale-$widthDp.png"))
                    assertTrue("Handles disappear when they would be unreadable and return when space opens up",
                        identity.getChildAt(1).visibility == if (widthDp == 140) View.GONE else View.VISIBLE)
                }
            }
        }
    }

    @Test fun compactCardsFitBothThemesAndLongValues() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (night in listOf(false, true)) {
                val config = Configuration(instrumentation.targetContext.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                        if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                }
                val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Twidget)
                val density = context.resources.displayMetrics.density
                val width = (189 * density).toInt()
                val height = (160 * density).toInt()
                // Brief keeps the widget typography hierarchy and adaptive fitting.
                for (cardWidth in listOf(284, 340, 392)) {
                    val brief = LayoutInflater.from(context).inflate(R.layout.brief_dashboard_card, null, false)
                    val title = brief.findViewById<TextView>(R.id.brief_dashboard_title).apply {
                        text = "Your posts get 34.1k views."
                    }
                    val message = brief.findViewById<TextView>(R.id.brief_dashboard_message).apply {
                        text = "Your posting rhythm is active with 8052 followers."
                    }
                    val icon = brief.findViewById<ImageView>(R.id.brief_dashboard_icon).apply {
                        setImageBitmap(com.tjg.twidget.widget.BriefWidgetArtworkRenderer.stateIcon(
                            context, com.tjg.twidget.brief.BriefCardType.SLOWDOWN, "", (60 * density).toInt(),
                            context.getColor(R.color.brief_explore_title)))
                    }
                    TwidgetFonts.applyTo(brief)
                    val cardHeight = (184 * density).toInt()
                    render(brief, (cardWidth * density).toInt(), cardHeight, File(context.filesDir, "brief-$night-$cardWidth.png"))
                    assertTrue("Shared widget state artwork remains available", icon.drawable != null)
                    val copy = brief.findViewById<View>(R.id.brief_dashboard_copy)
                    assertTrue("Brief icon remains visible at every width", icon.visibility == View.VISIBLE)
                    assertTrue("Brief artwork sits above the editorial copy", icon.bottom <= copy.top)
                    assertTrue("Brief text stays inside the row", copy.bottom <= cardHeight - brief.paddingBottom + 1)
                    assertEquals("Brief title uses explicit 700 weight", 700, title.typeface.weight)
                    assertEquals("Brief body uses regular weight", 400, message.typeface.weight)
                    assertTrue("Brief avoids synthetic bold", !title.paint.isFakeBoldText)
                    for ((text, size) in listOf(title to if (cardWidth < 340) 22f else 24f, message to 16f)) {
                        val nativeSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                            size, context.resources.displayMetrics)
                        assertTrue("Brief typography remains at its native readable size", kotlin.math.abs(text.textSize - nativeSize) < 1f)
                        assertTrue("Brief lines retain their full height", text.layout.height <= text.height + 1)
                    }
                    title.text = "Getting attention"
                    message.text = "You're on a roll."
                    render(brief, (cardWidth * density).toInt(), cardHeight, File(context.filesDir, "brief-short-$night-$cardWidth.png"))
                    assertTrue("The icon reappears when the real copy leaves enough room", icon.visibility == View.VISIBLE)
                }
                for (value in listOf("5.7x", "18.8", "2.9", "1.02%", "12.02%", "123,456,789")) {
                    val root = LayoutInflater.from(context).inflate(R.layout.metric_card_small_stat, null, false)
                    root.findViewById<ImageView>(R.id.metric_platform_icon).apply {
                        setImageResource(R.drawable.ic_logo_twitter)
                        imageTintList = android.content.res.ColorStateList.valueOf(context.getColor(R.color.oneui_text_secondary))
                    }
                    root.findViewById<TextView>(R.id.metric_label).text = "Follower ratio"
                    root.findViewById<TextView>(R.id.stat_detail).text = "6,406 more followers"
                    TwidgetFonts.applyTo(root)
                    val number = root.findViewById<TextView>(R.id.followers_value)
                    number.text = value
                    (number as com.tjg.twidget.ui.CardValueTextView).configure(80f, 79)
                    TwidgetFonts.setRole(number, TwidgetFonts.Role.DASHBOARD_VALUE)
                    render(root, width, height, File(context.filesDir, "stat-$night-$value.png"))
                    assertTrue("Number fits card", number.paint.measureText(value) <= number.width - number.compoundPaddingLeft - number.compoundPaddingRight + 1f)
                    if (value in listOf("5.7x", "18.8", "2.9")) {
                        assertTrue("Ordinary stat values retain their original width: $value",
                            (number as com.tjg.twidget.ui.CardValueTextView).fittedWidth in 85..110)
                    }
                    if (value == "12.02%") {
                        val preferred = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                            56f, context.resources.displayMetrics)
                        val maxWidth = (number.width - number.compoundPaddingLeft - number.compoundPaddingRight) * .95f
                        val paint = android.graphics.Paint(number.paint).apply { textSize = preferred }
                        val metrics = paint.fontMetrics
                        val maxHeight = number.height - number.compoundPaddingTop - number.compoundPaddingBottom
                        val expected = preferred * minOf(1f, maxWidth / paint.measureText(value),
                            maxHeight / (metrics.descent - metrics.ascent))
                        assertTrue("Stat values use the largest size that fits", kotlin.math.abs(number.textSize - expected) < 2f)
                    }
                    if (value == "123,456,789") {
                        val compressedWidth = number.fittedWidth
                        number.text = "5.7x"
                        render(root, width, height, File(context.filesDir, "stat-restored-$night.png"))
                        assertTrue("Short values restore the preferred width", number.fittedWidth >= compressedWidth)
                    }
                    assertTrue("Detail stays inside card", root.findViewById<View>(R.id.stat_detail).bottom <= height)
                    assertTrue("Stat corners remain native across every rendered card",
                        kotlin.math.abs((root.background as android.graphics.drawable.GradientDrawable).cornerRadius - 28f * density) < 1f)
                    val label = root.findViewById<TextView>(R.id.metric_label)
                    val nativeLabel = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
                    assertTrue("Labels retain their readable native size", kotlin.math.abs(label.textSize - nativeLabel) < 1f)
                }
                for (span in 1..2) {
                    val counter = FollowerCountCard.create(context,
                        com.tjg.twidget.data.ProfileStats("That Josh Guy", "mock", 7671, 1265, 12, 500), 21, span)
                    render(counter, ((if (span == 1) 189 else 392) * density).toInt(), height,
                        File(context.filesDir, "count-$night-$span.png"))
                    val text = counter as com.tjg.twidget.ui.FollowerCountCardView
                    assertTrue("Both count sizes share the native card radius",
                        kotlin.math.abs((counter.background as android.graphics.drawable.GradientDrawable).cornerRadius - 28f * density) < 1f)
                    val fitted = requireNotNull(text.fittedLayout())
                    assertTrue("Both count sizes use complete lettered text", text.contentDescription.toString().contains("Seven"))
                    assertTrue("All words fit within the count card", fitted.height <= text.height - text.paddingTop - text.paddingBottom)
                    val spokenDelta = context.getString(R.string.followers_net_today, com.tjg.twidget.data.TwidgetStore.signedNumber(21L))
                    val words = fitted.lines.flatten().map { it.text }
                    assertEquals(com.tjg.twidget.data.TwidgetStore.signedNumber(21L), words.last())
                    assertEquals("No count words are ellipsized", words.dropLast(1).joinToString(" ") + ". " + spokenDelta,
                        text.contentDescription.toString())
                }
                for (count in listOf(7671L, 8051L)) {
                    val countCard = FollowerCountCard.create(context,
                        com.tjg.twidget.data.ProfileStats("That Josh Guy", "mock", count, 1265, 12, 500), 21, 1)
                    render(countCard, width, height, File(context.filesDir, "compact-count-$count-$night.png"))
                    val compact = countCard as com.tjg.twidget.ui.FollowerCountCardView
                    val fitted = requireNotNull(compact.fittedLayout())
                    assertTrue("Count and supporting copy share the widget's fitting area",
                        fitted.height <= compact.height - compact.paddingTop - compact.paddingBottom)
                    val spokenDelta = context.getString(R.string.followers_net_today, com.tjg.twidget.data.TwidgetStore.signedNumber(21L))
                    val words = fitted.lines.flatten().map { it.text }
                    assertEquals(com.tjg.twidget.data.TwidgetStore.signedNumber(21L), words.last())
                    assertEquals("Every count word remains visible", words.dropLast(1).joinToString(" ") + ". " + spokenDelta,
                        compact.contentDescription.toString())
                }
                val states = listOf(
                    "steady" to StreakSnapshot(12, true, null, longestStreak = 120),
                    "record" to StreakSnapshot(120, true, null, longestStreak = 120),
                    "save" to StreakSnapshot(12, false, null),
                    "restart" to StreakSnapshot(0, false, null),
                )
                for ((state, snapshot) in states) {
                    val streak = StreakCardFactory.create(context, snapshot)
                    TwidgetFonts.applyTo(streak)
                    render(streak, width, height, File(context.filesDir, "streak-$state-$night.png"))
                    val number = streak.findViewById<TextView>(R.id.followers_value)
                    assertTrue("Streak count fits", number.paint.measureText(number.text.toString()) <= number.width - number.compoundPaddingLeft - number.compoundPaddingRight + 1f)
                    val title = streak.findViewById<TextView>(R.id.metric_label)
                    assertTrue("The complete state title fits", title.paint.measureText(title.text.toString()) <= title.width + 1f)
                    val nativeSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, context.resources.displayMetrics)
                    assertTrue("Streak labels do not shrink to fit a clipped line", kotlin.math.abs(title.textSize - nativeSize) < 1f)
                    assertTrue("Streak label has full line height", title.layout.height <= title.height - title.compoundPaddingTop - title.compoundPaddingBottom + 1)
                }
            }
        }
    }

    @Test fun briefCopyFitsNarrowWideAndLargeFontCardsWithoutClipping() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                for (fontScale in listOf(1f, 1.6f)) {
                    for (orientation in listOf(Configuration.ORIENTATION_PORTRAIT, Configuration.ORIENTATION_LANDSCAPE)) {
                        val config = Configuration(instrumentation.targetContext.resources.configuration).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                            this.fontScale = fontScale
                            this.orientation = orientation
                        }
                        val context = ContextThemeWrapper(instrumentation.targetContext.createConfigurationContext(config), R.style.Theme_Twidget)
                        val density = context.resources.displayMetrics.density
                        for (widthDp in listOf(284, 340, 600)) {
                            val root = LayoutInflater.from(context).inflate(R.layout.brief_dashboard_card, null, false)
                            val title = root.findViewById<TextView>(R.id.brief_dashboard_title).apply {
                                text = "Your growth and content review"
                            }
                            val message = root.findViewById<TextView>(R.id.brief_dashboard_message).apply {
                                text = "You gained 18 followers today and 88 followers this week."
                            }
                            val width = (widthDp * density).toInt()
                            val height = (DashboardCardType.MILESTONE.preferredHeightDp(context) * density).toInt()
                            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            root.layout(0, 0, width, height)
                            val copy = root.findViewById<View>(R.id.brief_dashboard_copy)
                            val group = root.findViewById<View>(R.id.brief_dashboard_content_group)
                            val case = "width=$widthDp scale=$fontScale orientation=$orientation"
                            assertTrue("Heading lines clipped: $case", title.layout.height <= title.height)
                            assertTrue("Description lines clipped: $case", message.layout.height <= message.height)
                            assertTrue("Copy overflows card: $case", group.bottom <= copy.height)
                            assertTrue("Description remains visible: $case", message.height > 0)
                            assertEquals(700, title.typeface.weight)
                            assertEquals(400, message.typeface.weight)
                            root.findViewById<View>(R.id.brief_dashboard_icon).visibility = View.GONE
                            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            assertEquals("Measuring generation state must not expose the icon", View.GONE,
                                root.findViewById<View>(R.id.brief_dashboard_icon).visibility)
                        }
                    }
                }
            }
        }
    }

    private fun assertTypefaceMatches(view: TextView, expected: android.graphics.Typeface) {
        val probe = "Followers Posts / day 9.22k"
        val reference = android.graphics.Paint(view.paint).apply { typeface = expected }
        assertTrue("Rendered font weight matches: actual=${view.paint.typeface.weight}, expected=${expected.weight}", view.paint.typeface.weight == expected.weight)
        assertTrue("Font width matches the selected style", kotlin.math.abs(view.paint.measureText(probe) - reference.measureText(probe)) < 0.5f)
    }

    @androidx.annotation.RequiresApi(33)
    private fun renderMaterial(card: View, file: File) {
        val w = card.width
        val h = card.height
        val node = android.graphics.RenderNode("streak").apply {
            setPosition(0, 0, w, h)
            card.draw(beginRecording())
            endRecording()
        }
        val usage = android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or
            android.hardware.HardwareBuffer.USAGE_GPU_COLOR_OUTPUT
        android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 2, usage).use { reader ->
            val renderer = android.graphics.HardwareRenderer()
            try {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(node)
                renderer.isOpaque = false
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                checkNotNull(reader.acquireNextImage()).use { image ->
                    checkNotNull(image.hardwareBuffer).use { buffer ->
                        val frame = checkNotNull(Bitmap.wrapHardwareBuffer(buffer, null))
                        val pixels = frame.copy(Bitmap.Config.ARGB_8888, false)
                        frame.recycle()
                        file.outputStream().use { pixels.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        pixels.recycle()
                    }
                }
            } finally {
                renderer.destroy()
            }
        }
    }

    private fun render(view: View, width: Int, height: Int, file: File) {
        repeat(2) {
            com.tjg.twidget.ui.DashboardCardDesign.apply(view, height)
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
