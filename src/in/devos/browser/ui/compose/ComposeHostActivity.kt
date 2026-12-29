package `in`.devos.browser.ui.compose

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.ui.Theme as LegacyTheme

/**
 * Single lifecycle-safe Jetpack Compose + Material 3 host activity for browserOS's
 * modern Kotlin screens (AI Chat, Local Models, Settings, Privacy Shield, Downloads/Files, History).
 */
class ComposeHostActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ROUTE = "route"
        const val EXTRA_HINDI = "hindi"
        const val EXTRA_GUEST = "guest"
        const val EXTRA_HOST = "host"
        const val EXTRA_ADS_BLOCKED = "ads_blocked"
        const val EXTRA_POPUPS_BLOCKED = "popups_blocked"
        const val EXTRA_SHIELD = "shield"
        const val EXTRA_POPUP_BLOCK = "popup_block"
        const val EXTRA_STRICT = "strict"
        const val EXTRA_ALLOW_SITE = "allow_site"
        const val EXTRA_INITIAL_PROMPT = "initial_prompt"
        const val EXTRA_PAGE_CONTEXT = "page_context"
        const val EXTRA_OPEN_TABS = "open_tabs"

        const val ROUTE_SETTINGS = "settings"
        const val ROUTE_PRIVACY = "privacy"
        const val ROUTE_DOWNLOADS = "downloads"
        const val ROUTE_FILES = "files"
        const val ROUTE_CHAT = "chat"
        const val ROUTE_MODELS = "models"
        const val ROUTE_HISTORY = "history"
        const val ROUTE_KNOWLEDGE = "knowledge"
        const val ROUTE_SEARCH = "search"
        const val ROUTE_DEVTOOLS = "devtools"
        const val ROUTE_INBOX = "inbox"
        const val ROUTE_HELP = "help"
        const val ROUTE_ONBOARDING = "onboarding"
        const val ROUTE_CONNECTIVITY = "connectivity"
        const val ROUTE_HUB = "hub"
        const val ROUTE_AI_HUB = "ai_hub"
        const val ROUTE_MCP = "mcp"
        const val ROUTE_WORKFLOWS = "workflows"
        const val ROUTE_BOT_TEAM = "bot_team"
        const val ROUTE_EXTENSIONS = "extensions"
        const val ROUTE_AGENT = "agent"
        const val EXTRA_CURRENT_URL = "current_url"
        const val EXTRA_INITIAL_GOAL = "initial_goal"
        const val EXTRA_AUTO_START = "auto_start"
        const val EXTRA_BOT_ID = "bot_id"

        const val RESULT_THEME_CHANGED = "theme_changed"
        const val RESULT_CLEAR_DATA = "clear_data"
        const val RESULT_PRIVACY_APPLY = "privacy_apply"
        const val RESULT_RESET_STATS = "reset_stats"
        const val RESULT_PLAY_PATH = "play_path"
        const val RESULT_PLAY_TITLE = "play_title"
        const val RESULT_OPEN_URL = "open_url"
        const val RESULT_SEARCH_WEB = "search_web"
        const val RESULT_HUB_ACTION = "hub_action"
        const val RESULT_EXT_CHANGED = "ext_changed"

        @JvmStatic
        fun settingsIntent(context: Context, hindi: Boolean, guest: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_SETTINGS)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun downloadsIntent(context: Context, hindi: Boolean, savedOnly: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, if (savedOnly) ROUTE_FILES else ROUTE_DOWNLOADS)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        fun chatIntent(
            context: Context,
            hindi: Boolean,
            guest: Boolean,
            initialPrompt: String = "",
            pageContext: String = ""
        ): Intent = Intent(context, ComposeHostActivity::class.java)
            .putExtra(EXTRA_ROUTE, ROUTE_CHAT)
            .putExtra(EXTRA_HINDI, hindi)
            .putExtra(EXTRA_GUEST, guest)
            .putExtra(EXTRA_INITIAL_PROMPT, initialPrompt)
            .putExtra(EXTRA_PAGE_CONTEXT, pageContext.take(8000))

        @JvmStatic
        fun modelsIntent(context: Context, hindi: Boolean, guest: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_MODELS)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun historyIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_HISTORY)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        fun isRegularOnlyRoute(route: String): Boolean =
            route == ROUTE_HISTORY || route == ROUTE_KNOWLEDGE || route == ROUTE_INBOX || route == ROUTE_WORKFLOWS

        @JvmStatic
        fun knowledgeIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_KNOWLEDGE)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        fun searchIntent(context: Context, hindi: Boolean, guest: Boolean, openTabs: ArrayList<String>): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_SEARCH)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)
                .putStringArrayListExtra(EXTRA_OPEN_TABS, openTabs)

        @JvmStatic
        fun devToolsIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_DEVTOOLS)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        @JvmOverloads
        fun inboxIntent(context: Context, hindi: Boolean, guest: Boolean = false): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_INBOX)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun helpIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_HELP)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        fun onboardingIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_ONBOARDING)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        fun connectivityIntent(context: Context, hindi: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_CONNECTIVITY)
                .putExtra(EXTRA_HINDI, hindi)

        @JvmStatic
        @JvmOverloads
        fun hubIntent(context: Context, hindi: Boolean, guest: Boolean = false): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_HUB)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun aiHubIntent(context: Context, hindi: Boolean, guest: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_AI_HUB)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun mcpIntent(context: Context, hindi: Boolean, guest: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_MCP)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        @JvmOverloads
        fun workflowsIntent(context: Context, hindi: Boolean, guest: Boolean = false): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_WORKFLOWS)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun botTeamIntent(context: Context, hindi: Boolean, guest: Boolean): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_BOT_TEAM)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)

        @JvmStatic
        fun extensionsIntent(context: Context, hindi: Boolean, guest: Boolean, currentUrl: String): Intent =
            Intent(context, ComposeHostActivity::class.java)
                .putExtra(EXTRA_ROUTE, ROUTE_EXTENSIONS)
                .putExtra(EXTRA_HINDI, hindi)
                .putExtra(EXTRA_GUEST, guest)
                .putExtra(EXTRA_CURRENT_URL, currentUrl)

        @JvmStatic
        @JvmOverloads
        fun agentIntent(
            context: Context,
            hindi: Boolean,
            guest: Boolean,
            initialGoal: String = "",
            autoStart: Boolean = false
        ): Intent = Intent(context, ComposeHostActivity::class.java)
            .putExtra(EXTRA_ROUTE, ROUTE_AGENT)
            .putExtra(EXTRA_HINDI, hindi)
            .putExtra(EXTRA_GUEST, guest)
            .putExtra(EXTRA_INITIAL_GOAL, initialGoal.take(2000))
            .putExtra(EXTRA_AUTO_START, autoStart)

        @JvmStatic
        fun privacyIntent(
            context: Context,
            hindi: Boolean,
            guest: Boolean,
            host: String,
            adsBlocked: Int,
            popupsBlocked: Int,
            shield: Boolean,
            popupBlock: Boolean,
            strict: Boolean,
            allowSite: Boolean
        ): Intent = Intent(context, ComposeHostActivity::class.java)
            .putExtra(EXTRA_ROUTE, ROUTE_PRIVACY)
            .putExtra(EXTRA_HINDI, hindi)
            .putExtra(EXTRA_GUEST, guest)
            .putExtra(EXTRA_HOST, host)
            .putExtra(EXTRA_ADS_BLOCKED, adsBlocked)
            .putExtra(EXTRA_POPUPS_BLOCKED, popupsBlocked)
            .putExtra(EXTRA_SHIELD, shield)
            .putExtra(EXTRA_POPUP_BLOCK, popupBlock)
            .putExtra(EXTRA_STRICT, strict)
            .putExtra(EXTRA_ALLOW_SITE, allowSite)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initialTheme = LegacyTheme.load(this)
        val initialRoute = intent.getStringExtra(EXTRA_ROUTE) ?: ROUTE_SETTINGS
        val hindi = intent.getBooleanExtra(EXTRA_HINDI, false)
        val guest = intent.getBooleanExtra(EXTRA_GUEST, false)
        if (guest) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val barStyle = if (initialTheme.isDark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)

        val initialPrompt = intent.getStringExtra(EXTRA_INITIAL_PROMPT) ?: ""
        val pageContext = intent.getStringExtra(EXTRA_PAGE_CONTEXT) ?: ""

        setContent {
            var themeMode by remember { mutableIntStateOf(initialTheme.mode) }
            var accentIdx by remember { mutableIntStateOf(LegacyTheme.getAccentIndex(this)) }
            var activeRoute by remember { mutableStateOf(initialRoute) }
            var selectedBotId by remember { mutableStateOf(intent.getStringExtra(EXTRA_BOT_ID) ?: "") }
            var pendingAgentGoal by remember { mutableStateOf(intent.getStringExtra(EXTRA_INITIAL_GOAL) ?: "") }

            val isDarkNow = themeMode != LegacyTheme.MODE_LIGHT
            LaunchedEffect(isDarkNow) {
                val style = if (isDarkNow) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }

            BackHandler(enabled = activeRoute != initialRoute) {
                activeRoute = initialRoute
            }

            BrowserOsTheme(themeMode = themeMode, accentIdx = accentIdx, isPrivate = guest) {
                val reduceMotion = rememberReduceMotion()
                AnimatedContent(
                    targetState = activeRoute,
                    transitionSpec = {
                        if (reduceMotion) {
                            fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                        } else {
                            val popping = targetState == initialRoute
                            if (popping) {
                                (slideInHorizontally(tween(280)) { -it / 6 } + scaleIn(tween(280), initialScale = 0.96f) + fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(tween(260)) { it / 4 } + fadeOut(tween(180)))
                            } else {
                                (slideInHorizontally(tween(300)) { it / 4 } + fadeIn(tween(220))) togetherWith
                                    (slideOutHorizontally(tween(280)) { -it / 8 } + scaleOut(tween(280), targetScale = 0.96f) + fadeOut(tween(200)))
                            }
                        }
                    },
                    label = "appleRouteTransition"
                ) { route ->
                    if (guest && isRegularOnlyRoute(route)) {
                        PrivateModeBlockedRouteScreen(
                            hindi = hindi,
                            route = route,
                            onBack = {
                                if (initialRoute != route && !isRegularOnlyRoute(initialRoute)) activeRoute = initialRoute
                                else finish()
                            }
                        )
                    } else when (route) {
                        ROUTE_CHAT -> AiChatComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            initialPrompt = if (initialRoute == ROUTE_CHAT) initialPrompt else "",
                            pageContext = pageContext,
                            onBack = { finish() },
                            onOpenModels = { activeRoute = ROUTE_MODELS }
                        )

                        ROUTE_MODELS -> LocalModelsComposeScreen(
                            hindi = hindi,
                            onBack = {
                                if (initialRoute == ROUTE_CHAT) activeRoute = ROUTE_CHAT else finish()
                            },
                            onOpenChat = { activeRoute = ROUTE_CHAT }
                        )

                        ROUTE_HISTORY -> HistoryComposeScreen(
                            hindi = hindi,
                            onBack = { finish() },
                            onOpenUrl = { url ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_OPEN_URL, url))
                                finish()
                            }
                        )

                        ROUTE_KNOWLEDGE -> KnowledgeComposeScreen(
                            hindi = hindi,
                            onBack = { finish() },
                            onOpenUrl = { url ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_OPEN_URL, url))
                                finish()
                            }
                        )

                        ROUTE_SEARCH -> UnifiedSearchComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            openTabs = intent.getStringArrayListExtra(EXTRA_OPEN_TABS) ?: emptyList(),
                            onBack = { finish() },
                            onOpenUrl = { url ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_OPEN_URL, url))
                                finish()
                            },
                            onSearchWeb = { query ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_SEARCH_WEB, query))
                                finish()
                            }
                        )

                        ROUTE_DEVTOOLS -> DevToolsComposeScreen(
                            hindi = hindi,
                            onBack = { finish() }
                        )

                        ROUTE_INBOX -> AgentInboxComposeScreen(
                            hindi = hindi,
                            onBack = { finish() },
                            onOpenUrl = { url ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_OPEN_URL, url))
                                finish()
                            }
                        )

                        ROUTE_HELP -> HelpCenterComposeScreen(
                            hindi = hindi,
                            onBack = { finish() },
                            onReplayOnboarding = { activeRoute = ROUTE_ONBOARDING }
                        )

                        ROUTE_ONBOARDING -> OnboardingComposeScreen(
                            hindi = hindi,
                            onDone = {
                                if (initialRoute == ROUTE_HELP) activeRoute = ROUTE_HELP else finish()
                            },
                            onOpenModels = { activeRoute = ROUTE_MODELS }
                        )

                        ROUTE_CONNECTIVITY -> ConnectivityComposeScreen(
                            hindi = hindi,
                            onBack = { finish() }
                        )

                        ROUTE_HUB -> HubComposeScreen(
                            hindi = hindi,
                            onBack = { finish() },
                            onOpenModels = { activeRoute = ROUTE_MODELS },
                            onOpenSettings = { activeRoute = ROUTE_SETTINGS },
                            onOpenDevTools = { activeRoute = ROUTE_DEVTOOLS },
                            onRequestAction = { action ->
                                if (action == "extensions") activeRoute = ROUTE_EXTENSIONS
                                else {
                                    setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_HUB_ACTION, action))
                                    finish()
                                }
                            }
                        )

                        ROUTE_AI_HUB -> AiHubComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            onBack = { finish() },
                            onOpenRoute = { next ->
                                if (guest && isRegularOnlyRoute(next)) {
                                    android.widget.Toast.makeText(
                                        this@ComposeHostActivity,
                                        if (hindi) "यह सुविधा केवल सामान्य मोड में उपलब्ध है" else "Available in regular mode only",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } else activeRoute = next
                            },
                            onRequestAction = { action ->
                                if (action == "agent") activeRoute = ROUTE_AGENT
                                else {
                                    setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_HUB_ACTION, action))
                                    finish()
                                }
                            }
                        )

                        ROUTE_AGENT -> AgentComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            initialGoal = if (initialRoute == ROUTE_AGENT) (intent.getStringExtra(EXTRA_INITIAL_GOAL) ?: "") else pendingAgentGoal,
                            autoStart = if (initialRoute == ROUTE_AGENT) intent.getBooleanExtra(EXTRA_AUTO_START, false) else false,
                            initialBotId = selectedBotId,
                            onBack = {
                                if (initialRoute == ROUTE_AI_HUB || initialRoute == ROUTE_BOT_TEAM) activeRoute = initialRoute
                                else finish()
                            },
                            onOpenModels = { activeRoute = ROUTE_MODELS },
                            onOpenBotTeam = { activeRoute = ROUTE_BOT_TEAM }
                        )

                        ROUTE_BOT_TEAM -> BotTeamComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            onBack = { if (initialRoute == ROUTE_AI_HUB) activeRoute = ROUTE_AI_HUB else finish() },
                            onRunBot = { botId, goal ->
                                selectedBotId = botId
                                pendingAgentGoal = goal
                                activeRoute = ROUTE_AGENT
                            },
                            onOpenWorkflows = {
                                if (guest) {
                                    android.widget.Toast.makeText(
                                        this@ComposeHostActivity,
                                        if (hindi) "ऑटोमेशन स्टूडियो केवल सामान्य मोड में उपलब्ध है" else "Automation Studio is available in regular mode only",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } else activeRoute = ROUTE_WORKFLOWS
                            },
                            onOpenWatches = {
                                if (guest) {
                                    android.widget.Toast.makeText(
                                        this@ComposeHostActivity,
                                        if (hindi) "पेज वॉच केवल सामान्य मोड में उपलब्ध है" else "Page Watches are available in regular mode only",
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                } else activeRoute = ROUTE_KNOWLEDGE
                            }
                        )

                        ROUTE_MCP -> McpComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            onBack = { if (initialRoute == ROUTE_AI_HUB) activeRoute = ROUTE_AI_HUB else finish() }
                        )

                        ROUTE_WORKFLOWS -> WorkflowStudioComposeScreen(
                            hindi = hindi,
                            onBack = { if (initialRoute == ROUTE_AI_HUB) activeRoute = ROUTE_AI_HUB else finish() },
                            onOpenInbox = { activeRoute = ROUTE_INBOX }
                        )

                        ROUTE_EXTENSIONS -> ExtensionsComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            currentUrl = intent.getStringExtra(EXTRA_CURRENT_URL) ?: "",
                            onBack = { if (initialRoute == ROUTE_HUB) activeRoute = ROUTE_HUB else finish() },
                            onImportZip = {
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_HUB_ACTION, "import_ext_zip"))
                                finish()
                            },
                            onRunExtensionAction = { extId ->
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_HUB_ACTION, "ext:$extId"))
                                finish()
                            },
                            onChanged = {
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_EXT_CHANGED, true))
                            }
                        )

                        ROUTE_PRIVACY -> PrivacyShieldComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            currentHost = intent.getStringExtra(EXTRA_HOST) ?: "",
                            adsBlocked = intent.getIntExtra(EXTRA_ADS_BLOCKED, 0),
                            popupsBlocked = intent.getIntExtra(EXTRA_POPUPS_BLOCKED, 0),
                            initialShield = intent.getBooleanExtra(EXTRA_SHIELD, true),
                            initialPopupBlock = intent.getBooleanExtra(EXTRA_POPUP_BLOCK, true),
                            initialStrict = intent.getBooleanExtra(EXTRA_STRICT, false),
                            initialAllowSite = intent.getBooleanExtra(EXTRA_ALLOW_SITE, false),
                            onBack = { finish() },
                            onResetStats = {
                                setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_RESET_STATS, true))
                                finish()
                            },
                            onApply = { shield, popup, strict, allowSite ->
                                setResult(
                                    Activity.RESULT_OK,
                                    Intent()
                                        .putExtra(RESULT_PRIVACY_APPLY, true)
                                        .putExtra(EXTRA_SHIELD, shield)
                                        .putExtra(EXTRA_POPUP_BLOCK, popup)
                                        .putExtra(EXTRA_STRICT, strict)
                                        .putExtra(EXTRA_ALLOW_SITE, PrivateModeSettingsGuard.effectiveAllowSite(guest, allowSite))
                                )
                                finish()
                            }
                        )

                        ROUTE_DOWNLOADS, ROUTE_FILES -> DownloadsComposeScreen(
                            hindi = hindi,
                            initialSavedOnly = (route == ROUTE_FILES),
                            onBack = { finish() },
                            onPlayFile = { path, title ->
                                setResult(
                                    Activity.RESULT_OK,
                                    Intent()
                                        .putExtra(RESULT_PLAY_PATH, path)
                                        .putExtra(RESULT_PLAY_TITLE, title)
                                )
                                finish()
                            }
                        )

                        else -> SettingsComposeScreen(
                            hindi = hindi,
                            guest = guest,
                            themeMode = themeMode,
                            accentIdx = accentIdx,
                            onBack = { finish() },
                            onThemeChanged = { newMode, newAccent ->
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    themeMode = newMode
                                    accentIdx = newAccent
                                    LegacyTheme.save(this@ComposeHostActivity, newMode, newAccent)
                                    setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_THEME_CHANGED, true))
                                }
                            },
                            onClearBrowsingData = {
                                if (PrivateModeSettingsGuard.canClearBrowsingData(guest)) {
                                    setResult(Activity.RESULT_OK, Intent().putExtra(RESULT_CLEAR_DATA, true))
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        overridePendingTransition(`in`.devos.browser.R.anim.apple_pop_in, `in`.devos.browser.R.anim.apple_pop_out)
    }
}

@Composable
private fun PrivateModeBlockedRouteScreen(
    hindi: Boolean,
    route: String,
    onBack: () -> Unit
) {
    val c = LocalBrowserOsColors.current
    val nameEn = when (route) {
        ComposeHostActivity.ROUTE_HISTORY -> "History"
        ComposeHostActivity.ROUTE_KNOWLEDGE -> "Collections & Page Watches"
        ComposeHostActivity.ROUTE_INBOX -> "Agent Inbox"
        ComposeHostActivity.ROUTE_WORKFLOWS -> "Automation Studio"
        else -> "This screen"
    }
    val nameHi = when (route) {
        ComposeHostActivity.ROUTE_HISTORY -> "इतिहास"
        ComposeHostActivity.ROUTE_KNOWLEDGE -> "कलेक्शन व पेज वॉच"
        ComposeHostActivity.ROUTE_INBOX -> "एजेंट इनबॉक्स"
        ComposeHostActivity.ROUTE_WORKFLOWS -> "ऑटोमेशन स्टूडियो"
        else -> "यह स्क्रीन"
    }
    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ComposeTopBar(
                title = if (hindi) nameHi else nameEn,
                subtitle = if (hindi) "निजी सत्र में बंद" else "Unavailable in private mode",
                onBack = onBack
            )
            Column(modifier = Modifier.padding(16.dp)) {
                GlassCard(borderColor = BrandPalette.Cyan.copy(alpha = 0.45f)) {
                    StatusPill(if (hindi) "निजी सत्र" else "PRIVATE SESSION", BrandPalette.Cyan)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (hindi) {
                            "$nameHi सामान्य ब्राउज़िंग डेटा का उपयोग करता है। निजी सत्र को अलग रखने के लिए इसे सामान्य मोड से खोलें।"
                        } else {
                            "$nameEn reads and modifies regular browsing data. Open it from a regular tab to keep private sessions isolated."
                        },
                        color = c.textMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}
