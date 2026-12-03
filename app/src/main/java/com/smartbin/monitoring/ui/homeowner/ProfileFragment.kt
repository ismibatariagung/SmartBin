package com.smartbin.monitoring.ui.homeowner

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.smartbin.monitoring.BinMonitorService
import com.smartbin.monitoring.MainActivity
import com.smartbin.monitoring.R
import com.smartbin.monitoring.repository.FirebaseRepository

class ProfileFragment : Fragment() {

    private val repo = FirebaseRepository()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_profile, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        loadProfile(view)

        view.findViewById<Button>(R.id.btnEditProfile).setOnClickListener {
            startActivity(Intent(requireContext(), EditProfileActivity::class.java))
        }

        view.findViewById<Button>(R.id.btnLogout).setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("Logout")
                .setMessage("Yakin ingin keluar?")
                .setPositiveButton("Logout") { _, _ ->
                    // Hentikan monitoring agar tidak memantau bin akun sebelumnya
                    requireContext().stopService(
                        Intent(requireContext(), BinMonitorService::class.java)
                    )
                    repo.logout()
                    startActivity(Intent(requireContext(), MainActivity::class.java))
                    activity?.finish()
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    override fun onResume() {
        super.onResume()
        // Reload data saat kembali dari EditProfileActivity
        view?.let { loadProfile(it) }
    }

    private fun loadProfile(view: View) {
        val uid = repo.getCurrentUid() ?: return

        repo.getUser(uid) { user ->
            activity?.runOnUiThread {
                view.findViewById<TextView>(R.id.tvName).text = user?.name ?: "-"
                view.findViewById<TextView>(R.id.tvEmail).text =
                    com.google.firebase.auth.FirebaseAuth.getInstance()
                        .currentUser?.email ?: "-"
                view.findViewById<TextView>(R.id.tvRole).text = "Pemilik Rumah"

                view.findViewById<TextView>(R.id.tvHouseNumber).text =
                    user?.houseNumber?.takeIf { it.isNotEmpty() } ?: "-"

                view.findViewById<TextView>(R.id.tvLocation).text =
                    user?.location?.takeIf { it.isNotEmpty() } ?: "-"

                val tvBinId = view.findViewById<TextView>(R.id.tvBinId)
                if (user != null && user.binIds.isNotEmpty()) {
                    val count = user.binIds.size
                    val ids   = user.binIds.joinToString(", ")
                    tvBinId.text = "$count alat terhubung: $ids"
                } else {
                    tvBinId.text = "Belum ada alat terhubung"
                }
            }
        }
    }
}