package ink.tooru.bicobico.data

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties

private const val DEFAULT_MOBI_APP = "android_hd"
private const val DEFAULT_FEED_MOBI_APP = "android_i"
private val mobileAppId = Regex("[A-Za-z0-9][A-Za-z0-9_.-]*")

// Packaged credentials are extractable. Only use a grant that permits client-side signing.
internal class AssetMobileProvider(private val installationId: () -> String = { java.util.UUID.randomUUID().toString() },
                                   private val open: (String) -> InputStream) : MobileProvider {
    override val mobileClient: MobileClient? by lazy {
        val fields = Properties()
        try {
            open("mobile-auth.properties").bufferedReader(Charsets.UTF_8).use { fields.load(it) }
        } catch (_: IOException) {
            return@lazy null
        } catch (_: IllegalArgumentException) {
            return@lazy null // Invalid properties escape. Never log the input.
        }
        fun field(name: String) = fields.getProperty(name)?.trim()?.takeIf {
            it.isNotBlank() && it.all { c -> c.code in 33..126 }
        }
        val key = field("APP_KEY")?.takeUnless { '/' in it } ?: return@lazy null
        val secret = field("APP_SECRET") ?: return@lazy null
        // A malformed override must never select a different token audience by falling back.
        val overrideApp = fields.getProperty("MOBI_APP")?.trim()?.takeIf { it.isNotEmpty() }
        val app = overrideApp ?: DEFAULT_MOBI_APP
        if (!mobileAppId.matches(app)) return@lazy null
        val localId = field("LOCAL_ID") ?: field("BUVID") ?: installationId()
        MobileClient(key,app,localId,buvid = field("BUVID"),channel = field("CHANNEL"),
            feedMobiApp = overrideApp ?: DEFAULT_FEED_MOBI_APP,
            appId = field("APP_ID")?.toIntOrNull()?.takeIf { it > 0 },
            qrLocalId = field("LOCAL_ID") ?: "0",sign = { query ->
            val digest = MessageDigest.getInstance("MD5")
            digest.update(query.encodeToByteArray())
            digest.digest(secret.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        })
    }
}
