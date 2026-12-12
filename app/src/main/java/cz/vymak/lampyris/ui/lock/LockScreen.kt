package cz.vymak.lampyris.ui.lock

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cz.vymak.lampyris.R
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.ui.theme.DeepBase
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import cz.vymak.lampyris.ui.theme.SurfaceElevated
import kotlinx.coroutines.delay

/** Pause before the automatic prompt, so it does not cover the lock screen while it is still appearing. */
private const val AutoPromptDelayMillis = 200L

/**
 * Full-screen app lock. Prompts for biometrics or the device screen lock once when it appears (after the activity is
 * resumed) and then offers an "Odemknout" button. Calls [onUnlocked] after a successful authentication, and also
 * when the device has no screen lock at all (the lock cannot work then, so it never traps the user).
 *
 * Needs a [FragmentActivity] host (MainActivity is one) because [BiometricPrompt] does.
 */
@Composable
fun LockScreen(
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = (LocalActivity.current as? FragmentActivity) ?: context.findFragmentActivity()
    val currentOnUnlocked by rememberUpdatedState(onUnlocked)

    var message by remember { mutableStateOf<String?>(null) }
    // Only used to cancel a prompt that is still open when the screen goes away. A second authenticate() call
    // while the prompt shows is harmless (BiometricPrompt ignores it), so this never blocks the button.
    var promptActive by remember { mutableStateOf(false) }

    val promptTitle = stringResource(R.string.lock_prompt_title)
    val promptSubtitle = stringResource(R.string.lock_prompt_subtitle)

    // Re-created with the activity after a configuration change, which also re-attaches the callback to a prompt
    // that is still showing (BiometricPrompt keeps it in an activity-scoped ViewModel).
    val prompt = remember(activity) {
        activity?.let { host ->
            BiometricPrompt(
                host,
                ContextCompat.getMainExecutor(host),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        promptActive = false
                        message = null
                        currentOnUnlocked()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        promptActive = false
                        when (errorCode) {
                            // The user closed the prompt or the system dismissed it (e.g. the app went to the
                            // background): just stay on the lock screen, no message.
                            BiometricPrompt.ERROR_USER_CANCELED,
                            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                            BiometricPrompt.ERROR_CANCELED,
                            -> message = null

                            // No way to authenticate on this device (screen lock removed meanwhile): do not trap
                            // the user behind a lock that can never open.
                            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
                            BiometricPrompt.ERROR_NO_BIOMETRICS,
                            BiometricPrompt.ERROR_HW_NOT_PRESENT,
                            -> if (isDeviceLockAvailable(host)) {
                                message = errString.toString()
                            } else {
                                message = null
                                currentOnUnlocked()
                            }

                            // Lockout, timeout, hardware busy, ...: the system text is already localized.
                            else -> message = errString.toString()
                        }
                    }
                },
            )
        }
    }

    // Prompt automatically once per appearance, as soon as the activity is resumed and the lock screen has settled
    // (splash exit, fade-in). rememberSaveable keeps a rotation from prompting a second time while the first prompt
    // (which survives the rotation) is still open. A tap on the button counts as the prompt too.
    var autoPrompted by rememberSaveable { mutableStateOf(false) }

    val authenticate: () -> Unit = authenticate@{
        autoPrompted = true
        if (!isDeviceLockAvailable(context) || prompt == null) {
            // No screen lock on the device (or, impossible in the app, no FragmentActivity host): nothing to verify.
            currentOnUnlocked()
            return@authenticate
        }
        message = null
        promptActive = true
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(promptTitle)
                .setSubtitle(promptSubtitle)
                .setAllowedAuthenticators(appLockAuthenticators())
                .setConfirmationRequired(false)
                .build(),
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!autoPrompted) {
                delay(AutoPromptDelayMillis)
                if (!autoPrompted) authenticate()
            }
        }
    }

    DisposableEffect(prompt) {
        onDispose {
            if (prompt != null && promptActive && activity?.isChangingConfigurations == false) {
                prompt.cancelAuthentication()
            }
        }
    }

    // Back on the lock screen leaves the app instead of navigating the (hidden) content behind it.
    BackHandler { activity?.moveTaskToBack(true) }

    LockScreenContent(
        message = message,
        onUnlock = authenticate,
        modifier = modifier,
    )
}

/** Stateless lock screen layout: app mark, title, optional error message and the unlock button. */
@Composable
fun LockScreenContent(
    message: String?,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier.fillMaxSize(), color = colors.surface) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to colors.primaryContainer.copy(alpha = 0.55f),
                        0.55f to colors.surface,
                        1f to colors.surface,
                    ),
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.weight(1f))
                LockedAppMark(size = 112.dp)
                Spacer(Modifier.height(32.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.lock_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 360.dp),
                )
                AnimatedVisibility(
                    visible = message != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    LockMessage(text = message.orEmpty())
                }
                Spacer(Modifier.weight(1.2f))
                Button(
                    onClick = onUnlock,
                    contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    modifier = Modifier
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize),
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(
                        text = stringResource(R.string.lock_unlock),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun LockMessage(text: String) {
    Row(
        modifier = Modifier
            .padding(top = 20.dp)
            .widthIn(max = 360.dp)
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/** Size of the splash artwork relative to the mark's circle: the firefly then fills about 85 % of the circle. */
private const val SPLASH_ART_SCALE = 1.3f

/**
 * The Lampyris firefly (splash artwork) on a deep petrol circle with a small lock badge. Decorative. The circle keeps
 * the brand colours in both themes because the glowing artwork is drawn for the dark brand background.
 */
@Composable
private fun LockedAppMark(size: Dp, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(size + 8.dp)) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .size(size)
                .shadow(elevation = 12.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(SurfaceElevated, DeepBase))),
            contentAlignment = Alignment.Center,
        ) {
            // The artwork has a transparent margin around the firefly (it is made for the splash screen's 2/3 circle
            // mask): draw it larger than the circle and let the circle clip the empty margin.
            Image(
                painter = painterResource(R.drawable.ic_splash_lampyris),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.requiredSize(size * SPLASH_ART_SCALE),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .offset(x = (-2).dp, y = (-2).dp)
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .padding(3.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

internal tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

@Preview(name = "Lock screen", showBackground = true)
@Composable
private fun LockScreenPreview() {
    LampyrisTheme(themeMode = ThemeMode.LIGHT, dynamicColor = false) {
        LockScreenContent(message = null, onUnlock = {})
    }
}

@Preview(name = "Lock screen, error, dark", showBackground = true)
@Composable
private fun LockScreenErrorPreview() {
    LampyrisTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
        LockScreenContent(
            message = "Příliš mnoho pokusů. Zkuste to znovu později.",
            onUnlock = {},
        )
    }
}
