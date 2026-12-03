package com.smartbin.monitoring.ui.homeowner

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.smartbin.monitoring.R
import com.smartbin.monitoring.model.HistoryLog
import com.smartbin.monitoring.repository.FirebaseRepository

class HistoryFragment : Fragment() {

    private val repo = FirebaseRepository()
    private lateinit var adapter: HistoryAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_history, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val rv         = view.findViewById<RecyclerView>(R.id.rvHistory)
        val tvEmpty    = view.findViewById<TextView>(R.id.tvEmpty)
        val tvLoading  = view.findViewById<TextView>(R.id.tvLoading)

        adapter = HistoryAdapter(emptyList())
        rv.layoutManager = LinearLayoutManager(requireContext())
        rv.adapter = adapter

        // Tampilkan loading
        tvLoading.visibility = View.VISIBLE
        tvEmpty.visibility   = View.GONE
        rv.visibility        = View.GONE

        val uid = repo.getCurrentUid() ?: run {
            showEmpty(tvLoading, tvEmpty, rv, "Sesi tidak ditemukan, silakan login ulang")
            return
        }

        repo.getUser(uid) { user ->
            val binIds = user?.binIds ?: emptyList()

            if (binIds.isEmpty()) {
                activity?.runOnUiThread {
                    showEmpty(tvLoading, tvEmpty, rv, "Belum ada alat terhubung")
                }
                return@getUser
            }

            // Muat history dari SEMUA bin milik user, gabungkan, lalu sort
            val allLogs   = mutableListOf<HistoryLog>()
            var remaining = binIds.size

            binIds.forEach { binId ->
                repo.getHistory(binId) { logs ->
                    synchronized(allLogs) {
                        allLogs.addAll(logs)
                        remaining--

                        if (remaining == 0) {
                            // Semua bin selesai — sort terbaru di atas
                            val sorted = allLogs.sortedByDescending { it.timestamp }
                            activity?.runOnUiThread {
                                tvLoading.visibility = View.GONE
                                if (sorted.isEmpty()) {
                                    showEmpty(tvLoading, tvEmpty, rv,
                                        "Belum ada riwayat perubahan status")
                                } else {
                                    tvEmpty.visibility = View.GONE
                                    rv.visibility      = View.VISIBLE
                                    adapter.updateData(sorted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun showEmpty(
        tvLoading: TextView, tvEmpty: TextView, rv: RecyclerView, msg: String
    ) {
        tvLoading.visibility = View.GONE
        tvEmpty.text         = msg
        tvEmpty.visibility   = View.VISIBLE
        rv.visibility        = View.GONE
    }
}
