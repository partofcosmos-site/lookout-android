package com.partofcosmos.lookout

import com.partofcosmos.lookout.recall.CaptureBlockReason
import com.partofcosmos.lookout.recall.RecallPrivacyRedactor
import com.partofcosmos.lookout.recall.RedactionCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecallPrivacyRedactorTest {

    private val redactor = RecallPrivacyRedactor()

    @Test
    fun blocksCapture_onFlagSecureBooleanOrWindowFlagBit() {
        val byBool = redactor.evaluateCapturePolicy(
            packageName = "com.example.notes",
            windowTitle = "Notes",
            isFlagSecure = true
        )
        assertTrue(byBool.blocked)
        assertEquals(CaptureBlockReason.FLAG_SECURE, byBool.blockReason)

        val byBit = redactor.evaluateCapturePolicy(
            packageName = "com.example.notes",
            windowTitle = "Notes",
            windowFlags = RecallPrivacyRedactor.FLAG_SECURE_MASK
        )
        assertTrue(byBit.blocked)
        assertEquals(CaptureBlockReason.FLAG_SECURE, byBit.blockReason)
    }

    @Test
    fun blocksCapture_onIncognitoAndPrivateBrowserTitles() {
        val privateTitles = listOf(
            "New Incognito tab - Chrome",
            "InPrivate - Microsoft Edge",
            "Private Browsing - Firefox",
            "Secret mode - Samsung Internet",
            "Private Tab"
        )
        for (title in privateTitles) {
            val decision = redactor.evaluateCapturePolicy(
                packageName = "com.android.chrome",
                windowTitle = title
            )
            assertTrue("Expected block for title: $title", decision.blocked)
            assertEquals(CaptureBlockReason.INCOGNITO_OR_PRIVATE_BROWSER, decision.blockReason)
        }
    }

    @Test
    fun blocksCapture_onPasswordManagers() {
        val passwordManagerPackages = listOf(
            "com.x8bit.bitwarden",
            "com.onepassword.android",
            "com.agilebits.onepassword",
            "keepass2android.keepass2android",
            "com.kunzisoft.keepass.free",
            "com.samsung.android.samsungpass",
            "com.samsung.android.samsungpassautofill"
        )
        for (pkg in passwordManagerPackages) {
            val decision = redactor.evaluateCapturePolicy(packageName = pkg, windowTitle = "Vault")
            assertTrue("Expected block for password manager: $pkg", decision.blocked)
            assertEquals(CaptureBlockReason.PASSWORD_MANAGER, decision.blockReason)
        }
    }

    @Test
    fun blocksCapture_onUpiBankingAndPaymentApps() {
        val bankingPackages = listOf(
            "com.google.android.apps.nbu.paisa.user",
            "com.phonepe.app",
            "net.one97.paytm",
            "in.org.npci.upiapp",
            "com.sbi.lotusintouch",
            "com.snapwork.hdfc",
            "com.csam.icici.bank.imobile",
            "com.paypal.android.p2pmobile",
            "com.chase.sig.android"
        )
        for (pkg in bankingPackages) {
            val decision = redactor.evaluateCapturePolicy(packageName = pkg, windowTitle = "Home")
            assertTrue("Expected block for banking/UPI app: $pkg", decision.blocked)
            assertEquals(CaptureBlockReason.BANKING_OR_UPI_PAYMENT, decision.blockReason)
        }
    }

    @Test
    fun blocksCapture_failClosedOnMissingPackage_andAllowsNormalApp() {
        val blankDecision = redactor.evaluateCapturePolicy(packageName = "   ", windowTitle = "Main")
        assertTrue(blankDecision.blocked)
        assertEquals(CaptureBlockReason.UNKNOWN_OR_EMPTY_PACKAGE, blankDecision.blockReason)

        val nullDecision = redactor.evaluateCapturePolicy(packageName = null, windowTitle = "Main")
        assertTrue(nullDecision.blocked)
        assertEquals(CaptureBlockReason.UNKNOWN_OR_EMPTY_PACKAGE, nullDecision.blockReason)

        val normalDecision = redactor.evaluateCapturePolicy(
            packageName = "com.android.chrome",
            windowTitle = "Kotlin Coroutines Guide - Chrome"
        )
        assertTrue(normalDecision.allowed)
        assertNull(normalDecision.blockReason)
    }

    @Test
    fun redactsOtpCodes_withoutCorruptingOrdinaryNumbers() {
        val input = "Your OTP is 482913 for login. Also 739201 is your verification code. Build 2026 port 8080."
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.OTP in result.categories)
        assertFalse(result.text.contains("482913"))
        assertFalse(result.text.contains("739201"))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_OTP))
        assertTrue("Ordinary year should remain intact", result.text.contains("2026"))
        assertTrue("Ordinary port should remain intact", result.text.contains("8080"))
    }

    @Test
    fun redactsBearerTokensAndJwts() {
        val fakeBearer = "Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dummysignature12345"
        val input = "Authorization: $fakeBearer"
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.BEARER_TOKEN in result.categories)
        assertFalse(result.text.contains("eyJhbGciOiJIUzI1Ni"))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_TOKEN))
    }

    @Test
    fun redactsApiKeysAndSecretAssignments() {
        val syntheticOpenAi = "sk" + "-test-1234567890abcdef1234567890"
        val syntheticGithub = "ghp" + "_1234567890abcdef1234567890abcdef1234"
        val syntheticGoogle = "AIza" + "SyD-1234567890abcdef1234567890abcde"
        val input = "Keys: $syntheticOpenAi | $syntheticGithub | $syntheticGoogle | api_key=mySecretValue12345"
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.API_KEY in result.categories)
        assertFalse(result.text.contains(syntheticOpenAi))
        assertFalse(result.text.contains(syntheticGithub))
        assertFalse(result.text.contains(syntheticGoogle))
        assertFalse(result.text.contains("mySecretValue12345"))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_API_KEY))
    }

    @Test
    fun redactsPasswordCookieAssignments_andUrlCredentials() {
        val input = "Login password=MySuperSecret99 passwd: anotherSecret42 pwd=hunter2pass cookie=session_id=abc123def456 url=https://alice:SuperSecret123@example.invalid/api/v1"
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.API_KEY in result.categories)
        assertTrue(RedactionCategory.BEARER_TOKEN in result.categories)
        assertFalse(result.text.contains("MySuperSecret99"))
        assertFalse(result.text.contains("anotherSecret42"))
        assertFalse(result.text.contains("hunter2pass"))
        assertFalse(result.text.contains("session_id=abc123def456"))
        assertFalse(result.text.contains("SuperSecret123"))
        assertFalse(result.text.contains("alice:SuperSecret123"))
        assertTrue(result.text.contains("https://${RecallPrivacyRedactor.REDACTED_TOKEN}@example.invalid/api/v1"))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_API_KEY))
    }

    @Test
    fun redactsEmailAddresses() {
        val syntheticEmail = "alice.qa+recall@example.invalid"
        val input = "Contact $syntheticEmail for support."
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.EMAIL in result.categories)
        assertFalse(result.text.contains(syntheticEmail))
        assertEquals("Contact [REDACTED_EMAIL] for support.", result.text)
    }

    @Test
    fun redactsLuhnValidCreditCards_andPinPatterns() {
        // Synthetic Luhn-valid test card (4111...) and non-Luhn 16-digit reference ID
        val validTestCard = "4111-1111-1111-1111"
        val nonCardRefId = "4111-1111-1111-1112"
        val input = "Card $validTestCard Ref $nonCardRefId UPI PIN: 2580"
        val result = redactor.redactText(input)

        assertTrue(result.redacted)
        assertTrue(RedactionCategory.CREDIT_CARD in result.categories)
        assertTrue(RedactionCategory.PIN in result.categories)
        assertFalse(result.text.contains(validTestCard))
        assertFalse(result.text.contains("2580"))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_CARD))
        assertTrue(result.text.contains(RecallPrivacyRedactor.REDACTED_PIN))
        assertTrue("Non-Luhn ID should remain intact", result.text.contains(nonCardRefId))
    }

    @Test
    fun evaluateAndRedact_blocksBeforeScrubbing_andScrubsAllowedFrames() {
        val blockedEval = redactor.evaluateAndRedact(
            packageName = "com.phonepe.app",
            windowTitle = "Send Money",
            rawOcrText = "UPI PIN: 1234"
        )
        assertTrue(blockedEval.decision.blocked)
        assertNull(blockedEval.redaction)

        val allowedEval = redactor.evaluateAndRedact(
            packageName = "com.example.docs",
            windowTitle = "Architecture Notes",
            rawOcrText = "Reach dev.user@example.invalid with OTP 654321"
        )
        assertTrue(allowedEval.decision.allowed)
        val redaction = allowedEval.redaction
        assertNotNull(redaction)
        assertTrue(redaction!!.redacted)
        assertFalse(redaction.text.contains("dev.user@example.invalid"))
        assertFalse(redaction.text.contains("654321"))
    }
}
