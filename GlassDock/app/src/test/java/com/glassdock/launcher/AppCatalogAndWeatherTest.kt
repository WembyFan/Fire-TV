package com.glassdock.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AppCatalogAndWeatherTest {

    @Test
    fun resolveDynamicSpecClassifiesPopularBrandsWithCustomCardThemes() {
        val plex = AppCatalog.resolveDynamicSpec("com.plexapp.android", "Plex")
        assertEquals("plex", plex.id)
        assertEquals("Media Server", plex.category)
        assertEquals("#3D2C09", plex.cardTopHex)

        val jellyfin = AppCatalog.resolveDynamicSpec("org.jellyfin.androidtv", "Jellyfin")
        assertEquals("jellyfin", jellyfin.id)
        assertEquals("#2E1647", jellyfin.cardTopHex)

        val pro7 = AppCatalog.resolveDynamicSpec("de.prosieben.tv", "ProSieben")
        assertEquals("pro7", pro7.id)
        assertEquals("#E6001A", pro7.accentHex)
        assertEquals("#4A0912", pro7.cardTopHex)

        val smartTube = AppCatalog.resolveDynamicSpec("com.teamsmart.videomanager.tv", "SmartTube")
        assertEquals("smarttube", smartTube.id)
        assertEquals("Video", smartTube.category)

        val dazn = AppCatalog.resolveDynamicSpec("com.dazn", "DAZN")
        assertEquals("dazn", dazn.id)
        assertEquals("Sports", dazn.category)

        val vpn = AppCatalog.resolveDynamicSpec("com.wireguard.android", "WireGuard")
        assertEquals("vpn", vpn.id)
        assertEquals("VPN", vpn.category)

        val mediathek = AppCatalog.resolveDynamicSpec("de.tagesschau.tv", "Tagesschau")
        assertEquals("mediathek", mediathek.id)
        assertEquals("Mediathek", mediathek.category)

        val systemApp = AppCatalog.resolveDynamicSpec("com.amazon.venezia", "Appstore")
        assertEquals("generic", systemApp.id)
        assertEquals("App", systemApp.category)

        // Verify ZDF and ARD core entries have custom card gradients (not generic fallback)
        val zdf = AppCatalog.coreLibraryApps.first { it.id == "zdf" }
        val ard = AppCatalog.coreLibraryApps.first { it.id == "ard" }
        assertNotEquals("#162033", zdf.cardTopHex)
        assertNotEquals("#162033", ard.cardTopHex)
    }

    @Test
    fun formatWeatherSupportsCelsiusAndFahrenheit() {
        assertEquals("  ·  20°C Clear", WeatherClient.formatWeather(20.0, 0, fahrenheit = false))
        assertEquals("  ·  68°F Clear", WeatherClient.formatWeather(20.0, 0, fahrenheit = true))
        assertEquals("  ·  0°C Rain", WeatherClient.formatWeather(0.2, 61, fahrenheit = false))
        assertEquals("  ·  32°F Snow", WeatherClient.formatWeather(0.0, 71, fahrenheit = true))
    }
}
