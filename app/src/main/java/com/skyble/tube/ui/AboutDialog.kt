package com.skyble.tube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skyble.tube.R
import com.skyble.tube.UpdateCheckUiState
import com.skyble.tube.data.AppUpdater
import com.skyble.tube.ui.theme.SkybleColors

@Composable
fun AboutDialog(
    appVersion: String,
    updateState: UpdateCheckUiState,
    onCheckUpdates: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SkybleColors.Surface,
        title = {
            Column {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    color = SkybleColors.Ink
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "ভার্সন $appVersion",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SkybleColors.Muted
                )
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.about_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SkybleColors.Muted
                )
                Spacer(modifier = Modifier.height(8.dp))

                AboutLinkRow(
                    label = stringResource(R.string.about_website),
                    value = "skyble.pages.dev",
                    tag = "about_link_website",
                    onClick = { AppUpdater.open(context, AppUpdater.SITE) }
                )
                AboutLinkRow(
                    label = stringResource(R.string.about_email),
                    value = AppUpdater.MAIL,
                    tag = "about_link_email",
                    onClick = { AppUpdater.open(context, "mailto:${AppUpdater.MAIL}") }
                )
                AboutLinkRow(
                    label = stringResource(R.string.about_github),
                    value = "github.com/skyble-software",
                    tag = "about_link_github",
                    onClick = { AppUpdater.open(context, AppUpdater.ORG) }
                )

                if (updateState !is UpdateCheckUiState.Idle) {
                    Spacer(modifier = Modifier.height(14.dp))
                    val (statusMsg, statusColor) = when (updateState) {
                        UpdateCheckUiState.Idle -> "" to SkybleColors.Muted
                        UpdateCheckUiState.Checking ->
                            stringResource(R.string.about_searching_github) to SkybleColors.Muted
                        UpdateCheckUiState.Failed ->
                            stringResource(R.string.about_update_failed) to SkybleColors.Bad
                        UpdateCheckUiState.UpToDate ->
                            stringResource(R.string.about_up_to_date) to SkybleColors.Emerald
                        is UpdateCheckUiState.Available ->
                            "নতুন ভার্সন ${updateState.version} এসেছে।" to SkybleColors.Ink
                    }
                    Text(
                        text = statusMsg,
                        fontSize = 13.sp,
                        color = statusColor,
                        modifier = Modifier.testTag("about_update_status")
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isChecking = updateState is UpdateCheckUiState.Checking
                    val buttonText = when (updateState) {
                        UpdateCheckUiState.Checking -> stringResource(R.string.about_checking)
                        UpdateCheckUiState.Idle -> stringResource(R.string.about_check_update)
                        else -> stringResource(R.string.about_check_again)
                    }
                    PillActionChip(
                        text = buttonText,
                        backgroundColor = SkybleColors.SurfaceMuted,
                        textColor = SkybleColors.Ink,
                        enabled = !isChecking,
                        modifier = Modifier.testTag("about_check_update_button"),
                        onClick = onCheckUpdates
                    )

                    if (updateState is UpdateCheckUiState.Available) {
                        PillActionChip(
                            text = stringResource(R.string.about_download_update),
                            backgroundColor = SkybleColors.Brand,
                            textColor = Color.White,
                            modifier = Modifier.testTag("about_download_update_button"),
                            onClick = {
                                AppUpdater.open(
                                    context,
                                    updateState.apkUrl ?: AppUpdater.RELEASES
                                )
                            }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("about_close_button")
            ) {
                Text(
                    text = stringResource(R.string.action_close),
                    color = SkybleColors.BrandGlow,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    )
}

@Composable
private fun AboutLinkRow(
    label: String,
    value: String,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = SkybleColors.Muted,
            modifier = Modifier.width(76.dp)
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = SkybleColors.BrandGlow
        )
    }
}

@Composable
fun PillActionChip(
    text: String,
    backgroundColor: Color,
    textColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(20.dp))
            .background(if (enabled) backgroundColor else backgroundColor.copy(alpha = 0.5f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            maxLines = 1
        )
    }
}
