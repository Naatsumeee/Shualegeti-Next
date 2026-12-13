package top.naatsumeee.shua.next.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import top.naatsumeee.shua.next.data.NextHost
import java.io.File

@Composable
fun rememberQuestionImageFiles(questionUuid: String): List<File> {
    val files by produceState(initialValue = emptyList(), key1 = questionUuid) {
        value = if (NextHost.isInitialized) {
            NextHost.container.assetStore.getQuestionImageFiles(questionUuid)
        } else {
            emptyList()
        }
    }
    return files
}
