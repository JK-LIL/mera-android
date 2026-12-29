package io.github.nanomuse.care

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The four care sheets. */
internal enum class CarePanel { TASKS, SHOP, BAG, QUICK }

/** Buying to store, buying to serve, or serving from stock. */
enum class CareActionKind { BUY, BUY_AND_SERVE, SERVE }

/** One in-flight transaction, used to show a spinner on the right button and disable the rest. */
data class CareAction(val kind: CareActionKind, val drink: Drink)

/** How the feedback banner should read: confirmation, everyday notice or failure. */
enum class CareFeedbackTone { SUCCESS, NOTICE, ERROR }

/** A message shown inside the open panel or, when it is closed, as a brief top toast. */
data class CareFeedback(
    @StringRes val messageRes: Int,
    val tone: CareFeedbackTone,
    val id: Long = 0L,
)

/**
 * The UI's own click gate for buy/serve. The first tap takes the gate synchronously, before any
 * coroutine is launched; further taps are ignored until that whole transaction has returned and
 * the busy state is cleared. The save store stays the final authority for the rules themselves,
 * so an impossible request racing with a day roll-over is still rejected there.
 */
internal class CareActionGate {
    private val held = AtomicBoolean(false)

    fun tryEnter(): Boolean = held.compareAndSet(false, true)

    fun release() {
        held.set(false)
    }
}

/**
 * The live care HUD: state from [MeraCare], transactions gated here and sent to it, and the pure
 * [CareContent] for rendering. Mount it above the pet inside the stage; the empty parts of this
 * layer have no pointer input, so touches there keep petting Mera underneath.
 */
@Composable
fun CareOverlay(modifier: Modifier = Modifier, onActivitiesClick: (() -> Unit)? = null) {
    val state = MeraCare.state()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gate = remember { CareActionGate() }
    var busy by remember { mutableStateOf<CareAction?>(null) }
    var feedback by remember { mutableStateOf<CareFeedback?>(null) }
    var feedbackClock by remember { mutableLongStateOf(0L) }

    fun perform(kind: CareActionKind, drink: Drink) {
        if (!gate.tryEnter()) return
        busy = CareAction(kind, drink)
        scope.launch {
            val result = try {
                when (kind) {
                    CareActionKind.BUY -> MeraCare.buy(context, drink)
                    CareActionKind.BUY_AND_SERVE -> MeraCare.buyAndServe(context, drink)
                    CareActionKind.SERVE -> MeraCare.serve(context, drink)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                CareResult.ERROR
            } finally {
                gate.release()
                busy = null
            }
            val nextId = feedbackClock + 1L
            val notice = careFeedbackFor(result, nextId) ?: return@launch
            feedbackClock = nextId
            feedback = notice
        }
    }

    LaunchedEffect(feedback?.id) {
        val current = feedback ?: return@LaunchedEffect
        delay(if (current.tone == CareFeedbackTone.ERROR) 3400L else 2600L)
        if (feedback?.id == current.id) feedback = null
    }

    CareContent(
        state = state,
        onBuy = { drink -> perform(CareActionKind.BUY, drink) },
        onBuyAndServe = { drink -> perform(CareActionKind.BUY_AND_SERVE, drink) },
        onServe = { drink -> perform(CareActionKind.SERVE, drink) },
        modifier = modifier,
        busy = busy,
        feedback = feedback,
        onActivitiesClick = onActivitiesClick,
    )
}

private fun careFeedbackFor(result: CareResult, id: Long): CareFeedback? = when (result) {
    CareResult.BOUGHT -> CareFeedback(R.string.nm_care_bought, CareFeedbackTone.SUCCESS, id)
    CareResult.SERVED -> CareFeedback(R.string.nm_care_served, CareFeedbackTone.SUCCESS, id)
    CareResult.EMPTY -> CareFeedback(R.string.nm_care_no_stock, CareFeedbackTone.NOTICE, id)
    CareResult.STOCK_FULL -> CareFeedback(R.string.nm_care_stock_full, CareFeedbackTone.NOTICE, id)
    CareResult.QUOTE_CHANGED -> CareFeedback(R.string.nm_care_quote_changed, CareFeedbackTone.NOTICE, id)
    CareResult.TOO_POOR -> CareFeedback(R.string.nm_care_poor, CareFeedbackTone.NOTICE, id)
    CareResult.ERROR -> CareFeedback(R.string.nm_care_error, CareFeedbackTone.ERROR, id)
    CareResult.PETTED, CareResult.ALREADY_PETTED -> null
}

/**
 * The pure, testable HUD. It only reads [state] and reports buy/serve taps; the host owns the
 * store and can inject [busy] and [feedback] to exercise every panel without touching the save.
 */
@Composable
internal fun CareContent(
    state: CareState,
    onBuy: (Drink) -> Unit,
    onBuyAndServe: (Drink) -> Unit,
    onServe: (Drink) -> Unit,
    modifier: Modifier = Modifier,
    busy: CareAction? = null,
    feedback: CareFeedback? = null,
    onActivitiesClick: (() -> Unit)? = null,
) {
    val palette = rememberCarePalette()
    val haptics = LocalHapticFeedback.current
    var openPanel by remember { mutableStateOf<CarePanel?>(null) }
    var lastOpenPanel by remember { mutableStateOf<CarePanel?>(null) }
    var lastFeedback by remember { mutableStateOf<CareFeedback?>(null) }

    LaunchedEffect(feedback?.id, feedback?.tone) {
        val current = feedback ?: return@LaunchedEffect
        haptics.performHapticFeedback(
            when (current.tone) {
                CareFeedbackTone.SUCCESS -> HapticFeedbackType.Confirm
                CareFeedbackTone.NOTICE -> HapticFeedbackType.ContextClick
                CareFeedbackTone.ERROR -> HapticFeedbackType.Reject
            },
        )
    }
    LaunchedEffect(openPanel) {
        if (openPanel != null) lastOpenPanel = openPanel
    }
    LaunchedEffect(feedback) {
        if (feedback != null) lastFeedback = feedback
    }
    BackHandler(enabled = openPanel != null) { openPanel = null }

    val open: (CarePanel) -> Unit = { openPanel = it }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag(CareTags.OVERLAY)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
        val topReserve = 32.dp * fontScale + 28.dp
        val tall = maxHeight >= maxWidth * 1.15f
        val sidePanel = maxWidth > maxHeight
        val chipMax = (maxWidth * 0.46f).coerceIn(88.dp, 220.dp)
        val panelOpen = openPanel != null

        val panelWidth = if (sidePanel) {
            (maxWidth * 0.46f).coerceIn(300.dp, 420.dp).coerceAtMost(maxWidth - 16.dp)
        } else {
            (maxWidth - 16.dp).coerceAtMost(520.dp)
        }
        val sidePanelHeight = (maxHeight - topReserve - 8.dp).coerceAtLeast(120.dp)
        val sheetMaxHeight = minOf(
            maxHeight - topReserve - 8.dp,
            maxHeight * 0.64f,
        ).coerceAtLeast(160.dp)
        // Both forms wrap short content and stop at the available height; the content column
        // inside scrolls to its last row when a long locale or a small screen needs it.
        val panelModifier = Modifier
            .width(panelWidth)
            .heightIn(max = if (sidePanel) sidePanelHeight else sheetMaxHeight)

        // Dock and the corner drink charm fade away while a sheet is open.
        val dockEnter = fadeIn(tween(160)) + scaleIn(
            animationSpec = tween(180),
            initialScale = 0.94f,
        )
        val dockExit = fadeOut(tween(120)) + scaleOut(
            animationSpec = tween(140),
            targetScale = 0.95f,
        )
        if (tall) {
            val itemWidth = when {
                maxWidth < 300.dp -> 46.dp
                maxWidth < 360.dp -> 54.dp
                else -> 64.dp
            }
            val quickWidth = when {
                maxWidth < 300.dp -> 72.dp
                maxWidth < 360.dp -> 78.dp
                else -> 88.dp
            }
            val dockCompact = maxWidth < 360.dp
            AnimatedVisibility(
                visible = !panelOpen,
                enter = dockEnter,
                exit = dockExit,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = 8.dp)
                    .widthIn(max = (maxWidth - quickWidth - 24.dp).coerceAtLeast(0.dp)),
            ) {
                CareDockHorizontal(
                    palette = palette,
                    itemWidth = if (onActivitiesClick == null) itemWidth else
                        ((maxWidth - quickWidth - 32.dp) / 4).coerceIn(48.dp, itemWidth.coerceAtLeast(48.dp)),
                    compact = dockCompact,
                    onOpen = open,
                    onActivitiesClick = onActivitiesClick,
                )
            }
            AnimatedVisibility(
                visible = !panelOpen,
                enter = dockEnter,
                exit = dockExit,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 8.dp),
            ) {
                QuickDrinkCard(
                    todayDrink = state.todayDrink,
                    palette = palette,
                    width = quickWidth,
                    onOpen = { open(CarePanel.QUICK) },
                )
            }
        } else {
            val dockWidth = if (maxHeight < 360.dp) 58.dp else 66.dp
            val dockCompact = maxHeight < 360.dp
            val quickWidth = if (maxWidth < 420.dp) 76.dp else 86.dp
            AnimatedVisibility(
                visible = !panelOpen,
                enter = dockEnter,
                exit = dockExit,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 8.dp, top = topReserve, bottom = 8.dp),
            ) {
                CareDockVertical(
                    palette = palette,
                    itemWidth = dockWidth,
                    compact = dockCompact,
                    onOpen = open,
                    onActivitiesClick = onActivitiesClick,
                )
            }
            AnimatedVisibility(
                visible = !panelOpen,
                enter = dockEnter,
                exit = dockExit,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 8.dp),
            ) {
                QuickDrinkCard(
                    todayDrink = state.todayDrink,
                    palette = palette,
                    width = quickWidth,
                    onOpen = { open(CarePanel.QUICK) },
                )
            }
        }

        // A light pearl veil: it takes the whole stage and closes the sheet on a blank tap.
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.scrim)
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { openPanel = null })
                    },
            )
        }

        // The sheet itself. Non-button areas are consumed by CarePanelFrame; touches outside it
        // reach the veil above and dismiss the sheet.
        AnimatedVisibility(
            visible = panelOpen,
            enter = fadeIn(tween(180)) + scaleIn(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                initialScale = 0.96f,
            ),
            exit = fadeOut(tween(150)) + scaleOut(
                animationSpec = tween(160),
                targetScale = 0.97f,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            val panel = openPanel ?: lastOpenPanel
            if (panel != null) {
                val wrapper = if (sidePanel) {
                    Modifier
                        .fillMaxSize()
                        .padding(top = topReserve, end = 8.dp, bottom = 8.dp)
                } else {
                    Modifier
                        .fillMaxSize()
                        .padding(start = 8.dp, end = 8.dp, top = topReserve, bottom = 8.dp)
                }
                Box(
                    modifier = wrapper,
                    contentAlignment = if (sidePanel) Alignment.CenterEnd else Alignment.BottomCenter,
                ) {
                    AnimatedContent(
                        targetState = panel,
                        transitionSpec = {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                        },
                        label = "carePanelContent",
                        contentKey = { it },
                    ) { target ->
                        when (target) {
                            CarePanel.TASKS -> CarePanelFrame(
                                panel = CarePanel.TASKS,
                                icon = CareGlyph.TASKS,
                                title = stringResource(R.string.nm_care_tasks),
                                palette = palette,
                                feedback = feedback,
                                onClose = { openPanel = null },
                                modifier = panelModifier,
                            ) {
                                CareTasksContent(state = state, palette = palette)
                            }

                            CarePanel.SHOP -> CarePanelFrame(
                                panel = CarePanel.SHOP,
                                icon = CareGlyph.SHOP,
                                title = stringResource(R.string.nm_care_shop),
                                palette = palette,
                                feedback = feedback,
                                onClose = { openPanel = null },
                                modifier = panelModifier,
                            ) {
                                CareShopContent(
                                    state = state,
                                    palette = palette,
                                    busy = busy,
                                    onBuy = onBuy,
                                    onBuyAndServe = onBuyAndServe,
                                )
                            }

                            CarePanel.BAG -> CarePanelFrame(
                                panel = CarePanel.BAG,
                                icon = CareGlyph.BAG,
                                title = stringResource(R.string.nm_care_bag),
                                palette = palette,
                                feedback = feedback,
                                onClose = { openPanel = null },
                                modifier = panelModifier,
                            ) {
                                CareBagContent(
                                    state = state,
                                    palette = palette,
                                    busy = busy,
                                    onServe = onServe,
                                    onOpenShop = { open(CarePanel.SHOP) },
                                )
                            }

                            CarePanel.QUICK -> CarePanelFrame(
                                panel = CarePanel.QUICK,
                                icon = CareGlyph.SPARKLE,
                                title = stringResource(R.string.nm_care_quick),
                                palette = palette,
                                feedback = feedback,
                                onClose = { openPanel = null },
                                modifier = panelModifier,
                            ) {
                                CareQuickContent(
                                    state = state,
                                    palette = palette,
                                    busy = busy,
                                    servedFeedbackId = feedback?.takeIf { it.messageRes == R.string.nm_care_served }?.id,
                                    onServe = onServe,
                                    onOpenShop = { open(CarePanel.SHOP) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // Feedback with no sheet open: a transient banner under the top chips.
        AnimatedVisibility(
            visible = feedback != null && !panelOpen,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topReserve + 2.dp, start = 12.dp, end = 12.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth(),
        ) {
            val notice = feedback ?: lastFeedback
            if (notice != null) {
                CareFeedbackBanner(
                    feedback = notice,
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // The two status pearls stay visible above the veil but take no touches, so a tap on
        // them is just a tap on the veil. The sheet's top edge is kept below them.
        MoodChip(
            mood = state.mood,
            palette = palette,
            maxWidth = chipMax,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 10.dp, top = 8.dp),
        )
        CoinChip(
            coins = state.coins,
            palette = palette,
            maxWidth = chipMax,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 10.dp, top = 8.dp),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Top status pearls
// ---------------------------------------------------------------------------------------------

@Composable
private fun MoodChip(
    mood: CareMood,
    palette: CarePalette,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    val happy = mood == CareMood.HAPPY
    Row(
        modifier = modifier
            .widthIn(max = maxWidth)
            .careGlass(palette = palette, shape = shape, elevation = 6.dp)
            .testTag(CareTags.MOOD)
            .padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                if (happy) {
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(palette.goldStart, palette.rose),
                            start = Offset(0f, 0f),
                            end = Offset(size.width, size.height),
                        ),
                    )
                } else {
                    drawCircle(color = palette.lavenderDeep)
                }
                drawCircle(
                    color = Color.White.copy(alpha = if (palette.dark) 0.12f else 0.34f),
                    radius = size.minDimension * 0.24f,
                    center = Offset(size.width * 0.33f, size.height * 0.27f),
                )
                if (happy) {
                    drawCircle(
                        color = palette.gold.copy(alpha = 0.9f),
                        radius = size.minDimension * 0.075f,
                        center = Offset(size.width * 0.82f, size.height * 0.16f),
                    )
                }
            }
            CareGlyphIcon(
                glyph = CareGlyph.HEART,
                tint = if (happy) palette.goldButtonInk else palette.onLavender,
                filled = true,
                modifier = Modifier.size(15.dp),
            )
        }
        Spacer(Modifier.width(7.dp))
        Column {
            BasicText(
                text = stringResource(R.string.nm_care_mood),
                style = careTextStyle(10.sp, FontWeight.Medium, 13.sp, palette.inkMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AnimatedContent(
                targetState = mood,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 3 }) togetherWith
                        (fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 4 })
                },
                label = "careMoodValue",
                contentAlignment = Alignment.CenterStart,
            ) { current ->
                BasicText(
                    text = stringResource(
                        if (current == CareMood.HAPPY) R.string.nm_care_happy else R.string.nm_care_normal,
                    ),
                    modifier = Modifier.testTag(CareTags.MOOD_VALUE),
                    style = careTextStyle(
                        size = 13.5.sp,
                        weight = FontWeight.SemiBold,
                        lineHeight = 17.sp,
                        color = if (current == CareMood.HAPPY) palette.goldInk else palette.ink,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CoinChip(
    coins: Int,
    palette: CarePalette,
    maxWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(50)
    var previous by remember { mutableIntStateOf(coins) }
    var delta by remember { mutableIntStateOf(0) }
    var showDelta by remember { mutableStateOf(false) }
    var deltaKey by remember { mutableIntStateOf(0) }
    val pulse = remember { Animatable(1f) }

    LaunchedEffect(coins) {
        if (coins != previous) {
            delta = coins - previous
            previous = coins
            showDelta = true
            deltaKey += 1
        }
    }
    LaunchedEffect(deltaKey) {
        if (deltaKey == 0) return@LaunchedEffect
        pulse.snapTo(1f)
        pulse.animateTo(
            targetValue = 1.08f,
            animationSpec = tween(durationMillis = 110, easing = FastOutSlowInEasing),
        )
        pulse.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessLow,
            ),
        )
        delay(1400L)
        showDelta = false
    }

    val balanceDescription = stringResource(R.string.nm_care_balance, coins)
    Row(
        modifier = modifier
            .widthIn(max = maxWidth)
            .careGlass(palette = palette, shape = shape, elevation = 6.dp)
            .testTag(CareTags.COINS)
            .semantics { contentDescription = balanceDescription }
            .padding(start = 6.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.mera_care_coin),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(28.dp)
                .graphicsLayer {
                    scaleX = pulse.value
                    scaleY = pulse.value
                },
        )
        Spacer(Modifier.width(6.dp))
        Column {
            BasicText(
                text = stringResource(R.string.nm_care_coins),
                style = careTextStyle(10.sp, FontWeight.Medium, 13.sp, palette.inkMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = coins,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 }) togetherWith
                            (fadeOut(tween(140)) + slideOutVertically(tween(140)) { it / 2 })
                    },
                    label = "careCoinValue",
                    contentAlignment = Alignment.CenterStart,
                ) { value ->
                    BasicText(
                        text = value.toString(),
                        modifier = Modifier.testTag(CareTags.COIN_VALUE),
                        style = careTextStyle(15.sp, FontWeight.SemiBold, 18.sp, palette.ink),
                        maxLines = 1,
                    )
                }
                AnimatedVisibility(
                    visible = showDelta,
                    enter = fadeIn(tween(120)) + expandHorizontally(
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        expandFrom = Alignment.Start,
                    ),
                    exit = fadeOut(tween(120)) + shrinkHorizontally(
                        animationSpec = tween(160),
                        shrinkTowards = Alignment.End,
                    ),
                ) {
                    BasicText(
                        text = String.format(Locale.getDefault(), "%+d", delta),
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .testTag(CareTags.COIN_DELTA),
                        style = careTextStyle(
                            size = 11.sp,
                            weight = FontWeight.SemiBold,
                            lineHeight = 14.sp,
                            color = if (delta >= 0) palette.goldInk else palette.dangerInk,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Dock and corner drink charm
// ---------------------------------------------------------------------------------------------

private data class DockItem(
    val panel: CarePanel?,
    val glyph: CareGlyph,
    @StringRes val labelRes: Int,
)

private val activitiesDockItem = DockItem(null, CareGlyph.SPARKLE, R.string.nm_plugin_activities)
private val dockItems = listOf(
    DockItem(CarePanel.TASKS, CareGlyph.TASKS, R.string.nm_care_tasks),
    DockItem(CarePanel.SHOP, CareGlyph.SHOP, R.string.nm_care_shop),
    DockItem(CarePanel.BAG, CareGlyph.BAG, R.string.nm_care_bag),
)

@Composable
private fun CareDockHorizontal(
    palette: CarePalette,
    itemWidth: Dp,
    compact: Boolean,
    onOpen: (CarePanel) -> Unit,
    onActivitiesClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier = Modifier
            .careGlass(palette = palette, shape = shape, elevation = 8.dp)
            .horizontalScroll(rememberScrollState())
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (item in dockItems) {
            DockButton(item, palette, itemWidth, compact) { item.panel?.let(onOpen) }
        }
        if (onActivitiesClick != null) DockButton(activitiesDockItem, palette, itemWidth, compact, onActivitiesClick)
    }
}

@Composable
private fun CareDockVertical(
    palette: CarePalette,
    itemWidth: Dp,
    compact: Boolean,
    onOpen: (CarePanel) -> Unit,
    onActivitiesClick: (() -> Unit)?,
) {
    val shape = RoundedCornerShape(28.dp)
    Column(
        modifier = Modifier
            .careGlass(palette = palette, shape = shape, elevation = 8.dp)
            .verticalScroll(rememberScrollState())
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (item in dockItems) {
            DockButton(item, palette, itemWidth - 8.dp, compact) { item.panel?.let(onOpen) }
        }
        if (onActivitiesClick != null) DockButton(activitiesDockItem, palette, itemWidth - 8.dp, compact, onActivitiesClick)
    }
}

@Composable
private fun DockButton(
    item: DockItem,
    palette: CarePalette,
    width: Dp,
    compact: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val glyphSize = if (compact) 15.dp else 16.dp
    val discSize = if (compact) 24.dp else 27.dp
    Column(
        modifier = Modifier
            .width(width)
            .heightIn(min = if (compact) 52.dp else 58.dp)
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(item.panel?.let(CareTags::dock) ?: "plugin_activities_open")
            .padding(horizontal = 2.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(discSize)
                .clip(CircleShape)
                .background(palette.lavenderSoft)
                .border(1.dp, palette.lavender.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            CareGlyphIcon(
                glyph = item.glyph,
                tint = palette.lilacInk,
                modifier = Modifier.size(glyphSize),
            )
        }
        Spacer(Modifier.height(2.dp))
        BasicText(
            text = stringResource(item.labelRes),
            modifier = Modifier.fillMaxWidth(),
            style = careTextStyle(
                size = if (compact) 9.5.sp else 10.5.sp,
                weight = FontWeight.Medium,
                lineHeight = if (compact) 11.5.sp else 12.5.sp,
                color = palette.inkSoft,
                align = TextAlign.Center,
            ),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun QuickDrinkCard(
    todayDrink: Drink?,
    palette: CarePalette,
    width: Dp,
    onOpen: () -> Unit,
) {
    val shape = RoundedCornerShape(28.dp)
    var pressed by remember { mutableStateOf(false) }
    val pressScale = rememberCarePressScale(pressed)
    val selectedName = if (todayDrink != null) stringResource(todayDrink.nameRes) else null
    val actionLabel = stringResource(R.string.nm_care_quick)
    val description = if (selectedName != null) {
        stringResource(R.string.nm_care_today, selectedName)
    } else {
        actionLabel
    }
    val artSize = if (width >= 84.dp) 60.dp else 52.dp
    Column(
        modifier = Modifier
            .width(width)
            .testTag(CareTags.QUICK_DRINK)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .careGlass(palette = palette, shape = shape, elevation = 8.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                    },
                    onTap = { onOpen() },
                )
            }
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick(label = actionLabel) {
                    onOpen()
                    true
                }
            }
            .padding(horizontal = 6.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            text = actionLabel,
            modifier = Modifier.fillMaxWidth(),
            style = careTextStyle(10.5.sp, FontWeight.Medium, 14.sp, palette.inkMuted, TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Box(Modifier.size(artSize), contentAlignment = Alignment.Center) {
            if (todayDrink != null) {
                CareCupBadge(
                    drink = todayDrink,
                    palette = palette,
                    size = artSize,
                    check = true,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(palette.surfaceLift, palette.goldSoft, palette.lavenderSoft),
                            ),
                        )
                        .border(1.dp, palette.gold.copy(alpha = 0.34f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    CareGlyphIcon(
                        glyph = CareGlyph.SPARKLE,
                        tint = palette.goldInk,
                        filled = true,
                        modifier = Modifier.size(artSize * 0.4f),
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        BasicText(
            text = selectedName ?: stringResource(R.string.nm_care_no_drink),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(CareTags.QUICK_DRINK_VALUE),
            style = careTextStyle(
                size = 11.sp,
                weight = FontWeight.SemiBold,
                lineHeight = 14.5.sp,
                color = if (selectedName != null) palette.ink else palette.goldInk,
                align = TextAlign.Center,
            ),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
