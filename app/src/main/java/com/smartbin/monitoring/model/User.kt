package com.smartbin.monitoring.model

data class User(
    val uid: String = "",
    val name: String = "",
    val role: String = "",         // "homeowner" atau "officer"
    val binIds: List<String> = emptyList(),  // daftar semua bin milik user (multi-device)
    // Info profil untuk auto-fill saat tambah alat baru
    val ownerName: String = "",
    val houseNumber: String = "",
    val location: String = ""
)
