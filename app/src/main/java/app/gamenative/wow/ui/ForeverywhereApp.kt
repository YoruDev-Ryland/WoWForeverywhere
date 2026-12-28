package app.gamenative.wow.ui

import androidx.compose.ui.res.stringResource
import app.gamenative.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import app.gamenative.PluviaApp
import app.gamenative.events.AndroidEvent
import app.gamenative.ui.screen.wow.BattleNetCredentialDialog
import app.gamenative.wow.addons.AddonMode
import app.gamenative.wow.product.GameVersion
import app.gamenative.wow.ui.addons.AddonsController
import app.gamenative.wow.ui.addons.AddonsRoute
import app.gamenative.wow.ui.addons.AddonsScreen
import app.gamenative.wow.ui.addons.addonsControllerFor
import app.gamenative.wow.ui.components.FwDialog
import app.gamenative.wow.ui.components.FwProgress
import androidx.compose.material3.Text
import app.gamenative.wow.ui.theme.Fw
import app.gamenative.wow.ui.theme.ForeverywhereTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

object Routes {
    const val HOME = "home"
    const val ADDONS = "addons"
    const val GAME = "game"
    const val ACCOUNT = "account"
    const val SETTINGS = "settings"
    const val FIRST_RUN = "firstrun"
    const val INSTALL = "install"
    const val CONTROLLER_TEST = "controllertest"
    const val OVERNIGHT = "overnight"
    const val ADDON_MODE = "addonmode"
    const val ADDON_MODE_SETUP = "addonmodesetup"
}

/** The app's own screens. Hosted by upstream's NavHost in place of `WoWForeverScreen`. */
@Composable
fun ForeverywhereApp(
    onPreparation: (String?, Float) -> Unit,
    onLaunch: (appId: String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = remember { LauncherController(context, scope, onPreparation, onLaunch) }
    val nav = rememberNavController()
    var showLoginDialog by remember { mutableStateOf(false) }
    val addonsNow = remember(launcher.gamePath, launcher.files.product) { addonsControllerFor(launcher.gamePath, launcher.files.product, scope, context) }
    LaunchedEffect(addonsNow) { addonsNow?.refreshInstalled() }
    // The nav graph is built once, so destinations read this state instead of capturing a stale value.
    val addonsState = rememberUpdatedState(addonsNow)
    // Addon manager mode: the app only manages this folder's addons, for a game run some other way.
    var addonFolder by remember { mutableStateOf(AddonMode.folder(context)) }
    val modeAddons = remember(addonFolder) { addonFolder?.let { AddonsController(it.open(context), it.version ?: GameVersion.FOREVER, scope, context) } }
    val modeAddonsState = rememberUpdatedState(modeAddons)

    // Decided once: recomputing it would rebuild the graph and drop first-run mid-way when an install appears.
    val startRoute = remember {
        when {
            addonFolder != null -> Routes.ADDON_MODE
            launcher.registry.active() == null && launcher.filesMissing -> Routes.FIRST_RUN
            else -> Routes.HOME
        }
    }
    var appUpdateDismissed by remember { mutableStateOf(false) }
    // The download dialog hides on request; the download carries on and the Settings tile shows it.
    var appUpdateHidden by remember { mutableStateOf(false) }
    // After a game version switch: that version's Home, or its first run when it has no install yet.
    val onVersionChanged = {
        val route = if (launcher.registry.active() == null && launcher.filesMissing) Routes.FIRST_RUN else Routes.HOME
        nav.navigate(route) { popUpTo(nav.graph.id) { inclusive = true } }
    }

    LaunchedEffect(Unit) { if (addonFolder != null) launcher.startAddonMode() else launcher.start() }
    val onAddonModeStarted: (AddonMode.Folder) -> Unit = { folder ->
        addonFolder = folder
        nav.navigate(Routes.ADDON_MODE) { popUpTo(nav.graph.id) { inclusive = true } }
    }
    LifecycleResumeEffect(launcher.gamePath) {
        launcher.onResume()
        onPauseOrDispose { launcher.onPause() }
    }
    DisposableEffect(Unit) {
        val reset: (Any) -> Unit = { launcher.onGameEnded() }
        PluviaApp.events.on<AndroidEvent.ForceCloseApp, Unit>(reset)
        PluviaApp.events.on<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        onDispose {
            PluviaApp.events.off<AndroidEvent.ForceCloseApp, Unit>(reset)
            PluviaApp.events.off<AndroidEvent.GuestProgramTerminated, Unit>(reset)
        }
    }

    ForeverywhereTheme {
        // The status bar is hidden and the theme draws into the camera cutout, so keep the launcher clear of
        // both; a portrait phone's punch hole otherwise sits on the top row of buttons (#86). The game itself
        // isn't in this NavHost and still uses the whole screen.
        Box(
            Modifier.fillMaxSize().background(Fw.Ground)
                .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.systemBars)),
        ) {
            NavHost(nav, startDestination = startRoute) {
                composable(Routes.HOME) {
                    HomeScreen(
                        launcher = launcher,
                        addonUpdates = addonsState.value?.updates,
                        addonCount = addonsState.value?.installed?.size,
                        onOpenAddons = { nav.navigate(Routes.ADDONS) },
                        onOpenGame = { nav.navigate(Routes.GAME) },
                        onOpenAccount = { nav.navigate(Routes.ACCOUNT) },
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    )
                }
                composable(Routes.GAME) {
                    GameFilesScreen(
                        launcher,
                        onBack = { nav.popBackStack() },
                        onInstall = { nav.navigate(Routes.INSTALL) },
                        onOpenOvernight = { nav.navigate(Routes.OVERNIGHT) },
                    )
                }
                composable(Routes.OVERNIGHT) { OvernightScreen(onBack = { nav.popBackStack() }) }
                composable(Routes.ACCOUNT) {
                    AccountScreen(launcher, onBack = { nav.popBackStack() }, onEditLogin = { showLoginDialog = true })
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        launcher,
                        onBack = { nav.popBackStack() },
                        onVersionChanged = onVersionChanged,
                        onOpenControllerTest = { nav.navigate(Routes.CONTROLLER_TEST) },
                        addonFolder = addonFolder,
                        onOpenAddonMode = { nav.navigate(Routes.ADDON_MODE_SETUP) },
                        onDisableAddonMode = {
                            AddonMode.disable(context)
                            addonFolder = null
                            scope.launch { launcher.start() }
                            onVersionChanged()
                        },
                    )
                }
                composable(Routes.ADDON_MODE) {
                    modeAddonsState.value?.let { AddonsScreen(it, onBack = {}, onSettings = { nav.navigate(Routes.SETTINGS) }) }
                }
                composable(Routes.ADDON_MODE_SETUP) {
                    AddonModeScreen(onBack = { nav.popBackStack() }, onStarted = onAddonModeStarted)
                }
                composable(Routes.CONTROLLER_TEST) { ControllerTestScreen(onBack = { nav.popBackStack() }) }
                composable(Routes.ADDONS) { AddonsRoute(launcher, addonsState.value, onBack = { nav.popBackStack() }) }
                composable(Routes.INSTALL) {
                    val back = { nav.popBackStack(); Unit }
                    FwPage(stringResource(R.string.fw_install_or_repair), back) {
                        val repair = launcher.files.product?.takeIf { !launcher.filesMissing }?.let {
                            app.gamenative.wow.product.GameInstall(launcher.gamePath, it, launcher.versionStatus?.localVersion.orEmpty())
                        }
                        InstallStep(launcher, onDone = back, onBack = back, repair = repair)
                    }
                }
                composable(Routes.FIRST_RUN) {
                    FirstRunScreen(
                        launcher = launcher,
                        onEditLogin = { showLoginDialog = true },
                        onDone = { nav.navigate(Routes.HOME) { popUpTo(Routes.FIRST_RUN) { inclusive = true } } },
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                        onOpenAddonMode = { nav.navigate(Routes.ADDON_MODE_SETUP) },
                    )
                }
            }
        }

        if (showLoginDialog) {
            BattleNetCredentialDialog(
                onDismiss = { showLoginDialog = false },
                onConfirm = {
                    showLoginDialog = false
                    launcher.onLoginSaved(it)
                },
            )
        }
        if (launcher.needsStoragePermission && addonFolder == null) {
            FwDialog(
                title = stringResource(R.string.fw_allow_file_access),
                message = stringResource(R.string.fw_storage_permission_message),
                confirm = stringResource(R.string.fw_open_settings),
                onConfirm = launcher::openStorageSettings,
                onDismiss = { launcher.needsStoragePermission = false },
            )
        }
        launcher.appUpdate?.takeIf { !appUpdateDismissed && !launcher.isDownloadingAppUpdate }?.let { update ->
            FwDialog(
                title = stringResource(R.string.fw_app_update_1_s, update.version),
                message = stringResource(R.string.fw_a_new_version_of_wow_foreverywhere_is),
                confirm = stringResource(R.string.fw_update_now),
                onConfirm = {
                    appUpdateDismissed = true
                    appUpdateHidden = false
                    launcher.performAppUpdate()
                },
                onDismiss = { appUpdateDismissed = true },
                dismiss = stringResource(R.string.fw_later),
            )
        }
        if (launcher.isDownloadingAppUpdate && !appUpdateHidden) {
            val update = launcher.appUpdate
            FwDialog(
                title = stringResource(R.string.fw_app_update_downloading_title, update?.version.orEmpty()),
                message = stringResource(R.string.fw_app_update_downloading_message),
                confirm = stringResource(R.string.fw_hide),
                onConfirm = { appUpdateHidden = true },
                onDismiss = { appUpdateHidden = true },
                dismiss = null,
            ) {
                FwProgress(launcher.appUpdateProgress)
                val size = update?.sizeBytes?.takeIf { it > 0 }
                Text(
                    if (size != null) {
                        stringResource(R.string.fw_app_update_megabytes, (launcher.appUpdateProgress * size / 1_048_576).toInt(), (size / 1_048_576).toInt())
                    } else {
                        stringResource(R.string.fw_app_update_progress, (launcher.appUpdateProgress * 100).toInt())
                    },
                    style = Fw.Data,
                )
            }
        }
        launcher.appUpdateError?.let { error ->
            FwDialog(
                title = stringResource(R.string.fw_app_update_download_failed),
                message = error,
                confirm = stringResource(R.string.fw_retry),
                onConfirm = {
                    appUpdateHidden = false
                    launcher.performAppUpdate()
                },
                onDismiss = { launcher.appUpdateError = null },
                dismiss = stringResource(R.string.fw_close),
            )
        }
        // A beta install once WoW Forever is out: asked on every app start until it's switched.
        val updatePromptShowing = launcher.appUpdate != null && !appUpdateDismissed && !launcher.isDownloadingAppUpdate
        if (addonFolder == null && launcher.canConvertToLaunch && !launcher.switchPromptDismissed && !launcher.isConverting && !updatePromptShowing) {
            FwDialog(
                title = stringResource(R.string.fw_wow_forever_is_out),
                message = stringResource(R.string.fw_this_install_is_still_on_the_beta),
                confirm = stringResource(R.string.fw_switch_now),
                onConfirm = {
                    launcher.switchPromptDismissed = true
                    nav.navigate(Routes.GAME) { launchSingleTop = true }
                    launcher.convertToLaunch()
                },
                onDismiss = { launcher.switchPromptDismissed = true },
                dismiss = stringResource(R.string.fw_later),
            )
        }
        launcher.restartWarningDays?.let { days ->
            FwDialog(
                title = stringResource(R.string.fw_restart_your_device_first),
                message = stringResource(R.string.fw_restart_device_message, days),
                confirm = stringResource(R.string.fw_play_anyway),
                onConfirm = {
                    launcher.restartWarningDays = null
                    launcher.launchGame(confirmedUnsupported = true, confirmedRestart = true)
                },
                onDismiss = { launcher.restartWarningDays = null },
                dismiss = stringResource(R.string.fw_not_now),
            )
        }
        if (launcher.unsupportedDeviceWarning) {
            FwDialog(
                title = stringResource(R.string.fw_this_device_can_t_run_the_game),
                message = stringResource(R.string.fw_wow_forever_needs_a_snapdragon_chip_with),
                confirm = stringResource(R.string.fw_try_anyway),
                onConfirm = {
                    launcher.unsupportedDeviceWarning = false
                    launcher.launchGame(confirmedUnsupported = true)
                },
                onDismiss = { launcher.unsupportedDeviceWarning = false },
            )
        }
        if (launcher.needsInstallPermission) {
            FwDialog(
                title = stringResource(R.string.fw_allow_app_installs),
                message = stringResource(R.string.fw_install_permission_message),
                confirm = stringResource(R.string.fw_open_settings),
                onConfirm = launcher::openInstallPermissionSettings,
                onDismiss = { launcher.needsInstallPermission = false },
            )
        }
    }
}
