package com.listener.presentation.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.listener.presentation.theme.ListenerTheme

@Composable
fun RecordingDeleteWarningDialog(
    recordingCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("녹음이 지워집니다") },
        text = {
            Text(
                "청크를 다시 나누면 경계가 바뀐 청크의 녹음이 지워집니다.\n" +
                "저장된 녹음은 ${recordingCount}개입니다.\n\n" +
                "그래도 바꾸시겠습니까?"
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("바꾸기")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("취소")
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
private fun RecordingDeleteWarningDialogPreview() {
    ListenerTheme {
        RecordingDeleteWarningDialog(
            recordingCount = 5,
            onConfirm = {},
            onDismiss = {}
        )
    }
}
