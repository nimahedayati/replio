package com.example.messenger

/**
 * Central registry for supported messenger adapters.
 * Phase 1 registers TelegramAdapter only.
 */
class MessengerRegistry(
    adapters: List<MessengerAdapter> = listOf(TelegramAdapter(), GoogleMessagesAdapter())
) {
    private val adapterList: List<MessengerAdapter> = adapters

    fun findAdapter(packageName: String?): MessengerAdapter? {
        if (packageName.isNullOrBlank()) return null
        return adapterList.firstOrNull { it.supportsPackage(packageName) }
    }

    fun allSupportedPackages(): Set<String> =
        adapterList.flatMap { it.supportedPackages }.toSet()

    fun registeredAdapters(): List<MessengerAdapter> = adapterList
}
