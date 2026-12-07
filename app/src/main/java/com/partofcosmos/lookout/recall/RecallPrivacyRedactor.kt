package com.partofcosmos.lookout.recall

import java.util.Locale

/**
 * Reason why a frame capture was blocked before any disk write or FTS5 indexing.
 */
enum class CaptureBlockReason {
    FLAG_SECURE,
    INCOGNITO_OR_PRIVATE_BROWSER,
    PASSWORD_MANAGER,
    BANKING_OR_UPI_PAYMENT,
    USER_BLOCKLIST,
    UNKNOWN_OR_EMPTY_PACKAGE,
    REDACTOR_ERROR
}

/**
 * Synchronous policy verdict returned by [RecallPrivacyRedactor.evaluateCapturePolicy].
 */
data class CapturePolicyDecision(
    val allowed: Boolean,
    val blockReason: CaptureBlockReason? = null,
    val detail: String = ""
) {
    val blocked: Boolean
        get() = !allowed
}

/**
 * Categories of sensitive tokens scrubbed synchronously in RAM from OCR text.
 */
enum class RedactionCategory {
    OTP,
    BEARER_TOKEN,
    API_KEY,
    CREDIT_CARD,
    PIN,
    EMAIL
}

/**
 * Result of synchronous in-RAM OCR text redaction.
 */
data class RedactionResult(
    val text: String,
    val redacted: Boolean,
    val redactionCount: Int,
    val categories: Set<RedactionCategory>
)

/**
 * Combined policy + in-RAM OCR redaction result for a single candidate frame.
 */
data class CaptureEvaluation(
    val decision: CapturePolicyDecision,
    val redaction: RedactionResult?
)

/**
 * Fail-closed synchronous in-RAM privacy gate and OCR text redactor for Lookout Recall v3.1.
 *
 * Guarantees:
 * - Blocks capture on `FLAG_SECURE`, incognito/private browser titles, password managers
 *   (Bitwarden, 1Password, KeePass, Samsung Pass, etc.), and UPI/banking/payment apps.
 * - Fails closed on blank/missing package names or unexpected internal errors.
 * - Scrubs OTP codes, Bearer/JWT/Basic tokens, URL user:pass credentials, API keys, password/cookie
 *   assignments, Luhn-valid credit/debit card numbers, PIN patterns, and email addresses from OCR
 *   text synchronously in RAM BEFORE any disk write.
 * - Pure JVM/Kotlin with zero Android runtime dependencies so it executes cleanly in unit tests.
 */
class RecallPrivacyRedactor(
    additionalBlockedPackages: Set<String> = emptySet()
) {

    private val customBlockedPackages: Set<String> = additionalBlockedPackages
        .asSequence()
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { it.isNotEmpty() }
        .toSet()

    /**
     * Evaluates whether a screen frame from [packageName] and [windowTitle] is allowed to be
     * captured and indexed. Fail-closed on any missing identity or unexpected error.
     */
    fun evaluateCapturePolicy(
        packageName: String?,
        windowTitle: String? = null,
        isFlagSecure: Boolean = false,
        windowFlags: Int = 0,
        extraBlockedPackages: Set<String> = emptySet()
    ): CapturePolicyDecision {
        return try {
            if (isFlagSecure || (windowFlags and FLAG_SECURE_MASK) != 0) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.FLAG_SECURE,
                    detail = "Window marked FLAG_SECURE"
                )
            }

            val normalizedPkg = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (normalizedPkg.isEmpty()) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.UNKNOWN_OR_EMPTY_PACKAGE,
                    detail = "Fail-closed: missing package name"
                )
            }

            if (normalizedPkg in customBlockedPackages ||
                extraBlockedPackages.any { it.trim().equals(normalizedPkg, ignoreCase = true) }
            ) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.USER_BLOCKLIST,
                    detail = "Package matched user blocklist"
                )
            }

            if (isPasswordManagerPackage(normalizedPkg)) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.PASSWORD_MANAGER,
                    detail = "Password manager or authenticator package blocked"
                )
            }

            if (isBankingOrPaymentPackage(normalizedPkg)) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.BANKING_OR_UPI_PAYMENT,
                    detail = "Banking, UPI, or payment package blocked"
                )
            }

            val normalizedTitle = windowTitle?.trim().orEmpty()
            if (normalizedTitle.isNotEmpty() && isIncognitoOrPrivateTitle(normalizedTitle)) {
                return CapturePolicyDecision(
                    allowed = false,
                    blockReason = CaptureBlockReason.INCOGNITO_OR_PRIVATE_BROWSER,
                    detail = "Incognito or private browsing window blocked"
                )
            }

            CapturePolicyDecision(allowed = true)
        } catch (_: Throwable) {
            CapturePolicyDecision(
                allowed = false,
                blockReason = CaptureBlockReason.REDACTOR_ERROR,
                detail = "Fail-closed on policy evaluation error"
            )
        }
    }

    /**
     * Convenience helper returning true when capture must be blocked.
     */
    fun shouldBlockCapture(
        packageName: String?,
        windowTitle: String? = null,
        isFlagSecure: Boolean = false,
        windowFlags: Int = 0,
        extraBlockedPackages: Set<String> = emptySet()
    ): Boolean {
        return evaluateCapturePolicy(
            packageName = packageName,
            windowTitle = windowTitle,
            isFlagSecure = isFlagSecure,
            windowFlags = windowFlags,
            extraBlockedPackages = extraBlockedPackages
        ).blocked
    }

    /**
     * Synchronously scrubs sensitive secrets and PII from [rawOcrText] in RAM before any
     * persistence or indexing. Fails closed to an empty string on any unexpected error.
     */
    fun redactText(rawOcrText: String): RedactionResult {
        if (rawOcrText.isEmpty()) {
            return RedactionResult(
                text = "",
                redacted = false,
                redactionCount = 0,
                categories = emptySet()
            )
        }

        return try {
            var current = rawOcrText
            var totalCount = 0
            val matchedCategories = LinkedHashSet<RedactionCategory>()

            // 1. Bearer / Basic auth headers, standalone JWTs, and URL-embedded credentials
            current = applyRegex(current, BEARER_TOKEN_REGEX, REDACTED_TOKEN) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.BEARER_TOKEN)
            }
            current = applyRegex(current, BASIC_AUTH_REGEX, REDACTED_TOKEN) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.BEARER_TOKEN)
            }
            current = applyRegex(current, JWT_REGEX, REDACTED_TOKEN) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.BEARER_TOKEN)
            }
            current = applyPrefixPreservingRegex(
                input = current,
                regex = URL_CREDENTIAL_REGEX,
                replacement = REDACTED_TOKEN
            ) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.BEARER_TOKEN)
            }

            // 2. Vendor-prefixed API keys and generic key=value secret assignments
            current = applyRegex(current, KNOWN_API_KEY_REGEX, REDACTED_API_KEY) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.API_KEY)
            }
            current = applyPrefixPreservingRegex(
                input = current,
                regex = GENERIC_SECRET_KV_REGEX,
                replacement = REDACTED_API_KEY
            ) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.API_KEY)
            }

            // 3. Email addresses
            current = applyRegex(current, EMAIL_REGEX, REDACTED_EMAIL) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.EMAIL)
            }

            // 4. Luhn-validated credit/debit card numbers (13-19 digits)
            current = redactCreditCards(current) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.CREDIT_CARD)
            }

            // 5. Context-aware OTP codes (keyword before or after digits)
            current = applyPrefixPreservingRegex(
                input = current,
                regex = OTP_AFTER_KEYWORD_REGEX,
                replacement = REDACTED_OTP
            ) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.OTP)
            }
            current = applyRegex(current, OTP_BEFORE_KEYWORD_REGEX, REDACTED_OTP) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.OTP)
            }

            // 6. Context-aware PIN patterns (UPI PIN, ATM PIN, M-PIN, PIN code)
            current = applyPrefixPreservingRegex(
                input = current,
                regex = PIN_AFTER_KEYWORD_REGEX,
                replacement = REDACTED_PIN
            ) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.PIN)
            }
            current = applyRegex(current, PIN_BEFORE_KEYWORD_REGEX, REDACTED_PIN) { count ->
                totalCount += count
                matchedCategories.add(RedactionCategory.PIN)
            }

            RedactionResult(
                text = current,
                redacted = totalCount > 0,
                redactionCount = totalCount,
                categories = matchedCategories
            )
        } catch (_: Throwable) {
            // Fail-closed: never leak unredacted text if a regex or runtime error occurs.
            RedactionResult(
                text = "",
                redacted = true,
                redactionCount = 1,
                categories = emptySet()
            )
        }
    }

    /**
     * One-shot synchronous gate: evaluates capture policy first; if blocked, returns
     * `redaction = null` without exposing OCR text; if allowed, scrubs [rawOcrText] in RAM.
     */
    fun evaluateAndRedact(
        packageName: String?,
        windowTitle: String? = null,
        rawOcrText: String,
        isFlagSecure: Boolean = false,
        windowFlags: Int = 0,
        extraBlockedPackages: Set<String> = emptySet()
    ): CaptureEvaluation {
        val decision = evaluateCapturePolicy(
            packageName = packageName,
            windowTitle = windowTitle,
            isFlagSecure = isFlagSecure,
            windowFlags = windowFlags,
            extraBlockedPackages = extraBlockedPackages
        )
        if (decision.blocked) {
            return CaptureEvaluation(decision = decision, redaction = null)
        }
        return CaptureEvaluation(decision = decision, redaction = redactText(rawOcrText))
    }

    fun isPasswordManagerPackage(normalizedPackageName: String): Boolean {
        if (normalizedPackageName in PASSWORD_MANAGER_PACKAGES) return true
        return PASSWORD_MANAGER_KEYWORDS.any { normalizedPackageName.contains(it) }
    }

    fun isBankingOrPaymentPackage(normalizedPackageName: String): Boolean {
        if (normalizedPackageName in BANKING_AND_PAYMENT_PACKAGES) return true
        if (BANKING_SUBSTRING_KEYWORDS.any { normalizedPackageName.contains(it) }) return true
        val segments = normalizedPackageName.split('.', '_', '-')
        return segments.any { it in BANKING_PACKAGE_SEGMENTS }
    }

    fun isIncognitoOrPrivateTitle(windowTitle: String): Boolean {
        return INCOGNITO_TITLE_REGEX.containsMatchIn(windowTitle)
    }

    private inline fun applyRegex(
        input: String,
        regex: Regex,
        replacement: String,
        onMatches: (Int) -> Unit
    ): String {
        var count = 0
        val output = regex.replace(input) {
            count++
            replacement
        }
        if (count > 0) onMatches(count)
        return output
    }

    private inline fun applyPrefixPreservingRegex(
        input: String,
        regex: Regex,
        replacement: String,
        onMatches: (Int) -> Unit
    ): String {
        var count = 0
        val output = regex.replace(input) { match ->
            count++
            val prefix = match.groupValues.getOrNull(1).orEmpty()
            val suffix = match.groupValues.getOrNull(3).orEmpty()
            "$prefix$replacement$suffix"
        }
        if (count > 0) onMatches(count)
        return output
    }

    private inline fun redactCreditCards(
        input: String,
        onMatches: (Int) -> Unit
    ): String {
        var count = 0
        val output = CREDIT_CARD_CANDIDATE_REGEX.replace(input) { match ->
            val raw = match.value
            val digits = buildString(raw.length) {
                for (ch in raw) {
                    if (ch in '0'..'9') append(ch)
                }
            }
            if (digits.length in 13..19 && isValidLuhn(digits)) {
                count++
                REDACTED_CARD
            } else {
                raw
            }
        }
        if (count > 0) onMatches(count)
        return output
    }

    companion object {
        /** Matches `android.view.WindowManager.LayoutParams.FLAG_SECURE` without Android runtime coupling. */
        const val FLAG_SECURE_MASK: Int = 0x00002000

        const val REDACTED_OTP: String = "[REDACTED_OTP]"
        const val REDACTED_TOKEN: String = "[REDACTED_TOKEN]"
        const val REDACTED_API_KEY: String = "[REDACTED_API_KEY]"
        const val REDACTED_CARD: String = "[REDACTED_CARD]"
        const val REDACTED_PIN: String = "[REDACTED_PIN]"
        const val REDACTED_EMAIL: String = "[REDACTED_EMAIL]"

        private val PASSWORD_MANAGER_PACKAGES: Set<String> = setOf(
            // Bitwarden
            "com.x8bit.bitwarden",
            "com.bitwarden.authenticator",
            // 1Password
            "com.onepassword.android",
            "com.agilebits.onepassword",
            // KeePass family
            "keepass2android.keepass2android",
            "keepass2android.keepass2android_nonet",
            "com.kunzisoft.keepass.free",
            "com.kunzisoft.keepass.libre",
            "com.kunzisoft.keepass.pro",
            "com.android.keepass",
            "org.keepassdx.app",
            // Samsung Pass & Auth framework
            "com.samsung.android.samsungpass",
            "com.samsung.android.samsungpassautofill",
            "com.samsung.android.authfw",
            // Other major password managers & 2FA authenticators
            "com.lastpass.lpandroid",
            "com.dashlane",
            "com.nordpass.android.app.password.manager",
            "proton.android.pass",
            "com.enpass.android",
            "com.google.android.apps.authenticator2",
            "com.authy.authy",
            "com.beemdevelopment.aegis",
            "com.azure.authenticator"
        )

        private val PASSWORD_MANAGER_KEYWORDS: List<String> = listOf(
            "bitwarden",
            "1password",
            "onepassword",
            "keepass",
            "samsungpass",
            "lastpass",
            "dashlane",
            "nordpass",
            "enpass",
            "passwordmanager",
            "keychain"
        )

        private val BANKING_AND_PAYMENT_PACKAGES: Set<String> = setOf(
            // India UPI & wallets
            "com.google.android.apps.nbu.paisa.user", // Google Pay (India)
            "com.google.android.apps.walletnfcrel", // Google Wallet
            "com.phonepe.app",
            "com.phonepe.app.business",
            "net.one97.paytm",
            "com.paytm.business",
            "in.org.npci.upiapp", // BHIM UPI
            "com.dreamplug.androidapp", // CRED
            "com.mobikwik_new",
            "com.freecharge.android",
            "com.bharatpe.app",
            "com.samsung.android.spay",
            "com.samsung.android.spayfw",
            "com.samsung.android.spaymini",
            "com.samsung.android.wallet",
            // Major Indian banking apps
            "com.sbi.lotusintouch", // YONO SBI
            "com.sbi.sbifreedomplus",
            "com.snapwork.hdfc",
            "com.hdfcbank.payzapp",
            "com.csam.icici.bank.imobile",
            "com.axis.mobile",
            "com.msf.kbank.mobile",
            "com.kotak811mobilebankingapp.instanepal",
            "com.bob.bobworld",
            "com.canarabank.mobility",
            "com.fss.indus",
            "com.idfcfirstbank.optimus",
            // Global payment & banking apps
            "com.paypal.android.p2pmobile",
            "com.venmo",
            "com.squareup.cash",
            "com.revolut.revolut",
            "com.transferwise.android",
            "com.chase.sig.android",
            "com.infonow.bofa",
            "com.wf.wellsfargomobile",
            "com.citi.citimobile",
            "com.konylabs.capitalone",
            "com.usaa.mobile.android.usaa",
            "com.amex.android.acctsvcs.us",
            "com.monzo.android",
            "de.number26.android"
        )

        private val BANKING_SUBSTRING_KEYWORDS: List<String> = listOf(
            "upiapp",
            "mobilebank",
            "netbank",
            "imobile",
            "payzapp",
            "lotusintouch",
            "phonepe",
            "paytm",
            "bharatpe",
            "mobikwik",
            "freecharge",
            "razorpay",
            "paypal",
            "wellsfargo",
            "citibank",
            "hdfcbank",
            "icicibank",
            "canarabank",
            "idfcfirstbank"
        )

        private val BANKING_PACKAGE_SEGMENTS: Set<String> = setOf(
            "bank",
            "banking",
            "upi",
            "wallet",
            "spay",
            "paisa",
            "payments",
            "hdfc",
            "icici",
            "sbi",
            "kotak",
            "axis",
            "venmo",
            "chase"
        )

        private val INCOGNITO_TITLE_REGEX: Regex = Regex(
            """(?i)\b(?:incognito|inprivate|private\s+(?:browsing|tab|mode|window)|secret\s+mode|tor\s+browser)\b"""
        )

        private val BEARER_TOKEN_REGEX: Regex = Regex(
            """(?i)\bBearer\s+[A-Za-z0-9\-._~+/]{8,}={0,2}"""
        )

        private val BASIC_AUTH_REGEX: Regex = Regex(
            """(?i)\bBasic\s+[A-Za-z0-9+/]{12,}={0,2}"""
        )

        private val JWT_REGEX: Regex = Regex(
            """\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b"""
        )

        private val URL_CREDENTIAL_REGEX: Regex = Regex(
            """(?i)(\b[a-z][a-z0-9+.-]*://)([^\s/@:]*:[^\s/@]+)(@)"""
        )

        private val KNOWN_API_KEY_REGEX: Regex = Regex(
            """\b(?:sk-(?:proj-|ant-api\d*-|live-|test-)?[A-Za-z0-9_-]{16,}|pk_(?:live|test)_[A-Za-z0-9]{16,}|AIza[0-9A-Za-z_-]{35}|(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|(?:AKIA|ASIA)[0-9A-Z]{16}|hf_[A-Za-z0-9]{20,}|gsk_[A-Za-z0-9]{20,})\b"""
        )

        private val GENERIC_SECRET_KV_REGEX: Regex = Regex(
            """(?i)(\b(?:api[_-]?key|api[_-]?secret|access[_-]?token|refresh[_-]?token|auth[_-]?token|secret[_-]?key|client[_-]?secret|private[_-]?key|password|passwd|pwd|cookie)\s*[:=]\s*["']?)([^\s"'&;,]{4,})(["']?)"""
        )

        private val EMAIL_REGEX: Regex = Regex(
            """\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b"""
        )

        private val CREDIT_CARD_CANDIDATE_REGEX: Regex = Regex(
            """(?<!\d)\d(?:[ -]?\d){12,18}(?!\d)"""
        )

        private val OTP_AFTER_KEYWORD_REGEX: Regex = Regex(
            """(?i)(\b(?:otp|one[- ]?time[- ]?(?:pass(?:word|code)?|pin|code)|verification\s+code|security\s+code|auth(?:entication)?\s+code|login\s+code|passcode|2fa\s+code|mfa\s+code|cvv|cvc)\b(?:\s*(?:is|:|=|-|for\b[^0-9\r\n]{0,30}))?\s*)(\d{3}[- ]\d{3}|\d{4,8})\b"""
        )

        private val OTP_BEFORE_KEYWORD_REGEX: Regex = Regex(
            """(?i)\b(\d{3}[- ]\d{3}|\d{4,8})\b(?=\s+(?:is\s+(?:your|the)\s+|as\s+(?:your|the)\s+)?(?:otp|one[- ]?time|verification\s+code|security\s+code|login\s+code|passcode|confirmation\s+code)\b)"""
        )

        private val PIN_AFTER_KEYWORD_REGEX: Regex = Regex(
            """(?i)(\b(?:upi\s+pin|atm\s+pin|m-?pin|t-?pin|card\s+pin|sim\s+pin|screen\s+pin|wallet\s+pin|pin(?:\s+code|\s+number)?)\b(?:\s*(?:is|:|=|-))?\s*)(\d{4,6})\b"""
        )

        private val PIN_BEFORE_KEYWORD_REGEX: Regex = Regex(
            """(?i)(?<![\d-])(\d{4,6})(?![\d-])(?=\s+(?:is\s+(?:your|the)\s+)?(?:upi\s+pin|atm\s+pin|m-?pin|t-?pin|pin\s+code)\b)"""
        )

        /**
         * Standard Luhn (mod-10) checksum verification used to distinguish real payment card
         * numbers from arbitrary long digit identifiers.
         */
        fun isValidLuhn(digits: String): Boolean {
            if (digits.length !in 13..19) return false
            var sum = 0
            var doubleDigit = false
            for (i in digits.length - 1 downTo 0) {
                val ch = digits[i]
                if (ch !in '0'..'9') return false
                var d = ch - '0'
                if (doubleDigit) {
                    d *= 2
                    if (d > 9) d -= 9
                }
                sum += d
                doubleDigit = !doubleDigit
            }
            return sum % 10 == 0
        }
    }
}
