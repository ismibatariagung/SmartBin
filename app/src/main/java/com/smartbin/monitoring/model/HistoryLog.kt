package com.smartbin.monitoring.model

data class HistoryLog(
    val id: String = "",
    val status: String = "",
    val gasPpm: Double = 0.0,
    val timestamp: Long = 0L,
    val note: String = "",
    val binType: String = "indoor",
    val fillPercent: Int = 0,
    val distanceCm: Double = 0.0
)