package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.SiteAiRepository
import com.example.data.SiteHtmlBuilder
import com.example.data.SiteRepository
import com.example.firebase.authStateFlow
import com.example.firebase.configureAppCheck
import com.example.firebase.signOutUser
import com.example.model.AiPersona
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.OpenLinkScreen
import com.example.ui.screens.PublishedSiteViewerScreen
import com.example.ui.screens.SitePreviewScreen
import com.example.ui.screens.SitesScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.SiteForgeTheme
import com.example.viewmodel.SiteStudioViewModel
import com.example.viewmodel.StudioEvent
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch

private enum class StudioTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
) {
    STUDIO(R.string.nav_studio, Icons.Rounded.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_studio"),
    SITES(R.string.nav_projects, Icons.Rounded.FolderOpen, Icons.Outlined.FolderOpen, "nav_sites"),
    EXPLORE(R.string.nav_explore, Icons.Rounded.Link, Icons.Outlined.Link, "nav_open_link")
}

class MainActivity : ComponentActivity() {
    private var incomingDeepLinkSlug = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // App Check MUST run before setContent, ViewModels, or any Firebase operation.
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        incomingDeepLinkSlug.value = extractSlugFromIntent(intent)

        setContent {
            SiteForgeTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val pendingSlug by incomingDeepLinkSlug
                    AppContent(
                        pendingSlug = pendingSlug,
                        onConsumePendingSlug = { incomingDeepLinkSlug.value = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractSlugFromIntent(intent)?.let { slug ->
            incomingDeepLinkSlug.value = slug
        }
    }

    private fun extractSlugFromIntent(intent: Intent?): String? {
        val data = intent?.data ?: return null
        return SiteHtmlBuilder.extractSlugFromInput(data.toString())
    }
}

@Composable
private fun AppContent(
    pendingSlug: String?,
    onConsumePendingSlug: () -> Unit
) {
    val auth = Firebase.auth
    val currentUser by auth.authStateFlow().collectAsStateWithLifecycle(initialValue = auth.currentUser)
    val user = currentUser

    if (user == null) {
        AuthScreen(
            hasPendingLink = !pendingSlug.isNullOrBlank(),
            onAuthSuccess = { /* AuthStateListener updates state reactively */ }
        )
    } else {
        val uid = user.uid
        key(uid) {
            AuthenticatedStudioApp(
                currentUserId = uid,
                userDisplayName = user.displayName.orEmpty(),
                pendingSlug = pendingSlug,
                onConsumePendingSlug = onConsumePendingSlug
            )
        }
    }
}

@Composable
private fun AuthenticatedStudioApp(
    currentUserId: String,
    userDisplayName: String,
    pendingSlug: String?,
    onConsumePendingSlug: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val snackbarHostState = remember { SnackbarHostState() }

    val viewModel: SiteStudioViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                SiteStudioViewModel(
                    siteRepository = SiteRepository(db),
                    aiRepository = SiteAiRepository(),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val sitesState by viewModel.sitesState.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val autoAddAi by viewModel.autoAddAi.collectAsStateWithLifecycle()
    val selectedPersona by viewModel.selectedPersona.collectAsStateWithLifecycle()
    val aiGreeting by viewModel.aiGreeting.collectAsStateWithLifecycle()
    val generationState by viewModel.generationState.collectAsStateWithLifecycle()
    val activeSite by viewModel.activeSite.collectAsStateWithLifecycle()
    val viewingPublished by viewModel.viewingPublished.collectAsStateWithLifecycle()
    val lookupState by viewModel.lookupState.collectAsStateWithLifecycle()
    val isDeploying by viewModel.isDeploying.collectAsStateWithLifecycle()
    val lastDeployed by viewModel.lastDeployed.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(StudioTab.STUDIO) }
    var deploySheetTrigger by remember { mutableIntStateOf(0) }

    LaunchedEffect(pendingSlug) {
        if (!pendingSlug.isNullOrBlank()) {
            onConsumePendingSlug()
            viewModel.openPublishedBySlug(pendingSlug)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                StudioEvent.OpenPreview -> Unit // activeSite non-null displays SitePreviewScreen
                StudioEvent.OpenPublishedViewer -> Unit // viewingPublished non-null displays viewer
                is StudioEvent.ShowDeploySheet -> deploySheetTrigger++
                is StudioEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    // Secondary full-screen views take priority with BackHandler support.
    val currentPublished = viewingPublished
    val currentSite = activeSite
    if (currentPublished != null) {
        PublishedSiteViewerScreen(
            site = currentPublished,
            onBack = { viewModel.closePublishedViewer() },
            onAskSiteAi = { question ->
                viewModel.askSiteAssistant(
                    title = currentPublished.title,
                    summary = currentPublished.summary,
                    html = currentPublished.htmlContent,
                    persona = AiPersona.fromId(currentPublished.aiPersona),
                    question = question
                )
            }
        )
        return
    }

    if (currentSite != null) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                color = MaterialTheme.colorScheme.background
            ) {
                SitePreviewScreen(
                    site = currentSite,
                    generationState = generationState,
                    isDeploying = isDeploying,
                    deployedInfo = lastDeployed,
                    openDeploySheetTrigger = deploySheetTrigger,
                    onBack = { viewModel.closeActiveSite() },
                    onRefine = { viewModel.refineActiveSite(it) },
                    onToggleAi = { viewModel.toggleActiveSiteAi(it) },
                    onDeploy = { viewModel.deployActiveSite() },
                    onUnpublish = { viewModel.unpublishActiveSite() },
                    onNotify = { msg ->
                        snackbarHostState.currentSnackbarData?.dismiss()
                        scope.launch { snackbarHostState.showSnackbar(msg) }
                    },
                    onAskSiteAi = { question ->
                        viewModel.askSiteAssistant(
                            title = currentSite.title,
                            summary = currentSite.prompt,
                            html = currentSite.htmlContent,
                            persona = AiPersona.fromId(currentSite.aiPersona),
                            question = question
                        )
                    }
                )
            }
        }
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        StudioTab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.tag)
                            )
                        }
                    }
                }

                when (currentTab) {
                    StudioTab.STUDIO -> StudioScreen(
                        userDisplayName = userDisplayName,
                        prompt = prompt,
                        selectedCategory = selectedCategory,
                        autoAddAi = autoAddAi,
                        selectedPersona = selectedPersona,
                        aiGreeting = aiGreeting,
                        generationState = generationState,
                        onPromptChange = viewModel::updatePrompt,
                        onSelectCategory = viewModel::selectCategory,
                        onAutoAddAiChange = viewModel::setAutoAddAi,
                        onSelectPersona = viewModel::selectPersona,
                        onGreetingChange = viewModel::updateAiGreeting,
                        onApplyTemplate = viewModel::applyTemplate,
                        onGenerateClick = viewModel::generateNewSite,
                        onDismissError = viewModel::clearGenerationError,
                        onSignOut = {
                            signOutUser(credentialManager = credentialManager, scope = scope)
                        }
                    )

                    StudioTab.SITES -> SitesScreen(
                        sitesState = sitesState,
                        onOpenSite = viewModel::openProject,
                        onDeleteSite = viewModel::deleteSite,
                        onCreateFirstSite = { currentTab = StudioTab.STUDIO }
                    )

                    StudioTab.EXPLORE -> OpenLinkScreen(
                        lookupState = lookupState,
                        onOpenSlug = viewModel::openPublishedBySlug
                    )
                }
            }
        }
    }
}
