package com.smartbin.monitoring

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.TextInputEditText
import com.smartbin.monitoring.ui.auth.RegisterActivity
import com.smartbin.monitoring.ui.homeowner.HomeContainerActivity
import com.smartbin.monitoring.ui.officer.OfficerActivity
import com.smartbin.monitoring.repository.FirebaseRepository

class MainActivity : AppCompatActivity() {

    private val repo = FirebaseRepository()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val etEmail    = findViewById<TextInputEditText>(R.id.etEmail)
        val etPassword = findViewById<TextInputEditText>(R.id.etPassword)
        val btnLogin   = findViewById<Button>(R.id.btnLogin)
        val progress   = findViewById<ProgressBar>(R.id.progressBar)
        val tvError    = findViewById<TextView>(R.id.tvError)
        val tvRegister = findViewById<TextView>(R.id.tvRegister)

        // Kalau sudah login sebelumnya, navigasi langsung
        val uid = repo.getCurrentUid()
        if (uid != null) {
            btnLogin.isEnabled  = false
            progress.visibility = View.VISIBLE
            tvError.text        = "Memuat akun..."
            tvError.visibility  = View.VISIBLE
            navigateByRole(uid)
            return
        }

        tvRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }

        btnLogin.setOnClickListener {
            val email    = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                tvError.text       = "Email dan password tidak boleh kosong"
                tvError.visibility = View.VISIBLE
                return@setOnClickListener
            }

            progress.visibility = View.VISIBLE
            btnLogin.isEnabled  = false
            tvError.visibility  = View.GONE

            repo.login(email, password,
                onSuccess = { newUid -> navigateByRole(newUid) },
                onError   = { msg ->
                    runOnUiThread {
                        progress.visibility = View.GONE
                        btnLogin.isEnabled  = true
                        tvError.text        = "Login gagal: $msg"
                        tvError.visibility  = View.VISIBLE
                    }
                }
            )
        }
    }

    private fun navigateByRole(uid: String) {
        saveFcmToken(uid)
        repo.getUser(uid) { user ->
            runOnUiThread {
                if (user == null) {
                    createDefaultUserAndNavigate(uid)
                    return@runOnUiThread
                }
                val intent = when (user.role.lowercase()) {
                    "officer" -> Intent(this, OfficerActivity::class.java)
                    else      -> Intent(this, HomeContainerActivity::class.java)
                }
                startActivity(intent)
                finish()
            }
        }
    }

    private fun createDefaultUserAndNavigate(uid: String) {
        val db    = com.google.firebase.database.FirebaseDatabase.getInstance().reference
        val email = com.google.firebase.auth.FirebaseAuth.getInstance()
            .currentUser?.email ?: ""
        val name  = email.substringBefore("@").replaceFirstChar { it.uppercase() }

        // Gunakan skema baru: bin_ids sebagai map, bukan bin_id string tunggal
        val userData = mapOf(
            "name"     to name,
            "role"     to "homeowner",
            "bin_ids"  to emptyMap<String, Boolean>()
        )
        db.child("users").child(uid).setValue(userData)
            .addOnCompleteListener {
                runOnUiThread {
                    startActivity(Intent(this, HomeContainerActivity::class.java))
                    finish()
                }
            }
    }

    private fun saveFcmToken(uid: String) {
        com.google.firebase.messaging.FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                com.google.firebase.database.FirebaseDatabase
                    .getInstance().reference
                    .child("users").child(uid).child("fcm_token")
                    .setValue(token)
            }
    }
}