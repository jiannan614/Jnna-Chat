package uk.jnna.chat.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import uk.jnna.chat.data.AutoBackupManager
import uk.jnna.chat.data.SettingsManager
import uk.jnna.chat.automation.ConversationExecutionCoordinator
import uk.jnna.chat.data.local.ChatDao
import uk.jnna.chat.data.local.ChatDatabase
import uk.jnna.chat.data.repository.ConversationRepository
import uk.jnna.chat.data.repository.ConversationSettingsTransferCoordinator
import uk.jnna.chat.data.repository.SettingsRepository

class ChatViewModelFactory(
    private val application: Application,
    private val database: ChatDatabase,
    private val chatDao: ChatDao,
    private val settingsManager: SettingsManager,
    private val context: Context,
    private val autoBackupManager: AutoBackupManager,
    private val conversationRepository: ConversationRepository,
    private val settingsRepository: SettingsRepository,
    private val conversationSettingsTransfers: ConversationSettingsTransferCoordinator,
    private val startProcessServices: () -> Unit,
    private val providerRegistry: ProviderRegistry,
    private val conversationExecutionCoordinator: ConversationExecutionCoordinator,
    private val conversationStateRegistry: ConversationStateRegistry,
    private val chatRuntime: ChatRuntime,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(ChatViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return ChatViewModel(
                application, database, chatDao, settingsManager, context,
                autoBackupManager, conversationRepository, settingsRepository,
                conversationSettingsTransfers, startProcessServices, providerRegistry,
                conversationExecutionCoordinator, conversationStateRegistry,
                chatRuntime,
            ) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
