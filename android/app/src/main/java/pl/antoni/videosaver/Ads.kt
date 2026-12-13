package pl.antoni.videosaver

import android.app.Activity
import android.view.View
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.StartAppSDK

/**
 * Reklamy Start.io — JEDYNY format to banner w zakładkach Pobrane i Więcej.
 * Bez rewarded, interstitiali, native, splash i return ads.
 * Cała aplikacja (w tym edytor) jest darmowa; banner niczego nie odblokowuje.
 * SDK inicjalizowane w kodzie dopiero po wyborze zgody prywatności;
 * odmowa personalizacji = reklamy niespersonalizowane (flaga „pas”).
 */
object AdsConfig {
    /** App ID aplikacji VideoSaver z panelu Start.io (konto Antoniego). */
    const val STARTIO_APP_ID = "211364845"

    /** Tryb testowy Start.io — TYLKO do testów deweloperskich, nigdy w release. */
    const val STARTIO_TEST_ADS = false

    val adsActive: Boolean get() = STARTIO_APP_ID.isNotBlank()
}

object StartIoAds {
    private var initialized = false
    private var banner: Banner? = null
    @Volatile var bannerLoaded: Boolean = false
        private set

    fun initIfNeeded(activity: Activity, personalized: Boolean, onReady: () -> Unit = {}) {
        if (!AdsConfig.adsActive) return
        if (initialized) {
            runCatching {
                StartAppSDK.setUserConsent(
                    activity, "pas", System.currentTimeMillis(), personalized)
            }
            onReady()
            return
        }
        initialized = true
        try {
            StartAppAd.disableSplash()
            StartAppAd.disableAutoInterstitial()
            if (AdsConfig.STARTIO_TEST_ADS) StartAppSDK.setTestAdsEnabled(true)
            StartAppSDK.initParams(activity.applicationContext, AdsConfig.STARTIO_APP_ID)
                .setReturnAdsEnabled(false)
                .setCallback {
                    runCatching {
                        StartAppSDK.setUserConsent(
                            activity, "pas", System.currentTimeMillis(), personalized)
                    }
                    activity.runOnUiThread { onReady() }
                }
                .init()
        } catch (e: Exception) {
            initialized = false
        }
    }

    /**
     * Jeden egzemplarz bannera, przepinany między zakładkami.
     * [onLoaded] wołane po załadowaniu reklamy — dopiero wtedy UI pokazuje
     * miejsce na banner (bez pustej dziury, gdy reklamy brak).
     */
    fun bannerView(activity: Activity, onLoaded: () -> Unit): Banner? {
        if (!AdsConfig.adsActive) return null
        banner?.let { return it }
        val b = try {
            Banner(activity, object : BannerListener {
                override fun onReceiveAd(view: View) {
                    bannerLoaded = true
                    activity.runOnUiThread { onLoaded() }
                }
                override fun onFailedToReceiveAd(view: View) { bannerLoaded = false }
                override fun onImpression(view: View) {}
                override fun onClick(view: View) {}
            })
        } catch (e: Exception) {
            return null
        }
        banner = b
        return b
    }
}
