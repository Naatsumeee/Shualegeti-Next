package top.naatsumeee.shua.next.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.naatsumeee.shua.next.contract.SlotAction
import top.naatsumeee.shua.next.ui.theme.shuaColors

/**
 * 声明式 UI 扩展插槽条：无插件挂载时完全不占空间、零渲染开销。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UiSlotBar(
    actions: List<SlotAction>,
    onActionClick: (SlotAction) -> Unit,
    modifier: Modifier = Modifier
) {
    if (actions.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        actions.forEach { action ->
            FilledTonalButton(
                onClick = { onActionClick(action) },
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = 32.dp)
            ) {
                Text(
                    text = action.title,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}
