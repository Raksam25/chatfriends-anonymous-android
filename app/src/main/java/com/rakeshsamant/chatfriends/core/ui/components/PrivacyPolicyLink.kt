package com.rakeshsamant.chatfriends.core.ui.components

import com.rakeshsamant.chatfriends.BuildConfig
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler

/**
 * Opens the public privacy policy in the browser. Play requires the policy to be reachable from
 * inside the app. Renders nothing when no (https) URL is configured, which only happens in local
 * debug builds: release builds refuse to compile without one (see verifyReleaseConfig).
 */
@Composable
fun PrivacyPolicyLink(modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val url = BuildConfig.PRIVACY_POLICY_URL
    if (!url.startsWith("https://")) return
    val uriHandler = LocalUriHandler.current
    TextButton(
        onClick = { runCatching { uriHandler.openUri(url) } },
        modifier = modifier,
    ) { Text(stringResource(R.string.privacy_policy)) }
}
