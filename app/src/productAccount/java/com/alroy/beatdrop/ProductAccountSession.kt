package com.alroy.beatdrop

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

private const val NAME = "beatdrop-product-account"
private const val API_KEY = "AIzaSyA0Oo7xuS2wue50Eb_bPQDC_ywsqLGhU8Y"
private const val WEB_CLIENT = "879802915798-9cpbdb4mc8norsv61k01ddsbtbcs1akl.apps.googleusercontent.com"

@Suppress("DEPRECATION")
private fun accountAuth(context: Context): FirebaseAuth? = runCatching {
    val pm = context.packageManager
    val info = pm.getPackageInfo(
        context.packageName,
        if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES
    )
    val signer = (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
        else info.signatures)?.singleOrNull()?.toByteArray() ?: return null
    fun hash(algorithm: String) = MessageDigest.getInstance(algorithm).digest(signer)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    if (!BuildConfig.PRODUCT_ACCOUNT ||
        !ProductAccountIdentityProof.installed(context.packageName, hash("SHA-1"), hash("SHA-256"))
    ) return null
    val app = FirebaseApp.getApps(context).singleOrNull { it.name == NAME }
        ?: FirebaseApp.initializeApp(
            context,
            FirebaseOptions.Builder().setProjectId(ProductAccountIdentityProof.PROJECT)
                .setApplicationId(ProductAccountIdentityProof.ANDROID_APP)
                .setGcmSenderId(ProductAccountIdentityProof.SENDER)
                .setApiKey(API_KEY).build(),
            NAME
        )
    val options = app.options
    if (app.name != NAME || options.projectId != ProductAccountIdentityProof.PROJECT ||
        options.applicationId != ProductAccountIdentityProof.ANDROID_APP ||
        options.gcmSenderId != ProductAccountIdentityProof.SENDER || options.apiKey != API_KEY
    ) return null
    FirebaseAuth.getInstance(app)
}.getOrNull()

internal enum class AccountStatus { GUEST, CHECKING, PICKING, EXCHANGING, SIGNED_IN, ERROR }
internal data class AccountSnapshot(val state: AccountStatus, val email: String? = null,
    val hasSession: Boolean = false)

/** Only main-thread calls; pending SDK exchanges never overlap or survive an abandoned picker. */
internal class ProductAccountSession private constructor(private val auth: FirebaseAuth) {
    private var generation = 0L
    private var pickerOwner: Any? = null
    private var pendingExchange = false
    private var abandoned = false
    private var verifiedUid: String? = null
    private val listeners = mutableSetOf<(AccountSnapshot) -> Unit>()
    private var snapshot = AccountSnapshot(AccountStatus.GUEST)

    init {
        val existing = auth.currentUser
        if (existing != null) verify(existing, ++generation)
        auth.addAuthStateListener {
            if (snapshot.state == AccountStatus.SIGNED_IN &&
                auth.currentUser?.uid != verifiedUid
            ) {
                generation++
                verifiedUid = null
                show(AccountStatus.ERROR)
            }
        }
    }

    fun observe(listener: (AccountSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun removeObserver(listener: (AccountSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    private fun show(status: AccountStatus, email: String? = null) {
        snapshot = AccountSnapshot(status, email, auth.currentUser != null)
        listeners.toList().forEach { it(snapshot) }
    }

    private fun verify(user: FirebaseUser, expected: Long) {
        show(AccountStatus.CHECKING)
        user.getIdToken(false).addOnCompleteListener { task ->
            if (generation != expected) return@addOnCompleteListener
            pickerOwner = null
            val current = auth.currentUser
            if (task.isSuccessful && current != null && current.uid == user.uid &&
                ProductAccountIdentityProof.matches(user.uid, task.result.claims)
            ) {
                verifiedUid = user.uid
                show(AccountStatus.SIGNED_IN, current.email)
            } else {
                verifiedUid = null
                show(AccountStatus.ERROR)
            }
        }
    }

    fun retry() {
        if (snapshot.state != AccountStatus.ERROR || pendingExchange) return
        val user = auth.currentUser
        if (user == null) show(AccountStatus.GUEST) else verify(user, ++generation)
    }

    suspend fun signIn(activity: Activity, owner: Any) {
        if (snapshot.state !in setOf(AccountStatus.GUEST, AccountStatus.ERROR) ||
            pendingExchange || auth.currentUser != null
        ) return
        val attempt = ++generation
        pickerOwner = owner
        show(AccountStatus.PICKING)
        try {
            val result = CredentialManager.create(activity).getCredential(
                activity,
                GetCredentialRequest.Builder()
                    .addCredentialOption(GetSignInWithGoogleOption.Builder(WEB_CLIENT).build())
                    .build()
            ).credential
            if (generation != attempt || pickerOwner !== owner ||
                activity.isFinishing || activity.isDestroyed
            ) {
                abandon(owner)
                return
            }
            if (result !is CustomCredential ||
                result.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                pickerOwner = null
                show(AccountStatus.ERROR)
                return
            }
            val token = GoogleIdTokenCredential.createFrom(result.data).idToken
            pendingExchange = true
            abandoned = false
            show(AccountStatus.EXCHANGING)
            auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                .addOnCompleteListener { completed ->
                    pendingExchange = false
                    if (abandoned || generation != attempt || pickerOwner !== owner) {
                        abandoned = false
                        auth.signOut()
                        verifiedUid = null
                        show(AccountStatus.GUEST)
                    } else if (completed.isSuccessful) {
                        val current = auth.currentUser
                        if (current == null || completed.result.user?.uid != current.uid) {
                            pickerOwner = null
                            auth.signOut()
                            show(AccountStatus.ERROR)
                        } else {
                            verify(current, attempt)
                        }
                    } else {
                        pickerOwner = null
                        show(AccountStatus.ERROR)
                    }
                }
        } catch (cancelled: CancellationException) {
            abandon(owner)
            throw cancelled
        } catch (_: GetCredentialCancellationException) {
            abandon(owner)
        } catch (_: Exception) {
            if (generation == attempt) {
                pickerOwner = null
                pendingExchange = false
                show(AccountStatus.ERROR)
            }
        }
    }

    fun abandon(owner: Any) {
        if (pickerOwner !== owner) return
        pickerOwner = null
        generation++
        if (pendingExchange) {
            abandoned = true
        } else {
            // The owner explicitly left before the Firebase verification completed.
            auth.signOut()
            verifiedUid = null
            show(AccountStatus.GUEST)
        }
    }

    fun signOut() {
        if (pendingExchange || snapshot.state !in setOf(AccountStatus.SIGNED_IN, AccountStatus.ERROR)) return
        generation++
        verifiedUid = null
        pickerOwner = null
        // Do not clear CredentialManager / Google Drive / QR identity state globally.
        auth.signOut()
        show(AccountStatus.GUEST)
    }

    companion object {
        private var instance: ProductAccountSession? = null
        fun open(context: Context): ProductAccountSession? {
            return instance ?: accountAuth(context.applicationContext)?.let {
                ProductAccountSession(it).also { value -> instance = value }
            }
        }
    }
}
