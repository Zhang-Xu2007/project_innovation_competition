package com.swc.memoryanchor.feature

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swc.memoryanchor.contract.RecapStyle
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 轻量偏好页 ViewModel（§5.3 ④后段）：常驻城市/文风/重置兴趣/Demo 开关/云端授权。
 */
class PrefsViewModel(
    private val graph: MemoryAnchorGraph
) : ViewModel() {

    val state: StateFlow<MemoryPrefsUiState> = combine(
        graph.userProfile.observe(),
        graph.settingsStore.observeDemoFixtureMode(),
        graph.settingsStore.observeCloudUploadConsent()
    ) { profile, demoMode, consent ->
        MemoryPrefsUiState(
            profile = profile,
            demoFixtureMode = demoMode,
            cloudConsentGranted = consent
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryPrefsUiState())

    fun onAction(action: MemoryPrefsAction) {
        when (action) {
            is MemoryPrefsAction.SetHomeCity -> setHomeCity(action.homeCity)
            is MemoryPrefsAction.SetStyle -> setStyle(action.style)
            MemoryPrefsAction.ResetInterests -> resetInterests()
            is MemoryPrefsAction.ToggleDemoFixtureMode -> toggleDemo(action.enabled)
            is MemoryPrefsAction.ToggleCloudConsent -> toggleConsent(action.granted)
        }
    }

    private fun setHomeCity(city: String?) {
        viewModelScope.launch {
            val center = city?.let { MemoryAnchorGraph.KNOWN_CITY_CENTERS[it] }
                ?: city?.let { name ->
                    MemoryAnchorGraph.KNOWN_CITY_CENTERS.entries
                        .firstOrNull { name.contains(it.key.removeSuffix("市")) }?.value
                }
            graph.userProfile.setHomeCity(city, center, isManual = true)
        }
    }

    private fun setStyle(style: RecapStyle) {
        viewModelScope.launch { graph.userProfile.setPreferredStyle(style) }
    }

    private fun resetInterests() {
        viewModelScope.launch { graph.userProfile.resetImplicitInterests() }
    }

    private fun toggleDemo(enabled: Boolean) {
        viewModelScope.launch { graph.settingsStore.setDemoFixtureMode(enabled) }
    }

    private fun toggleConsent(granted: Boolean) {
        viewModelScope.launch { graph.uploadPolicy.setConsentGranted(granted) }
    }
}
