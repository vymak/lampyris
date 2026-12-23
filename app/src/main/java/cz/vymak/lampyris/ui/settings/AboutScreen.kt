package cz.vymak.lampyris.ui.settings

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import cz.vymak.lampyris.BuildConfig
import cz.vymak.lampyris.R
import cz.vymak.lampyris.billing.PlusAccess
import cz.vymak.lampyris.ui.components.CircleIcon
import cz.vymak.lampyris.ui.plus.PlusBadge
import cz.vymak.lampyris.ui.plus.rememberPlusAccess
import cz.vymak.lampyris.ui.theme.LampyrisTheme
import kotlinx.coroutines.launch

private const val FIREFLY_WEBSITE = "https://www.firefly-iii.org"
private const val AUTHOR_NAME = "Libor Vymětalík"
private const val AUTHOR_EMAIL = "info@vymak.cz"
private const val KOFI_URL = "https://ko-fi.com/vymak"
private const val BUY_ME_A_COFFEE_URL = "https://buymeacoffee.com/vymetalikl5"

/** An open-source library credit: display name, Czech purpose, licence (all string resources). */
private data class LibraryCredit(@StringRes val name: Int, @StringRes val purpose: Int, @StringRes val license: Int)

private val Libraries = listOf(
    LibraryCredit(R.string.about_lib_compose_name, R.string.about_lib_compose_text, R.string.about_license_apache),
    LibraryCredit(R.string.about_lib_androidx_name, R.string.about_lib_androidx_text, R.string.about_license_apache),
    LibraryCredit(R.string.about_lib_kotlin_name, R.string.about_lib_kotlin_text, R.string.about_license_apache),
    LibraryCredit(R.string.about_lib_network_name, R.string.about_lib_network_text, R.string.about_license_apache),
    LibraryCredit(R.string.about_lib_icons_name, R.string.about_lib_icons_text, R.string.about_license_apache),
)

/**
 * About the app: brand, version, description with a link to the project website (www.lampyris.app, the English page
 * in English), "unofficial client" note with a link to Firefly III, author with a
 * clickable e-mail and Ko-fi and Buy Me a Coffee links to support development, privacy (a link to the privacy policy
 * on the website, then the optional Google AI features and the rest), libraries.
 */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    AboutContent(appVersion = BuildConfig.VERSION_NAME, plusOwned = rememberPlusAccess() == PlusAccess.OWNED, onBack = onBack)
}

/** Stateless About screen (previewable). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutContent(
    appVersion: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    plusOwned: Boolean = false,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val layoutDirection = LocalLayoutDirection.current
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // openUri throws when no app can handle the link (no browser or no mail app): say so instead of crashing.
    val openLink: (url: String, failureMessage: String) -> Unit = { url, failureMessage ->
        runCatching { uriHandler.openUri(url) }.onFailure {
            scope.launch { snackbarHostState.showSnackbar(failureMessage) }
        }
    }
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection) + 16.dp,
                    end = innerPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item(key = "hero") {
                    AboutHero(
                        appVersion = appVersion,
                        plusOwned = plusOwned,
                        onOpenWebsite = {
                            openLink(
                                resources.getString(R.string.about_website_url),
                                resources.getString(R.string.about_browser_unavailable),
                            )
                        },
                    )
                }
                item(key = "unofficial") {
                    UnofficialCard(
                        onOpenWebsite = {
                            openLink(FIREFLY_WEBSITE, resources.getString(R.string.about_browser_unavailable))
                        },
                    )
                }
                item(key = "author") {
                    SettingsSection(title = stringResource(R.string.about_section_author)) {
                        SettingsItem(title = AUTHOR_NAME, icon = Icons.Rounded.Person)
                        SettingsItem(
                            title = AUTHOR_EMAIL,
                            icon = Icons.Rounded.Email,
                            onClick = {
                                openLink(
                                    "mailto:" + AUTHOR_EMAIL,
                                    resources.getString(R.string.about_email_unavailable, AUTHOR_EMAIL),
                                )
                            },
                            onClickLabel = stringResource(R.string.about_author_email_action),
                            titleColor = MaterialTheme.colorScheme.primary,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_support_kofi_title),
                            icon = Icons.Rounded.VolunteerActivism,
                            supporting = stringResource(R.string.about_support_kofi_link),
                            onClick = {
                                openLink(KOFI_URL, resources.getString(R.string.about_browser_unavailable))
                            },
                            onClickLabel = stringResource(R.string.about_support_kofi_action),
                            titleColor = MaterialTheme.colorScheme.primary,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_support_bmc_title),
                            icon = Icons.Rounded.LocalCafe,
                            supporting = stringResource(R.string.about_support_bmc_link),
                            onClick = {
                                openLink(BUY_ME_A_COFFEE_URL, resources.getString(R.string.about_browser_unavailable))
                            },
                            onClickLabel = stringResource(R.string.about_support_bmc_action),
                            titleColor = MaterialTheme.colorScheme.primary,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                item(key = "privacy") {
                    SettingsSection(title = stringResource(R.string.about_section_privacy)) {
                        // Google Play wants the privacy policy linked inside the app too, not only in the listing.
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_policy_title),
                            icon = Icons.Rounded.PrivacyTip,
                            supporting = stringResource(R.string.about_privacy_policy_link),
                            onClick = {
                                openLink(
                                    resources.getString(R.string.about_privacy_policy_url),
                                    resources.getString(R.string.about_browser_unavailable),
                                )
                            },
                            onClickLabel = stringResource(R.string.about_privacy_policy_action),
                            titleColor = MaterialTheme.colorScheme.primary,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_server_title),
                            icon = Icons.Rounded.Dns,
                            supporting = stringResource(R.string.about_privacy_server_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_token_title),
                            icon = Icons.Rounded.EnhancedEncryption,
                            supporting = stringResource(R.string.about_privacy_token_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_notifications_title),
                            icon = Icons.Rounded.Notifications,
                            supporting = stringResource(R.string.about_privacy_notifications_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_widget_title),
                            icon = Icons.Rounded.Widgets,
                            supporting = stringResource(R.string.about_privacy_widget_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_watch_title),
                            icon = Icons.Rounded.Watch,
                            supporting = stringResource(R.string.about_privacy_watch_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_mail_title),
                            icon = Icons.Rounded.Email,
                            supporting = stringResource(R.string.about_privacy_mail_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_payments_title),
                            icon = Icons.Rounded.CreditCard,
                            supporting = stringResource(R.string.about_privacy_payments_text),
                        )
                        SettingsItem(
                            title = stringResource(R.string.about_privacy_ai_title),
                            icon = Icons.Rounded.AutoAwesome,
                            supporting = stringResource(R.string.about_privacy_ai_text),
                        )
                    }
                }
                item(key = "libraries") {
                    SettingsSection(title = stringResource(R.string.about_section_libraries)) {
                        Libraries.forEach { library ->
                            SettingsItem(
                                title = stringResource(library.name),
                                icon = Icons.Rounded.Code,
                                supporting = stringResource(library.purpose) + " · " + stringResource(library.license),
                                iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                iconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutHero(appVersion: String, plusOwned: Boolean, onOpenWebsite: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Decorative: the app name follows as text.
        Image(
            painter = painterResource(R.drawable.ic_splash_lampyris),
            contentDescription = null,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .height(120.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = stringResource(R.string.about_subtitle),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ) {
                Text(
                    text = stringResource(R.string.about_version, appVersion),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            if (plusOwned) PlusBadge()
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.about_description),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .widthIn(max = 480.dp)
                .padding(horizontal = 8.dp),
        )
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = onOpenWebsite,
            contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
        ) {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.about_website_link))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = stringResource(R.string.about_open_website),
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
        }
    }
}

@Composable
private fun UnofficialCard(onOpenWebsite: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircleIcon(
                    icon = Icons.Rounded.Info,
                    contentDescription = null,
                    size = 40.dp,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = stringResource(R.string.about_unofficial_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(R.string.about_unofficial_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            TextButton(
                onClick = onOpenWebsite,
                contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.about_firefly_link))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = stringResource(R.string.about_open_firefly_web),
                    modifier = Modifier.size(ButtonDefaults.IconSize),
                )
            }
        }
    }
}

// ---- Previews ----

@Preview(name = "About", showBackground = true, heightDp = 1400)
@Composable
private fun AboutPreview() {
    LampyrisTheme(dynamicColor = false) {
        AboutContent(appVersion = "0.1.0", onBack = {})
    }
}

@Preview(name = "About (dark)", showBackground = true, heightDp = 1400, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AboutDarkPreview() {
    LampyrisTheme(dynamicColor = false) {
        AboutContent(appVersion = "0.1.0", onBack = {})
    }
}
