package com.listener.presentation.components

import com.listener.presentation.theme.AppIcons
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.listener.presentation.theme.ListenerTheme
import com.listener.presentation.theme.pressFeedback

/**
 * 버튼은 두 가지뿐: 라임으로 채운 주요 버튼(화면당 하나), 헤어라인 테두리 보조 버튼.
 * 높이 52dp, 알약 모양, 그림자 없음.
 */
@Composable
fun ListenerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    style: ButtonStyle = ButtonStyle.Primary
) {
    val interactionSource = remember { MutableInteractionSource() }
    val buttonModifier = modifier
        .heightIn(min = 52.dp)
        .pressFeedback(interactionSource)
    val padding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)

    when (style) {
        ButtonStyle.Primary -> {
            Button(
                onClick = onClick,
                modifier = buttonModifier,
                enabled = enabled,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    disabledContentColor = MaterialTheme.colorScheme.outline
                ),
                elevation = null,
                contentPadding = padding,
                interactionSource = interactionSource
            ) {
                ButtonContent(icon = icon, text = text)
            }
        }
        ButtonStyle.Secondary, ButtonStyle.Outline -> {
            OutlinedButton(
                onClick = onClick,
                modifier = buttonModifier,
                enabled = enabled,
                shape = CircleShape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                contentPadding = padding,
                interactionSource = interactionSource
            ) {
                ButtonContent(icon = icon, text = text)
            }
        }
    }
}

@Composable
private fun ButtonContent(icon: ImageVector?, text: String) {
    if (icon != null) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
    }
    Text(text = text, style = MaterialTheme.typography.labelLarge)
}

enum class ButtonStyle {
    Primary, Secondary, Outline
}

@Preview(showBackground = true)
@Composable
private fun ListenerButtonPreview() {
    ListenerTheme {
        ListenerButton(
            text = "Play Now",
            onClick = {},
            icon = AppIcons.PlayArrow
        )
    }
}
