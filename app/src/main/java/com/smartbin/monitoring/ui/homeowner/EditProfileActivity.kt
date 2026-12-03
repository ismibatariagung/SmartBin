package com.smartbin.monitoring.ui.homeowner

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import com.smartbin.monitoring.R
import com.smartbin.monitoring.repository.FirebaseRepository

class EditProfileActivity : AppCompatActivity() {

    private val repo = FirebaseRepository()
    private val auth = FirebaseAuth.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_profile)

        val etName        = findViewById<TextInputEditText>(R.id.etName)
        val etHouseNumber = findViewById<TextInputEditText>(R.id.etHouseNumber)
        val etLocation    = findViewById<TextInputEditText>(R.id.etLocation)
        val etEmail       = findViewById<TextInputEditText>(R.id.etEmail)
        val btnSave       = findViewById<Button>(R.id.btnSave)
        val btnCancel     = findViewById<Button>(R.id.btnCancel)
        val progress      = findViewById<ProgressBar>(R.id.progressBar)
        val tvError       = findViewById<TextView>(R.id.tvError)

        // Isi email dari Firebase Auth (read-only)
        etEmail.setText(auth.currentUser?.email ?: "")

        // Muat data profil saat ini
        val uid = repo.getCurrentUid() ?: run { finish(); return }
        repo.getUser(uid) { user ->
            runOnUiThread {
                etName.setText(user?.name ?: "")
                etHouseNumber.setText(user?.houseNumber ?: "")
                etLocation.setText(user?.location ?: "")
            }
        }

        btnSave.setOnClickListener {
            val name        = etName.text.toString().trim()
            val houseNumber = etHouseNumber.text.toString().trim()
            val location    = etLocation.text.toString().trim()

            if (name.isEmpty()) {
                showError(tvError, "Nama tidak boleh kosong"); return@setOnClickListener
            }
            if (houseNumber.isEmpty()) {
                showError(tvError, "Nomor rumah tidak boleh kosong"); return@setOnClickListener
            }
            if (location.isEmpty()) {
                showError(tvError, "Alamat tidak boleh kosong"); return@setOnClickListener
            }

            tvError.visibility  = View.GONE
            progress.visibility = View.VISIBLE
            btnSave.isEnabled   = false

            repo.updateUserProfile(uid, name, houseNumber, location) { success ->
                runOnUiThread {
                    progress.visibility = View.GONE
                    if (success) {
                        Toast.makeText(this, "Profil berhasil diperbarui", Toast.LENGTH_SHORT).show()
                        finish()
                    } else {
                        btnSave.isEnabled = true
                        showError(tvError, "Gagal menyimpan, coba lagi")
                    }
                }
            }
        }

        btnCancel.setOnClickListener { finish() }
    }

    private fun showError(tv: TextView, msg: String) {
        tv.text       = msg
        tv.visibility = View.VISIBLE
    }
}