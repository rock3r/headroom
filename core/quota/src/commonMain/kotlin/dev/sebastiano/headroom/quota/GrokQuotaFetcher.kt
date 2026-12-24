package dev.sebastiano.headroom.quota

import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.WindowPart
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Reads SuperGrok and X Premium usage from the Grok CLI chat proxy.
 *
 * Credentials: the xAI OAuth access token (sent as `Authorization: Bearer`, together with the
 * `X-XAI-Token-Auth` header the proxy expects). API keys are not supported.
 *
 * The weekly credit pool comes first. Accounts on unified billing without a weekly period fall back
 * to the monthly included budget. The plan is often missing from billing; the CLI settings
 * (`subscription_tier_display`) or the user profile fill it in, best effort.
 *
 * When the account has a Cursor sign-in, the Cursor model pools and the Grok Bot pool join the
 * snapshot, except on The X Subscription, where they are the weekly pool itself: see
 * [isSharedPool]. A Cursor read that fails never fails the Grok fetch: the snapshot flags it
 * instead.
 */
public class GrokQuotaFetcher(
    private val httpClient: QuotaHttpClient,
    private val clock: Clock = Clock.System,
    private val cursorReader: CursorQuotaReader = CursorQuotaReader(httpClient),
) : QuotaFetcher {
    override val provider: Provider = Provider.Grok

    override suspend fun fetch(credentials: ProviderCredentials): QuotaResult {
        val baseUrl = resolveBaseUrl(credentials.baseUrl, DEFAULT_BASE_URL)
        val headers =
            mapOf(
                "Authorization" to bearer(credentials.accessToken),
                "Accept" to "application/json",
                TOKEN_AUTH_HEADER to TOKEN_AUTH_VALUE,
            )
        val weeklyBody =
            when (val outcome = get("$baseUrl$WEEKLY_PATH", headers)) {
                is HttpOutcome.Ok -> outcome.body
                is HttpOutcome.Failed -> return outcome.failure
            }
        val weeklyConfig =
            parseOrNull { parseBillingConfig(weeklyBody) } ?: return parseFailure(PROVIDER_NAME)
        val usage =
            weeklyConfig.toWeeklyUsage()
                ?: when (val outcome = get("$baseUrl$MONTHLY_PATH", headers)) {
                    is HttpOutcome.Ok ->
                        parseOrNull { parseBillingConfig(outcome.body) }?.toMonthlyUsage()
                            ?: return parseFailure(PROVIDER_NAME)
                    is HttpOutcome.Failed -> return outcome.failure
                }
        val knownPlanLabel = usage.planLabel ?: fetchSettingsPlanLabel(baseUrl, headers)
        val user =
            if (knownPlanLabel == null || usage.isUnifiedWeekly) fetchUser(baseUrl, headers)
            else null
        val planLabel = knownPlanLabel ?: user?.let { grokPlanLabel(subscriptionTier(it)) }
        val cursor = readCursorWindows(credentials)
        val isShared = isSharedPool(usage, user)
        return QuotaResult.Success(
            QuotaSnapshot(
                provider = provider,
                accountId = credentials.accountId.orEmpty(),
                planLabel = planLabel,
                windows =
                    if (isShared) sharedPool(usage, cursor.windows)
                    else listOf(usage.window) + cursor.windows,
                fetchedAt = clock.now(),
                cursorLinked = cursor.linked,
                cursorReadFailed = cursor.readFailed,
                sharesCursorPool = isShared,
            ),
        )
    }

    /**
     * The Cursor windows the account's second sign-in reports, and how the read went. A signed-out
     * account is not linked; a linked sign-in that fails at this moment keeps [linked] true, so the
     * app asks to try again rather than to connect again. Cursor refusing the token is the one
     * failure a retry cannot mend: the token has not expired, so the same one is sent again and
     * refused again. That one asks for a sign-in, which is the only thing that replaces it.
     */
    private suspend fun readCursorWindows(credentials: ProviderCredentials): CursorReading {
        return when (val signIn = credentials.cursor) {
            is CursorSignIn.Ready ->
                when (val read = cursorReader.read(signIn.accessToken, credentials.baseUrl)) {
                    is CursorRead.Known ->
                        CursorReading(read.windows, linked = true, readFailed = false)
                    is CursorRead.Failed ->
                        if (read.kind == QuotaErrorKind.Auth) {
                            CursorReading(emptyList(), linked = false, readFailed = false)
                        } else {
                            CursorReading(emptyList(), linked = true, readFailed = true)
                        }
                }
            CursorSignIn.Unavailable -> CursorReading(emptyList(), linked = true, readFailed = true)
            CursorSignIn.Missing,
            null -> CursorReading(emptyList(), linked = false, readFailed = false)
        }
    }

    /**
     * Whether Grok, Cursor and Grok Bot draw on one weekly pool, as on The X Subscription. Unified
     * billing alone does not say so: SuperGrok accounts have it too, with Cursor limits of their
     * own. The profile says it with `cursorMerged`. Without that answer, a pool that counts Grok
     * Bot is the shared one.
     */
    private fun isSharedPool(usage: GrokUsage, user: JsonObject?): Boolean =
        usage.isUnifiedWeekly && (user?.booleanOrNull("cursorMerged") ?: usage.countsGrokBot)

    /**
     * The windows of an account on The X Subscription, whose Grok, Cursor and Grok Bot usage draws
     * on one weekly pool. The xAI window is that pool's own meter, so it stays, named for all
     * three, and Cursor's readings of the same pool go. Third-party models are billed apart, so a
     * Cursor "Other Models" pool, if one is ever sent, stays.
     */
    private fun sharedPool(usage: GrokUsage, cursor: List<QuotaWindow>): List<QuotaWindow> =
        listOf(usage.window.copy(label = SHARED_POOL_LABEL, parts = usage.parts)) +
            cursor.filterNot { it.id in SHARED_CURSOR_IDS }

    /** The Cursor windows of one read, with the account's linked state. */
    private data class CursorReading(
        val windows: List<QuotaWindow>,
        val linked: Boolean,
        val readFailed: Boolean,
    )

    private suspend fun get(url: String, headers: Map<String, String>): HttpOutcome =
        httpClient.fetchBody(QuotaHttpRequest(url = url, headers = headers), PROVIDER_NAME)

    /**
     * The plan name the Grok CLI itself shows: `subscription_tier_display` in its remote settings,
     * already a display string such as "SuperGrok Heavy".
     */
    private suspend fun fetchSettingsPlanLabel(
        baseUrl: String,
        headers: Map<String, String>,
    ): String? {
        val body =
            httpClient.fetchBodyOrNull(
                QuotaHttpRequest(
                    url = "$baseUrl$SETTINGS_PATH",
                    headers = headers,
                    timeout = USER_TIMEOUT,
                ),
            ) ?: return null
        return parseOrNull {
            quotaJson
                .parseToJsonElement(body)
                .jsonObject
                .nonBlankStringOrNull("subscription_tier_display")
        }
    }

    /** The user profile, or null when it cannot be read: nothing in it is worth failing for. */
    private suspend fun fetchUser(baseUrl: String, headers: Map<String, String>): JsonObject? {
        val body =
            httpClient.fetchBodyOrNull(
                QuotaHttpRequest(
                    url = "$baseUrl$USER_PATH",
                    headers = headers,
                    timeout = USER_TIMEOUT,
                ),
            ) ?: return null
        return parseOrNull { quotaJson.parseToJsonElement(body).jsonObject }
    }

    private fun parseBillingConfig(body: String): BillingConfig {
        val root = quotaJson.parseToJsonElement(body).jsonObject
        val config = root.objectOrNull("config") ?: root
        val currentPeriod = config.objectOrNull("currentPeriod")
        return BillingConfig(
            creditUsagePercent = config.doubleOrNull(CREDIT_USAGE_PERCENT_KEY),
            omitsCreditUsagePercent = !config.containsKey(CREDIT_USAGE_PERCENT_KEY),
            isUnifiedBillingUser = config.booleanOrNull("isUnifiedBillingUser") == true,
            productUsage =
                config.arrayOrNull("productUsage").orEmpty().mapNotNull { entry ->
                    val product = entry as? JsonObject ?: return@mapNotNull null
                    val id = product.nonBlankStringOrNull("product") ?: return@mapNotNull null
                    val percent = product.doubleOrNull("usagePercent") ?: return@mapNotNull null
                    (id to percent).takeIf { percent > MIN_PERCENT && percent <= MAX_PERCENT }
                },
            countsGrokBot =
                config.arrayOrNull("productUsage").orEmpty().any {
                    (it as? JsonObject)?.nonBlankStringOrNull("product") == GROK_BOT_PRODUCT
                },
            hasWeeklyPeriod = currentPeriod != null,
            periodStart = currentPeriod?.instantOrNull("start"),
            periodEnd = currentPeriod?.instantOrNull("end"),
            tier = subscriptionTier(config),
            monthlyLimitCents = config["monthlyLimit"].moneyCents(),
            usedCents = config["used"].moneyCents(),
            billingPeriodStart = config.instantOrNull("billingPeriodStart"),
            billingPeriodEnd = config.instantOrNull("billingPeriodEnd"),
        )
    }

    private fun BillingConfig.toWeeklyUsage(): GrokUsage? {
        // After a usage-limit reset the proxy drops creditUsagePercent but keeps the period.
        val usedPercent =
            creditUsagePercent
                ?: if (hasWeeklyPeriod && omitsCreditUsagePercent) MIN_PERCENT else return null
        if (usedPercent !in MIN_PERCENT..MAX_PERCENT) return null
        val window =
            quotaWindow(
                id = WEEKLY_ID,
                label = "Weekly",
                usedPercent = usedPercent,
                resetsAt = periodEnd,
                length = lengthBetween(periodStart, periodEnd) ?: ONE_WEEK,
            )
        return GrokUsage(
            window,
            grokPlanLabel(tier),
            isUnifiedWeekly = isUnifiedBillingUser,
            countsGrokBot = countsGrokBot,
            parts = grokProductParts(productUsage),
        )
    }

    private fun BillingConfig.toMonthlyUsage(): GrokUsage? {
        val limit = monthlyLimitCents?.takeIf { it > 0.0 } ?: return null
        val used = usedCents?.takeIf { it >= 0.0 } ?: return null
        val window =
            quotaWindow(
                id = MONTHLY_ID,
                label = "Monthly",
                usedPercent = (used / limit * MAX_PERCENT).coerceIn(MIN_PERCENT, MAX_PERCENT),
                resetsAt = billingPeriodEnd,
                length = lengthBetween(billingPeriodStart, billingPeriodEnd) ?: THIRTY_DAYS,
            )
        return GrokUsage(window, grokPlanLabel(tier))
    }

    private fun lengthBetween(start: Instant?, end: Instant?): Duration? {
        if (start == null || end == null || end <= start) return null
        return (end - start)
    }

    private fun JsonObject.instantOrNull(key: String): Instant? =
        nonBlankStringOrNull(key)?.let(::parseInstantOrNull)

    /** Money arrives as a bare number of cents or as `{ "val": <cents> }`. */
    private fun JsonElement?.moneyCents(): Double? =
        when (this) {
            is JsonPrimitive -> doubleOrNull?.takeIf { it.isFinite() }
            is JsonObject -> doubleOrNull("val")
            else -> null
        }

    private data class BillingConfig(
        val creditUsagePercent: Double?,
        val omitsCreditUsagePercent: Boolean,
        val isUnifiedBillingUser: Boolean,
        /** Each product's share of the weekly pool, by xAI's product id. */
        val productUsage: List<Pair<String, Double>>,
        /** True when Grok Bot is among the products, even with nothing used. */
        val countsGrokBot: Boolean,
        val hasWeeklyPeriod: Boolean,
        val periodStart: Instant?,
        val periodEnd: Instant?,
        val tier: String?,
        val monthlyLimitCents: Double?,
        val usedCents: Double?,
        val billingPeriodStart: Instant?,
        val billingPeriodEnd: Instant?,
    )

    private data class GrokUsage(
        val window: QuotaWindow,
        val planLabel: String?,
        val isUnifiedWeekly: Boolean = false,
        val countsGrokBot: Boolean = false,
        /** The product shares, which only add up to the window when it is a shared pool. */
        val parts: List<WindowPart> = emptyList(),
    )

    private companion object {
        const val PROVIDER_NAME = "Grok"
        const val DEFAULT_BASE_URL = "https://cli-chat-proxy.grok.com"
        const val WEEKLY_PATH = "/v1/billing?format=credits"
        const val MONTHLY_PATH = "/v1/billing"
        const val USER_PATH = "/v1/user"
        const val SETTINGS_PATH = "/v1/settings"
        const val TOKEN_AUTH_HEADER = "X-XAI-Token-Auth"
        const val TOKEN_AUTH_VALUE = "xai-grok-cli"
        val USER_TIMEOUT: Duration = 5.seconds
        const val CREDIT_USAGE_PERCENT_KEY = "creditUsagePercent"
        const val WEEKLY_ID = "weekly"
        const val MONTHLY_ID = "monthly"
        const val GROK_BOT_PRODUCT = "GrokBot"
        val SHARED_CURSOR_IDS = setOf(CURSOR_MODELS_ID, GROK_BOT_ID)
        const val SHARED_POOL_LABEL = "Weekly · Grok, Cursor and Grok Bot"
    }
}

/**
 * The products xAI reports in a shared pool, in the order of their colours, with the names the app
 * shows. xAI reports no Cursor product of its own, so "Api" is named for both.
 */
private val GROK_PRODUCTS =
    listOf(
        "Api" to "Cursor & API",
        "GrokBot" to "Grok Bot",
        "GrokChat" to "Grok Chat",
        "GrokImagine" to "Grok Imagine",
        "GrokBuild" to "Grok Build",
    )
private val CAMEL_CASE_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])")

/**
 * The parts of a shared pool, biggest first. A known product keeps its colour slot; one the app
 * does not know yet is named from its id, `GrokVoiceMode` as "Grok Voice Mode", and takes the slots
 * after the known ones, in the order of their ids, so it keeps one too.
 */
private fun grokProductParts(usage: List<Pair<String, Double>>): List<WindowPart> {
    val known = GROK_PRODUCTS.map { it.first }
    val unknown = usage.map { it.first }.filter { it !in known }.distinct().sorted()
    return usage
        .map { (id, percent) ->
            val index = known.indexOf(id)
            WindowPart(
                id = id,
                label =
                    if (index >= 0) GROK_PRODUCTS[index].second
                    else id.replace(CAMEL_CASE_BOUNDARY, " "),
                usedPercent = percent,
                colorSlot = if (index >= 0) index else known.size + unknown.indexOf(id),
            )
        }
        .sortedByDescending { it.usedPercent }
}

private const val SUBSCRIPTION_TIER_PREFIX = "SUBSCRIPTION_TIER_"
private val TIER_KEYS =
    listOf(
        "subscriptionTier",
        "subscriptionTiers",
        "subscription_tier",
        "subscription_tiers",
        "tier",
    )
private val TIER_SEPARATORS = Regex("[_\\-\\s]+")

/** The tier as a string, or the first non-blank string of an array, under any known key. */
private fun subscriptionTier(obj: JsonObject): String? = TIER_KEYS.firstNotNullOfOrNull { key ->
    when (val element = obj[key]) {
        is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }
        is JsonArray ->
            element.firstNotNullOfOrNull { item ->
                (item as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        else -> null
    }
}

/** Maps a raw subscription tier such as `SUBSCRIPTION_TIER_SUPERGROK` to a plan name. */
internal fun grokPlanLabel(rawTier: String?): String? {
    val raw = rawTier?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val tier =
        if (raw.uppercase().startsWith(SUBSCRIPTION_TIER_PREFIX)) {
            raw.substring(SUBSCRIPTION_TIER_PREFIX.length)
        } else {
            raw
        }
    return when (tier.uppercase().replace(TIER_SEPARATORS, "")) {
        "SUPERGROK" -> "SuperGrok"
        "SUPERGROKHEAVY" -> "SuperGrok Heavy"
        "XPREMIUMPLUS" -> "X Premium+"
        "XPREMIUM" -> "X Premium"
        else ->
            tier
                .split('_', '-', ' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { part ->
                    part.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else "$it" }
                }
                .takeIf { it.isNotBlank() }
    }
}
