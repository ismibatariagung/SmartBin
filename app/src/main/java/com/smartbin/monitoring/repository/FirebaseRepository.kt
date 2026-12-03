package com.smartbin.monitoring.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.smartbin.monitoring.model.HistoryLog
import com.smartbin.monitoring.model.TrashBin
import com.smartbin.monitoring.model.User

class FirebaseRepository {

    private val auth = FirebaseAuth.getInstance()
    private val db   = FirebaseDatabase.getInstance().reference

    // =====================
    // AUTH
    // =====================
    fun login(
        email: String,
        password: String,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        auth.signInWithEmailAndPassword(email, password)
            .addOnSuccessListener { onSuccess(it.user?.uid ?: "") }
            .addOnFailureListener { onError(it.message ?: "Login gagal") }
    }

    fun getCurrentUid() = auth.currentUser?.uid
    fun logout()        = auth.signOut()

    // =====================
    // USER — READ
    // =====================
    fun getUser(uid: String, onResult: (User?) -> Unit) {
        db.child("users").child(uid)
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) { onResult(null); return }

                    // bin_ids disimpan sebagai map { "bin_xxx": true } di Firebase
                    val binIds = snapshot.child("bin_ids").children
                        .mapNotNull { it.key }
                        .filter { it.isNotEmpty() }

                    val user = User(
                        uid         = uid,
                        name        = snapshot.child("name").getValue(String::class.java) ?: "",
                        role        = snapshot.child("role").getValue(String::class.java) ?: "",
                        binIds      = binIds,
                        ownerName   = snapshot.child("owner_name").getValue(String::class.java) ?: "",
                        houseNumber = snapshot.child("house_number").getValue(String::class.java) ?: "",
                        location    = snapshot.child("location").getValue(String::class.java) ?: ""
                    )
                    onResult(user)
                }
                override fun onCancelled(error: DatabaseError) { onResult(null) }
            })
    }

    // =====================
    // USER — UPDATE PROFILE
    // Simpan info profil agar auto-fill saat tambah alat berikutnya
    // =====================
    fun updateUserProfile(
        uid: String,
        ownerName: String,
        houseNumber: String,
        location: String,
        onDone: (Boolean) -> Unit
    ) {
        val updates = mapOf(
            "owner_name"   to ownerName,
            "house_number" to houseNumber,
            "location"     to location
        )
        db.child("users").child(uid).updateChildren(updates)
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { onDone(false) }
    }

    // =====================
    // BIN — READ (realtime, semua bin milik user)
    // Memantau users/{uid}/bin_ids sehingga alat yang baru ditambah / dilepas
    // langsung ikut terpantau tanpa membuka ulang layar.
    // Semua callback Firebase berjalan di main thread.
    // =====================
    fun observeUserBins(uid: String, onUpdate: (List<TrashBin>) -> Unit): ListenerRegistration {
        val binIdsRef    = db.child("users").child(uid).child("bin_ids")
        val binListeners = mutableMapOf<String, ValueEventListener>()
        val binsMap      = mutableMapOf<String, TrashBin>()
        var removed      = false

        fun emit() { if (!removed) onUpdate(sortedByStatus(binsMap.values.toList())) }

        fun detachBin(binId: String) {
            binListeners.remove(binId)?.let {
                db.child("trash_bins").child(binId).removeEventListener(it)
            }
            binsMap.remove(binId)
        }

        fun attachBin(binId: String) {
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (snapshot.exists()) binsMap[binId] = parseTrashBin(binId, snapshot)
                    else binsMap.remove(binId)
                    emit()
                }
                override fun onCancelled(error: DatabaseError) {
                    // Mis. ditolak rules karena bin sudah milik akun lain
                    binListeners.remove(binId)
                    binsMap.remove(binId)
                    emit()
                }
            }
            binListeners[binId] = listener
            db.child("trash_bins").child(binId).addValueEventListener(listener)
        }

        val idsListener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val ids = snapshot.children.mapNotNull { it.key }.filter { it.isNotEmpty() }.toSet()
                val toRemove = binListeners.keys - ids
                val toAdd    = ids - binListeners.keys
                toRemove.forEach { detachBin(it) }
                toAdd.forEach { attachBin(it) }
                // Bin baru akan emit sendiri lewat listener-nya
                if (ids.isEmpty() || toRemove.isNotEmpty()) emit()
            }
            override fun onCancelled(error: DatabaseError) { emit() }
        }
        binIdsRef.addValueEventListener(idsListener)

        return ListenerRegistration {
            removed = true
            binIdsRef.removeEventListener(idsListener)
            binListeners.keys.toList().forEach { detachBin(it) }
        }
    }

    // =====================
    // BIN — READ (realtime, semua bin outdoor) untuk petugas
    // =====================
    fun listenToAllBins(onUpdate: (List<TrashBin>) -> Unit): ListenerRegistration {
        val ref        = db.child("trash_bins")
        var generation = 0      // abaikan hasil enrich yang sudah basi
        var removed    = false

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val myGeneration = ++generation
                fun deliver(bins: List<TrashBin>) {
                    if (!removed && myGeneration == generation) onUpdate(sortedByStatus(bins))
                }

                val rawBins = snapshot.children
                    .map { parseTrashBin(it.key ?: "", it) }
                    .filter { it.type == "outdoor" }

                // Untuk bin yang owner_name/location-nya kosong atau "-",
                // ambil otomatis dari profil user berdasarkan owner_uid
                val uidsToFetch = rawBins.filter { bin ->
                    bin.ownerUid.isNotEmpty() &&
                            (bin.ownerName.isBlank() || bin.ownerName == "-" ||
                                    bin.location.isBlank()  || bin.location  == "-")
                }.map { it.ownerUid }.distinct()

                if (uidsToFetch.isEmpty()) { deliver(rawBins); return }

                val userCache = mutableMapOf<String, DataSnapshot>()
                var fetched   = 0

                fun onUserFetched() {
                    fetched++
                    if (fetched < uidsToFetch.size) return
                    deliver(rawBins.map { bin ->
                        val snap = userCache[bin.ownerUid] ?: return@map bin
                        val name  = snap.child("name").getValue(String::class.java) ?: ""
                        val loc   = snap.child("location").getValue(String::class.java) ?: ""
                        val house = snap.child("house_number").getValue(String::class.java) ?: ""
                        bin.copy(
                            ownerName   = name.takeIf  { it.isNotBlank() && it != "-" } ?: bin.ownerName,
                            location    = loc.takeIf   { it.isNotBlank() && it != "-" } ?: bin.location,
                            houseNumber = house.takeIf { it.isNotBlank() && it != "-" } ?: bin.houseNumber
                        )
                    })
                }

                for (uid in uidsToFetch) {
                    db.child("users").child(uid)
                        .addListenerForSingleValueEvent(object : ValueEventListener {
                            override fun onDataChange(userSnap: DataSnapshot) {
                                if (userSnap.exists()) userCache[uid] = userSnap
                                onUserFetched()
                            }
                            override fun onCancelled(error: DatabaseError) { onUserFetched() }
                        })
                }
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        ref.addValueEventListener(listener)
        return ListenerRegistration {
            removed = true
            ref.removeEventListener(listener)
        }
    }

    private fun sortedByStatus(bins: List<TrashBin>) = bins.sortedWith(compareBy {
        when (it.status) { "BERBAHAYA" -> 0; "WASPADA" -> 1; else -> 2 }
    })

    // =====================
    // BIN — UPDATE info
    // =====================
    fun updateBin(
        binId: String,
        ownerName: String,
        location: String,
        houseNumber: String,
        onDone: (Boolean) -> Unit
    ) {
        val updates = mapOf(
            "owner_name"   to ownerName,
            "location"     to location,
            "house_number" to houseNumber
        )
        db.child("trash_bins").child(binId).updateChildren(updates)
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { onDone(false) }
    }

    // =====================
    // BIN — DELETE ("Lepas Alat")
    // Satu update multi-path agar atomik: data bin, riwayat, dan tautan user
    // terhapus bersamaan. Alat (ESP32) mendeteksi node-nya hilang lalu
    // kembali ke mode setup sehingga tidak meninggalkan data yatim.
    // =====================
    fun deleteBin(
        binId: String,
        uid: String,
        onDone: (Boolean) -> Unit
    ) {
        val updates = hashMapOf<String, Any?>(
            "trash_bins/$binId"         to null,
            "history/$binId"            to null,
            "users/$uid/bin_ids/$binId" to null
        )
        db.updateChildren(updates)
            .addOnSuccessListener { onDone(true) }
            .addOnFailureListener { onDone(false) }
    }

    // =====================
    // HISTORY — READ
    // Tidak pakai orderByChild agar tidak perlu .indexOn di Firebase Rules.
    // Sorting dilakukan di sisi Android.
    // =====================
    fun getHistory(
        binId: String,
        onResult: (List<HistoryLog>) -> Unit
    ) {
        db.child("history").child(binId)
            .addListenerForSingleValueEvent(object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val logs = snapshot.children
                        .filter { it.key != "placeholder" }
                        .map {
                            HistoryLog(
                                id          = it.key ?: "",
                                status      = it.child("status").getValue(String::class.java) ?: "",
                                gasPpm      = it.child("gas_ppm").getValue(Double::class.java) ?: 0.0,
                                timestamp   = it.child("timestamp").getValue(Long::class.java) ?: 0L,
                                note        = it.child("note").getValue(String::class.java) ?: "",
                                binType     = it.child("bin_type").getValue(String::class.java) ?: "indoor",
                                fillPercent = it.child("fill_percent").getValue(Int::class.java) ?: 0,
                                distanceCm  = it.child("distance_cm").getValue(Double::class.java) ?: 0.0
                            )
                        }
                        .sortedByDescending { it.timestamp }
                    onResult(logs)
                }
                override fun onCancelled(error: DatabaseError) {
                    android.util.Log.e("FirebaseRepo", "getHistory error: ${error.message}")
                    onResult(emptyList())
                }
            })
    }

    // =====================
    // PARSE HELPER
    // =====================
    private fun parseTrashBin(id: String, snapshot: DataSnapshot): TrashBin {
        return TrashBin(
            id          = id,
            ownerName   = snapshot.child("owner_name").getValue(String::class.java) ?: "",
            location    = snapshot.child("location").getValue(String::class.java) ?: "",
            houseNumber = snapshot.child("house_number").getValue(String::class.java) ?: "",
            type        = snapshot.child("type").getValue(String::class.java) ?: "indoor",
            lat         = snapshot.child("lat").getValue(Double::class.java) ?: 0.0,
            lng         = snapshot.child("lng").getValue(Double::class.java) ?: 0.0,
            gasPpm      = snapshot.child("gas_ppm").getValue(Double::class.java) ?: 0.0,
            distanceCm  = snapshot.child("distance_cm").getValue(Double::class.java) ?: 0.0,
            fillPercent = snapshot.child("fill_percent").getValue(Int::class.java) ?: 0,
            status      = snapshot.child("status").getValue(String::class.java) ?: "AMAN",
            lastUpdated = snapshot.child("last_updated").getValue(Long::class.java) ?: 0L,
            ownerUid    = snapshot.child("owner_uid").getValue(String::class.java) ?: "",
            adcValue    = snapshot.child("adc_value").getValue(Int::class.java) ?: 0
        )
    }
}