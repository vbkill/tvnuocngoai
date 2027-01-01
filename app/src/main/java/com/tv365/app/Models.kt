package com.tv365.app

data class Channel(
    val name: String,
    val tvgId: String,
    val logo: String,
    val group: String,
    val url: String,
    val backupUrls: List<String> = emptyList(),
    val headerMap: Map<String, Map<String, String>> = emptyMap()
)

data class EpgProgram(
    val startMs: Long,
    val stopMs: Long,
    val title: String,
    val desc: String
)
