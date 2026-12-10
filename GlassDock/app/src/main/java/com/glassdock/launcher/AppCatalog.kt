package com.glassdock.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import android.widget.Toast

data class AppSpec(
    val id: String,
    val label: String,
    val category: String,
    val tagline: String,
    val accentHex: String,
    val tileTopHex: String,
    val tileBottomHex: String,
    val cardTopHex: String = "#162033",
    val cardBottomHex: String = "#0B101A",
    val packages: List<String>,
    /** Non-null for pinned website shortcuts; opened in [WebViewActivity] instead of an app. */
    val webUrl: String? = null
)

object AppCatalog {

    val dockApps = listOf(
        AppSpec(
            "prime", "Prime Video", "Streaming", "Movies, originals & live sports",
            "#00A8E1", "#00A8E1", "#006A9E", "#0C3547", "#061520",
            listOf("com.amazon.firebat", "com.amazon.avod", "com.amazon.avod.thirdpartyclient")
        ),
        AppSpec(
            "disney", "Disney+", "Streaming", "Disney, Pixar, Marvel & Star Wars",
            "#3B82F6", "#143EB8", "#0A1D56", "#102A6B", "#07102E",
            listOf("com.disney.disneyplus")
        ),
        AppSpec(
            "netflix", "Netflix", "Streaming", "Series, films & documentaries",
            "#E50914", "#1A1A1E", "#0D0D10", "#4A0B0E", "#1A0506",
            listOf("com.netflix.ninja")
        ),
        AppSpec(
            "youtube", "YouTube", "Video", "Subscriptions & recommended videos",
            "#FF3B30", "#FF1A1A", "#B80000", "#4A1212", "#1C0707",
            listOf("com.amazon.firetv.youtube", "com.google.android.youtube.tv")
        )
    )

    val coreLibraryApps = dockApps + listOf(
        AppSpec(
            "zdf", "ZDF Mediathek", "Mediathek", "Public TV, news & documentaries",
            "#FA7D19", "#FA7D19", "#C45600", "#4A2408", "#1B0D03",
            packages = listOf("com.zdf.android.mediathek", "de.zdf.android.mediathek")
        ),
        AppSpec(
            "ard", "ARD Mediathek", "Mediathek", "Das Erste & regional channels",
            "#3B82F6", "#0052E0", "#00227A", "#0B235E", "#040D26",
            packages = listOf("de.swr.ard.avp.mobile.android.amazon", "de.swr.avp.ard.tv")
        ),
        AppSpec(
            "expressvpn", "ExpressVPN", "VPN", "Encrypted network tunnel",
            "#DA3940", "#DA3940", "#9E1C22", "#451014", "#190608",
            packages = listOf("com.expressvpn.vpn")
        )
    )

    private val extraBrandMatchers = listOf(
        BrandRule(
            "pro7", "TV & Streaming", "ProSieben shows, series & live TV",
            "#E6001A", "#E6001A", "#990011", "#4A0912", "#1A0407",
            listOf("prosieben", "pro7", "sevenone")
        ),
        BrandRule(
            "joyn", "Streaming", "Live TV, ProSieben, SAT.1 & originals",
            "#00E5A0", "#0F2922", "#051310", "#083A2C", "#031712",
            listOf("joyn")
        ),
        BrandRule(
            "rtl", "Streaming", "RTL+, live channels & reality shows",
            "#E11D48", "#E11D48", "#881337", "#480D21", "#19050C",
            listOf("rtlplus", "tvnow", "de.rtl")
        ),
        BrandRule(
            "plex", "Media Server", "Personal movies, shows & live TV",
            "#E5A00D", "#282A2D", "#15171A", "#3D2C09", "#161004",
            listOf("plex")
        ),
        BrandRule(
            "jellyfin", "Media Server", "Self-hosted media library & live TV",
            "#AA5CC3", "#00A4DC", "#7B3FA0", "#2E1647", "#11081C",
            listOf("jellyfin")
        ),
        BrandRule(
            "kodi", "Media Center", "Open-source home theater hub",
            "#17B2E7", "#17B2E7", "#0E6B8F", "#0B3345", "#05151E",
            listOf("kodi", "xbmc")
        ),
        BrandRule(
            "smarttube", "Video", "Ad-free YouTube client for TV",
            "#FF5252", "#261314", "#12090A", "#451114", "#190607",
            listOf("smarttube", "teamsmart", "liskovsoft")
        ),
        BrandRule(
            "stremio", "Streaming", "Watch movies, series & channels",
            "#8A5AAB", "#7B5BF5", "#432889", "#2B1B54", "#100921",
            listOf("stremio")
        ),
        BrandRule(
            "appletv", "Streaming", "Apple Originals, MLS & cinema",
            "#E2E8F0", "#27272A", "#111113", "#262A33", "#0D0F14",
            listOf("apple.atve", "appletv", "apple tv")
        ),
        BrandRule(
            "paramount", "Streaming", "Movies, CBS & Paramount Originals",
            "#3B82F6", "#0064FF", "#002B80", "#092459", "#040E26",
            listOf("paramount", "cbs.ott")
        ),
        BrandRule(
            "max", "Streaming", "HBO series, movies & Max Originals",
            "#60A5FA", "#002BE7", "#001473", "#0C1B5C", "#050A24",
            listOf("wbd.stream", "hbo.hbonow", "hbomax", "max.stream")
        ),
        BrandRule(
            "dazn", "Sports", "Live football, boxing & sports",
            "#F8FAFC", "#1C1F24", "#0A0C0F", "#23272F", "#0B0D11",
            listOf("dazn")
        ),
        BrandRule(
            "crunchyroll", "Anime", "Simulcasts, anime & manga",
            "#F47521", "#F47521", "#B84D09", "#4A2209", "#1C0C04",
            listOf("crunchyroll")
        ),
        BrandRule(
            "sky", "Streaming", "WOW & Sky series, cinema & sport",
            "#38BDF8", "#0284C7", "#4F46E5", "#12234F", "#070D21",
            listOf("sky.nowtv", "sky.de", "skygo", "wowtv")
        ),
        BrandRule(
            "arte", "Mediathek", "European culture, cinema & docs",
            "#FA481C", "#FA481C", "#B82A08", "#4A1609", "#1B0703",
            listOf("arte")
        ),
        BrandRule(
            "spotify", "Music", "Music, podcasts & playlists",
            "#1DB954", "#1DB954", "#117A37", "#0C3B1D", "#05170C",
            listOf("spotify")
        ),
        BrandRule(
            "twitch", "Live", "Live gaming, esports & streams",
            "#9146FF", "#9146FF", "#5B24B8", "#2F1459", "#120724",
            listOf("twitch")
        ),
        BrandRule(
            "vlc", "Player", "Universal local & network media player",
            "#FF8800", "#FF8800", "#B35900", "#4A2606", "#1A0D03",
            listOf("videolan", "vlc")
        ),
        BrandRule(
            "livetv", "Live TV", "Live television & cloud DVR",
            "#2DD4BF", "#0D9488", "#115E59", "#0B3835", "#041615",
            listOf("waipu", "zattoo", "magentatv", "tivimate", "iptv")
        ),
        BrandRule(
            "vpn", "VPN", "Encrypted network tunnel",
            "#38BDF8", "#1E3A8A", "#0F172A", "#0D254F", "#050E21",
            listOf("nordvpn", "surfshark", "mullvad", "wireguard", "tailscale", "protonvpn", "vpn")
        )
    )

    private val fallbackPalettes = listOf(
        Triple("#38BDF8", "#1E3A5F", "#0F2038"),
        Triple("#A78BFA", "#3B2667", "#1F143A"),
        Triple("#34D399", "#134E4A", "#0A2C2A"),
        Triple("#FB923C", "#6B2F12", "#3A1909"),
        Triple("#F472B6", "#641E44", "#360F24"),
        Triple("#60A5FA", "#1D3557", "#0E1B2E")
    )

    private data class BrandRule(
        val iconId: String,
        val category: String,
        val tagline: String,
        val accentHex: String,
        val tileTopHex: String,
        val tileBottomHex: String,
        val cardTopHex: String,
        val cardBottomHex: String,
        val keywords: List<String>
    )

    /**
     * Returns only the entries from [coreLibraryApps] that are currently installed
     * and launchable on this TV device.
     */
    fun installedCoreApps(pm: PackageManager): List<AppSpec> {
        return coreLibraryApps.filter { isInstalled(pm, it) }
    }

    fun isInstalled(pm: PackageManager, app: AppSpec): Boolean {
        return app.packages.any { pkg ->
            pm.getLeanbackLaunchIntentForPackage(pkg) != null ||
                pm.getLaunchIntentForPackage(pkg) != null ||
                (app.id == "prime" && isPrimeInstalled(pm))
        }
    }

    private fun isPrimeInstalled(pm: PackageManager): Boolean {
        return runCatching { pm.getPackageInfo("com.amazon.firebat", 0) }.isSuccess
    }

    /**
     * Creates a lightweight vector icon for themed apps, or displays the app's real
     * installed icon for unrecognized apps (falling back to a crisp monogram if unavailable).
     */
    fun createIconView(context: Context, app: AppSpec, paddingDp: Int = 8): View {
        if (app.webUrl != null) {
            return AppIconView(context, AppIconView.WEBSITE_ICON_ID, app.label)
        }
        if (app.id in AppIconView.BRANDED_ICON_IDS) {
            return AppIconView(context, app.id, app.label)
        }
        val drawable = loadSystemAppIcon(context.packageManager, app.packages)
        if (drawable != null) {
            return ImageView(context).apply {
                setImageDrawable(drawable)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = context.dp(paddingDp)
                setPadding(pad, pad, pad, pad)
            }
        }
        return AppIconView(context, app.id, app.label)
    }

    private fun loadSystemAppIcon(pm: PackageManager, packages: List<String>): Drawable? {
        return packages.firstNotNullOfOrNull { pkg ->
            runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
        }
    }

    fun queryInstalledApps(
        pm: PackageManager,
        excluded: Set<String>
    ): Pair<List<AppSpec>, List<AppSpec>> {
        val discovered = linkedMapOf<String, String>()
        val queries = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        )
        for (query in queries) {
            pm.queryIntentActivities(query, 0).forEach { info ->
                val pkg = info.activityInfo.packageName
                if (pkg !in excluded && pkg !in discovered) {
                    discovered[pkg] = info.loadLabel(pm).toString()
                }
            }
        }

        val promoted = mutableListOf<AppSpec>()
        val others = mutableListOf<AppSpec>()

        discovered.entries
            .sortedBy { it.value.lowercase() }
            .forEach { (pkg, label) ->
                val spec = resolveDynamicSpec(pkg, label)
                if (spec.category != "App") promoted.add(spec) else others.add(spec)
            }

        return promoted to others
    }

    fun launch(context: Context, app: AppSpec) {
        val webUrl = app.webUrl
        if (webUrl != null) {
            context.startActivity(WebViewActivity.intentFor(context, webUrl, app.label))
            return
        }
        val pm = context.packageManager
        val intent = app.packages.firstNotNullOfOrNull { pkg ->
            pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
        }

        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return
        }

        if (app.id == "prime" && launchPrimeFallback(context)) return
        Toast.makeText(context, "${app.label} is not installed", Toast.LENGTH_SHORT).show()
    }

    private val systemPrefixes = listOf("com.amazon.", "com.android.", "android.")

    private val mediathekKeywords = listOf(
        "mediathek", "3sat", "tagesschau", "kika", "phoenix", "br24", "ndr", "wdr", "mdr"
    )

    internal fun resolveDynamicSpec(pkg: String, label: String): AppSpec {
        val lowerPkg = pkg.lowercase()
        val palette = fallbackPalettes[(pkg.hashCode() and 0x7fffffff) % fallbackPalettes.size]

        // Keep Amazon/Android system utilities tucked under "Other apps"
        if (systemPrefixes.any { lowerPkg.startsWith(it) }) {
            return buildGenericSpec(pkg, label, "generic", "App", "System & other", palette)
        }

        val haystack = "$lowerPkg ${label.lowercase()}"
        val matched = extraBrandMatchers.firstOrNull { rule ->
            rule.keywords.any { haystack.contains(it) }
        }
        if (matched != null) {
            return AppSpec(
                id = matched.iconId,
                label = label,
                category = matched.category,
                tagline = matched.tagline,
                accentHex = matched.accentHex,
                tileTopHex = matched.tileTopHex,
                tileBottomHex = matched.tileBottomHex,
                cardTopHex = matched.cardTopHex,
                cardBottomHex = matched.cardBottomHex,
                packages = listOf(pkg)
            )
        }

        val isMediathek = mediathekKeywords.any { haystack.contains(it) }
        return if (isMediathek) {
            buildGenericSpec(pkg, label, "mediathek", "Mediathek", "Streaming & TV", palette)
        } else {
            buildGenericSpec(pkg, label, "generic", "App", "Installed app", palette)
        }
    }

    private fun buildGenericSpec(
        pkg: String,
        label: String,
        iconId: String,
        category: String,
        tagline: String,
        palette: Triple<String, String, String>
    ): AppSpec = AppSpec(
        id = iconId,
        label = label,
        category = category,
        tagline = tagline,
        accentHex = palette.first,
        tileTopHex = palette.second,
        tileBottomHex = palette.third,
        packages = listOf(pkg)
    )

    private fun launchPrimeFallback(context: Context): Boolean = runCatching {
        context.startActivity(Intent().apply {
            component = ComponentName(
                "com.amazon.firebat",
                "com.amazon.firebatcore.deeplink.DeepLinkRoutingActivity"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }.isSuccess
}
