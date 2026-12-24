package photography.advisor.api

/**
 * Bridge provided by the host Android app to supply live offline demo, consent, and privacy policy state.
 */
interface AdvisorHostBridge {

    suspend fun isOfflineDemoMode(): Boolean

    suspend fun hasCloudAnalysisConsent(): Boolean

    suspend fun isPrivacyFilterEnabled(): Boolean = false

    companion object {
        fun of(
            hasCloudAnalysisConsent: Boolean,
            isOfflineDemoMode: Boolean = false,
            isPrivacyFilterEnabled: Boolean = false
        ): AdvisorHostBridge = object : AdvisorHostBridge {
            override suspend fun isOfflineDemoMode(): Boolean = isOfflineDemoMode
            override suspend fun hasCloudAnalysisConsent(): Boolean = hasCloudAnalysisConsent
            override suspend fun isPrivacyFilterEnabled(): Boolean = isPrivacyFilterEnabled
        }

        fun alwaysAllowed(): AdvisorHostBridge =
            of(hasCloudAnalysisConsent = true, isOfflineDemoMode = false, isPrivacyFilterEnabled = false)

        fun offlineDemo(): AdvisorHostBridge =
            of(hasCloudAnalysisConsent = false, isOfflineDemoMode = true, isPrivacyFilterEnabled = true)
    }
}
