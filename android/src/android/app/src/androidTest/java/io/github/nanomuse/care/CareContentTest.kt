package io.github.nanomuse.care

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.R
import com.openminis.app.ui.theme.MinisTheme
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose regression tests for the pure care HUD.
 *
 * These tests mount only [CareContent] with a test-owned [CareState] and test-owned callbacks.
 * They do not call [MeraCare], create an engine or storage, or read and write the care file. The
 * fixture only mirrors the next in-memory state that an accepted store transaction would give
 * the HUD; it checks that the HUD offered a legal action and persists nothing.
 */
@RunWith(AndroidJUnit4::class)
class CareContentTest {
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun shopStoresRepeatedPurchasesWithoutChangingTheCup() {
        val fixture = CareFixture(CareState(day = DAY, coins = 20))
        showCare(fixture)

        compose.onNodeWithTag("care_dock_shop").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_shop").assertIsDisplayed()

        compose.onNodeWithTag("care_tab_drinks").assertExists()
        compose.onNodeWithTag("care_tab_clothes").assertExists()
        for (tab in listOf("care_tab_food", "care_tab_items", "care_tab_decor")) {
            compose.onNodeWithTag(tab).assertDoesNotExist()
        }

        selectTab("care_panel_shop", "care_tab_drinks")
        for (drink in Drink.entries) {
            compose.onNodeWithTag(buyTag(drink)).performScrollTo().assertIsEnabled()
        }

        selectTab("care_panel_shop", "care_tab_clothes")
        compose.onNodeWithText(text(R.string.nm_care_empty_clothes))
            .performScrollTo()
            .assertIsDisplayed()
        for (drink in Drink.entries) {
            compose.onNodeWithTag(buyTag(drink)).assertDoesNotExist()
        }

        selectTab("care_panel_shop", "care_tab_drinks")
        compose.onNodeWithTag(buyTag(Drink.ORANGE)).performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithTag(buyTag(Drink.ORANGE)).performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals(listOf(Drink.ORANGE, Drink.ORANGE), fixture.buys)
        assertTrue(fixture.serves.isEmpty())
        assertTrue(fixture.directBuys.isEmpty())
        assertEquals(8, fixture.state.coins)
        assertEquals(mapOf(Drink.ORANGE to 2), fixture.state.stock)
        assertNull(fixture.state.todayDrink)

        assertTaggedText("care_coin_value", "8")
        assertTaggedText("care_mood_value", text(R.string.nm_care_normal))

        compose.onNodeWithTag("care_close").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_shop").assertDoesNotExist()

        compose.onNodeWithTag("care_dock_bag").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_bag").assertIsDisplayed()
        for (tab in listOf("care_tab_drinks", "care_tab_clothes")) {
            compose.onNodeWithTag(tab).assertDoesNotExist()
        }
        selectTab("care_panel_bag", "care_tab_food")
        assertTaggedText(stockTag(Drink.ORANGE), text(R.string.nm_care_count, 2))
        compose.onNodeWithTag(serveTag(Drink.ORANGE)).performScrollTo().assertIsEnabled()
        // Buying added stock but did not choose today's drink.
        assertTaggedText("care_mood_value", text(R.string.nm_care_normal))
    }

    @Test fun directPurchasesServeAndReplaceWithoutUsingOrReturningStock() {
        val stock = mapOf(Drink.ORANGE to 2, Drink.BERRY to 1)
        val coins = Drink.ORANGE.price + Drink.BERRY.price
        val fixture = CareFixture(CareState(day = DAY, coins = coins, stock = stock))
        showCare(fixture)

        compose.onNodeWithTag("care_dock_shop").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(buyAndServeTag(Drink.ORANGE)).performScrollTo()
            .assertTextEquals(text(R.string.nm_care_buy_serve)).performClick()
        compose.waitForIdle()
        assertEquals(Drink.ORANGE, fixture.state.todayDrink)
        assertEquals(Drink.BERRY.price, fixture.state.coins)
        assertEquals(stock, fixture.state.stock)

        compose.onNodeWithTag(buyAndServeTag(Drink.BERRY)).performScrollTo()
            .assertTextEquals(text(R.string.nm_care_buy_replace)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(Drink.ORANGE, Drink.BERRY), fixture.directBuys)
        assertTrue(fixture.serves.isEmpty())
        assertTrue(fixture.buys.isEmpty())
        assertEquals(Drink.BERRY, fixture.state.todayDrink)
        assertEquals(0, fixture.state.coins)
        assertEquals(stock, fixture.state.stock)
        for (drink in Drink.entries) {
            compose.onNodeWithTag(buyTag(drink)).assertIsNotEnabled()
            compose.onNodeWithTag(buyAndServeTag(drink)).assertIsNotEnabled()
        }
        assertTaggedText("care_coin_value", "0")
        assertTaggedText("care_mood_value", text(R.string.nm_care_happy))
    }

    @Test fun foodTabUsesStockWhileItemsAndDecorStayEmpty() {
        val fixture = CareFixture(
            CareState(
                day = DAY,
                coins = 4,
                petted = true,
                stock = mapOf(Drink.ORANGE to 2, Drink.BERRY to 1),
            ),
        )
        showCare(fixture)

        compose.onNodeWithTag("care_dock_bag").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_bag").assertIsDisplayed()

        for (tab in listOf("care_tab_drinks", "care_tab_clothes")) {
            compose.onNodeWithTag(tab).assertDoesNotExist()
        }
        for (tab in listOf("care_tab_food", "care_tab_items", "care_tab_decor")) {
            compose.onNodeWithTag(tab).assertExists()
        }

        selectTab("care_panel_bag", "care_tab_food")
        assertTaggedText(stockTag(Drink.ORANGE), text(R.string.nm_care_count, 2))
        assertTaggedText(stockTag(Drink.BERRY), text(R.string.nm_care_count, 1))
        compose.onNodeWithTag(serveTag(Drink.ORANGE)).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag(serveTag(Drink.BERRY)).performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()
        for (drink in listOf(Drink.BOBA, Drink.MATCHA)) {
            compose.onNodeWithTag(stockTag(drink)).assertDoesNotExist()
            compose.onNodeWithTag(serveTag(drink)).assertDoesNotExist()
        }

        selectTab("care_panel_bag", "care_tab_items")
        compose.onNodeWithText(text(R.string.nm_care_empty))
            .performScrollTo()
            .assertIsDisplayed()
        for (drink in Drink.entries) {
            compose.onNodeWithTag(stockTag(drink)).assertDoesNotExist()
            compose.onNodeWithTag(serveTag(drink)).assertDoesNotExist()
        }
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()

        selectTab("care_panel_bag", "care_tab_decor")
        compose.onNodeWithText(text(R.string.nm_care_empty))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()

        selectTab("care_panel_bag", "care_tab_food")
        compose.onNodeWithTag(serveTag(Drink.ORANGE)).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(Drink.ORANGE), fixture.serves)
        assertTrue(fixture.buys.isEmpty())
        assertEquals(4, fixture.state.coins)
        assertEquals(mapOf(Drink.ORANGE to 1, Drink.BERRY to 1), fixture.state.stock)
        assertEquals(Drink.ORANGE, fixture.state.todayDrink)

        assertTaggedText("care_coin_value", "4")
        assertTaggedText("care_mood_value", text(R.string.nm_care_happy))
        compose.onNodeWithText(text(R.string.nm_care_today, text(R.string.nm_care_orange)))
            .performScrollTo().assertIsDisplayed()
        assertTaggedText(stockTag(Drink.ORANGE), text(R.string.nm_care_count, 1))
        compose.onNodeWithTag(serveTag(Drink.ORANGE)).performScrollTo().assertIsEnabled()
            .assertTextEquals(text(R.string.nm_care_replace)).performClick()
        compose.waitForIdle()
        assertEquals(Drink.ORANGE, fixture.state.todayDrink)
        assertEquals(mapOf(Drink.BERRY to 1), fixture.state.stock)
        assertEquals(4, fixture.state.coins)
        compose.onNodeWithTag(serveTag(Drink.ORANGE)).assertDoesNotExist()

        compose.onNodeWithTag(serveTag(Drink.BERRY)).performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf(Drink.ORANGE, Drink.ORANGE, Drink.BERRY), fixture.serves)
        assertEquals(Drink.BERRY, fixture.state.todayDrink)
        assertTrue(fixture.state.stock.isEmpty())
        assertEquals(4, fixture.state.coins)
    }

    @Test fun quickEntryUsesFoodStockAndThenShowsTheServedState() {
        val fixture = CareFixture(
            CareState(
                day = DAY,
                coins = 4,
                petted = true,
                stock = mapOf(Drink.ORANGE to 2, Drink.BERRY to 1),
            ),
        )
        showCare(fixture)

        compose.onNodeWithTag("care_quick_drink").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_quick").assertIsDisplayed()
        for (tab in listOf("care_tab_food", "care_tab_items", "care_tab_decor")) {
            compose.onNodeWithTag(tab).assertDoesNotExist()
        }
        assertTaggedText(stockTag(Drink.ORANGE), text(R.string.nm_care_count, 2))
        assertTaggedText(stockTag(Drink.BERRY), text(R.string.nm_care_count, 1))

        compose.onNodeWithTag(serveTag(Drink.BERRY)).performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(listOf(Drink.BERRY), fixture.serves)
        assertTrue(fixture.buys.isEmpty())
        assertEquals(4, fixture.state.coins)
        assertEquals(mapOf(Drink.ORANGE to 2), fixture.state.stock)
        assertEquals(Drink.BERRY, fixture.state.todayDrink)

        compose.onNodeWithTag(stockTag(Drink.BERRY)).assertDoesNotExist()
        assertTaggedText(stockTag(Drink.ORANGE), text(R.string.nm_care_count, 2))
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.nm_care_today, text(R.string.nm_care_berry)))
            .performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(text(R.string.nm_care_sip)).performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag(serveTag(Drink.ORANGE)).performScrollTo().assertIsEnabled()
            .assertTextEquals(text(R.string.nm_care_replace)).performClick()
        compose.waitForIdle()
        assertEquals(listOf(Drink.BERRY, Drink.ORANGE), fixture.serves)
        assertEquals(4, fixture.state.coins)
        assertEquals(mapOf(Drink.ORANGE to 1), fixture.state.stock)
        assertEquals(Drink.ORANGE, fixture.state.todayDrink)
        compose.onNodeWithText(text(R.string.nm_care_today, text(R.string.nm_care_orange)))
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun emptyFoodAndQuickOfferTheShopWhileItemsAndDecorAreEmpty() {
        val fixture = CareFixture(CareState(day = DAY))
        showCare(fixture)

        compose.onNodeWithTag("care_dock_bag").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_bag").assertIsDisplayed()
        selectTab("care_panel_bag", "care_tab_food")
        compose.onNodeWithText(text(R.string.nm_care_empty_food))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("care_go_shop").assertExists()

        selectTab("care_panel_bag", "care_tab_items")
        compose.onNodeWithText(text(R.string.nm_care_empty))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()

        selectTab("care_panel_bag", "care_tab_decor")
        compose.onNodeWithText(text(R.string.nm_care_empty))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("care_go_shop").assertDoesNotExist()

        selectTab("care_panel_bag", "care_tab_food")
        compose.onNodeWithTag("care_go_shop").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_shop").assertIsDisplayed()

        compose.onNodeWithTag("care_close").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_shop").assertDoesNotExist()

        compose.onNodeWithTag("care_quick_drink").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_quick").assertIsDisplayed()
        compose.onNodeWithText(text(R.string.nm_care_empty_food))
            .performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag("care_go_shop").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_shop").assertIsDisplayed()
        compose.onNodeWithTag("care_tab_drinks").assertExists()
        compose.onNodeWithTag("care_tab_clothes").assertExists()
    }

    @Test fun petTaskProgressFollowsPettingNotTheServedDrink() {
        val fixture = CareFixture(
            CareState(
                day = DAY,
                coins = 4,
                stock = mapOf(Drink.ORANGE to 1),
                todayDrink = Drink.ORANGE,
            ),
        )
        showCare(fixture)

        compose.onNodeWithTag("care_dock_tasks").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("care_panel_tasks").assertIsDisplayed()
        assertEquals(1, compose.onAllNodesWithTag("care_pet_task").fetchSemanticsNodes().size)
        assertTaggedText("care_task_pet_progress", text(R.string.nm_care_progress, 0, 1))
        compose.onNodeWithText(text(R.string.nm_care_pet))
            .performScrollTo()
            .assertIsDisplayed()

        compose.runOnIdle {
            fixture.state = fixture.state.copy(
                petted = true,
                coins = fixture.state.coins + PET_REWARD,
            )
        }
        compose.waitForIdle()

        assertTaggedText("care_task_pet_progress", text(R.string.nm_care_progress, 1, 1))
        compose.onNodeWithText(text(R.string.nm_care_done))
            .performScrollTo()
            .assertIsDisplayed()
        assertTaggedText("care_coin_value", (4 + PET_REWARD).toString())
        assertTaggedText("care_mood_value", text(R.string.nm_care_happy))
    }

    private fun showCare(fixture: CareFixture) {
        compose.setContent {
            MinisTheme(darkTheme = false) {
                CareContent(
                    state = fixture.state,
                    onBuy = fixture::buy,
                    onBuyAndServe = fixture::buyAndServe,
                    onServe = fixture::serve,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun assertTaggedText(tag: String, expected: String) {
        compose.waitForIdle()
        compose.onNodeWithTag(tag, useUnmergedTree = true).assertTextEquals(expected)
    }

    private fun selectTab(panelTag: String, tabTag: String) {
        compose.onNodeWithTag(panelTag).performScrollToNode(hasTestTag(tabTag))
        compose.onNodeWithTag(tabTag).performClick()
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int, vararg args: Any): String =
        context.getString(id, *args)

    private fun buyTag(drink: Drink) = "care_buy_${drink.name.lowercase()}"

    private fun buyAndServeTag(drink: Drink) = CareTags.buyAndServe(drink)

    private fun serveTag(drink: Drink) = "care_serve_${drink.name.lowercase()}"

    private fun stockTag(drink: Drink) = "care_stock_${drink.name.lowercase()}"

    private companion object {
        val DAY: LocalDate = LocalDate.of(2026, 1, 15)
    }
}

/**
 * In-memory stand-in for the store's accepted transitions, used only to feed a new [CareState]
 * back to [CareContent]. It deliberately contains no file, engine, coroutine or lifecycle access.
 */
private class CareFixture(initial: CareState) {
    var state by mutableStateOf(initial)
    val buys = mutableListOf<Drink>()
    val directBuys = mutableListOf<Drink>()
    val serves = mutableListOf<Drink>()

    fun buy(drink: Drink) {
        buys += drink
        check(state.coins >= drink.price) {
            "The HUD offered a purchase the care rules would reject"
        }
        val stock = state.stock.toMutableMap()
        stock[drink] = (stock[drink] ?: 0) + 1
        state = state.copy(
            coins = state.coins - drink.price,
            stock = stock,
        )
    }

    fun buyAndServe(drink: Drink) {
        directBuys += drink
        check(state.coins >= drink.price)
        state = state.copy(coins = state.coins - drink.price, todayDrink = drink)
    }

    fun serve(drink: Drink) {
        serves += drink
        val count = state.stock[drink] ?: 0
        check(count > 0) {
            "The HUD offered a serve the care rules would reject"
        }
        val stock = state.stock.toMutableMap()
        if (count == 1) stock.remove(drink) else stock[drink] = count - 1
        state = state.copy(stock = stock, todayDrink = drink)
    }
}
