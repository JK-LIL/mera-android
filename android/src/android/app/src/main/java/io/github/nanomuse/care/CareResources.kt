package io.github.nanomuse.care

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.openminis.app.R

/**
 * The care drinks' artwork and localized names. The `Drink` enum and its storage ids live in
 * the same package; this file only maps each entry to the resources that ship with it. The
 * header cup, the care HUD and the shop all read these, so a new drink is added in one place.
 */

@get:DrawableRes
val Drink.artRes: Int
    get() = when (this) {
        Drink.ORANGE -> R.drawable.mera_care_orange
        Drink.BOBA -> R.drawable.mera_care_boba
        Drink.BERRY -> R.drawable.mera_care_berry
        Drink.MATCHA -> R.drawable.mera_care_matcha
    }

@get:StringRes
val Drink.nameRes: Int
    get() = when (this) {
        Drink.ORANGE -> R.string.nm_care_orange
        Drink.BOBA -> R.string.nm_care_boba
        Drink.BERRY -> R.string.nm_care_berry
        Drink.MATCHA -> R.string.nm_care_matcha
    }
