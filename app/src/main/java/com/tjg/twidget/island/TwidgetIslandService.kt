package com.tjg.twidget.island

import android.content.*
import android.os.SystemClock
import android.os.Build
import android.view.SurfaceControlViewHost
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import com.sameerasw.island.sdk.*
import com.tjg.twidget.R
import com.tjg.twidget.analytics.ActivityClient
import com.tjg.twidget.brief.BriefStore
import com.tjg.twidget.data.TwidgetStore
import kotlinx.coroutines.*
import java.time.ZonedDateTime

class TwidgetIslandService : IslandProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var surfaces: IslandSurfaces? = null
    private var update: Job? = null
    private var check: Job? = null
    private var observing = false
    private var last: IslandPayload? = null
    private var previous: IslandState? = null
    private var lastPeek = -10_000L
    private val stores by lazy {
        listOf(SETTINGS, TwidgetStore.PREFS, "twidget_daily_streak", "twidget_brief_settings",
            "twidget_briefs", "island_host_grants").map { getSharedPreferences(it, MODE_PRIVATE) }
    }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && key in IslandSchema.ALLOWED_HOSTS) releaseRevokedHost(key)
        schedule()
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            schedule(immediate = true)
        }
    }
    private val icons by lazy {
        mapOf("person" to getDrawable(R.drawable.ic_settings_accounts)!!.toBitmap(64, 64),
            "fire" to getDrawable(R.drawable.ic_streak_fire)!!.toBitmap(64, 64))
    }

    override fun onHostGrantRequested(hostPackage: String) = options().getBoolean(hostPackage, true)

    override fun onHostAttached(host: IslandHostHandle, info: HostInfo) {
        scope.launch {
            if (this@TwidgetIslandService.host == null) return@launch
            if (!observing) {
                stores.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
                ContextCompat.registerReceiver(this@TwidgetIslandService, receiver, IntentFilter().apply {
                    addAction(BriefStore.ACTION_PRESENTATION_UPDATED)
                    addAction(Intent.ACTION_DATE_CHANGED)
                    addAction(Intent.ACTION_TIME_CHANGED)
                    addAction(Intent.ACTION_TIMEZONE_CHANGED)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_USER_PRESENT)
                }, ContextCompat.RECEIVER_NOT_EXPORTED)
                observing = true
            }
            last = null
            schedule(immediate = true)
        }
    }

    override fun onHostInfoChanged(info: HostInfo) {
        scope.launch { if (Build.VERSION.SDK_INT >= 30) surfaces?.render(previous, last, info) }
    }

    override fun onRequestSurface(itemKey: String, request: SurfaceRequest,
        deliver: (SurfaceControlViewHost.SurfacePackage?) -> Unit) {
        val pkg = authorizedHost() ?: return deliver(null)
        scope.launch {
            if (Build.VERSION.SDK_INT < 30 || !observing || !IslandSurfaceKey.isCard(itemKey) ||
                IslandSurfaceKey.cardShape(itemKey) !in setOf(IslandCardShape.WIDE, IslandCardShape.SQUARE) ||
                last?.briefCards?.any { it.key == IslandSurfaceKey.cardKey(itemKey) } != true ||
                !HostGrantStore(this@TwidgetIslandService).isAuthorized(pkg)) {
                deliver(null)
                return@launch
            }
            val cards = surfaces ?: IslandSurfaces(this@TwidgetIslandService).also { surfaces = it }
            val result = runCatching {
                cards.attach(pkg, itemKey, request, senderFor(pkg))?.also {
                    cards.render(previous, last, hostInfo, pkg to itemKey)
                }
            }.getOrNull()
            if (result == null) cards.release(pkg, itemKey)
            try {
                deliver(result)
            } catch (_: android.os.RemoteException) {
                cards.release(pkg, itemKey)
            } finally {
                result?.release()
            }
        }
    }

    override fun onResizeSurface(itemKey: String, widthPx: Int, heightPx: Int) {
        val pkg = authorizedHost() ?: return
        scope.launch {
            if (Build.VERSION.SDK_INT >= 30) {
                surfaces?.resize(pkg, itemKey, widthPx, heightPx)
                surfaces?.render(previous, last, hostInfo, pkg to itemKey)
            }
        }
    }

    override fun onReleaseSurface(itemKey: String) {
        val pkg = authorizedHost() ?: return
        scope.launch { if (Build.VERSION.SDK_INT >= 30) surfaces?.release(pkg, itemKey) }
    }

    override fun onHostDetached() {
        scope.launch { if (this@TwidgetIslandService.host == null) stopObserving() }
    }

    override fun onDestroy() {
        stopObserving()
        scope.cancel()
        super.onDestroy()
    }

    private fun stopObserving() {
        if (!observing) return
        observing = false
        if (Build.VERSION.SDK_INT >= 30) surfaces?.clear()
        update?.cancel()
        check?.cancel()
        previous = null
        last = null
        stores.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
        unregisterReceiver(receiver)
    }

    private fun schedule(immediate: Boolean = false) {
        if (!observing) return
        update?.cancel()
        update = scope.launch {
            if (!immediate) delay(200)
            val now = ZonedDateTime.now()
            val owner = selection()
            val state = owner?.let { withContext(Dispatchers.IO) { islandState(it, now, checkReminder = true) } }
            if (selection() != owner) return@launch
            val handle = this@TwidgetIslandService.host ?: return@launch
            val mapped = state?.let { islandMapper().map(owner, it, now) } ?: IslandPayload()
            val payload = if (Build.VERSION.SDK_INT >= 30) mapped.copy(
                briefCards = mapped.briefCards.map { it.copy(drawsContent = true) }) else mapped
            if (Build.VERSION.SDK_INT >= 30 && (payload != last || state != previous)) {
                surfaces?.render(state, payload, hostInfo)
            }
            if (payload != last) {
                val used = payload.briefCards.map { it.iconId }
                val assets = icons.filterKeys { it in used }.toMutableMap()
                state?.brief?.let { brief ->
                    if (brief.iconId in used) assets[brief.iconId] = brief.icon(this@TwidgetIslandService, state.owner.name, 64)
                }
                handle.publish(payload, assets)
                last = payload
            }
            if (state != null) alert(handle, state, payload, now)
            previous = state

            // Only a bound host can peek. One local wake-up serves every attached host.
            val day = now.toLocalDate()
            val midnight = day.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
            val due = day.atStartOfDay().plusMinutes(minute().toLong()).atZone(now.zone).toInstant().toEpochMilli()
            val time = now.toInstant().toEpochMilli()
            val next = listOf(midnight, due, due + IslandMapper.FRESH,
                (state?.syncedAt ?: 0) + IslandMapper.DAY,
                (state?.checkedAt ?: 0) + IslandMapper.FRESH).filter { it > time }.min()
            delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            schedule(immediate = true)
        }
    }

    private fun alert(handle: IslandHostHandle, state: IslandState, payload: IslandPayload, now: ZonedDateTime) {
        val owner = state.owner
        val day = now.toLocalDate().toString()
        val record = getSharedPreferences("island_alerts", MODE_PRIVATE)
        val id = "${owner.name.lowercase()}_${owner.generation}"
        val elapsed = SystemClock.elapsedRealtime()
        if (state.reminder && state.days > 0 && !state.posted && record.getString(id, null) != day) {
            if (payload.items.any { it.key == "streak" } && elapsed - lastPeek >= 10_000) {
                record.edit().putString(id, day).apply()
                handle.peek("streak", 5000)
                lastPeek = elapsed
            } else if (record.getString("check_$id", null) != day && ActivityClient.isStale(this, owner.name)) {
                record.edit().putString("check_$id", day).apply()
                check = scope.launch(Dispatchers.IO) {
                    if (selection() == owner && enabled("remind") && enabled("streak") && islandOnline()) {
                        runCatching { ActivityClient.refresh(this@TwidgetIslandService, owner.name) }
                    }
                }
            }
            return
        }
        val prior = previous?.takeIf { it.owner == owner } ?: return
        val target = TwidgetStore.milestoneSettings(this, owner.name).target ?: return
        if (prior.followers != null && prior.followers < target && (state.followers ?: return) >= target &&
            state.syncedAt > prior.syncedAt && payload.items.any { it.key == "followers" } &&
            elapsed - lastPeek >= 10_000 && record.getLong("goal_$id", -1) != target) {
            record.edit().putLong("goal_$id", target).apply()
            handle.peek("followers", 5000)
            lastPeek = elapsed
        }
    }

}
