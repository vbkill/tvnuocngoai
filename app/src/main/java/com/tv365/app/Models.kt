package com.tv365.app

data class Channel(
    val name: String,
    val tvgId: String,
    val logo: String,
    val group: String,
    val url: String,
    val backupUrls: List<String> = emptyList()
)

data class EpgProgram(
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val desc: String
)
