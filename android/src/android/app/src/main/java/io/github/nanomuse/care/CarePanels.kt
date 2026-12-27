package io.github.nanomuse.care

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R

/**
 * The four panels. Every visual element here is pure: state comes in as [CareState], actions go
 * out as callbacks, and nothing reads or writes the save file. The wrapper owns transactions.
 */

@Composable
internal fun CarePanelFrame(
    panel: CarePanel,
    icon: CareGlyph,
    title: String,
    palette: CarePalette,
    feedback: CareFeedback?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(30.dp)
    var shownFeedback by remember { mutableStateOf(feedback) }
    LaunchedEffect(feedback) {
        if (feedback != null) shownFeedback = feedback
    }
    Column(
        modifier = modifier
            .careGlass(palette = palette, shape = shape, strong = true, elevation = 18.dp)
            .pointerInput(panel) { detectTapGestures(onTap = {}) },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.goldSoft)
                    .border(1.dp, palette.gold.copy(alpha = 0.36f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CareGlyphIcon(
                    glyph = icon,
                    tint = palette.goldInk,
                    filled = icon == CareGlyph.SPARKLE,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            BasicText(
                text = title,
                modifier = Modifier.weight(1f),
                style = careTextStyle(18.sp, FontWeight.SemiBold, 23.sp, palette.ink),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            CareRoundButton(
                glyph = CareGlyph.CLOSE,
                contentDescription = stringResource(R.string.nm_care_close),
                palette = palette,
                onClick = onClose,
                modifier = Modifier.testTag(CareTags.CLOSE),
            )
        }

        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(tween(160)) + expandVertically(tween(180), expandFrom = Alignment.Top),
            exit = fadeOut(tween(140)) + shrinkVertically(tween(150), shrinkTowards = Alignment.Top),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
        ) {
            shownFeedback?.let { notice ->
                CareFeedbackBanner(
                    feedback = notice,
                    palette = palette,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                )
            }
        }

        // The scroll container carries the panel's test tag so a UI test can scroll it to a
        // long list's last action (or performScrollTo that action); the header and close control
        // stay fixed above the scroll region.
        Column(
            modifier = Modifier
                .testTag(CareTags.panel(panel))
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            content()
        }
    }
}

@Composable
internal fun CareFeedbackBanner(
    feedback: CareFeedback,
    palette: CarePalette,
    modifier: Modifier = Modifier,
) {
    val message = stringResource(feedback.messageRes)
    val background: Color
    val content: Color
    val glyph: CareGlyph
    when (feedback.tone) {
        CareFeedbackTone.SUCCESS -> {
            background = palette.goldSoft
            content = palette.goldInk
            glyph = CareGlyph.CHECK
        }

        CareFeedbackTone.NOTICE -> {
            background = palette.lavenderSoft
            content = palette.lilacInk
            glyph = CareGlyph.SPARKLE
        }

        CareFeedbackTone.ERROR -> {
            background = palette.dangerSoft
            content = palette.dangerInk
            glyph = CareGlyph.BANG
        }
    }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .testTag(CareTags.FEEDBACK)
            .clip(shape)
            .background(background)
            .border(1.dp, content.copy(alpha = 0.24f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(content.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            CareGlyphIcon(
                glyph = glyph,
                tint = content,
                filled = feedback.tone == CareFeedbackTone.SUCCESS,
                modifier = Modifier.size(13.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        BasicText(
            text = message,
            modifier = Modifier.weight(1f),
            style = careTextStyle(12.5.sp, FontWeight.Medium, 17.sp, content),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Daily tasks
// ---------------------------------------------------------------------------------------------

@Composable
internal fun CareTasksContent(
    state: CareState,
    palette: CarePalette,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PetTaskCard(petted = state.petted, palette = palette)
    }
}

@Composable
private fun PetTaskCard(
    petted: Boolean,
    palette: CarePalette,
) {
    val shape = RoundedCornerShape(22.dp)
    val done = stringResource(R.string.nm_care_done)
    val subtitle = if (petted) {
        stringResource(R.string.nm_care_pet_reward, PET_REWARD)
    } else {
        stringResource(R.string.nm_care_pet_hint)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(CareTags.PET_TASK)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.surfaceLift.copy(alpha = if (palette.dark) 0.62f else 0.94f),
                        palette.surfaceSoft.copy(alpha = if (palette.dark) 0.72f else 0.82f),
                    ),
                ),
                shape,
            )
            .border(1.dp, if (petted) palette.gold.copy(alpha = 0.5f) else palette.hairline, shape)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PawBadge(done = petted, palette = palette)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BasicText(
                        text = stringResource(R.string.nm_care_pet),
                        modifier = Modifier.weight(1f),
                        style = careTextStyle(15.sp, FontWeight.SemiBold, 19.sp, palette.ink),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (petted) {
                        CareDoneBadge(done, palette)
                    } else {
                        CareRewardBadge(
                            text = stringResource(R.string.nm_care_reward, PET_REWARD),
                            palette = palette,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                BasicText(
                    text = subtitle,
                    style = careTextStyle(12.sp, FontWeight.Normal, 16.5.sp, palette.inkSoft),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(9.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CareProgressBar(
                progress = if (petted) 1f else 0f,
                palette = palette,
                modifier = Modifier.weight(1f),
            )
            BasicText(
                text = stringResource(R.string.nm_care_progress, if (petted) 1 else 0, 1),
                modifier = Modifier.testTag(CareTags.TASK_PET_PROGRESS),
                style = careTextStyle(
                    11.sp,
                    FontWeight.SemiBold,
                    14.sp,
                    if (petted) palette.goldInk else palette.inkMuted,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PawBadge(
    done: Boolean,
    palette: CarePalette,
) {
    Box(Modifier.size(46.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.44f, size.height * 0.42f)
            val halo = size.minDimension * 0.48f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette.surfaceLift, palette.lavenderSoft, palette.roseSoft.copy(alpha = 0.72f)),
                    center = center,
                    radius = halo * 1.65f,
                ),
                radius = halo,
                center = Offset(size.width / 2f, size.height / 2f),
            )
            drawCircle(
                color = palette.lavender.copy(alpha = if (palette.dark) 0.42f else 0.34f),
                radius = halo - 0.7.dp.toPx(),
                center = Offset(size.width / 2f, size.height / 2f),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Image(
            painter = painterResource(R.drawable.mera_care_paw),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(6.dp),
        )
        if (done) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(17.dp)
                    .clip(CircleShape)
                    .background(Brush.linearGradient(listOf(palette.goldStart, palette.goldEnd)))
                    .border(1.5.dp, palette.surface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CareGlyphIcon(
                    glyph = CareGlyph.CHECK,
                    tint = palette.goldButtonInk,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shop
// ---------------------------------------------------------------------------------------------

private data class CareTab(
    @StringRes val labelRes: Int,
    val tag: String,
)

private val shopTabs = listOf(
    CareTab(R.string.nm_care_drinks, CareTags.TAB_DRINKS),
    CareTab(R.string.nm_care_clothes, CareTags.TAB_CLOTHES),
)

private val bagTabs = listOf(
    CareTab(R.string.nm_care_food, CareTags.TAB_FOOD),
    CareTab(R.string.nm_care_items, CareTags.TAB_ITEMS),
    CareTab(R.string.nm_care_decor, CareTags.TAB_DECOR),
)

@Composable
private fun CareTabStrip(
    tabs: List<CareTab>,
    selectedIndex: Int,
    palette: CarePalette,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((index, tab) in tabs.withIndex()) {
            val selected = selectedIndex == index
            val label = stringResource(tab.labelRes)
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(index) },
                    )
                    .testTag(tab.tag),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            color = if (selected) palette.lavenderDeep else palette.surfaceSoft,
                            shape = CircleShape,
                        )
                        .border(
                            width = 1.dp,
                            color = if (selected) palette.gold.copy(alpha = 0.5f) else palette.hairline,
                            shape = CircleShape,
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = label,
                        style = careTextStyle(
                            size = 12.sp,
                            weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            lineHeight = 15.sp,
                            color = if (selected) palette.onLavender else palette.inkSoft,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CareShopContent(
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    onBuy: (Drink) -> Unit,
    onBuyAndServe: (Drink) -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        CareTabStrip(
            tabs = shopTabs,
            selectedIndex = selectedTab,
            palette = palette,
            onSelect = { selectedTab = it },
        )
        when (selectedTab) {
            0 -> {
                CareCurrentDrinkNote(state.todayDrink, palette)
                if (state.todayDrink != null) CareDrinkHint(R.string.nm_care_replace_note, palette)
                if (Drink.entries.none { state.coins >= it.price }) {
                    CareInfoNote(
                        icon = CareGlyph.BANG,
                        text = stringResource(R.string.nm_care_poor),
                        palette = palette,
                        background = palette.dangerSoft,
                        content = palette.dangerInk,
                    )
                }
                for (drink in Drink.entries) {
                    ShopDrinkRow(
                        drink = drink,
                        state = state,
                        palette = palette,
                        busy = busy,
                        onBuy = onBuy,
                        onBuyAndServe = onBuyAndServe,
                    )
                }
            }

            else -> CareEmptyState(
                glyph = CareGlyph.HANGER,
                message = stringResource(R.string.nm_care_empty_clothes),
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(CareTags.SHOP_EMPTY),
            )
        }
    }
}

@Composable
private fun ShopDrinkRow(
    drink: Drink,
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    onBuy: (Drink) -> Unit,
    onBuyAndServe: (Drink) -> Unit,
) {
    val splash = drinkSplash(drink, palette.dark)
    val shape = RoundedCornerShape(20.dp)
    val affordable = state.coins >= drink.price
    val enabled = affordable && busy == null
    val drinkName = stringResource(drink.nameRes)
    val priceLabel = stringResource(R.string.nm_care_balance, drink.price)
    val storeLabel = stringResource(R.string.nm_care_buy)
    val serveLabel = stringResource(
        if (state.todayDrink == null) R.string.nm_care_buy_serve else R.string.nm_care_buy_replace,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(splash.cardTop, splash.cardBottom)), shape)
            .border(1.dp, splash.border.copy(alpha = if (palette.dark) 0.55f else 0.42f), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CareCupBadge(drink = drink, palette = palette, size = 46.dp)
            Column(Modifier.weight(1f)) {
                BasicText(
                    text = drinkName,
                    style = careTextStyle(14.5.sp, FontWeight.SemiBold, 19.sp, palette.ink),
                )
                BasicText(
                    text = stringResource(R.string.nm_care_count, state.stock[drink] ?: 0),
                    style = careTextStyle(11.5.sp, FontWeight.Medium, 15.sp, palette.inkSoft),
                )
            }
            CarePriceBadge(price = drink.price, affordable = affordable, palette = palette)
        }
        val store: @Composable (Modifier) -> Unit = { modifier ->
            CareActionButton(
                text = storeLabel,
                palette = palette,
                onClick = { onBuy(drink) },
                enabled = enabled,
                loading = busy == CareAction(CareActionKind.BUY, drink),
                primary = false,
                modifier = modifier.testTag(CareTags.buy(drink)),
                actionDescription = stringResource(R.string.nm_care_paid_action, storeLabel, drinkName, priceLabel),
            )
        }
        val serve: @Composable (Modifier) -> Unit = { modifier ->
            CareActionButton(
                text = serveLabel,
                palette = palette,
                onClick = { onBuyAndServe(drink) },
                enabled = enabled,
                loading = busy == CareAction(CareActionKind.BUY_AND_SERVE, drink),
                modifier = modifier.testTag(CareTags.buyAndServe(drink)),
                actionDescription = stringResource(R.string.nm_care_paid_action, serveLabel, drinkName, priceLabel),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 250.dp || LocalDensity.current.fontScale > 1.2f) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    store(Modifier.fillMaxWidth())
                    serve(Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    store(Modifier.weight(1f))
                    serve(Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Bag
// ---------------------------------------------------------------------------------------------

@Composable
internal fun CareBagContent(
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    onServe: (Drink) -> Unit,
    onOpenShop: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        CareTabStrip(
            tabs = bagTabs,
            selectedIndex = selectedTab,
            palette = palette,
            onSelect = { selectedTab = it },
        )
        when (bagTabs[selectedTab].tag) {
            CareTags.TAB_FOOD -> {
                CareCurrentDrinkNote(state.todayDrink, palette)
                val anyStock = Drink.entries.any { (state.stock[it] ?: 0) > 0 }
                if (anyStock) {
                    CareStockList(
                        state = state,
                        palette = palette,
                        busy = busy,
                        onServe = onServe,
                    )
                } else {
                    CareEmptyState(
                        glyph = CareGlyph.BOWL,
                        message = stringResource(R.string.nm_care_empty_food),
                        palette = palette,
                        action = stringResource(R.string.nm_care_go_shop) to onOpenShop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(CareTags.BAG_EMPTY),
                    )
                }
            }

            CareTags.TAB_ITEMS -> CareEmptyState(
                glyph = CareGlyph.BAG,
                message = stringResource(R.string.nm_care_empty),
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(CareTags.BAG_EMPTY),
            )

            else -> CareEmptyState(
                glyph = CareGlyph.SPARKLE,
                message = stringResource(R.string.nm_care_empty),
                palette = palette,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(CareTags.BAG_EMPTY),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Quick serve
// ---------------------------------------------------------------------------------------------

@Composable
private fun CareCurrentDrinkNote(drink: Drink?, palette: CarePalette) {
    val text = if (drink == null) stringResource(R.string.nm_care_no_drink)
    else stringResource(R.string.nm_care_today, stringResource(drink.nameRes))
    CareInfoNote(
        icon = if (drink == null) CareGlyph.BOWL else CareGlyph.CHECK,
        text = text,
        palette = palette,
        background = if (drink == null) palette.lavenderSoft else palette.goldSoft,
        content = if (drink == null) palette.lilacInk else palette.goldInk,
        filled = drink != null,
    )
}

@Composable
internal fun CareQuickContent(
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    servedFeedbackId: Long?,
    onServe: (Drink) -> Unit,
    onOpenShop: () -> Unit,
) {
    val today = state.todayDrink
    var previousDrink by remember { mutableStateOf(today) }
    var previousFeedbackId by remember { mutableStateOf(servedFeedbackId) }
    var burstKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(today, servedFeedbackId) {
        val servedAgain = servedFeedbackId != null && servedFeedbackId != previousFeedbackId
        if (today != null && (today != previousDrink || servedAgain)) burstKey += 1
        previousDrink = today
        previousFeedbackId = servedFeedbackId
    }
    if (today != null) {
        ServedHero(drink = today, palette = palette, burstKey = burstKey)
    }
    if (Drink.entries.any { (state.stock[it] ?: 0) > 0 }) {
        CareStockList(state, palette, busy, onServe)
    } else {
        CareEmptyState(
            glyph = CareGlyph.BOWL,
            message = stringResource(R.string.nm_care_empty_food),
            palette = palette,
            action = stringResource(R.string.nm_care_go_shop) to onOpenShop,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ServedHero(drink: Drink, palette: CarePalette, burstKey: Int) {
    val shape = RoundedCornerShape(24.dp)
    val splash = drinkSplash(drink, palette.dark)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(splash.cardTop, splash.cardBottom)), shape)
            .border(1.dp, splash.border.copy(alpha = if (palette.dark) 0.55f else 0.48f), shape)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            CareCupBadge(drink = drink, palette = palette, size = 54.dp, check = true)
            CareSparkleBurst(play = burstKey, palette = palette, modifier = Modifier.matchParentSize())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText(
                text = stringResource(R.string.nm_care_today, stringResource(drink.nameRes)),
                style = careTextStyle(15.sp, FontWeight.SemiBold, 19.sp, palette.ink),
            )
            BasicText(
                text = stringResource(R.string.nm_care_sip),
                style = careTextStyle(11.5.sp, FontWeight.Medium, 15.sp, palette.goldInk),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shared pieces of the shop and quick panels
// ---------------------------------------------------------------------------------------------

@Composable
internal fun CareStockList(
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    onServe: (Drink) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        CareDrinkHint(R.string.nm_care_stock_note, palette)
        if (state.todayDrink != null) CareDrinkHint(R.string.nm_care_replace_note, palette)
        for (drink in Drink.entries) {
            val count = state.stock[drink] ?: 0
            if (count <= 0) continue
            StockRow(
                drink = drink,
                count = count,
                state = state,
                palette = palette,
                busy = busy,
                onServe = onServe,
            )
        }
    }
}

@Composable
private fun StockRow(
    drink: Drink,
    count: Int,
    state: CareState,
    palette: CarePalette,
    busy: CareAction?,
    onServe: (Drink) -> Unit,
) {
    val splash = drinkSplash(drink, palette.dark)
    val shape = RoundedCornerShape(20.dp)
    val selected = state.todayDrink == drink
    val loading = busy == CareAction(CareActionKind.SERVE, drink)
    val serve = stringResource(
        if (state.todayDrink == null) R.string.nm_care_serve else R.string.nm_care_replace,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(splash.cardTop, splash.cardBottom)), shape)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) {
                    palette.gold.copy(alpha = 0.65f)
                } else {
                    splash.border.copy(alpha = if (palette.dark) 0.5f else 0.42f)
                },
                shape = shape,
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CareCupBadge(
            drink = drink,
            palette = palette,
            size = 44.dp,
            check = selected,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                text = stringResource(drink.nameRes),
                style = careTextStyle(14.5.sp, FontWeight.SemiBold, 19.sp, palette.ink),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            BasicText(
                text = stringResource(R.string.nm_care_count, count),
                modifier = Modifier.testTag(CareTags.stock(drink)),
                style = careTextStyle(
                    11.5.sp,
                    FontWeight.Medium,
                    15.sp,
                    if (selected) palette.goldInk else palette.inkMuted,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        CareActionButton(
            text = serve,
            palette = palette,
            onClick = { onServe(drink) },
            enabled = busy == null,
            loading = loading,
            primary = true,
            minWidth = 76.dp,
            maxWidth = 112.dp,
            modifier = Modifier.testTag(CareTags.serve(drink)),
            actionDescription = stringResource(R.string.nm_care_stock_action, serve, stringResource(drink.nameRes)),
        )
    }
}

@Composable
private fun CareDrinkHint(@StringRes label: Int, palette: CarePalette) {
    BasicText(
        text = stringResource(label),
        style = careTextStyle(12.sp, FontWeight.Normal, 17.sp, palette.inkSoft),
    )
}

@Composable
internal fun CareInfoNote(
    icon: CareGlyph,
    text: String,
    palette: CarePalette,
    background: Color,
    content: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(background)
            .border(1.dp, content.copy(alpha = 0.18f), shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(content.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            CareGlyphIcon(
                glyph = icon,
                tint = content,
                filled = filled,
                modifier = Modifier.size(13.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        BasicText(
            text = text,
            modifier = Modifier.weight(1f),
            style = careTextStyle(12.sp, FontWeight.Medium, 16.5.sp, content),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun CareEmptyState(
    glyph: CareGlyph,
    message: String,
    palette: CarePalette,
    modifier: Modifier = Modifier,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier = modifier.padding(top = 10.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CareIllustration(
            glyph = glyph,
            palette = palette,
            size = 96.dp,
        )
        BasicText(
            text = message,
            modifier = Modifier.fillMaxWidth(),
            style = careTextStyle(
                12.5.sp,
                FontWeight.Medium,
                18.sp,
                palette.inkSoft,
                TextAlign.Center,
            ),
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (action != null) {
            CareActionButton(
                text = action.first,
                palette = palette,
                onClick = action.second,
                primary = false,
                modifier = Modifier.testTag(CareTags.GO_SHOP),
            )
        }
    }
}
