package com.lagradost.quicknovel.mvvm

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.core.view.doOnAttach
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.viewbinding.ViewBinding
import com.lagradost.quicknovel.BuildConfig
import com.lagradost.quicknovel.ErrorLoadingException
import com.lagradost.quicknovel.MLException
import com.lagradost.quicknovel.ui.BaseFragment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLHandshakeException
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

const val DEBUG_EXCEPTION = "THIS IS A DEBUG EXCEPTION!"

class DebugException(message: String) : Exception("$DEBUG_EXCEPTION\n$message")

inline fun debugException(message: () -> String) {
    if (BuildConfig.DEBUG) {
        throw DebugException(message.invoke())
    }
}

inline fun debugWarning(message: () -> String) {
    if (BuildConfig.DEBUG) {
        logError(DebugException(message.invoke()))
    }
}

inline fun debugAssert(assert: () -> Boolean, message: () -> String) {
    if (BuildConfig.DEBUG && assert.invoke()) {
        throw DebugException(message.invoke())
    }
}

inline fun debugWarning(assert: () -> Boolean, message: () -> String) {
    if (BuildConfig.DEBUG && assert.invoke()) {
        logError(DebugException(message.invoke()))
    }
}

fun <T> ComponentActivity.observe(liveData: LiveData<T>, action: (t: T) -> Unit) {
    liveData.removeObservers(this)
    liveData.observe(this) { it?.let { t -> action(t) } }
}

fun <T> ComponentActivity.observeNullable(liveData: LiveData<T>, action: (t: T) -> Unit) {
    liveData.removeObservers(this)
    liveData.observe(this, action)
}

fun <T, V : ViewBinding> BaseFragment<V>.observe(liveData: LiveData<T>, action: (t: T) -> Unit) {
    observeNullable(liveData) { t -> t?.run(action) }
}

/**
 * Attaches an observable to the root binding, instead of the fragment. This is more efficient as
 * it will not call observe if the view is in the background.
 * */
fun <T, V : ViewBinding> BaseFragment<V>.observeNullable(
    liveData: LiveData<T>, action: (t: T) -> Unit
) {
    val root = this.binding?.root
    if (root == null) {
        liveData.removeObservers(this)
        liveData.observe(this, action)
    } else {
        root.doOnAttach { view ->
            // On attach should make findViewTreeLifecycleOwner non null, but use "this" just in case
            val owner: LifecycleOwner = view.findViewTreeLifecycleOwner() ?: this@observeNullable
            liveData.removeObservers(owner)
            liveData.observe(owner, action)
        }
    }
}

sealed class Resource<out T> {
    data class Success<out T>(val value: T) : Resource<T>()
    data class Failure(
        val cause: Throwable?,
        val errorString: String,
    ) : Resource<Nothing>()

    data class Loading(val url: String? = null) : Resource<Nothing>()
}

fun logError(throwable: Throwable) {
    Log.d("ApiError", "-------------------------------------------------------------------")
    Log.d("ApiError", "safeApiCall: " + throwable.localizedMessage)
    Log.d("ApiError", "safeApiCall: " + throwable.message)
    throwable.printStackTrace()/*try {
        showToast(throwable.stackTraceToString(), Toast.LENGTH_LONG)
    } catch (_ : Throwable) {

    }*/
    Log.d("ApiError", "-------------------------------------------------------------------")
}

@OptIn(ExperimentalContracts::class)
fun <T> safe(apiCall: () -> T): T? {
    contract {
        callsInPlace(apiCall, InvocationKind.AT_MOST_ONCE)
    }
    return try {
        apiCall.invoke()
    } catch (throwable: Throwable) {
        logError(throwable)
        return null
    }
}

@OptIn(ExperimentalContracts::class)
suspend fun <T> safeAsync(apiCall: suspend () -> T): T? {
    contract {
        callsInPlace(apiCall, InvocationKind.AT_MOST_ONCE)
    }
    return try {
        apiCall.invoke()
    } catch (throwable: Throwable) {
        logError(throwable)
        return null
    }
}

fun safeFailMessage(throwable: Throwable): String {
    val stackTraceMsg =
        (throwable.localizedMessage ?: "") + "\n\n" + throwable.stackTrace.joinToString(
            separator = "\n"
        ) {
            "${it.fileName} ${it.lineNumber}"
        }
    return stackTraceMsg
}

fun CoroutineScope.launchSafe(
    context: CoroutineContext = EmptyCoroutineContext,
    start: CoroutineStart = CoroutineStart.DEFAULT,
    block: suspend CoroutineScope.() -> Unit
): Job {
    val obj: suspend CoroutineScope.() -> Unit = {
        try {
            block()
        } catch (e: Exception) {
            logError(e)
        }
    }

    return this.launch(context, start, obj)
}

suspend fun <T, V> Resource<T>.map(transform: suspend (T) -> V): Resource<V> {
    return when (this) {
        is Resource.Failure -> Resource.Failure(this.cause, this.errorString)
        is Resource.Loading -> Resource.Loading(this.url)
        is Resource.Success -> {
            Resource.Success(transform(this.value))
        }
    }
}

fun <T, V> Resource<T>?.letInner(transform: (T) -> V): V? {
    return when (this) {
        is Resource.Success -> {
            transform(this.value)
        }

        else -> null
    }
}


private val jsBridgeArtifactRegex =
    Regex("""\s*\((?:extension-call|qn-compatibility|extension-[^)]+)\.js#\d+\)""")

private fun stripJsBridgeArtifacts(raw: String): String {
    return raw
        .removePrefix("java.lang.IllegalStateException:")
        .removePrefix("IllegalStateException:")
        .replace(jsBridgeArtifactRegex, "")
        .trim()
}

fun throwableToMessage(throwable: Throwable): String {
    com.lagradost.quicknovel.network.CloudflareChallengeManager
        .findCloudflareChallenge(throwable)
        ?.let { challenge ->
            return challenge.message?.takeIf { it.isNotBlank() }
                ?: "Verification required for ${challenge.host}. Tap 'Open verification' to continue."
        }

    return when (throwable) {
        is MLException -> {
            safeFailMessage(throwable)
        }

        is NullPointerException -> {
            for (line in throwable.stackTrace) {
                if (line?.fileName?.endsWith("provider.kt", ignoreCase = true) == true) {
                    return "NullPointerException at ${line.fileName} ${line.lineNumber}\nSite might have updated or added Cloudflare/DDOS protection"
                }
            }
            safeFailMessage(throwable)
        }

        is SocketTimeoutException, is TimeoutException, is TimeoutCancellationException -> {
            val raw = throwable.message?.takeIf { it.isNotBlank() }?.let(::stripJsBridgeArtifacts)
            raw?.takeIf { it.isNotBlank() } ?: "Connection Timeout\nPlease try again later."
        }

        is UnknownHostException, is ConnectException -> {
            "Cannot connect to server, try again later."
        }

        is ErrorLoadingException -> {
            val cause = throwable.cause
            if (cause != null && cause !== throwable) {
                com.lagradost.quicknovel.network.CloudflareChallengeManager
                    .findCloudflareChallenge(cause)
                    ?.let { challenge ->
                        return challenge.message?.takeIf { it.isNotBlank() }
                            ?: "Verification required for ${challenge.host}. Tap 'Open verification' to continue."
                    }
            }
            val cleaned = throwable.message?.let(::stripJsBridgeArtifacts)
            cleaned?.takeIf { it.isNotBlank() } ?: "Error loading, try again later."
        }

        is NotImplementedError -> {
            "This operation is not implemented."
        }

        is SSLHandshakeException -> {
            (throwable.message ?: "SSLHandshakeException") + "\nTry again later."
        }

        is IllegalStateException -> {
            val cause = throwable.cause
            when {
                cause is UnknownHostException || cause is ConnectException ->
                    throwable.message?.let(::stripJsBridgeArtifacts)?.takeIf { it.isNotBlank() }
                        ?: "Cannot connect to server, try again later."
                cause is SocketTimeoutException || cause is TimeoutException || cause is TimeoutCancellationException ->
                    throwable.message?.let(::stripJsBridgeArtifacts)?.takeIf { it.isNotBlank() }
                        ?: "Connection Timeout\nPlease try again later."
                else -> {
                    val msg = throwable.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: throwable.message?.takeIf { it.isNotBlank() }
                    msg?.let(::stripJsBridgeArtifacts)?.takeIf { it.isNotBlank() }
                        ?: safeFailMessage(throwable)
                }
            }
        }

        else -> {
            val root = throwable.cause
            when (root) {
                is SocketTimeoutException, is TimeoutException, is TimeoutCancellationException ->
                    "Connection Timeout\nPlease try again later."
                is UnknownHostException, is ConnectException ->
                    "Cannot connect to server, try again later."
                else -> {
                    val cleaned = throwable.message?.let(::stripJsBridgeArtifacts)
                    if (!cleaned.isNullOrBlank() && root == null && throwable.stackTrace.isEmpty()) {
                        cleaned
                    } else {
                        safeFailMessage(throwable)
                    }
                }
            }
        }
    }
}


fun <T> throwableToResource(throwable: Throwable): Resource<T> {
    when (throwable) {
        is MLException -> {
            throwable.cause?.let {
                return Resource.Failure(throwable, throwableToMessage(it))
            }
        }

        else -> {
        }
    }
    return Resource.Failure(throwable, throwableToMessage(throwable))
}

suspend fun <T> safeApiCall(
    apiCall: suspend () -> T,
): Resource<T> {
    return withContext(Dispatchers.IO) {
        try {
            Resource.Success(apiCall.invoke())
        } catch (throwable: Throwable) {
            logError(throwable)
            throwableToResource(throwable)
        }
    }
}