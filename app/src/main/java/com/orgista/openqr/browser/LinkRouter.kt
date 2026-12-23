package com.orgista.openqr.browser

import android.app.Activity
import android.content.Context
import android.content.pm.verify.domain.DomainVerificationManager
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.icu.text.IDNA
import android.net.Uri
import androidx.core.net.toUri
import com.orgista.openqr.logging.AppLogger
import java.net.IDN
import java.net.URI
import java.net.URLEncoder

/**
 * Turns a scanned QR payload into an outbound VIEW intent.
 *
 * Web links (http/https) go to the app that claims the domain when exactly one
 * does, otherwise to the system browser or chooser. Custom-scheme deep links
 * are only launched when an installed app declares them BROWSABLE. Payloads,
 * URLs and hosts are never logged.
 */
object LinkRouter {
    private val webSchemes = setOf("http", "https")

    private val blockedSchemes = setOf(
        "intent", "javascript", "file", "content", "data", "about", "blob",
        "chrome", "android-app", "vbscript", "filesystem", "ws", "wss"
    )

    // RFC 3986: scheme = ALPHA *( ALPHA / DIGIT / "+" / "-" / "." )
    private val schemePattern = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")

    // A launcher link with nothing after the slashes (instagram://). java.net.URI
    // rejects the empty authority, so it is matched before URI parsing.
    private val bareAppLinkPattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://$")

    private const val hexDigits = "0123456789abcdefABCDEF"

    private val youTubeHosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be")

    const val YOUTUBE_VR_PACKAGE = "com.google.android.apps.youtube.vr.oculus"
    private const val YOUTUBE_VR_IMMERSIVE_ACTIVITY =
        "com.google.android.apps.youtube.vr.activities.YouTubeVrActivity"
    private const val YOUTUBE_VR_PANEL_ACTIVITY =
        "com.google.android.apps.youtube.vr.activities.YouTubeVrPanel2Activity"

    private const val BROWSER_PROBE_URL = "https://example.invalid/"

    const val META_STORE_PACKAGE = "com.oculus.store"
    private val metaStoreHosts = setOf("meta.com", "www.meta.com", "oculus.com", "www.oculus.com")
    private val metaStorePathPrefixes = listOf("/experiences/")
    private val localeSegment = Regex("^[a-z]{2}(-[a-z]{2})?$")
    // Legacy oculus.com links carry a platform segment: /experiences/quest/<id>/
    private val legacyStorePlatforms = setOf("quest", "rift", "go", "gear-vr", "pcvr")

    private const val MATTERPORT_SHOW_HOST = "my.matterport.com"
    private const val MATTERPORT_DISCOVER_HOST = "discover.matterport.com"
    private val matterportForcedParams = listOf("play" to "1", "qs" to "1", "vr" to "1")

    sealed interface ParsedLink {
        val value: String

        data class Web(override val value: String) : ParsedLink {
            override fun toString(): String = "Web(redacted)"
        }
        data class App(override val value: String) : ParsedLink {
            override fun toString(): String = "App(redacted)"
        }
    }

    /** Pure payload validation. Returns null for anything that must not be launched. */
    fun parse(rawValue: String): ParsedLink? {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) {
            return null
        }

        bareAppLinkPattern.matchEntire(trimmed)?.let { match ->
            val bareScheme = match.groupValues[1].lowercase()
            return if (bareScheme in blockedSchemes || bareScheme in webSchemes) null
            else ParsedLink.App("$bareScheme://")
        }

        val uri = parseUri(trimmed) ?: return null
        val rawScheme = uri.scheme ?: return null
        if (!schemePattern.matches(rawScheme)) {
            return null
        }
        val scheme = rawScheme.lowercase()
        if (scheme in blockedSchemes) {
            return null
        }

        if (scheme in webSchemes) {
            val host = uri.host?.trim().orEmpty()
            if (host.isEmpty() || uri.userInfo != null) {
                return null
            }
            // Intent filters match scheme and host case-sensitively, and QR codes in
            // alphanumeric mode are often all-caps (HTTPS://EXAMPLE.COM/…).
            // normalize() resolves "/../" but also merges "//", which breaks links that carry
            // another address in their path (web.archive.org/web/2020/https://…).
            val normalized = (if ("//" in uri.rawPath.orEmpty()) uri else uri.normalize()).toASCIIString()
            val authority = uri.rawAuthority
            val lowered = scheme + normalized.substring(rawScheme.length)
                .replaceFirst("//$authority", "//${authority.lowercase()}")
            return ParsedLink.Web(lowered)
        }

        // App deep links use the hierarchical `scheme://` form. Requiring it keeps
        // data payloads that merely look like a scheme — WIFI:…;P:password;;,
        // BEGIN:VCARD, MECARD:, host:port — from ever reaching another app.
        if (uri.isOpaque || uri.rawSchemeSpecificPart.isNullOrEmpty() || !trimmed.substring(rawScheme.length).startsWith("://")) {
            return null
        }
        // Intent filters match schemes case-sensitively and apps declare them in lowercase.
        return ParsedLink.App(scheme + uri.toASCIIString().substring(rawScheme.length))
    }

    /**
     * Printed codes often hold characters java.net.URI refuses and every browser opens: spaces,
     * "|", "{}", a bare "%". They are escaped behind the host only. A malformed host is still
     * refused, so the site on the label is always the site that opens.
     */
    private fun escapeBehindHost(value: String): String {
        val scheme = value.indexOf("://")
        if (scheme < 0) return value
        val start = value.indexOfAny(charArrayOf('/', '?', '#', '\\'), scheme + 3)
        // A browser reads a backslash up to the query as a slash, here it stays refused.
        if (start < 0 || value[start] == '\\') return value
        var part = '/'
        return buildString {
            append(value, 0, start)
            for (index in start until value.length) {
                val char = value[index]
                val escape = when (char) {
                    '%' -> value.length < index + 3 || !value.substring(index + 1, index + 3).all { it in hexDigits }
                    '[', ']' -> part == '/'
                    '\\' -> part != '/'
                    '#' -> part == '#'
                    else -> char in "\"<>^`{|}" || Character.isSpaceChar(char)
                }
                if (char == '#' || (char == '?' && part == '/')) part = char
                append(if (escape) URLEncoder.encode(char.toString(), "UTF-8").replace("+", "%20") else char)
            }
        }
    }

    /** java.net.URI leaves Unicode (IDN) hosts null; retry with the host punycoded. */
    private fun parseUri(raw: String): URI? {
        val value = if (runCatching { URI(raw) }.isSuccess) raw else escapeBehindHost(raw)
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val authority = uri.rawAuthority
        if (uri.host != null || authority == null || '@' in authority) {
            return uri
        }
        val colon = authority.lastIndexOf(':').takeIf { it > authority.lastIndexOf(']') } ?: -1
        val host = if (colon >= 0) authority.substring(0, colon) else authority
        val port = if (colon >= 0) authority.substring(colon) else ""
        val ascii = hostToAscii(host) ?: return uri
        if (ascii == host) {
            return uri
        }
        val start = value.indexOf(authority)
        if (start < 0) {
            return uri
        }
        val rebuilt = value.substring(0, start) + ascii + port + value.substring(start + authority.length)
        return runCatching { URI(rebuilt) }.getOrNull()?.takeIf { it.host != null } ?: uri
    }

    /**
     * java.net.IDN follows the 2003 rules, which turn faß.de into fass.de: another site than
     * browsers open. Hosts with one of the letters that changed go through the current rules.
     */
    private fun hostToAscii(host: String): String? = runCatching {
        if (host.none { it in "\u00DF\u1E9E\u03C2\u200C\u200D" }) return@runCatching IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES)
        val info = IDNA.Info()
        val rules = IDNA.NONTRANSITIONAL_TO_ASCII or IDNA.USE_STD3_RULES or IDNA.CHECK_BIDI or IDNA.CHECK_CONTEXTJ
        IDNA.getUTS46Instance(rules).nameToASCII(host, StringBuilder(), info).toString().takeUnless { info.hasErrors() }
    }.getOrNull()

    fun isYouTubeHost(host: String?): Boolean =
        host != null && host.lowercase() in youTubeHosts

    fun isYouTubeUrl(url: String): Boolean =
        isYouTubeHost(runCatching { URI(url).host }.getOrNull())

    /**
     * Pure URL rewrites applied to web links before routing. Matterport spaces
     * are sent to the showcase player with auto-play, no fly-in, and the VR button.
     */
    fun rewrite(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = uri.host?.lowercase() ?: return url
        return when (host) {
            in metaStoreHosts -> rewriteMetaStore(uri) ?: url
            MATTERPORT_DISCOVER_HOST -> rewriteMatterportDiscover(uri) ?: url
            MATTERPORT_SHOW_HOST -> rewriteMatterportShow(uri) ?: url
            else -> url
        }
    }

    /**
     * The Store app only claims www.meta.com/experiences/…, so localized
     * (/en-us/experiences/…) and legacy oculus.com links are normalized to that form.
     */
    private fun rewriteMetaStore(uri: URI): String? {
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }.toMutableList()
        if (segments.size >= 2 && localeSegment.matches(segments[0].lowercase()) &&
            segments[1].lowercase() == "experiences"
        ) {
            segments.removeAt(0)
        }
        if (segments.size < 2 || segments[0].lowercase() != "experiences") {
            return null
        }
        segments[0] = "experiences"
        if (segments.size >= 3 && segments[1].lowercase() in legacyStorePlatforms && segments[2].all { it.isDigit() }) {
            segments.removeAt(1)
        }
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "https://www.meta.com/${segments.joinToString("/")}/$query"
    }

    fun isMetaStoreUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        return uri.host?.lowercase() == "www.meta.com" &&
            metaStorePathPrefixes.any { uri.rawPath.orEmpty().startsWith(it) }
    }

    private fun rewriteMatterportDiscover(uri: URI): String? {
        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        if (segments.size < 2 || segments[0] != "space") {
            return null
        }
        val id = URLEncoder.encode(segments[1], "UTF-8")
        return buildMatterportShowUrl(id, queryPairs(uri.rawQuery), uri.rawFragment)
    }

    private fun rewriteMatterportShow(uri: URI): String? {
        val path = uri.rawPath.orEmpty()
        if (path != "/show" && path != "/show/") {
            return null
        }
        val pairs = queryPairs(uri.rawQuery)
        val id = pairs.firstOrNull { it.first == "m" }?.second
        if (id.isNullOrEmpty()) {
            return null
        }
        return buildMatterportShowUrl(id, pairs, uri.rawFragment)
    }

    private fun buildMatterportShowUrl(
        id: String,
        existing: List<Pair<String, String?>>,
        rawFragment: String?
    ): String {
        val overridden = matterportForcedParams.map { it.first }.toSet() + "m"
        val params = buildList {
            add("m=$id")
            existing.filter { it.first !in overridden }.forEach { (key, value) ->
                add(if (value == null) key else "$key=$value")
            }
            matterportForcedParams.forEach { (key, value) -> add("$key=$value") }
        }
        val fragment = rawFragment?.let { "#$it" }.orEmpty()
        return "https://$MATTERPORT_SHOW_HOST/show/?${params.joinToString("&")}$fragment"
    }

    private fun queryPairs(rawQuery: String?): List<Pair<String, String?>> =
        rawQuery.orEmpty()
            .split('&')
            .filter { it.isNotEmpty() }
            .map { part ->
                val index = part.indexOf('=')
                if (index < 0) part to null else part.substring(0, index) to part.substring(index + 1)
            }

    /**
     * WebXR spaces (Matterport) load straight into the viewer, but browsers only
     * enter immersive mode from a user gesture, so the user still has to tap VR.
     */
    fun needsVrTap(rawValue: String): Boolean {
        val link = parse(rawValue) as? ParsedLink.Web ?: return false
        val host = runCatching { URI(link.value).host }.getOrNull()?.lowercase() ?: return false
        return host == MATTERPORT_SHOW_HOST || host == MATTERPORT_DISCOVER_HOST
    }

    /** Longest site name a button shows in full; the larger title has room for more. */
    const val CHIP_HOST_MAX = 24
    const val TITLE_HOST_MAX = 44

    // Second-level labels under which country domains register names (example.co.uk).
    private val countrySecondLevels = setOf(
        "ac", "co", "com", "edu", "gob", "go", "gov", "ltd", "mil", "ne", "net", "nhs", "nic", "or", "org", "plc", "sch",
    )

    // Hosting services that give every customer a subdomain: the customer has to stay readable.
    private val hostingDomains = setOf(
        "github.io", "gitlab.io", "pages.dev", "workers.dev", "web.app", "firebaseapp.com", "netlify.app", "vercel.app",
        "herokuapp.com", "onrender.com", "azurewebsites.net", "cloudfront.net", "myshopify.com", "square.site",
        "wixsite.com", "wordpress.com", "blogspot.com", "weebly.com", "webflow.io", "notion.site", "carrd.co",
    )

    /** The part of a host that names who owns it: example.com, example.co.uk, example.github.io. */
    internal fun registrableDomain(host: String): String {
        val labels = host.split('.')
        if (labels.size <= 2 || labels.all { label -> label.all(Char::isDigit) }) return host
        val countryDomain = labels.last().length == 2 && labels[labels.size - 2] in countrySecondLevels
        val hosted = labels.takeLast(2).joinToString(".") in hostingDomains
        return labels.takeLast(if (countryDomain || hosted) 3 else 2).joinToString(".")
    }

    /**
     * A site name that fits its label. A host that fits is shown whole, as a browser does.
     * One that does not fit is cut down to the domain that owns it, so subdomains can never
     * pass for someone else: "login.bank.com.example.net" becomes "….example.net".
     */
    internal fun shortHost(host: String, max: Int): String {
        if (host.length <= max) return host
        val owner = registrableDomain(host)
        return if (owner.length + 2 <= max) "\u2026.$owner" else "\u2026${owner.takeLast(max - 1)}"
    }

    /** Short destination shown before handoff; never log this label. */
    fun destinationLabel(rawValue: String, maxHost: Int = CHIP_HOST_MAX): String? = when (val link = parse(rawValue)) {
        null -> null
        is ParsedLink.App -> "app"
        is ParsedLink.Web -> when {
            isYouTubeUrl(link.value) -> "YouTube"
            isMetaStoreUrl(rewrite(link.value)) -> "Meta Horizon Store"
            // The rewritten link is the one that opens.
            else -> URI(rewrite(link.value)).host?.let { host ->
                shortHost(host.removePrefix("www.").takeIf { '.' in it } ?: host, maxHost)
            }
        }
    }

    /** Resolve the same destination used by routing, without widening visibility. */
    fun destinationLabel(rawValue: String, context: Context, maxHost: Int = CHIP_HOST_MAX): String? {
        val packageManager = context.packageManager
        val link = parse(rawValue) ?: return null
        if (link is ParsedLink.App) {
            return resolvedAppLabel(packageManager, viewIntent(link.value.toUri())) ?: "app"
        }
        val url = rewrite(link.value)
        if (isYouTubeUrl(url) || isMetaStoreUrl(url)) return destinationLabel(rawValue, maxHost)
        val intent = appIntent(context, url.toUri()) ?: return destinationLabel(rawValue, maxHost)
        return resolvedAppLabel(packageManager, intent) ?: "app"
    }

    /** Only app labels, never a browser label or a scheme. Null means unresolved. */
    fun chipAppLabel(rawValue: String, context: Context): String? {
        val packageManager = context.packageManager
        val link = parse(rawValue) ?: return null
        val intent = when (link) {
            is ParsedLink.App -> viewIntent(link.value.toUri())
            is ParsedLink.Web -> appIntent(context, rewrite(link.value).toUri()) ?: return null
        }
        return resolvedAppLabel(packageManager, intent)
    }

    fun hasAppDestination(rawValue: String, context: Context): Boolean = when (val link = parse(rawValue)) {
        is ParsedLink.App -> true
        is ParsedLink.Web -> isYouTubeUrl(link.value) || isMetaStoreUrl(rewrite(link.value)) ||
            appIntent(context, rewrite(link.value).toUri()) != null
        null -> false
    }

    internal fun friendlyAppLabel(label: String?, packageName: String, scheme: String?): String? {
        val text = label?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (text.equals(packageName, ignoreCase = true) || text == scheme ||
            Regex("(?i)\\b(https?|intent|uri|ovr)\\b").containsMatchIn(text) ||
            Regex("^[a-zA-Z][\\w]*(\\.[\\w]+){2,}$").matches(text)
        ) return null
        return text
    }

    private fun resolvedAppLabel(packageManager: PackageManager, intent: Intent): String? = runCatching {
        val info = packageManager.resolveActivity(
            intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
        )?.activityInfo ?: return@runCatching null
        friendlyAppLabel(info.loadLabel(packageManager)?.toString(), info.packageName, intent.data?.scheme)
            ?: friendlyAppLabel(info.applicationInfo.loadLabel(packageManager)?.toString(), info.packageName, intent.data?.scheme)
    }.getOrNull()

    private fun appIntent(context: Context, uri: Uri): Intent? {
        val packageManager = context.packageManager
        val handlers = handlerPackages(packageManager, viewIntent(uri))
        val browsers = handlerPackages(packageManager, viewIntent(BROWSER_PROBE_URL.toUri()))
        val apps = handlers - browsers
        val candidate = apps.singleOrNull() ?: return null
        return if (shouldForceWebHandler(Build.VERSION.SDK_INT, apps.size,
                isDomainVerified(context, candidate, uri.host))) viewIntent(uri).setPackage(candidate) else null
    }

    private fun isDomainVerified(context: Context, packageName: String, host: String?): Boolean {
        if (Build.VERSION.SDK_INT < 31 || host == null) return false
        return runCatching {
            val state = context.getSystemService(DomainVerificationManager::class.java)
                ?.getDomainVerificationUserState(packageName) ?: return@runCatching false
            state.isLinkHandlingAllowed &&
                state.hostToStateMap[host.lowercase()] == DomainVerificationUserState.DOMAIN_STATE_VERIFIED
        }.getOrDefault(false)
    }

    fun open(activity: Activity, rawValue: String): RouteResult {
        return when (val link = parse(rawValue)) {
            null -> RouteResult.Invalid
            is ParsedLink.Web -> openWeb(activity, rewrite(link.value))
            is ParsedLink.App -> openApp(activity, link.value.toUri())
        }
    }

    private fun openWeb(activity: Activity, url: String): RouteResult {
        val uri = url.toUri()
        if (isYouTubeUrl(url) && isInstalled(activity.packageManager, YOUTUBE_VR_PACKAGE)) {
            for (component in listOf(YOUTUBE_VR_IMMERSIVE_ACTIVITY, YOUTUBE_VR_PANEL_ACTIVITY)) {
                val intent = viewIntent(uri).setClassName(YOUTUBE_VR_PACKAGE, component)
                if (tryStart(activity, intent)) {
                    AppLogger.info("Opened link in YouTube VR")
                    return RouteResult.Launched(LaunchTarget.YouTubeVr, "YouTube")
                }
            }
            AppLogger.warn("YouTube VR handoff failed; falling back to generic routing")
        }
        if (isMetaStoreUrl(url)) {
            // The Store app does not verify meta.com, so Android 12+ would hand the
            // link to the browser; target it explicitly instead.
            if (tryStart(activity, viewIntent(uri).setPackage(META_STORE_PACKAGE))) {
                AppLogger.info("Opened link in the Meta Horizon Store")
                return RouteResult.Launched(LaunchTarget.App, "Meta Horizon Store")
            }
            AppLogger.warn("Store handoff failed; falling back to generic routing")
        }
        return openWebGeneric(activity, uri)
    }

    private fun openWebGeneric(activity: Activity, uri: Uri): RouteResult {
        val packageManager = activity.packageManager
        val handlers = handlerPackages(packageManager, viewIntent(uri))
        val browsers = handlerPackages(packageManager, viewIntent(BROWSER_PROBE_URL.toUri()))
        val apps = handlers - browsers - activity.packageName

        if (shouldForceWebHandler(Build.VERSION.SDK_INT, apps.size,
                apps.singleOrNull()?.let { isDomainVerified(activity, it, uri.host) } == true)) {
            val intent = viewIntent(uri).setPackage(apps.first())
            if (tryStart(activity, intent)) {
                AppLogger.info("Opened web link in the app that claims it")
                return RouteResult.Launched(LaunchTarget.App, resolvedAppLabel(packageManager, intent) ?: "app")
            }
        }

        // No resolveActivity() pre-check: package visibility hides apps that claim
        // specific hosts, and the system chooser, so the check can say "nothing"
        // for a link that opens fine. Implicit starts are exempt from that filter.
        val intent = viewIntent(uri)
        if (!tryStart(activity, intent)) {
            AppLogger.warn("No activity could open web link")
            return RouteResult.NoHandler
        }
        val target = if (apps.size > 1) LaunchTarget.Chooser else LaunchTarget.Browser
        AppLogger.info("Opened web link via default resolution: target=$target")
        return RouteResult.Launched(target)
    }

    private fun openApp(activity: Activity, uri: Uri): RouteResult {
        // No resolveActivity() pre-check: package visibility hides apps that only
        // declare a custom scheme, but implicit starts are exempt from that filter.
        val intent = viewIntent(uri)
        if (!tryStart(activity, intent)) {
            AppLogger.warn("No installed app declares this deep link browsable")
            return RouteResult.NoHandler
        }
        AppLogger.info("Opened deep link in installed app")
        return RouteResult.Launched(LaunchTarget.App, resolvedAppLabel(activity.packageManager, intent) ?: "app")
    }

    private fun viewIntent(uri: Uri): Intent =
        Intent(Intent.ACTION_VIEW, uri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { selector = null }

    private fun tryStart(activity: Activity, intent: Intent): Boolean =
        try {
            activity.startActivity(intent)
            true
        } catch (error: ActivityNotFoundException) {
            false
        } catch (error: SecurityException) {
            false
        } catch (error: RuntimeException) {
            AppLogger.error("Handoff threw")
            false
        }

    private fun handlerPackages(packageManager: PackageManager, intent: Intent): Set<String> =
        runCatching {
            packageManager.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            ).mapNotNull { it.activityInfo?.packageName }.toSet()
        }.getOrDefault(emptySet())

    private fun isInstalled(packageManager: PackageManager, packageName: String): Boolean =
        try {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            true
        } catch (error: PackageManager.NameNotFoundException) {
            false
        } catch (error: RuntimeException) {
            false
        }
}

enum class LaunchTarget {
    YouTubeVr,
    App,
    Browser,
    Chooser
}

sealed interface RouteResult {
    data class Launched(val target: LaunchTarget, val appLabel: String? = null) : RouteResult {
        override fun toString(): String = "Launched(target=$target)"
    }
    data object Invalid : RouteResult
    data object NoHandler : RouteResult
}

/** Generic handlers need OS verification; explicit YouTube/Store routes bypass this policy. */
internal fun shouldForceWebHandler(apiLevel: Int, handlerCount: Int, domainVerified: Boolean): Boolean =
    handlerCount == 1 && (apiLevel < 31 || domainVerified)
