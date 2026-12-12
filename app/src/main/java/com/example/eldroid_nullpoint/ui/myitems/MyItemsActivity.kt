package com.example.eldroid_nullpoint.ui.myitems

import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.model.IoTTransaction
import com.example.eldroid_nullpoint.util.NetworkMonitor
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * "My Items" screen — lists all items the signed-in user currently has borrowed
 * according to the IoT `transactions` collection (status == "ACTIVE").
 *
 * The query is:
 *   transactions WHERE borrowerUid == currentUser.uid AND status == "ACTIVE"
 *
 * Results update in real time via a Firestore snapshot listener.
 */
class MyItemsActivity : AppCompatActivity(), MyItemsContract.View {

    private lateinit var presenter: MyItemsContract.Presenter
    private lateinit var adapter: MyItemsAdapter

    private val rvItems: RecyclerView   by lazy { findViewById(R.id.rvMyItems) }
    private val progressBar: ProgressBar by lazy { findViewById(R.id.progressBarMyItems) }
    private val tvEmpty: TextView        by lazy { findViewById(R.id.tvMyItemsEmpty) }
    private val tvError: TextView        by lazy { findViewById(R.id.tvMyItemsError) }
    private val tvOffline: TextView      by lazy { findViewById(R.id.tvMyItemsOffline) }
    private val btnRetry: Button         by lazy { findViewById(R.id.btnRetryMyItems) }
    private val ivBack: View             by lazy { findViewById(R.id.ivBackMyItems) }

    private var currentUid: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_my_items)

        currentUid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
        if (currentUid.isBlank()) { finish(); return }

        adapter = MyItemsAdapter()
        rvItems.layoutManager = LinearLayoutManager(this)
        rvItems.adapter = adapter

        presenter = MyItemsPresenter(this)

        ivBack.setOnClickListener { finish() }
        btnRetry.setOnClickListener { presenter.onRetry() }

        observeConnectivity()
    }

    override fun onStart() {
        super.onStart()
        presenter.onStart(currentUid)
    }

    override fun onStop() {
        super.onStop()
        presenter.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        presenter.detach()
    }

    // -------------------------------------------------------------------------
    // MyItemsContract.View
    // -------------------------------------------------------------------------

    override fun showLoading() {
        progressBar.visibility = View.VISIBLE
        rvItems.visibility     = View.GONE
        tvEmpty.visibility     = View.GONE
        tvError.visibility     = View.GONE
        btnRetry.visibility    = View.GONE
    }

    override fun showContent(isEmpty: Boolean) {
        progressBar.visibility = View.GONE
        tvError.visibility     = View.GONE
        btnRetry.visibility    = View.GONE
        tvEmpty.visibility     = if (isEmpty) View.VISIBLE else View.GONE
        rvItems.visibility     = if (isEmpty) View.GONE else View.VISIBLE
    }

    override fun showError(message: String) {
        progressBar.visibility = View.GONE
        rvItems.visibility     = View.GONE
        tvEmpty.visibility     = View.GONE
        tvError.text           = message
        tvError.visibility     = View.VISIBLE
        btnRetry.visibility    = View.VISIBLE
    }

    override fun renderItems(items: List<IoTTransaction>) {
        adapter.submit(items)
    }

    override fun showOfflineBanner(offline: Boolean) {
        tvOffline.visibility = if (offline) View.VISIBLE else View.GONE
    }

    // -------------------------------------------------------------------------
    // Connectivity
    // -------------------------------------------------------------------------

    private fun observeConnectivity() {
        var previouslyOffline = false
        NetworkMonitor.observe(this)
            .onEach { isOnline ->
                showOfflineBanner(!isOnline)
                if (isOnline && previouslyOffline) presenter.onRetry()
                previouslyOffline = !isOnline
            }
            .launchIn(lifecycleScope)
    }
}
