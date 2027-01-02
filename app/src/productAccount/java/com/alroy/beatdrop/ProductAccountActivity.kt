package com.alroy.beatdrop

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.launch

/** A distinct, optional product login; no Drive or recipient QR actions. */
class ProductAccountActivity : AppCompatActivity() {
    private var session: ProductAccountSession? = null
    private val pickerOwner = Any()
    private lateinit var status: TextView
    private lateinit var action: MaterialButton
    private lateinit var signOut: MaterialButton
    private val observer: (AccountSnapshot) -> Unit = { render(it) }

    override fun onCreate(state: Bundle?) {
        val appearance = Appearance(this)
        appearance.apply(this)
        super.onCreate(state)
        BeatDropNavigation.useFixedTransitions(this)
        val root = MaterialUi.column(this)
        val pad = MaterialUi.dp(this, 16)
        root.setPadding(pad, pad, pad, pad)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(pad + bars.left, pad + bars.top, pad + bars.right, pad + bars.bottom)
            insets
        }
        val scroll = ScrollView(this)
        scroll.addView(root, android.widget.FrameLayout.LayoutParams(-1, -2))
        MaterialUi.pageHeader(root, R.string.product_account_title)
        val card = MaterialUi.section(root, 0)
        status = MaterialUi.body(this, R.string.product_account_unavailable)
        card.addView(status)
        action = button(card, R.string.product_account_sign_in)
        signOut = button(card, R.string.product_account_sign_out)
        signOut.visibility = View.GONE
        button(root, R.string.close).setOnClickListener { finish() }
        setContentView(scroll)
        appearance.tint(root)
        session = ProductAccountSession.open(this)
        action.isEnabled = session != null
        signOut.setOnClickListener { session?.signOut() }
    }

    private fun button(root: LinearLayout, title: Int): MaterialButton {
        return MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            .also { button ->
                button.setAllCaps(false)
                button.setText(title)
                root.addView(button, MaterialUi.spaced(this, 12))
            }
    }

    override fun onStart() {
        super.onStart()
        session?.observe(observer)
    }

    override fun onStop() {
        session?.removeObserver(observer)
        super.onStop()
    }

    override fun onDestroy() {
        session?.abandon(pickerOwner)
        super.onDestroy()
    }

    private fun render(value: AccountSnapshot) {
        status.setText(when (value.state) {
            AccountStatus.GUEST -> R.string.product_account_guest
            AccountStatus.CHECKING, AccountStatus.PICKING, AccountStatus.EXCHANGING ->
                R.string.product_account_connecting
            AccountStatus.SIGNED_IN -> R.string.product_account_signed_in
            AccountStatus.ERROR -> R.string.product_account_failed
        })
        if (value.state == AccountStatus.SIGNED_IN && !value.email.isNullOrBlank()) {
            status.text = getString(R.string.product_account_signed_in_email, value.email)
        }
        val canRetry = value.state == AccountStatus.ERROR && value.hasSession
        val canSignIn = value.state == AccountStatus.GUEST ||
            (value.state == AccountStatus.ERROR && !value.hasSession)
        action.visibility = if (value.state == AccountStatus.SIGNED_IN) View.GONE else View.VISIBLE
        action.isEnabled = canSignIn || canRetry
        action.setText(if (canRetry) R.string.product_account_retry else R.string.product_account_sign_in)
        action.setOnClickListener {
            if (canRetry) session?.retry()
            else if (canSignIn) lifecycleScope.launch {
                session?.signIn(this@ProductAccountActivity, pickerOwner)
            }
        }
        signOut.visibility = if (value.hasSession &&
            value.state in setOf(AccountStatus.SIGNED_IN, AccountStatus.ERROR)
        ) View.VISIBLE else View.GONE
    }
}
