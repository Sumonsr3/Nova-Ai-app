package com.novaai.app.data

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.novaai.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * একাউন্ট লগইন শুধু Google দিয়ে (সেটাপের Step 9-এর মতো) — ইমেইল/পাসওয়ার্ড নেই।
 *
 * দুই ধাপের সিস্টেম (ভিডিওর অ্যাপটাও এভাবেই করে):
 *  1) আগে Credential Manager-এর অফিসিয়াল Google account picker (অ্যাপের ভেতরেই শেষ)।
 *  2) সেটা না চললে (ফোনে একাউন্ট নেই / SHA-1 মেলেনি / Play Services সমস্যা)
 *     Firebase Web OAuth — Chrome Custom Tab-এ firebaseapp.com হয়ে Google লগইন।
 *     এই পথে SHA-1 লাগে না, শুধু Firebase Console-এ Google provider চালু থাকলেই হয়।
 * ব্যবহারকারী নিজে বাতিল করলে দ্বিতীয় পথ খোলে না — বাতিল মানে বাতিলই।
 *
 * সেটিংস Firestore-এ users/{uid} ডকুমেন্টে সিঙ্ক হয় (নিজের একাউন্ট ছাড়া কেউ পড়তে
 * পারবে না — প্রজেক্টের firestore.rules Firebase Console-এ বসাতে হবে)।
 * API key কখনো ক্লাউডে ওঠে না: পাসওয়ার্ড ছাড়া সেগুলো এনক্রিপ্ট করে রাখার নিরাপদ
 * উপায় নেই, তাই key শুধু এই ফোনের SecureStore-এই থাকে।
 */
object AccountSync {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    data class AccountUser(val uid: String, val name: String?, val email: String?)

    fun currentUser(): AccountUser? = auth.currentUser?.let {
        AccountUser(it.uid, it.displayName, it.email)
    }

    fun currentEmail(): String? = auth.currentUser?.email

    private fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    /**
     * Google দিয়ে লগইন করে। সফল হলে ক্লাউডে সেটিংস থাকলে রিস্টোর,
     * না থাকলে বর্তমান সেটিংস আপলোড। ctx Activity context হতে হবে
     * (Compose-এর LocalContext.current তাই হয়)।
     */
    suspend fun signInWithGoogle(ctx: Context): String {
        val activity = ctx.findActivity()
            ?: error("Google লগইন এই স্ক্রিন থেকে খোলা যাচ্ছে না।")
        val user = nativeGoogleSignIn(activity) ?: webGoogleSignIn(activity)
        val doc = db.collection("users").document(user.uid).get().await()
        val settings = doc.getString("settings")
        return if (!settings.isNullOrBlank()) {
            Prefs(ctx).importSettings(settings)
            "✓ Linked: ${user.email ?: user.displayName ?: ""} — একাউন্ট থেকে সেটিংস রিস্টোর হয়েছে।"
        } else {
            upload(ctx)
            "✓ Linked: ${user.email ?: user.displayName ?: ""} — সেটিংস একাউন্টে সেভ হয়েছে।"
        }
    }

    /**
     * পথ ১: Credential Manager picker। চললে FirebaseUser, না চললে null
     * (তখন Web OAuth fallback)। ব্যবহারকারী বাতিল করলে error ছোড়ে।
     */
    private suspend fun nativeGoogleSignIn(activity: Activity): FirebaseUser? {
        val webClientId = runCatching { activity.getString(R.string.default_web_client_id) }
            .getOrDefault("")
        if (webClientId.isBlank()) return null
        // বোতাম চাপলে যে picker আসে সেটাই: GetSignInWithGoogleOption।
        // (GetGoogleIdOption + filterByAuthorizedAccounts(true) প্রথমবার ব্যর্থ হয়,
        //  কারণ তখনো কোনো authorized account থাকে না।)
        val option = GetSignInWithGoogleOption.Builder(webClientId).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = try {
            CredentialManager.create(activity).getCredential(activity, request).credential
        } catch (e: GetCredentialCancellationException) {
            error("লগইন বাতিল হয়েছে।")
        } catch (e: GetCredentialException) {
            return null // picker চলল না — Web OAuth পথে যাও
        }
        if (credential !is CustomCredential ||
            credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) return null
        val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        return result.user ?: error("লগইন হয়নি")
    }

    /** পথ ২: Firebase Web OAuth (Chrome Custom Tab), ২ মিনিট timeout। */
    private suspend fun webGoogleSignIn(activity: Activity): FirebaseUser {
        val provider = OAuthProvider.newBuilder("google.com")
            .addCustomParameter("prompt", "select_account")
            .build()
        val result = try {
            withTimeoutOrNull(120_000L) {
                auth.startActivityForSignInWithProvider(activity, provider).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ActivityNotFoundException) {
            error("এই ফোনে ব্রাউজার নেই, তাই Google লগইন শেষ করা যাচ্ছে না।")
        } catch (e: FirebaseAuthException) {
            if (e.errorCode.equals("ERROR_WEB_CONTEXT_CANCELED", ignoreCase = true)) {
                error("লগইন বাতিল হয়েছে।")
            }
            error("Google লগইন হয়নি (${e.errorCode})। Firebase Console-এ Google provider চালু আছে কি না দেখুন।")
        }
        val user = result?.user
            ?: error("Google লগইনে সময় শেষ হয়ে গেছে। ইন্টারনেট দেখে আবার চেষ্টা করুন।")
        return user
    }

    /** বর্তমান সেটিংস (API key ছাড়া) একাউন্টে সেভ করে। পুরোনো পাসওয়ার্ড-ব্যাকআপ মুছে যায়। */
    suspend fun upload(ctx: Context) {
        val user = auth.currentUser ?: error("আগে Google দিয়ে লগইন করুন")
        db.collection("users").document(user.uid).set(
            mapOf(
                "settings" to Prefs(ctx).exportSettings(),
                "email" to (user.email ?: ""),
                "displayName" to (user.displayName ?: ""),
                "provider" to "google",
                "version" to 2,
                "updatedAt" to System.currentTimeMillis(),
                // আগের ইমেইল/পাসওয়ার্ড আমলের এনক্রিপ্ট করা ব্যাকআপ আর পড়া যাবে না, তাই সরিয়ে দেওয়া।
                "backup" to FieldValue.delete(),
            ),
            SetOptions.merge(),
        ).await()
    }

    suspend fun restore(ctx: Context): String {
        val user = auth.currentUser ?: error("আগে Google দিয়ে লগইন করুন")
        val doc = db.collection("users").document(user.uid).get().await()
        val settings = doc.getString("settings")
            ?: error("একাউন্টে কোনো সেটিংস সেভ নেই। আগে SAVE TO ACCOUNT করুন।")
        Prefs(ctx).importSettings(settings)
        return "একাউন্ট থেকে সেটিংস রিস্টোর হয়েছে।"
    }

    /** Firebase + Credential Manager দুটো থেকেই সাইন আউট, নাহলে picker নিজে নিজে আবার লগইন করে ফেলতে পারে। */
    suspend fun signOut(ctx: Context) {
        auth.signOut()
        runCatching {
            CredentialManager.create(ctx).clearCredentialState(ClearCredentialStateRequest())
        }
    }
}
