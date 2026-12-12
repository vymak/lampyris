package cz.vymak.lampyris.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/*
 * Shared elements between screens: an element with the same key on the screen that is left and on the one that opens
 * morphs from one place and size to the other (the transaction icon of a list row grows into the big icon of the
 * detail). AppNavHost provides the scopes; outside of it (previews, a screen without them) the modifier does nothing.
 */

/** The SharedTransitionLayout around the NavHost. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The enter/exit animation of the current destination. */
val LocalNavAnimatedScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/** Makes the destination's animation available to [sharedElementOrSelf] inside [content]. */
@Composable
fun ProvideNavAnimatedScope(scope: AnimatedVisibilityScope, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalNavAnimatedScope provides scope, content = content)
}

/** This element shared under [key] with the other screen of a navigation, or unchanged without the scopes. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedElementOrSelf(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val animated = LocalNavAnimatedScope.current ?: return this
    return with(shared) {
        this@sharedElementOrSelf.sharedElement(rememberSharedContentState(key), animatedVisibilityScope = animated)
    }
}

/** Key of a transaction group's type icon (list row ↔ detail header). */
fun transactionIconKey(groupId: String): String = "transaction-icon-$groupId"
