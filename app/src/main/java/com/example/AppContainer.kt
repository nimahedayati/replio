package com.example

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.SecureConfigStore
import com.example.data.remote.OpenAiCompatibleClient
import com.example.data.repository.AssistantRepository
import com.example.messenger.MessengerRegistry

/**
 * Simple manual dependency container scoped to the Application lifecycle.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AppDatabase = AppDatabase.getInstance(appContext)
    val configStore: SecureConfigStore = SecureConfigStore(appContext)
    val apiClient: OpenAiCompatibleClient = OpenAiCompatibleClient()
    val messengerRegistry: MessengerRegistry = MessengerRegistry()

    val repository: AssistantRepository = AssistantRepository(
        personaDao = database.personaDao(),
        contactDao = database.contactMemoryDao(),
        chatMessageDao = database.chatMessageDao(),
        historyDao = database.draftHistoryDao(),
        configStore = configStore,
        apiClient = apiClient
    )
}
