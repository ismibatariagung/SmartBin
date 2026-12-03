package com.smartbin.monitoring.ui.auth

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.smartbin.monitoring.MainActivity
import com.smartbin.monitoring.R

class RegisterActivity : AppCompatActivity() {

    private val auth = FirebaseAuth.getInstance()
    private val db   = FirebaseDatabase.getInstance().reference

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_register)

        val etName        = findViewById<TextInputEditText>(R.id.etName)
        val etHouseNumber = findViewById<TextInputEditText>(R.id.etHouseNumber)
        val etLocation    = findViewById<TextInputEditText>(R.id.etLocation)
        val etEmail       = findViewById<TextInputEditText>(R.id.etEmail)
        val etPassword    = findViewById<TextInputEditText>(R.id.etPassword)
        val btnReg        = findViewById<Button>(R.id.btnRegister)
        val progress      = findViewById<ProgressBar>(R.id.progressBar)
        val tvError       = findViewById<TextView>(R.id.tvError)
        val tvLogin       = findViewById<TextView>(R.id.tvLogin)

        tvLogin.setOnClickListener { finish() }

        btnReg.setOnClickListener {
            val name        = etName.text.toString().trim()
            val houseNumber = etHouseNumber.text.toString().trim()
            val location    = etLocation.text.toString().trim()
            val email       = etEmail.text.toString().trim()
            val password    = etPassword.text.toString().trim()

            // Validasi semua field
            if (name.isEmpty()) {
                showError(tvError, "Nama tidak boleh kosong"); return@setOnClickListener
            }
            if (houseNumber.isEmpty()) {
                showError(tvError, "Nomor rumah tidak boleh kosong"); return@setOnClickListener
            }
            if (location.isEmpty()) {
                showError(tvError, "Alamat tidak boleh kosong"); return@setOnClickListener
            }
            if (email.isEmpty()) {
                showError(tvError, "Email tidak boleh kosong"); return@setOnClickListener
            }
            if (password.length < 6) {
                showError(tvError, "Password minimal 6 karakter"); return@setOnClickListener
            }

            progress.visibility = View.VISIBLE
            btnReg.isEnabled    = false
            tvError.visibility  = View.GONE

            auth.createUserWithEmailAndPassword(email, password)
                .addOnSuccessListener { result ->
                    val uid = result.user?.uid ?: return@addOnSuccessListener

                    // Simpan data user lengkap ke Realtime Database (termasuk profil)
                    val userData = mapOf(
                        "name"         to name,
                        "owner_name"   to name,
                        "house_number" to houseNumber,
                        "location"     to location,
                        "role"         to "homeowner",
                        "bin_ids"      to emptyMap<String, Boolean>()
                    )
                    db.child("users").child(uid).setValue(userData)
                        .addOnSuccessListener {
                            runOnUiThread {
                                progress.visibility = View.GONE
                                // Logout dulu, arahkan ke halaman Login
                                auth.signOut()
                                startActivity(
                                    Intent(this, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                                finish()
                            }
                        }
                        .addOnFailureListener {
                            runOnUiThread {
                                progress.visibility = View.GONE
                                btnReg.isEnabled    = true
                                showError(tvError, "Gagal simpan data: ${it.message}")
                            }
                        }
                }
                .addOnFailureListener {
                    runOnUiThread {
                        progress.visibility = View.GONE
                        btnReg.isEnabled    = true
                        showError(tvError, when {
                            it.message?.contains("email") == true ->
                                "Email sudah terdaftar atau tidak valid"
                            it.message?.contains("password") == true ->
                                "Password terlalu lemah"
                            else -> "Registrasi gagal: ${it.message}"
                        })
                    }
                }
        }
    }

    private fun showError(tv: TextView, msg: String) {
        tv.text       = msg
        tv.visibility = View.VISIBLE
    }
}