package uk.jnna.chat.viewmodel

import uk.jnna.chat.model.SelectedAttachment

internal data class ConversationComposerSnapshot(
    val text: String = "",
    val attachments: List<SelectedAttachment> = emptyList(),
    val pdfPreviewProgress: Map<String, Pair<Int, Int>> = emptyMap(),
    val revision: Long = 0L,
    val textProjectionVersion: Long = 0L,
    val textProjectionExpectedText: String? = null,
    val loaded: Boolean = false,
)
