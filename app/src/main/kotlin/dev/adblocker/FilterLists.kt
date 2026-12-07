package dev.adblocker

import android.content.Context
import java.io.File

data class FilterList(
    val id: String,
    val name: String,
    val url: String,
    val description: String,
    val defaultOn: Boolean,
)

object FilterLists {
    val ALL = listOf(
        FilterList(
            "hagezi_pro", "HaGeZi Pro",
            "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/pro.txt",
            "Ads, trackers and in-app ad SDKs. Balanced, few breakages.", true,
        ),
        FilterList(
            "adguard_dns", "AdGuard DNS filter",
            "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
            "AdGuard's DNS list for ads and trackers.", true,
        ),
        FilterList(
            "adguard_mobile", "AdGuard Mobile Ads",
            "https://filters.adtidy.org/extension/ublock/filters/11.txt",
            "Mobile app ad networks (only its domain rules are used).", false,
        ),
        FilterList(
            "oisd_big", "OISD Big",
            "https://big.oisd.nl",
            "Very large list, few false positives.", false,
        ),
        FilterList(
            "stevenblack", "StevenBlack hosts",
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
            "Classic hosts file of ad and malware domains.", false,
        ),
    )

    fun file(ctx: Context, id: String) = File(ctx.filesDir, "lists/$id.txt")
}

/** Ad SDK domains blocked even before any list is downloaded. */
object BuiltinRules {
    val AD_SDK_DOMAINS = listOf(
        // Google AdMob / Ad Manager
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        // Meta Audience Network
        "an.facebook.com",
        // AppLovin
        "applovin.com", "applvn.com",
        // Pangle (ByteDance)
        "pangle.io", "pangleglobal.com", "pangle-ads.com",
        // Mintegral
        "rayjump.com", "mintegral.net", "mtgglobals.com",
        // Unity Ads
        "unityads.unity3d.com",
        // ironSource
        "supersonicads.com", "ironsrc.mobi",
        // Vungle / Liftoff, Chartboost, InMobi, AdColony, Start.io
        "vungle.com", "chartboost.com", "inmobi.com", "adcolony.com", "startappservice.com",
    )
}
