package com.smartbin.monitoring.model

data class TrashBin(
    val id: String = "",
    val ownerName: String = "",
    val location: String = "",
    val houseNumber: String = "",
    val type: String = "indoor",
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val gasPpm: Double = 0.0,
    val distanceCm: Double = 0.0,
    val fillPercent: Int = 0,
    val status: String = "AMAN",
    val lastUpdated: Long = 0L,
    val ownerUid: String = "",
    val adcValue: Int = 0,
    val isConfigured: Boolean = true
)