package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SiteAiRepository
import com.example.data.SiteHtmlBuilder
import com.example.data.SiteRepository
import com.example.model.AiPersona
import com.example.model.GenerationState
import com.example.model.PublishedSite
import com.example.model.SiteCategory
import com.example.model.SiteProject
import com.example.model.StarterTemplate
import com.example.model.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "SiteStudioVM"
private const val STOP_TIMEOUT_MS = 5000L

class SiteStudioViewModel(
    private val siteRepository: SiteRepository,
    private val aiRepository: SiteAiRepository,
    private val currentUserId: String
) : ViewModel() {

    val sitesState: StateFlow<UiState<List<SiteProject>>> =
        siteRepository.observeMySites(currentUserId)
            .map<List<SiteProject>, UiState<List<SiteProject>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing sites", rootError)
                emit(UiState.Error(rootError.localizedMessage ?: "Failed to load your sites."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    private val _prompt = MutableStateFlow("")
    val prompt: StateFlow<String> = _prompt.asStateFlow()

    private val _selectedCategory = MutableStateFlow(SiteCategory.SAAS)
    val selectedCategory: StateFlow<SiteCategory> = _selectedCategory.asStateFlow()

    private val _autoAddAi = MutableStateFlow(true)
    val autoAddAi: StateFlow<Boolean> = _autoAddAi.asStateFlow()

    private val _selectedPersona = MutableStateFlow(AiPersona.GUIDE)
    val selectedPersona: StateFlow<AiPersona> = _selectedPersona.asStateFlow()

    private val _aiGreeting = MutableStateFlow(AiPersona.GUIDE.defaultGreeting)
    val aiGreeting: StateFlow<String> = _aiGreeting.asStateFlow()

    private val _generationState = MutableStateFlow<GenerationState>(GenerationState.Idle)
    val generationState: StateFlow<GenerationState> = _generationState.asStateFlow()

    private val _activeSite = MutableStateFlow<SiteProject?>(null)
    val activeSite: StateFlow<SiteProject?> = _activeSite.asStateFlow()

    private val _viewingPublished = MutableStateFlow<PublishedSite?>(null)
    val viewingPublished: StateFlow<PublishedSite?> = _viewingPublished.asStateFlow()

    private val _lookupState = MutableStateFlow<UiState<PublishedSite>?>(null)
    val lookupState: StateFlow<UiState<PublishedSite>?> = _lookupState.asStateFlow()

    private val _isDeploying = MutableStateFlow(false)
    val isDeploying: StateFlow<Boolean> = _isDeploying.asStateFlow()

    private val _lastDeployed = MutableStateFlow<PublishedSite?>(null)
    val lastDeployed: StateFlow<PublishedSite?> = _lastDeployed.asStateFlow()

    private val _events = MutableSharedFlow<StudioEvent>()
    val events: SharedFlow<StudioEvent> = _events.asSharedFlow()

    fun updatePrompt(value: String) {
        _prompt.value = value.take(1500)
    }

    fun selectCategory(category: SiteCategory) {
        _selectedCategory.value = category
    }

    fun setAutoAddAi(enabled: Boolean) {
        _autoAddAi.value = enabled
    }

    fun selectPersona(persona: AiPersona) {
        val previousDefault = _selectedPersona.value.defaultGreeting
        _selectedPersona.value = persona
        if (_aiGreeting.value.isBlank() || _aiGreeting.value == previousDefault) {
            _aiGreeting.value = persona.defaultGreeting
        }
    }

    fun updateAiGreeting(value: String) {
        _aiGreeting.value = value.take(240)
    }

    fun applyTemplate(template: StarterTemplate) {
        _prompt.value = template.prompt
        _selectedCategory.value = template.category
        _selectedPersona.value = template.persona
        _aiGreeting.value = template.persona.defaultGreeting
        _autoAddAi.value = true
    }

    fun clearGenerationError() {
        if (_generationState.value is GenerationState.Error) {
            _generationState.value = GenerationState.Idle
        }
    }

    fun openProject(site: SiteProject) {
        _activeSite.value = site
        _lastDeployed.value = null
    }

    fun closeActiveSite() {
        _activeSite.value = null
        _lastDeployed.value = null
    }

    fun closePublishedViewer() {
        _viewingPublished.value = null
        _lookupState.value = null
    }

    fun generateNewSite() {
        val currentPrompt = _prompt.value.trim()
        if (currentPrompt.length < 6) {
            viewModelScope.launch {
                _events.emit(StudioEvent.Message("Describe the website you want to build first."))
            }
            return
        }
        if (_generationState.value is GenerationState.Generating) return

        val category = _selectedCategory.value
        val aiEnabled = _autoAddAi.value
        val persona = _selectedPersona.value
        val greeting = _aiGreeting.value.trim().ifBlank { persona.defaultGreeting }

        viewModelScope.launch {
            _generationState.value = GenerationState.Generating(
                stageLabel = "Designing responsive layout...",
                charCount = 0,
                isRefining = false
            )
            try {
                val html = aiRepository.generateWebsiteHtml(
                    prompt = currentPrompt,
                    category = category,
                    aiEnabled = aiEnabled,
                    persona = persona,
                    onProgress = { chars ->
                        val stage = when {
                            chars < 1500 -> "Designing layout & visual theme..."
                            chars < 4500 -> "Building interactive sections..."
                            aiEnabled -> "Auto-wiring free ${persona.label}..."
                            else -> "Polishing mobile styles..."
                        }
                        _generationState.value = GenerationState.Generating(stage, chars, false)
                    }
                )
                val title = SiteHtmlBuilder.inferTitleFromHtml(html, currentPrompt)
                val saveResult = siteRepository.createSite(
                    title = title,
                    prompt = currentPrompt,
                    category = category,
                    htmlContent = html,
                    aiEnabled = aiEnabled,
                    aiPersona = persona,
                    aiGreeting = greeting
                )
                saveResult.fold(
                    onSuccess = { saved ->
                        _activeSite.value = saved
                        _generationState.value = GenerationState.Idle
                        _events.emit(StudioEvent.OpenPreview)
                    },
                    onFailure = { error ->
                        _generationState.value = GenerationState.Error(
                            error.localizedMessage ?: "Site built, but saving to cloud failed."
                        )
                    }
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Website generation timed out", e)
                _generationState.value = GenerationState.Error(
                    "Generation timed out. Try a shorter prompt or retry."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Website generation failed", e)
                _generationState.value = GenerationState.Error(
                    e.localizedMessage ?: "Could not generate website. Please try again."
                )
            }
        }
    }

    fun refineActiveSite(changeRequest: String) {
        val site = _activeSite.value ?: return
        val request = changeRequest.trim()
        if (request.length < 3 || _generationState.value is GenerationState.Generating) return

        val persona = AiPersona.fromId(site.aiPersona)
        viewModelScope.launch {
            _generationState.value = GenerationState.Generating(
                stageLabel = "Applying your changes...",
                charCount = 0,
                isRefining = true
            )
            try {
                val updatedHtml = aiRepository.refineWebsiteHtml(
                    currentHtml = site.htmlContent,
                    refinementRequest = request,
                    aiEnabled = site.aiEnabled,
                    persona = persona,
                    onProgress = { chars ->
                        val stage = if (chars < 3000) "Updating sections & styles..." else "Refining interactivity..."
                        _generationState.value = GenerationState.Generating(stage, chars, true)
                    }
                )
                val updatedTitle = SiteHtmlBuilder.inferTitleFromHtml(updatedHtml, site.title)
                val saveResult = siteRepository.updateSiteContent(
                    site = site,
                    newTitle = updatedTitle,
                    newPrompt = request,
                    newHtml = updatedHtml,
                    aiEnabled = site.aiEnabled,
                    aiPersona = persona,
                    aiGreeting = site.aiGreeting
                )
                saveResult.fold(
                    onSuccess = { updated ->
                        _activeSite.value = updated
                        _generationState.value = GenerationState.Idle
                        if (updated.published) {
                            siteRepository.deploySite(updated).onSuccess { pub ->
                                _lastDeployed.value = pub
                            }
                            _events.emit(StudioEvent.Message("Site updated & live link refreshed!"))
                        } else {
                            _events.emit(StudioEvent.Message("Updated to v${updated.version}!"))
                        }
                    },
                    onFailure = { error ->
                        _generationState.value = GenerationState.Error(
                            error.localizedMessage ?: "Failed to save updated website."
                        )
                    }
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Refinement timed out", e)
                _generationState.value = GenerationState.Error("Update timed out. Please try again.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Refinement failed", e)
                _generationState.value = GenerationState.Error(
                    e.localizedMessage ?: "Could not apply changes. Please retry."
                )
            }
        }
    }

    fun toggleActiveSiteAi(enabled: Boolean, persona: AiPersona? = null) {
        val site = _activeSite.value ?: return
        val nextPersona = persona ?: AiPersona.fromId(site.aiPersona)
        val nextGreeting = if (persona != null && persona.id != site.aiPersona) {
            persona.defaultGreeting
        } else {
            site.aiGreeting.ifBlank { nextPersona.defaultGreeting }
        }
        viewModelScope.launch {
            siteRepository.updateSiteContent(
                site = site,
                newTitle = site.title,
                newPrompt = site.prompt,
                newHtml = site.htmlContent,
                aiEnabled = enabled,
                aiPersona = nextPersona,
                aiGreeting = nextGreeting
            ).fold(
                onSuccess = { updated ->
                    _activeSite.value = updated
                    _events.emit(
                        StudioEvent.Message(
                            if (enabled) "Built-in ${nextPersona.label} enabled" else "Built-in AI paused"
                        )
                    )
                },
                onFailure = { error ->
                    _events.emit(StudioEvent.Message(error.localizedMessage ?: "Could not update AI settings."))
                }
            )
        }
    }

    fun deployActiveSite() {
        val site = _activeSite.value ?: return
        if (_isDeploying.value) return
        viewModelScope.launch {
            _isDeploying.value = true
            siteRepository.deploySite(site).fold(
                onSuccess = { published ->
                    _activeSite.value = site.copy(slug = published.slug, published = true)
                    _lastDeployed.value = published
                    _events.emit(StudioEvent.ShowDeploySheet(published))
                },
                onFailure = { error ->
                    _events.emit(StudioEvent.Message(error.localizedMessage ?: "Deploy failed. Please retry."))
                }
            )
            _isDeploying.value = false
        }
    }

    fun unpublishActiveSite() {
        val site = _activeSite.value ?: return
        if (_isDeploying.value) return
        viewModelScope.launch {
            _isDeploying.value = true
            siteRepository.unpublishSite(site).fold(
                onSuccess = {
                    _activeSite.value = site.copy(published = false)
                    _lastDeployed.value = null
                    _events.emit(StudioEvent.Message("Site unpublished. Link is now offline."))
                },
                onFailure = { error ->
                    _events.emit(StudioEvent.Message(error.localizedMessage ?: "Could not unpublish site."))
                }
            )
            _isDeploying.value = false
        }
    }

    fun deleteSite(site: SiteProject) {
        viewModelScope.launch {
            siteRepository.deleteSite(site).fold(
                onSuccess = {
                    if (_activeSite.value?.id == site.id) {
                        _activeSite.value = null
                    }
                    _events.emit(StudioEvent.Message("Deleted \"${site.title}\""))
                },
                onFailure = { error ->
                    _events.emit(StudioEvent.Message(error.localizedMessage ?: "Delete failed."))
                }
            )
        }
    }

    fun openPublishedBySlug(rawInput: String) {
        viewModelScope.launch {
            _lookupState.value = UiState.Loading
            siteRepository.getPublishedSite(rawInput).fold(
                onSuccess = { site ->
                    _lookupState.value = UiState.Success(site)
                    _viewingPublished.value = site
                    // Best-effort atomic view increment (strictly +1 allowed by rules).
                    siteRepository.incrementViews(site.slug, site.views).onSuccess { newCount ->
                        _viewingPublished.value = _viewingPublished.value?.copy(views = newCount)
                    }
                    _events.emit(StudioEvent.OpenPublishedViewer)
                },
                onFailure = { error ->
                    _lookupState.value = UiState.Error(
                        error.localizedMessage ?: "Could not open shared link."
                    )
                }
            )
        }
    }

    suspend fun askSiteAssistant(
        title: String,
        summary: String,
        html: String,
        persona: AiPersona,
        question: String
    ): Result<String> = try {
        val reply = aiRepository.askEmbeddedSiteAi(
            siteTitle = title,
            siteSummary = summary,
            htmlSnippet = html,
            persona = persona,
            visitorQuestion = question
        )
        Result.success(reply)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Embedded site AI failed", e)
        Result.failure(e)
    }
}

sealed interface StudioEvent {
    data object OpenPreview : StudioEvent
    data object OpenPublishedViewer : StudioEvent
    data class ShowDeploySheet(val published: PublishedSite) : StudioEvent
    data class Message(val text: String) : StudioEvent
}
