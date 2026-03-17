package org.example.front.pages.main

enum class HomeQuickEntryId {
    Photo,
    Recite,
    WrongBook,
    Plan
}

data class HomeQuickEntry(
    val id: HomeQuickEntryId,
    val title: String,
    val description: String
)

enum class HomePriorityActionId {
    WrongBook,
    Plan
}

data class HomePriorityAction(
    val id: HomePriorityActionId,
    val label: String
)

fun homeQuickEntries(): List<HomeQuickEntry> = emptyList()

fun homePriorityActions(): List<HomePriorityAction> = emptyList()
