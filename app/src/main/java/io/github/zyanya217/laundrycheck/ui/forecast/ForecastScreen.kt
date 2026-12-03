package io.github.zyanya217.laundrycheck.ui.forecast

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zyanya217.laundrycheck.R
import io.github.zyanya217.laundrycheck.logic.ForecastContent
import io.github.zyanya217.laundrycheck.logic.hh
import io.github.zyanya217.laundrycheck.logic.wallHour
import io.github.zyanya217.laundrycheck.ui.components.ChevronDownIcon
import io.github.zyanya217.laundrycheck.ui.components.SlidersIcon
import io.github.zyanya217.laundrycheck.ui.components.monthDay
import io.github.zyanya217.laundrycheck.ui.components.relativeDayRes
import io.github.zyanya217.laundrycheck.ui.components.weekdayShort
import io.github.zyanya217.laundrycheck.ui.theme.LaundryFonts
import io.github.zyanya217.laundrycheck.ui.theme.laundry
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForecastScreen(
    state: ForecastUiState,
    onOpenSettings: () -> Unit,
    onOpenLocation: () -> Unit,
    onReload: () -> Unit,
    onStartHour: (Int) -> Unit,
    onCollectHour: (Int) -> Unit,
    onResetPreview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val loading = state.status == FetchStatus.LOADING
    val shown = state.content

    // Pull down to reload. The spinner shows only over a forecast that is already on screen.
    PullToRefreshBox(
        isRefreshing = loading && shown != null,
        onRefresh = onReload,
        modifier = modifier.fillMaxSize(),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Header("${state.settings.county} ${state.settings.district}", onOpenLocation, onOpenSettings)

                when {
                    state.status == FetchStatus.ERROR && shown == null -> ErrorCard(state.errorCode, onReload)
                    loading && shown == null -> SkeletonCard()
                    shown == null -> NoDataCard()
                    else -> Column(
                        modifier = Modifier.alpha(if (loading) 0.55f else 1f),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        ForecastBody(state, shown, onStartHour, onCollectHour, onResetPreview)
                    }
                }

                Footer(loading = loading, updated = state.updatedClock, offline = state.offline)
            }
        }
    }
}

@Composable
private fun ForecastBody(
    state: ForecastUiState,
    content: ForecastContent,
    onStartHour: (Int) -> Unit,
    onCollectHour: (Int) -> Unit,
    onResetPreview: () -> Unit,
) {
    val window = content.window
    val analysis = content.analysis
    val locale = LocalConfiguration.current.locales[0]

    // "Today 11/20 Fri": the start day of the window being judged.
    val relative = relativeDayRes(window.dayOffset)?.let { stringResource(it) }.orEmpty()
    val dateLabel = "$relative ${monthDay(window.startDay)} ${weekdayShort(window.startDay, locale)}".trim()
    val startNote = if (window.startMoved) stringResource(R.string.from_note, hh(wallHour(window.startIdx))) else null
    if (analysis == null) {
        NoDataCard()
        // The time pills are gone with the card, so the way back has to stay.
        if (state.previewing) PreviewNotice(onResetPreview)
    } else {
        VerdictCard(
            analysis = analysis,
            dateLabel = dateLabel,
            collectDay = window.collectDay,
            startHour = state.settings.startHour,
            collectHour = state.settings.collectHour,
            startNote = startNote,
            estimated = window.rows.size < window.expectedHours,
            onStartHour = onStartHour,
            onCollectHour = onCollectHour,
            previewing = state.previewing,
            onResetPreview = onResetPreview,
        )
    }
    if (content.hasWeek) {
        HorizontalDivider()
        BestDays(picks = content.picks, best = content.bestDay)
    }
    if (analysis != null) {
        HorizontalDivider()
        val chartLabel = stringResource(
            R.string.chart_aria,
            hh(wallHour(window.startIdx)),
            hh(wallHour(window.endIdx)),
            window.rows.maxOf { it.pop }.roundToInt(),
        )
        HourlyChart(window = window, label = chartLabel)
    }
}

@Composable
private fun Header(place: String, onOpenLocation: () -> Unit, onOpenSettings: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        val placeDescription = stringResource(R.string.aria_loc)
        Surface(
            onClick = onOpenLocation,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = placeDescription },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp).height(44.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(place, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                ChevronDownIcon(color = MaterialTheme.colorScheme.onSurface)
            }
        }
        val description = stringResource(R.string.aria_set)
        IconButton(onClick = onOpenSettings, modifier = Modifier.semantics { contentDescription = description }) {
            SlidersIcon(color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun ErrorCard(code: String, onReload: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.laundry.badBg)
            .padding(20.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.load_err), color = MaterialTheme.laundry.bad, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.err_hint), fontSize = 15.sp)
        Text(code, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = LaundryFonts.Mono, fontSize = 12.sp)
        Button(onClick = onReload) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun SkeletonCard() {
    val pulse by rememberInfiniteTransition(label = "skeleton").animateFloat(
        initialValue = 1f,
        targetValue = 0.5f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 900), RepeatMode.Reverse),
        label = "skeleton-alpha",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(190.dp)
            .alpha(pulse)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
}

@Composable
private fun NoDataCard() {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.laundry.midBg)
            .padding(20.dp),
    ) {
        Text(stringResource(R.string.no_data), color = MaterialTheme.laundry.mid, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Footer(loading: Boolean, updated: String, offline: Boolean) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.src_cwa), color = muted, fontSize = 12.sp)
        val status = when {
            loading -> stringResource(R.string.loading)
            offline && updated.isNotEmpty() -> stringResource(R.string.upd_offline, updated)
            updated.isNotEmpty() -> stringResource(R.string.upd, updated)
            else -> ""
        }
        Text(status, color = muted, fontSize = 12.sp)
    }
}
