package com.music.comet.access

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.music.comet.R
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.UUID

/**
 * Self-serve active device session view with explicit confirmation before signing out the other device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceHandoffSheet(
    userAccess: UserAccess?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val deviceLabel = userAccess?.boundDeviceName?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.session_handoff_unknown_device)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.session_handoff_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.session_handoff_current, deviceLabel),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                userAccess?.deviceBoundAt?.let { boundAt ->
                    Text(
                        text = stringResource(
                            R.string.session_handoff_since,
                            formatExpiryTimestamp(boundAt),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                onClick = { confirming = true },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(stringResource(R.string.session_handoff_sign_out_other))
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.session_handoff_confirm_title)) },
            text = { Text(stringResource(R.string.session_handoff_confirm_body, deviceLabel)) },
            confirmButton = {
                Button(
                    onClick = {
                        confirming = false
                        busy = true
                        scope.launch {
                            val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                            val ok = if (uid.isNotBlank()) {
                                runCatching {
                                    val dbId = context.getString(R.string.firestore_database_id).trim()
                                    val db = if (dbId.isEmpty() || dbId == "(default)") {
                                        FirebaseFirestore.getInstance()
                                    } else {
                                        FirebaseFirestore.getInstance(dbId)
                                    }
                                    val newSessionId = "sess_${UUID.randomUUID().toString().replace("-", "")}"
                                    val deviceId = DeviceIdentity.getDeviceId(context)
                                    val deviceName = DeviceIdentity.getDeviceName().take(80)
                                    db.collection("user_access").document(uid).update(
                                        mapOf(
                                            "activeSessionId" to newSessionId,
                                            "boundDeviceId" to deviceId,
                                            "boundDeviceName" to deviceName,
                                            "deviceBoundAt" to FieldValue.serverTimestamp(),
                                            "updatedAt" to FieldValue.serverTimestamp(),
                                        ),
                                    ).await()
                                }.isSuccess
                            } else false
                            busy = false
                            Toast.makeText(
                                context,
                                context.getString(
                                    if (ok) R.string.session_handoff_done else R.string.session_handoff_failed,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                            if (ok) onDismiss()
                        }
                    },
                ) { Text(stringResource(R.string.session_handoff_sign_out_other)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}
