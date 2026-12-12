package com.lagradost.quicknovel.util

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Log
import android.widget.ImageView
import androidx.annotation.DrawableRes
import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.dispose
import coil3.load
import coil3.memory.MemoryCache
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import com.lagradost.nicehttp.ignoreAllSSLErrors
import com.lagradost.quicknovel.BuildConfig
import com.lagradost.quicknovel.network.CloudflareKiller
import com.lagradost.quicknovel.ui.UiImage
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.ByteBuffer

// Taken from cs3

/**
 * Options for dynamic interceptor behavior per-request
 */

class DynamicInterceptor : Interceptor {
    private val cloudflareKiller by lazy { CloudflareKiller() }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()

        val useCloudflare = request.header(DefaultImagesHeaders.useCloudflareKillerHeader.first) == "true"
        val useIgnore500 = request.header(DefaultImagesHeaders.useIgnore500Header.first) == "true"

        val cleanBuilder = request.newBuilder()
            .removeHeader(DefaultImagesHeaders.useCloudflareKillerHeader.first)
            .removeHeader(DefaultImagesHeaders.useIgnore500Header.first)
        if (request.header("User-Agent").isNullOrBlank()) {
            cleanBuilder.header("User-Agent", com.lagradost.quicknovel.USER_AGENT)
        }
        if (request.header("Accept").isNullOrBlank()) {
            cleanBuilder.header("Accept", "image/avif,image/webp,image/apng,image/png,image/jpeg,*/*;q=0.8")
        }
        val cleanRequest = cleanBuilder.build()

        val initialResponse = chain.proceed(cleanRequest)
        val response = if (useCloudflare && isChallengeResponse(initialResponse)) {
            initialResponse.close()
            val cleanChain = object : Interceptor.Chain by chain {
                override fun request() = cleanRequest
            }
            cloudflareKiller.intercept(cleanChain)
        } else {
            initialResponse
        }
        return if (useIgnore500 && response.code == 500) {
            response.newBuilder()
                .code(200)
                .message("Forced OK from 500")
                .build()
        } else {
            response
        }
    }

    private fun isChallengeResponse(response: Response): Boolean {
        val sample = runCatching { response.peekBody(1024 * 10).string() }.getOrDefault("")
        return com.lagradost.quicknovel.network.isCloudflareChallengeResponse(
            statusCode = response.code,
            cfRay = response.header("cf-ray"),
            server = response.header("server"),
            cfMitigated = response.header("cf-mitigated"),
            location = response.header("location"),
            bodySample = sample,
        )
    }
}


object ImageLoader {
    private const val TAG = "CoilImgLoader"

    private val sharedClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .ignoreAllSSLErrors()
            .addInterceptor(DynamicInterceptor())
            .build()
    }

    internal fun buildImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .crossfade(150)
        .allowHardware(false) // SDK_INT >= 28, cant use hardware bitmaps for Palette Builder
        .diskCachePolicy(CachePolicy.ENABLED)
        .networkCachePolicy(CachePolicy.ENABLED)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, 0.12)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("qn_image_cache").toOkioPath())
                .maxSizeBytes(256L * 1024 * 1024)
                .maxSizePercent(0.03)
                .build()
        }
        /** Pass interceptors with care, unnecessary passing tokens to servers
        or image hosting services causes unauthorized exceptions **/
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { sharedClient }))
        }
        .also {
            it.setupCoilLogger()
            Log.d(TAG, "buildImageLoader: Setting COIL Image Loader.")
        }
        .build()

    /** Record image load errors concisely without flooding logcat on scrolling thumbnail grids. **/
    internal fun ImageLoader.Builder.setupCoilLogger() {
        eventListener(object : EventListener() {
            override fun onError(request: ImageRequest, result: ErrorResult) {
                super.onError(request, result)
                if (BuildConfig.DEBUG) {
                    Log.w(TAG, "Error loading image ${request.data}: ${result.throwable.message}")
                }
            }
        })
    }

    /** we use coil's built in loader with our global synchronized instance, this way we achieve
    latest and complete functionality as well as stability **/
    private fun ImageView.loadImageInternal(
        imageData: Any?,
        headers: Map<String, String>? = null,
        builder: ImageRequest.Builder.() -> Unit = {} // for placeholder, error & transformations
    ) {
        // clear image to avoid loading & flickering issue at fast scrolling (e.g, an image recycler)
        this.dispose()

        if(imageData == null) return // Just in case

        // setImageResource is better than coil3 on resources due to attr
        if(imageData is Int) {
            this.setImageResource(imageData)
            return
        }

        // Use Coil's built-in load method but with our custom module & a decent USER-AGENT always
        // which can be overridden by extensions.
        this.load(imageData, SingletonImageLoader.get(context)) {
            this.httpHeaders(NetworkHeaders.Builder().also { headerBuilder ->
                headers?.forEach { (key, value) ->
                    headerBuilder[key] = value
                }
            }.build())
            builder() // if passed
        }
    }

    /** TYPE_SAFE_LOADERS **/
    fun ImageView.loadImage(
        imageData: UiImage?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = when (imageData) {
        is UiImage.Image -> loadImageInternal(
            imageData = imageData.url,
            headers = imageData.headers,
            builder = builder
        )

        is UiImage.Bitmap -> loadImageInternal(imageData = imageData.bitmap, builder = builder)
        is UiImage.Drawable -> loadImageInternal(imageData = imageData.resId, builder = builder)
        null -> loadImageInternal(null, builder = builder)
        is UiImage.Uri -> loadImageInternal(imageData = imageData.uri, builder = builder)
    }

    fun ImageView.loadImage(
        imageData: String?,
        headers: Map<String, String>? = null,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(
        imageData = imageData,
        headers = headers,
        builder = builder
    )

    fun ImageView.loadImage(
        imageData: Uri?,
        headers: Map<String, String>? = null,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData, headers, builder)

    fun ImageView.loadImage(
        imageData: HttpUrl?,
        headers: Map<String, String>? = null,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData, headers, builder)

    fun ImageView.loadImage(
        imageData: File?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)

    fun ImageView.loadImage(
        @DrawableRes imageData: Int?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)

    fun ImageView.loadImage(
        imageData: Drawable?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)

    fun ImageView.loadImage(
        imageData: Bitmap?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)

    fun ImageView.loadImage(
        imageData: ByteArray?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)

    fun ImageView.loadImage(
        imageData: ByteBuffer?,
        builder: ImageRequest.Builder.() -> Unit = {}
    ) = loadImageInternal(imageData = imageData, builder = builder)
}