package cz.vymak.lampyris.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Lampyris shapes: crisp fintech corners. Cards are 16 dp (`large`: the screens' cards, the kit's StatCard and
 * InfoBanner, the FAB); big hero and chart cards, dialogs and bottom sheets 20 dp (`extraLarge`, kit HeroCard); inner
 * tiles and Material's own default `Card` 12 dp (`medium`); chips and small badges 10 dp (`small`); text fields and
 * menus 8 dp (`extraSmall`). Nested shapes stay smaller than the card around them.
 */
val LampyrisShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)
