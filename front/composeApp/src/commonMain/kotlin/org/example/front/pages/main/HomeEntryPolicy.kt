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

fun homeQuickEntries(): List<HomeQuickEntry> = listOf(
    HomeQuickEntry(
        id = HomeQuickEntryId.Photo,
        title = "拍照解题",
        description = "拍题或追加解答"
    ),
    HomeQuickEntry(
        id = HomeQuickEntryId.Recite,
        title = "背诵检查",
        description = "录音并查看遗漏"
    ),
    HomeQuickEntry(
        id = HomeQuickEntryId.WrongBook,
        title = "错题推荐",
        description = "复盘错题与练习"
    ),
    HomeQuickEntry(
        id = HomeQuickEntryId.Plan,
        title = "学习计划",
        description = "查看今天的安排"
    )
)

fun homePriorityActions(): List<HomePriorityAction> = listOf(
    HomePriorityAction(
        id = HomePriorityActionId.WrongBook,
        label = "先复盘错题"
    ),
    HomePriorityAction(
        id = HomePriorityActionId.Plan,
        label = "继续今日计划"
    )
)
