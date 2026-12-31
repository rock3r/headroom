package dev.sebastiano.headroom.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.SharedContentState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.designsystem.HeadroomMotion
import kotlin.math.hypot
import kotlin.math.max

/**
 * The circular reveal between the overview and Settings. Settings grows out of the settings button
 * in a circle; its title comes out of the button, and the button turns into Settings' close button.
 * Closing plays it backwards, and the predictive back gesture scrubs it.
 *
 * [origin] is the centre of the settings button in root coordinates, recorded while the overview
 * shows it.
 */
@Stable
class SettingsReveal(val transitionScope: SharedTransitionScope) {
    var origin: Offset by mutableStateOf(Offset.Unspecified)
}

/**
 * The reveal as one page sees it. [visibility] is that page's enter and exit. [revealing] is true
 * while the pages move between the overview and Settings; [animate] is false when motion is off or
 * reduced, and then nothing is shared or turned. [scrubbing] is true while the back gesture drives
 * the pages: the reveal then moves in step with the finger instead of on springs, which would run
 * far ahead of it.
 *
 * One page keeps the same object for as long as it shows. [revealing], [scrubbing] and [opening]
 * read the pages' state when asked, so only what reads them updates when they change. A new object
 * at the end of the reveal composed every row of Settings again in the reveal's last frame.
 */
@Stable
class PageReveal(
    val reveal: SettingsReveal,
    val visibility: AnimatedVisibilityScope,
    val animate: Boolean,
    private val isRevealing: () -> Boolean,
    private val isScrubbing: () -> Boolean,
    private val isOpening: () -> Boolean = { true },
) {
    val revealing: Boolean
        get() = isRevealing()

    val scrubbing: Boolean
        get() = isScrubbing()

    /** True while Settings opens, false while it closes. */
    val opening: Boolean
        get() = isOpening()

    /** The spec for the reveal's spatial parts: the radius, the shared bounds and the turn. */
    fun <T> spatialSpec(): FiniteAnimationSpec<T> =
        when {
            scrubbing -> HeadroomMotion.scrubSpec()
            opening -> HeadroomMotion.pageOpenSpec()
            else -> HeadroomMotion.pageCloseSpec()
        }

    /** The spec for the shared elements' fades. */
    fun <T> effectsSpec(): FiniteAnimationSpec<T> =
        when {
            scrubbing -> HeadroomMotion.scrubSpec()
            opening -> HeadroomMotion.pageOpenSpec()
            else -> HeadroomMotion.pageCloseSpec()
        }
}

/**
 * Settings' content arriving with the reveal: it fades in while moving down a little into place,
 * just behind the circle. Leaving, it only fades. Without the reveal (reduced motion, or another
 * page) nothing extra happens.
 *
 * The modifier stays the same when the reveal ends: only its layer reads [PageReveal.revealing].
 * Returning a different modifier then would compose every row that uses it again.
 */
@Composable
internal fun Modifier.revealContentEntrance(page: PageReveal?): Modifier {
    if (page == null || !page.animate) return this
    val offset = with(LocalDensity.current) { CONTENT_DROP.toPx() }
    // The content waits a moment, so the circle leads and the content follows it in. The specs
    // are picked as each animation starts, as the modifier outlives one opening and closing. Away
    // from the reveal the values snap, so they keep no page on screen for longer.
    val enterSpec = {
        if (!page.revealing) snap()
        else
            HeadroomMotion.pageOpenSpec<Float>(
                delayMillis = if (page.scrubbing) 0 else CONTENT_DELAY_MILLIS,
            )
    }
    val exitSpec = { if (!page.revealing) snap() else page.effectsSpec<Float>() }
    // One pair of values, made here once and shared by every row that uses this modifier. A lazy
    // list composes a row when it scrolls into view; with animateEnterExit, each row composed
    // during the reveal ran its own entrance, and stayed hidden until the reveal ended.
    val transition = page.visibility.transition
    val alpha =
        transition.animateFloat(
            transitionSpec = {
                if (targetState == EnterExitState.Visible) enterSpec() else exitSpec()
            },
            label = "content alpha",
        ) {
            if (it == EnterExitState.Visible) 1f else 0f
        }
    val drop =
        // Leaving, the drop snaps: even unmoving, it would keep the page until its spec ran out.
        transition.animateFloat(
            transitionSpec = { if (targetState == EnterExitState.Visible) enterSpec() else snap() },
            label = "content drop",
        ) {
            if (it == EnterExitState.PreEnter) -offset else 0f
        }
    val layer =
        remember(page, alpha, drop) {
            Modifier.graphicsLayer {
                if (page.revealing) {
                    this.alpha = alpha.value
                    translationY = drop.value
                }
            }
        }
    return then(layer)
}

private val CONTENT_DROP = 32.dp
private const val CONTENT_DELAY_MILLIS = 60

private const val BUTTON_KEY = "settings-button"
private const val TITLE_KEY = "settings-title"

/** The cog turns this far clockwise as it leaves; the close button arrives from the other side. */
private const val COG_TURN_DEGREES = 90f
private const val CLOSE_TURN_DEGREES = -90f

/**
 * The overview's settings button. It records where it is for [reveal], and becomes Settings' close
 * button. The badge says that something in Settings waits for the user.
 */
@Composable
internal fun SettingsButton(
    onClick: () -> Unit,
    reveal: PageReveal?,
    modifier: Modifier = Modifier,
    needsUser: Boolean = false,
) {
    val settings = reveal?.reveal
    RevealButton(
        icon = HeadroomIcons.SettingsFilled,
        label =
            stringResource(
                if (needsUser) R.string.action_settings_needed else R.string.action_settings,
            ),
        onClick = onClick,
        reveal = reveal,
        hiddenTurn = COG_TURN_DEGREES,
        titleOrigin = true,
        hasBadge = needsUser,
        modifier = modifier.onGloballyPositioned { settings?.origin = it.boundsInRoot().center },
    )
}

/** Settings' close button, in the place of the back arrow. It turns back into the cog. */
@Composable
internal fun CloseSettingsButton(
    onClick: () -> Unit,
    reveal: PageReveal?,
    modifier: Modifier = Modifier,
) {
    RevealButton(
        icon = HeadroomIcons.Close,
        label = stringResource(R.string.action_close_settings),
        onClick = onClick,
        reveal = reveal,
        hiddenTurn = CLOSE_TURN_DEGREES,
        titleOrigin = false,
        modifier = modifier,
    )
}

/** Settings' title, which grows out of the settings button. */
@Composable
internal fun SettingsTitle(text: String, reveal: PageReveal?, modifier: Modifier = Modifier) {
    val shared = rememberRevealElement(reveal, TITLE_KEY)
    Text(
        text = text,
        style = MaterialTheme.typography.headlineLarge,
        modifier = modifier.sharedReveal(shared).semantics { heading() },
    )
}

/**
 * An icon button whose icon is shared with the other side of the reveal and turns as it goes. With
 * [titleOrigin], Settings' title starts from the icon, at the icon's size.
 */
@Composable
private fun RevealButton(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    reveal: PageReveal?,
    hiddenTurn: Float,
    titleOrigin: Boolean,
    modifier: Modifier = Modifier,
    hasBadge: Boolean = false,
) {
    val turn = rememberTurn(reveal, hiddenTurn)
    val shared = rememberRevealElement(reveal, BUTTON_KEY)
    val title = rememberRevealElement(reveal.takeIf { titleOrigin }, TITLE_KEY)
    IconButton(onClick = onClick, modifier = modifier.semantics { contentDescription = label }) {
        Box {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.sharedReveal(shared).graphicsLayer { rotationZ = turn.value },
            )
            Spacer(Modifier.matchParentSize().sharedReveal(title))
            if (hasBadge) Badge(Modifier.align(Alignment.TopEnd))
        }
    }
}

/** How far the button is turned: none at rest, [hiddenTurn] when its page is hidden. */
@Composable
private fun rememberTurn(page: PageReveal?, hiddenTurn: Float): State<Float> {
    if (page == null || !page.animate) return remember { mutableFloatStateOf(0f) }
    val spec = page.spatialSpec<Float>()
    return page.visibility.transition.animateFloat(transitionSpec = { spec }, label = "turn") {
        state ->
        if (state == EnterExitState.Visible || !page.revealing) 0f else hiddenTurn
    }
}

/** One element shared with the other page under a key, with the specs it moves and fades on. */
@Stable
private class RevealElement(
    val page: PageReveal,
    val state: SharedContentState,
    val spatial: FiniteAnimationSpec<Rect>,
    val effects: FiniteAnimationSpec<Float>,
)

/** The element shared under [key], or null when nothing is shared. */
@Composable
private fun rememberRevealElement(page: PageReveal?, key: String): RevealElement? {
    if (page == null || !page.animate) return null
    val state = with(page.reveal.transitionScope) { rememberSharedContentState(key) }
    val spatial = page.spatialSpec<Rect>()
    val effects = page.effectsSpec<Float>()
    return remember(page, state, spatial, effects) { RevealElement(page, state, spatial, effects) }
}

/** Shares this element's bounds with the other page, on the spatial spring. */
private fun Modifier.sharedReveal(element: RevealElement?): Modifier {
    if (element == null) return this
    return with(element.page.reveal.transitionScope) {
        this@sharedReveal.sharedBounds(
            sharedContentState = element.state,
            animatedVisibilityScope = element.page.visibility,
            enter = fadeIn(element.effects),
            exit = fadeOut(element.effects),
            boundsTransform = BoundsTransform { _, _ -> element.spatial },
        )
    }
}

/**
 * The circle a page is clipped to while it is revealed. [progress] follows the page's enter and
 * exit, so the circle grows as Settings opens, shrinks as it closes, and follows the back gesture.
 */
@Stable
internal class RevealClip(val reveal: SettingsReveal, val progress: State<Float>) {
    /** Where the page sits in the root. Written after layout and read while drawing. */
    var topLeft: Offset = Offset.Zero
}

/** The reveal clip for a page, or null when [enabled] is false or nothing is revealed. */
@Composable
internal fun rememberRevealClip(page: PageReveal?, enabled: Boolean): RevealClip? {
    if (page == null || !page.animate || !enabled) return null
    val spec = page.spatialSpec<Float>()
    val progress =
        page.visibility.transition.animateFloat(transitionSpec = { spec }, label = "reveal") { state
            ->
            if (state == EnterExitState.Visible || !page.revealing) 1f else 0f
        }
    return remember(page.reveal, progress) { RevealClip(page.reveal, progress) }
}

/** Clips to [clip]'s circle round the settings button. Outside the reveal nothing is clipped. */
internal fun Modifier.revealClip(clip: RevealClip?): Modifier {
    if (clip == null) return this
    return onGloballyPositioned { clip.topLeft = it.positionInRoot() }
        .graphicsLayer {
            val fraction = clip.progress.value
            if (fraction < 1f) {
                this.clip = true
                shape = RevealShape(clip.reveal.origin - clip.topLeft, fraction)
            } else {
                this.clip = false
            }
        }
}

/**
 * A circle round [center] (the top end corner if unknown) that covers [fraction] of the way to the
 * farthest corner of the page.
 */
private class RevealShape(private val center: Offset, private val fraction: Float) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val origin =
            if (center.isSpecified) center
            else if (layoutDirection == LayoutDirection.Ltr) Offset(size.width, 0f) else Offset.Zero
        val farthest =
            max(
                max(hypot(origin.x, origin.y), hypot(size.width - origin.x, origin.y)),
                max(
                    hypot(origin.x, size.height - origin.y),
                    hypot(size.width - origin.x, size.height - origin.y),
                ),
            )
        val radius = farthest * fraction.coerceAtLeast(0f)
        return Outline.Rounded(
            RoundRect(
                left = origin.x - radius,
                top = origin.y - radius,
                right = origin.x + radius,
                bottom = origin.y + radius,
                cornerRadius = CornerRadius(radius),
            ),
        )
    }
}
