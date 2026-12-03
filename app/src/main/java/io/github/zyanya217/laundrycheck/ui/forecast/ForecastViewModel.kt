package io.github.zyanya217.laundrycheck.ui.forecast

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.zyanya217.laundrycheck.data.forecast.ForecastException
import io.github.zyanya217.laundrycheck.data.forecast.ForecastRepository
import io.github.zyanya217.laundrycheck.data.settings.SettingsRepository
import io.github.zyanya217.laundrycheck.logic.ForecastContent
import io.github.zyanya217.laundrycheck.logic.buildForecastContent
import io.github.zyanya217.laundrycheck.logic.taipeiClock
import io.github.zyanya217.laundrycheck.logic.taipeiNowIdx
import io.github.zyanya217.laundrycheck.model.Forecast
import io.github.zyanya217.laundrycheck.model.UserSettings
import io.github.zyanya217.laundrycheck.widget.ForecastCache
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FetchStatus { LOADING, READY, ERROR }

data class ForecastUiState(
    /** The saved settings, with the previewed hours applied on top. */
    val settings: UserSettings = UserSettings(),
    /** The hours on screen differ from the saved defaults. */
    val previewing: Boolean = false,
    val status: FetchStatus = FetchStatus.LOADING,
    /** Short code of the last failure, shown under the error message. */
    val errorCode: String = "",
    /** Null until a forecast for the current district has arrived. */
    val content: ForecastContent? = null,
    /** `HH:mm` Taipei time the server fetched the forecast, or empty. */
    val updatedClock: String = "",
    /** The last fetch failed, so [content] (if any) comes from the cache. */
    val offline: Boolean = false,
)

@HiltViewModel
class ForecastViewModel @Inject constructor(
    private val forecasts: ForecastRepository,
    private val settingsRepository: SettingsRepository,
    private val cache: ForecastCache,
    private val clock: Clock,
) : ViewModel() {

    private data class Fetch(
        val status: FetchStatus = FetchStatus.LOADING,
        val forecast: Forecast? = null,
        val location: Pair<String, String>? = null,
        val errorCode: String = "",
        val loadedAtMs: Long = 0,
    )

    /** Hours picked on the main screen. Held here only, so the widget and reminder never see them. */
    private data class Preview(val startHour: Int? = null, val collectHour: Int? = null)

    private val preview = MutableStateFlow(Preview())
    private val fetch = MutableStateFlow(Fetch())
    private val reloads = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Re-evaluates "now" every minute, but only while something is collecting [uiState]. */
    private val ticker: Flow<Instant> = flow {
        while (true) {
            emit(clock.instant())
            delay(TICK_MS)
        }
    }

    val uiState: StateFlow<ForecastUiState> =
        combine(settingsRepository.settings, fetch, ticker, preview) { saved, f, now, p ->
            val settings = saved.copy(
                startHour = p.startHour ?: saved.startHour,
                collectHour = p.collectHour ?: saved.collectHour,
            )
            val nowIdx = taipeiNowIdx(now)
            ForecastUiState(
                settings = settings,
                previewing = settings != saved,
                status = f.status,
                errorCode = f.errorCode,
                content = f.forecast?.let {
                    buildForecastContent(it.rows, it.weekRows, nowIdx, settings.startHour, settings.collectHour)
                },
                updatedClock = f.forecast?.let { taipeiClock(it.fetchedAt) }.orEmpty(),
                offline = f.status == FetchStatus.ERROR && f.forecast != null,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ForecastUiState())

    init {
        // Changing a default in the settings sheet ends the preview.
        viewModelScope.launch {
            settingsRepository.settings
                .map { it.startHour to it.collectHour }
                .distinctUntilChanged()
                .drop(1)
                .collect { resetPreview() }
        }
        viewModelScope.launch {
            // A new district or a reload request cancels the load in flight and starts another.
            settingsRepository.settings
                .map { it.county to it.district }
                .distinctUntilChanged()
                .combine(reloads.onStart { emit(Unit) }) { location, _ -> location }
                .collectLatest { (county, district) -> load(county, district) }
        }
    }

    private suspend fun load(county: String, district: String) {
        val here = county to district
        // Keep the old forecast on screen while reloading the same district; for a different one (or at
        // startup) fall back to the cached forecast, which is shown until the fresh one arrives.
        val cached = if (fetch.value.location == here && fetch.value.forecast != null) {
            null
        } else {
            withContext(Dispatchers.IO) { cache.load(county, district) }
        }
        fetch.update { f ->
            f.copy(
                status = FetchStatus.LOADING,
                errorCode = "",
                forecast = f.forecast.takeIf { f.location == here } ?: cached,
                location = here,
            )
        }
        try {
            val forecast = forecasts.forecast(county, district)
            withContext(Dispatchers.IO) { cache.save(county, district, forecast) }
            fetch.value = Fetch(FetchStatus.READY, forecast, here, "", clock.millis())
        } catch (e: ForecastException) {
            fetch.update { it.copy(status = FetchStatus.ERROR, errorCode = e.code) }
        }
    }

    fun reload() {
        reloads.tryEmit(Unit)
    }

    /** Called when the app comes to the foreground: reload a forecast older than 15 minutes. */
    fun refreshIfStale() {
        val f = fetch.value
        if (f.status == FetchStatus.READY && clock.millis() - f.loadedAtMs > STALE_MS) reload()
    }

    fun previewStartHour(hour: Int) {
        preview.update { it.copy(startHour = hour) }
    }

    fun previewCollectHour(hour: Int) {
        preview.update { it.copy(collectHour = hour) }
    }

    fun resetPreview() {
        preview.value = Preview()
    }

    private companion object {
        const val TICK_MS = 60_000L
        const val STALE_MS = 15 * 60 * 1000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
