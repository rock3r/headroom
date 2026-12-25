package dev.sebastiano.headroom.ui.overview

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphClip
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.reveal
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomMotion
import dev.sebastiano.headroom.designsystem.PaceChip
import dev.sebastiano.headroom.designsystem.ProviderAvatar
import dev.sebastiano.headroom.designsystem.QuotaBar
import dev.sebastiano.headroom.designsystem.WorkingShimmer
import dev.sebastiano.headroom.designsystem.animationsEnabled
import dev.sebastiano.headroom.designsystem.stale
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.ui.ResetFormatter
import dev.sebastiano.headroom.ui.SharedElements
import dev.sebastiano.headroom.ui.asFraction
import dev.sebastiano.headroom.ui.components.CursorConnect
import dev.sebastiano.headroom.ui.components.CursorPromptRow
import dev.sebastiano.headroom.ui.components.SignInExpiredRow
import dev.sebastiano.headroom.ui.components.errorText
import dev.sebastiano.headroom.ui.components.quotaLabel
import dev.sebastiano.headroom.ui.components.windowKindLabel
import dev.sebastiano.headroom.ui.formatBalance
import dev.sebastiano.headroom.ui.home.AccountSummary
import dev.sebastiano.headroom.ui.home.WindowSummary
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * One account on the overview: the big number, the primary window's bar with its pace tick, any
 * monthly bar beside it, the session bar, and the pace chip. The primary bar is wavy only when the
 * account needs attention. The number and the bars show how much is used or how much is left, as
 * [display] says.
 */
@Composable
fun AccountCard(
    account: AccountSummary,
    now: Instant,
    formatter: ResetFormatter,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    sharedElements: SharedElements? = null,
    display: QuotaDisplay = QuotaDisplay.Used,
    /** True while the account's usage is being refreshed after a reset: its bars shimmer. */
    refreshing: Boolean = false,
    /** What the card last showed, so values that changed while it was off screen animate in. */
    seen: SeenValues? = null,
    onSignIn: () -> Unit = {},
    /** The Cursor sign-in of this Grok account, when the app can offer one. */
    cursor: CursorConnect? = null,
) {
    val container =
        sharedElements?.run {
            Modifier.sharedContainer(
                transitionScope.rememberSharedContentState(SharedElements.cardKey(account.id)),
            )
        } ?: Modifier
    Surface(
        onClick = onClick,
        modifier = modifier.then(container).testTag(accountCardTag(account.id)),
        shape = RoundedCornerShape(24.dp),
        color =
            if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CardTop(account, sharedElements, display, seen)
            // On the highlighted card the default track colour would vanish into the container.
            val track =
                if (selected) MaterialTheme.colorScheme.surfaceContainerLowest
                else MaterialTheme.colorScheme.secondaryContainer
            // Stale numbers are faded; the call to action below them is not.
            Column(
                modifier = Modifier.stale(account.signInExpired),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // A stale account's bars neither shimmer nor refill: its numbers are old.
                CardMeters(
                    account,
                    now,
                    formatter,
                    track,
                    display,
                    refreshing = refreshing && !account.signInExpired,
                    seen = seen,
                )
            }
            if (account.signInExpired) {
                SignInExpiredRow(
                    accountId = account.id,
                    dataFrom = account.dataFrom,
                    now = now,
                    onSignIn = onSignIn,
                    provider = account.provider,
                    authReason = account.authReason,
                )
            } else {
                account.error?.let {
                    Text(
                        text = errorText(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (cursor != null && !account.signInExpired) {
                CursorPromptRow(account, cursor)
            }
        }
    }
}

/** The balance or the bars, the session bar and the pace chip. */
@Composable
private fun CardMeters(
    account: AccountSummary,
    now: Instant,
    formatter: ResetFormatter,
    track: Color,
    display: QuotaDisplay,
    refreshing: Boolean,
    seen: SeenValues?,
) {
    val primary = account.primary
    val balance = account.balance
    val primaryTrailing = primary?.let {
        resetLabel(it, now, account.signInExpired) { at -> formatter.short(at, now) }
    }
    val monthlyTrailing =
        account.monthly?.let {
            resetLabel(it, now, account.signInExpired) { at -> formatter.short(at, now) }
        }
    val sessionTrailing =
        account.session?.let {
            resetLabel(it, now, account.signInExpired) { at -> formatter.countdown(now, at) }
        }
    val allowanceTrailings =
        account.allowances.map {
            resetLabel(it, now, account.signInExpired) { at -> formatter.short(at, now) }
        }
    val trailingLabels =
        (if (account.allowances.isNotEmpty()) allowanceTrailings
            else listOf(primaryTrailing, monthlyTrailing))
            .plus(sessionTrailing)
            .filterNotNull()
            .distinct()
    if (primary == null && balance != null) {
        Text(
            text =
                stringResource(
                    R.string.account_balance,
                    formatBalance(balance, LocalLocale.current.platformLocale),
                ),
            style = MaterialTheme.typography.titleMedium,
        )
    } else if (account.allowances.isNotEmpty()) {
        AllowanceRows(account, allowanceTrailings, trailingLabels, track, display, seen)
    } else if (primary == null) {
        Text(
            text = stringResource(R.string.account_no_data),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        MeterRow(
            label = windowKindLabel(primary.kind),
            window = primary,
            wavy = account.needsAttention,
            trailing = primaryTrailing,
            trailingLabels = trailingLabels,
            trackColor = track,
            display = display,
            draining = account.justReset && !account.signInExpired,
            refreshing = refreshing,
            seen = seen,
            seenKey = "${account.id}/${primary.id}",
        )
        account.monthly?.let { monthly ->
            MeterRow(
                label = windowKindLabel(monthly.kind),
                window = monthly,
                wavy = false,
                trailing = monthlyTrailing,
                trailingLabels = trailingLabels,
                trackColor = track,
                display = display,
                refreshing = refreshing,
                seen = seen,
                seenKey = "${account.id}/${monthly.id}",
            )
        }
    }
    account.session?.let { session ->
        MeterRow(
            label = windowKindLabel(session.kind),
            window = session,
            wavy = false,
            showPace = false,
            trailing = sessionTrailing,
            trailingLabels = trailingLabels,
            trackColor = track,
            display = display,
            refreshing = refreshing,
            seen = seen,
            seenKey = "${account.id}/${session.id}",
        )
    }
    account.pace?.let { PaceChip(it) }
}

fun accountCardTag(accountId: String): String = "account-card-$accountId"

/**
 * When [window] resets, as [format] says. A stale window whose reset time has passed says it has
 * reset instead, because its numbers are from before that reset.
 */
@Composable
private fun resetLabel(
    window: WindowSummary,
    now: Instant,
    stale: Boolean,
    format: (Instant) -> String,
): String? {
    val resetsAt = window.resetsAt ?: return null
    return if (stale && resetsAt <= now) stringResource(R.string.stale_window_reset)
    else format(resetsAt)
}

/** One row per allowance, named after it. Only the primary one can be wavy or drain. */
@Composable
private fun AllowanceRows(
    account: AccountSummary,
    trailings: List<String?>,
    trailingLabels: List<String>,
    trackColor: Color,
    display: QuotaDisplay,
    seen: SeenValues?,
) {
    account.allowances.forEachIndexed { index, window ->
        val isPrimary = window.id == account.primary?.id
        MeterRow(
            label = window.label,
            window = window,
            wavy = isPrimary && account.needsAttention,
            trailing = trailings[index],
            trailingLabels = trailingLabels,
            trackColor = trackColor,
            display = display,
            draining = isPrimary && account.justReset,
            labelWidth = ALLOWANCE_LABEL_WIDTH,
            seen = seen,
            seenKey = "${account.id}/${window.id}",
        )
    }
}

private val KIND_LABEL_WIDTH = 58.dp

// Allowance names such as "JetBrains Team" are longer than "Weekly".
private val ALLOWANCE_LABEL_WIDTH = 96.dp
private val METER_ROW_SPACING = 10.dp
private val MIN_BAR_WIDTH = 40.dp
private val MIN_TRAILING_WIDTH = 64.dp
private val MAX_TRAILING_WIDTH = 112.dp

@Composable
private fun CardTop(
    account: AccountSummary,
    sharedElements: SharedElements?,
    display: QuotaDisplay,
    seen: SeenValues?,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val avatar =
            sharedElements?.run {
                Modifier.sharedAvatar(
                    transitionScope.rememberSharedContentState(
                        SharedElements.avatarKey(account.id),
                    ),
                )
            } ?: Modifier
        ProviderAvatar(provider = account.provider, modifier = avatar)
        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                text = account.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            account.plan
                ?.takeIf { it != account.name }
                ?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
        }
        account.primary?.let { primary ->
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.stale(account.signInExpired),
            ) {
                AnimatedPercent(
                    percent = display.percent(primary.usedPercent),
                    draining = account.justReset,
                    display = display,
                    seen = seen,
                    seenKey = "${account.id}/${primary.id}/percent",
                    modifier =
                        sharedElements?.run {
                            Modifier.sharedValue(
                                transitionScope.rememberSharedContentState(
                                    SharedElements.valueKey(account.id),
                                ),
                            )
                        } ?: Modifier,
                )
                Text(
                    text = quotaLabel(primary.kind, display),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Flip once per quota update, starting at the value last seen on this card. Feeding Reveal the
 * bar's intermediate frames would restart the flip before the digits could turn over.
 */
@Composable
fun AnimatedPercent(
    percent: Double,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.headlineMedium,
    draining: Boolean = false,
    display: QuotaDisplay = QuotaDisplay.Used,
    seen: SeenValues? = null,
    seenKey: String = "percent",
    autoSize: MorphAutoSize? = null,
) {
    val target = percent.roundToInt()
    val animate = animationsEnabled()
    val from = remember(seenKey, target) { seen?.get(seenKey)?.roundToInt() ?: target }
    // Seed a returning card once. Live updates go straight to Torph on the first frame.
    var initial by remember(seenKey) { mutableStateOf(from.takeIf { animate && it != target }) }
    SideEffect {
        initial = null
        seen?.put(seenKey, percent.toFloat())
    }
    val reset = draining && if (display == QuotaDisplay.Used) target < from else target > from
    key(seenKey) {
        TextMorph(
            text = stringResource(R.string.percent, initial ?: target),
            style = style,
            autoSize = autoSize,
            maxLines = 1,
            modifier = modifier,
            color = LocalContentColor.current,
            plugins = PercentPlugins,
            ease = PercentEase,
            clip = MorphClip.lineBox(),
            duration = if (reset) 900.milliseconds else 400.milliseconds,
            disabled = !animate,
        )
    }
}

private val PercentPlugins = listOf(reveal())
// Leave room for the outgoing percent sign before the right-aligned readout shrinks.
private val PercentEase = MorphEase.Curve(FastOutSlowInEasing)

@Composable
private fun MeterRow(
    label: String,
    window: WindowSummary,
    wavy: Boolean,
    trailing: String?,
    trailingLabels: List<String>,
    trackColor: Color,
    display: QuotaDisplay,
    showPace: Boolean = true,
    draining: Boolean = false,
    labelWidth: Dp = KIND_LABEL_WIDTH,
    refreshing: Boolean = false,
    seen: SeenValues? = null,
    seenKey: String = window.id,
) {
    val progress = display.percent(window.usedPercent).asFraction()
    val shown = animatedValue(progress, draining, display, seen, seenKey)
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Reserve MIN_BAR_WIDTH before sizing the trailing column so long labels never crush bars.
        val maxTrailing =
            (maxWidth - labelWidth - MIN_BAR_WIDTH - METER_ROW_SPACING * 2)
                .coerceAtLeast(0.dp)
                .coerceAtMost(MAX_TRAILING_WIDTH)
        val minTrailing = MIN_TRAILING_WIDTH.coerceAtMost(maxTrailing)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(METER_ROW_SPACING),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(labelWidth),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            WorkingShimmer(
                working = refreshing,
                workingDescription = stringResource(R.string.redeem_bar_working),
                modifier = Modifier.weight(1f),
            ) {
                QuotaBar(
                    progress = shown,
                    wavy = wavy,
                    trackColor = trackColor,
                    // The value is already animated here, from what the card last showed.
                    animationSpec = snap(),
                    paceFraction =
                        if (showPace)
                            window.expectedPercent?.let { display.percent(it).asFraction() }
                        else null,
                )
            }
            // Every row reserves the width of the longest reset label in its card so bars align.
            Box(
                modifier = Modifier.widthIn(min = minTrailing, max = maxTrailing),
                contentAlignment = Alignment.CenterEnd,
            ) {
                trailingLabels.forEach { sample ->
                    Text(
                        text = sample,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(0f).clearAndSetSemantics {},
                    )
                }
                Text(
                    text = trailing.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * [target], animated. It starts from what [seen] holds for [key], the value the user last saw
 * there, so a change that happened while the card was off screen (a reset redeemed from the detail,
 * a refresh) plays when the card comes back, instead of appearing at once.
 */
@Composable
private fun animatedValue(
    target: Float,
    draining: Boolean,
    display: QuotaDisplay,
    seen: SeenValues?,
    key: String,
): Float {
    val start = remember(key) { seen?.get(key) ?: target }
    val value = remember(key) { Animatable(start) }
    val spec = valueSpec(target, draining, display, start)
    LaunchedEffect(target) { value.animateTo(target, spec) }
    SideEffect { seen?.put(key, target) }
    return value.value
}

/**
 * The spec for a value moving to [target] from [initial]: the reset drain when the account just
 * reset and the value moved the way a reset moves it (down in used mode, up in left mode), the
 * regular data spec otherwise. Only that move itself drains, once per reset.
 */
@Composable
private fun valueSpec(
    target: Float,
    draining: Boolean,
    display: QuotaDisplay,
    initial: Float = target,
): AnimationSpec<Float> {
    val previous = remember { mutableFloatStateOf(initial) }
    val reset =
        when (display) {
            QuotaDisplay.Used -> target < previous.floatValue
            QuotaDisplay.Left -> target > previous.floatValue
        }
    SideEffect { previous.floatValue = target }
    return if (draining && reset) HeadroomMotion.resetDrainSpec() else HeadroomMotion.dataSpec()
}

/**
 * The last value each account card showed, by account and window. It outlives the cards, so a card
 * that comes back on screen starts from what the user last saw. It needs no state: nothing redraws
 * when it changes.
 */
@Stable
class SeenValues {
    private val values = mutableMapOf<String, Float>()

    fun get(key: String): Float? = values[key]

    fun put(key: String, value: Float) {
        values[key] = value
    }
}
