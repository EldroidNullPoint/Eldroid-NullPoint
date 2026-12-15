package com.example.eldroid_nullpoint.ui.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityHomeBinding
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.model.Transaction
import com.example.eldroid_nullpoint.prefs.NotificationPrefs
import com.example.eldroid_nullpoint.ui.activity.ActivityHistoryActivity
import com.example.eldroid_nullpoint.ui.activity.TransactionAdapter
import com.example.eldroid_nullpoint.ui.auth.LoginActivity
import com.example.eldroid_nullpoint.ui.equipment.BorrowConfirmationActivity
import com.example.eldroid_nullpoint.ui.equipment.EquipmentAdapter
import com.example.eldroid_nullpoint.ui.equipment.EquipmentDetailActivity
import com.example.eldroid_nullpoint.ui.equipment.EquipmentListActivity
import com.example.eldroid_nullpoint.ui.equipment.ReturnConfirmationActivity
import com.example.eldroid_nullpoint.ui.extension.ExtensionRequestActivity
import com.example.eldroid_nullpoint.data.IotEventListener
import com.example.eldroid_nullpoint.ui.notifications.NotificationsActivity
import com.example.eldroid_nullpoint.ui.profile.ProfileActivity
import com.example.eldroid_nullpoint.util.EquipmentImages
import com.example.eldroid_nullpoint.util.NetworkMonitor
import com.example.eldroid_nullpoint.util.Notifier
import com.example.eldroid_nullpoint.util.RfidSessionManager
import com.example.eldroid_nullpoint.util.TimeFormat
import com.example.eldroid_nullpoint.work.DueCheckWorker
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

class HomeActivity : AppCompatActivity(), HomeContract.View {

    companion object {
        private const val UNREAD_BADGE_MAX = 9
        /** Start of this app process; survives activity navigation but not a restart. */
        private var sessionStartMs = 0L
    }

    private lateinit var binding: ActivityHomeBinding
    private lateinit var presenter: HomeContract.Presenter

    private lateinit var equipmentAdapter: EquipmentAdapter
    private lateinit var myItemsAdapter: EquipmentAdapter
    private lateinit var activityAdapter: TransactionAdapter

    private var currentUid: String = ""

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) Notifier.ensureChannel(this)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val currentUser = FirebaseAuth.getInstance().currentUser
        if (currentUser == null) {
            navigateToLogin()
            return
        }
        currentUid = currentUser.uid

        presenter = HomePresenter(this)

        setupRecyclerViews()
        setupHeaderActions()
        setupReminders()
        observeConnectivity()
    }

    override fun onStart() {
        super.onStart()
        // onCreate can return early (signed out / blocked account) before the
        // presenter exists; never touch lateinit state in that case.
        if (currentUid.isBlank() || !::presenter.isInitialized) return
        presenter.onStart(currentUid)

        // Start the IoT event listener so the app auto-detects firmware borrow/return
        // events and navigates to the confirmation screen without any button press.
        if (sessionStartMs == 0L) sessionStartMs = System.currentTimeMillis()
        IotEventListener.start(
            uid            = currentUid,
            sessionStartMs = sessionStartMs,
            onBorrow       = { _, _ ->
                // The Confirm Borrow receipt is driven by the pending-borrow
                // state in rfidSessions (handled by ViolationManager), not by
                // the committed borrow transaction, so a reset tap never shows it.
                runOnUiThread { RfidSessionManager.silenceCountdown() }
            },
            onReturn       = { txn, equipment ->
                runOnUiThread {
                    if (com.example.eldroid_nullpoint.util.ViolationManager.isViolationActive() ||
                        com.example.eldroid_nullpoint.util.ViolationManager.shouldSuppressReturnConfirmation()) {
                        // The violation page shows the "thank you for returning
                        // in the right box" confirmation itself.
                        return@runOnUiThread
                    }
                    RfidSessionManager.silenceCountdown()
                    val boxNum = txn.boxId.removePrefix("box_").removePrefix("box").toIntOrNull() ?: 0
                    // Pass borrowedAt from equipment (if available) so duration can be shown
                    val borrowedAt = equipment?.borrowedAt ?: 0L
                    startActivity(
                        if (equipment != null) {
                            ReturnConfirmationActivity.intent(this, equipment, txn.timestamp, borrowedAt)
                        } else {
                            ReturnConfirmationActivity.intentFromIot(this, boxNum, txn.boxId, txn.timestamp, borrowedAt)
                        }
                    )
                }
            }
        )
    }

    override fun onStop() {
        super.onStop()
        if (::presenter.isInitialized) presenter.onStop()
        IotEventListener.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::presenter.isInitialized) presenter.detach()
    }

    // ---------------------------------------------------------------
    // Setup
    // ---------------------------------------------------------------

    private fun setupRecyclerViews() {
        val openDetail: (Equipment) -> Unit = { equipment ->
            startActivity(EquipmentDetailActivity.intent(this, equipment.id))
        }

        equipmentAdapter = EquipmentAdapter(currentUid, openDetail, R.layout.item_equipment_grid)
        myItemsAdapter = EquipmentAdapter(currentUid, openDetail)
        activityAdapter = TransactionAdapter(
            onItemClick = { transaction ->
                if (transaction.equipmentId.isNotBlank()) {
                    // Transactions come from the user's own history - treat as isMine=true
                    // so they can always review their own past loans.
                    startActivity(EquipmentDetailActivity.intent(this, transaction.equipmentId))
                }
            },
            groupConsecutive = false
        )

        binding.rvEquipment.layoutManager = GridLayoutManager(this, 2)
        binding.rvEquipment.adapter = equipmentAdapter
        binding.rvEquipment.isNestedScrollingEnabled = false

        binding.rvMyItems.layoutManager = LinearLayoutManager(this)
        binding.rvMyItems.adapter = myItemsAdapter
        binding.rvMyItems.isNestedScrollingEnabled = false

        binding.rvActivity.layoutManager = LinearLayoutManager(this)
        binding.rvActivity.adapter = activityAdapter
        binding.rvActivity.isNestedScrollingEnabled = false
    }

    private fun setupHeaderActions() {
        binding.ivRefresh.setOnClickListener { presenter.onRefresh() }
        binding.btnRetry.setOnClickListener { presenter.onRefresh() }
        binding.ivNotifications.setOnClickListener {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
        binding.ivProfile.setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        binding.btnSeeAllEquipment.setOnClickListener {
            startActivity(Intent(this, EquipmentListActivity::class.java))
        }
        binding.btnSeeAllActivity.setOnClickListener {
            startActivity(Intent(this, ActivityHistoryActivity::class.java))
        }
    }

    private fun setupReminders() {
        Notifier.ensureChannel(this)
        DueCheckWorker.schedule(this)
        DueCheckWorker.runNow(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            NotificationPrefs.isEnabled(this) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /**
     * Spec §4.5: observe connectivity and show/hide the offline banner.
     * When connectivity is restored, trigger a refresh so stale data is replaced
     * with live data automatically.
     */
    private fun observeConnectivity() {
        var previouslyOffline = false
        NetworkMonitor.observe(this)
            .onEach { isOnline ->
                showOfflineBanner(!isOnline)
                if (isOnline && previouslyOffline && currentUid.isNotBlank()) {
                    presenter.onRefresh()
                }
                previouslyOffline = !isOnline
            }
            .launchIn(lifecycleScope)
    }

    // ---------------------------------------------------------------
    // HomeContract.View
    // ---------------------------------------------------------------

    override fun showLoading() {
        binding.progressBar.visibility = View.VISIBLE
        binding.errorState.visibility = View.GONE
        binding.contentContainer.visibility = View.GONE
    }

    override fun showContent() {
        binding.progressBar.visibility = View.GONE
        binding.errorState.visibility = View.GONE
        binding.contentContainer.visibility = View.VISIBLE
    }

    override fun showError() {
        binding.progressBar.visibility = View.GONE
        binding.contentContainer.visibility = View.GONE
        binding.errorState.visibility = View.VISIBLE
    }

    /** Spec §4.5 — show the orange offline banner when the phone has no internet. */
    override fun showOfflineBanner(offline: Boolean) {
        binding.tvOfflineBanner.visibility = if (offline) View.VISIBLE else View.GONE
    }

    /**
     * Spec §3, §35 — show the appropriate account/RFID status message.
     * Hides the banner when the account is fully active with a working RFID card.
     */
    override fun showAccountStatusBanner(accountStatus: String, rfidStatus: String) {
        val message: String? = when {
            accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_PENDING ->
                getString(R.string.account_status_pending)
            accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_APPROVED_NO_RFID ||
            (accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_ACTIVE &&
             rfidStatus == com.example.eldroid_nullpoint.model.User.RFID_NOT_ISSUED) ->
                getString(R.string.account_status_approved_no_rfid)
            accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_SUSPENDED ->
                getString(R.string.account_status_suspended)
            accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_OVERDUE_RESTRICTED ->
                getString(R.string.account_status_overdue_restricted)
            rfidStatus == com.example.eldroid_nullpoint.model.User.RFID_DISABLED ->
                getString(R.string.account_rfid_disabled)
            rfidStatus == com.example.eldroid_nullpoint.model.User.RFID_LOST ->
                getString(R.string.account_rfid_lost)
            rfidStatus == com.example.eldroid_nullpoint.model.User.RFID_REPLACEMENT_REQUIRED ->
                getString(R.string.account_rfid_replacement)
            else -> null  // ACCOUNT_ACTIVE + RFID_ACTIVE — no banner needed
        }
        if (message != null) {
            binding.tvAccountStatusBanner.text = message
            binding.tvAccountStatusBanner.visibility = View.VISIBLE
        } else {
            binding.tvAccountStatusBanner.visibility = View.GONE
        }
    }

    override fun updateGreeting(text: String) {
        binding.tvGreeting.text = text
    }

    override fun showRfidWarning(visible: Boolean) {
        binding.rfidWarning.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun renderEquipmentList(
        equipment: List<Equipment>,
        hasMore: Boolean,
        availableCount: Int,
        totalCount: Int
    ) {
        equipmentAdapter.submit(equipment)
        binding.rvEquipment.visibility = if (equipment.isEmpty()) View.GONE else View.VISIBLE
        binding.emptyEquipmentCard.visibility = if (equipment.isEmpty()) View.VISIBLE else View.GONE
        // "See All" only shown when there are more than 4 items
        binding.btnSeeAllEquipment.visibility = if (totalCount > 0) View.VISIBLE else View.GONE

        if (totalCount == 0) {
            binding.tvAvailableCount.visibility = View.GONE
        } else {
            binding.tvAvailableCount.visibility = View.VISIBLE
            binding.tvAvailableCount.text = getString(
                R.string.available_count,
                availableCount,
                totalCount
            )
        }
    }

    override fun renderMyItems(myItems: List<Equipment>) {
        if (myItems.size > 1) {
            myItemsAdapter.submit(myItems)
            binding.titleMyItems.visibility = View.VISIBLE
            binding.rvMyItems.visibility = View.VISIBLE
        } else {
            binding.titleMyItems.visibility = View.GONE
            binding.rvMyItems.visibility = View.GONE
        }
    }

    override fun renderCurrentItem(item: Equipment?) {
        if (item == null) {
            binding.cardCurrentItem.visibility = View.GONE
            binding.emptyCurrentItem.visibility = View.VISIBLE
            return
        }

        binding.emptyCurrentItem.visibility = View.GONE
        binding.cardCurrentItem.visibility = View.VISIBLE
        binding.cardCurrentItem.setOnClickListener {
            startActivity(EquipmentDetailActivity.intent(this, item.id))
        }
        binding.btnCurrentExtend.setOnClickListener {
            startActivity(
                ExtensionRequestActivity.intent(
                    context = this,
                    equipmentId = item.id,
                    equipmentName = item.name,
                    transactionId = "",
                    currentDueAt = item.dueAt
                )
            )
        }

        binding.tvCurrentName.text = item.name.ifBlank { "Unnamed item" }
        EquipmentImages.bindInto(
            binding.ivCurrentPhoto, item.name, item.category, item.imageData,
            fallbackPaddingDp = 15
        )

        val boxLabel = getString(R.string.box_label, item.boxNumber)
        binding.tvCurrentBox.text = if (item.category.isBlank()) boxLabel
        else "$boxLabel  ·  ${item.category}"

        binding.tvCurrentBorrowedAt.text = TimeFormat.dateTime(item.borrowedAt)
        binding.tvCurrentDueAt.text = TimeFormat.dateTime(item.dueAt)

        binding.tvCurrentStatusPill.text = TimeFormat.dueLabel(item.dueAt)
        val (pillBackground, pillTextColor) = when (TimeFormat.dueState(item.dueAt)) {
            TimeFormat.DueState.OVERDUE -> R.drawable.bg_pill_overdue to R.color.error_red
            TimeFormat.DueState.DUE_SOON -> R.drawable.bg_pill_due_soon to R.color.warning_amber
            else -> R.drawable.bg_pill_available to R.color.brand_dark_green
        }
        binding.tvCurrentStatusPill.setBackgroundResource(pillBackground)
        binding.tvCurrentStatusPill.setTextColor(ContextCompat.getColor(this, pillTextColor))
    }

    override fun renderActivity(transactions: List<Transaction>, hasMore: Boolean) {
        activityAdapter.submit(transactions)
        binding.rvActivity.visibility = if (transactions.isEmpty()) View.GONE else View.VISIBLE
        binding.tvEmptyActivity.visibility = if (transactions.isEmpty()) View.VISIBLE else View.GONE
        binding.btnSeeAllActivity.visibility = if (hasMore) View.VISIBLE else View.GONE
    }

    override fun updateUnreadBadge(unread: Int) {
        if (unread <= 0) {
            binding.tvUnreadBadge.visibility = View.GONE
            return
        }
        binding.tvUnreadBadge.visibility = View.VISIBLE
        binding.tvUnreadBadge.text = if (unread > UNREAD_BADGE_MAX) {
            getString(R.string.unread_badge_max)
        } else {
            unread.toString()
        }
    }

    override fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun navigateToLogin() {
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
