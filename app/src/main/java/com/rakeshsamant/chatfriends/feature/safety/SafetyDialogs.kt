package com.rakeshsamant.chatfriends.feature.safety

import androidx.compose.foundation.layout.Arrangement
import com.rakeshsamant.chatfriends.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

val ReportReasons = listOf("Harassment", "Spam", "Fake profile", "Underage user", "Inappropriate content", "Other")

@Composable
fun BlockUserDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.block_this_user)) },
        text = { Text(stringResource(R.string.they_wont_be_able_to)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.block)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportUserDialog(
    onSubmit: (reason: String, description: String, attachRecentMessages: Boolean) -> Unit,
    onDismiss: () -> Unit,
    /** Hide the evidence checkbox when there is no chat to attach messages from. */
    showAttachOption: Boolean = true,
) {
    var reason by remember { mutableStateOf(ReportReasons.first()) }
    var description by remember { mutableStateOf("") }
    var attach by remember { mutableStateOf(true) }
    var expanded by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.report_user)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                    OutlinedTextField(
                        value = reason,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.reason)) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth(),
                    )
                    ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        ReportReasons.forEach { r ->
                            DropdownMenuItem(
                                text = { Text(r) },
                                onClick = { reason = r; expanded = false },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.description_optional)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (showAttachOption) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = attach, onCheckedChange = { attach = it })
                        Text(
                            stringResource(R.string.attach_evidence),
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(reason, description.trim(), attach && showAttachOption) }) { Text(stringResource(R.string.submit)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
