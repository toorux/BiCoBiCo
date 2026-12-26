package ink.tooru.bicobico.platform

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.memory.MemoryCache
import com.pico.spatial.ui.foundation.dsl.launch
import ink.tooru.bicobico.mainApp
import ink.tooru.bicobico.data.Diagnostics
import ink.tooru.bicobico.data.AssetMobileProvider
import ink.tooru.bicobico.data.MobileProvider

internal class SpatialApplication : Application(), ImageLoaderFactory, MobileProvider {
    private val provider = AssetMobileProvider(installationId = {
        val prefs = getSharedPreferences("mobile-client",MODE_PRIVATE)
        prefs.getString("installationId",null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("installationId",it).apply()
        }
    }) { assets.open(it) }
    override val mobileClient get() = provider.mobileClient

    override fun newImageLoader() = ImageLoader.Builder(this)
        .okHttpClient(ink.tooru.bicobico.data.Bili.assets)
        .memoryCache {
            val budget = minOf(Runtime.getRuntime().maxMemory() / 5, 48L * 1024 * 1024)
            MemoryCache.Builder(this).maxSizeBytes(budget.toInt()).build()
        }
        .components { add(FocusedAnimation.Factory()) }.build()

    override fun onCreate() {
        super.onCreate()
        ink.tooru.bicobico.data.NetworkCompatibility.start(this)
        Diagnostics.start(noBackupFilesDir) { sampleDeviceState() }
        launch(::mainApp)
    }
}
