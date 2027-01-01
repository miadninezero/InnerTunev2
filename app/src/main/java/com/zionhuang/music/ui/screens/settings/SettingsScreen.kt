package com.zionhuang.music.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.zionhuang.music.LocalPlayerAwareWindowInsets
import com.zionhuang.music.R
import com.zionhuang.music.ui.component.IconButton
import com.zionhuang.music.ui.component.PreferenceEntry
import com.zionhuang.music.ui.utils.backToMain
import com.zionhuang.music.utils.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController,
    scrollBehavior: TopAppBarScrollBehavior,
    latestVersionName: String,
) {
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val currentVersion = remember { Updater.currentVersion(context) }
    val coroutineScope = rememberCoroutineScope()
    var knownLatestVersion by remember(latestVersionName) { mutableStateOf(latestVersionName) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateDialogVersion by remember { mutableStateOf<String?>(null) }
    var updateInProgress by remember { mutableStateOf(false) }

    /**
     * In-app update: fetch the release, download the APK for this ABI, verify it is signed by
     * the installed app's certificate, then hand it to the system PackageInstaller.
     */
    fun startUpdate() {
        if (updateInProgress) return
        updateDialogVersion = null
        if (!Updater.canRequestPackageInstalls(context)) {
            Toast.makeText(context, R.string.update_install_permission_needed, Toast.LENGTH_LONG).show()
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }
            return
        }
        updateInProgress = true
        coroutineScope.launch {
            try {
                val release = Updater.getLatestRelease().getOrThrow()
                if (!Updater.isNewerVersion(release.version, currentVersion)) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.up_to_date, currentVersion),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                val asset = Updater.selectApkAsset(release.assets)
                    ?: error(context.getString(R.string.update_no_apk_for_device))
                val apkFile = Updater.downloadUpdate(context, asset).getOrThrow()
                if (!Updater.verifyUpdateSignature(context, apkFile)) {
                    apkFile.delete()
                    error(context.getString(R.string.update_signature_mismatch))
                }
                Updater.installUpdate(context, apkFile).getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(
                    context,
                    e.message ?: context.getString(R.string.update_check_failed),
                    Toast.LENGTH_LONG
                ).show()
            } finally {
                updateInProgress = false
            }
        }
    }

    Column(
        Modifier
            .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Top)))

        PreferenceEntry(
            title = { Text(stringResource(R.string.appearance)) },
            icon = { Icon(painterResource(R.drawable.palette), null) },
            onClick = { navController.navigate("settings/appearance") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.content)) },
            icon = { Icon(painterResource(R.drawable.language), null) },
            onClick = { navController.navigate("settings/content") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.player_and_audio)) },
            icon = { Icon(painterResource(R.drawable.play), null) },
            onClick = { navController.navigate("settings/player") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.storage)) },
            icon = { Icon(painterResource(R.drawable.storage), null) },
            onClick = { navController.navigate("settings/storage") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.privacy)) },
            icon = { Icon(painterResource(R.drawable.security), null) },
            onClick = { navController.navigate("settings/privacy") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.discord_integration)) },
            icon = { Icon(painterResource(R.drawable.discord), null) },
            onClick = { navController.navigate("settings/discord") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.backup_restore)) },
            icon = { Icon(painterResource(R.drawable.restore), null) },
            onClick = { navController.navigate("settings/backup_restore") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.about)) },
            icon = { Icon(painterResource(R.drawable.info), null) },
            onClick = { navController.navigate("settings/about") }
        )
        PreferenceEntry(
            title = { Text(stringResource(R.string.check_for_updates)) },
            description = if (checkingUpdate) {
                stringResource(R.string.checking_for_updates)
            } else {
                "v$currentVersion"
            },
            icon = {
                if (checkingUpdate) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(painterResource(R.drawable.update), null)
                }
            },
            onClick = {
                if (checkingUpdate) return@PreferenceEntry
                checkingUpdate = true
                coroutineScope.launch {
                    Updater.getLatestVersionName()
                        .onSuccess { version ->
                            knownLatestVersion = version
                            if (Updater.isNewerVersion(version, currentVersion)) {
                                updateDialogVersion = version
                            } else {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.up_to_date, currentVersion),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                        .onFailure {
                            Toast.makeText(
                                context,
                                R.string.update_check_failed,
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    checkingUpdate = false
                }
            }
        )
        if (Updater.isNewerVersion(knownLatestVersion, currentVersion)) {
            PreferenceEntry(
                title = {
                    Text(
                        text = stringResource(R.string.new_version_available),
                    )
                },
                description = "v$knownLatestVersion",
                icon = {
                    BadgedBox(
                        badge = { Badge() }
                    ) {
                        Icon(painterResource(R.drawable.update), null)
                    }
                },
                onClick = {
                    updateDialogVersion = knownLatestVersion
                }
            )
        }
    }

    TopAppBar(
        title = { Text(stringResource(R.string.settings)) },
        navigationIcon = {
            IconButton(
                onClick = navController::navigateUp,
                onLongClick = navController::backToMain
            ) {
                Icon(
                    painterResource(R.drawable.arrow_back),
                    contentDescription = null
                )
            }
        },
        scrollBehavior = scrollBehavior
    )

    updateDialogVersion?.let { version ->
        AlertDialog(
            onDismissRequest = { updateDialogVersion = null },
            title = { Text(stringResource(R.string.update_available_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.update_available_message,
                        version,
                        currentVersion
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { startUpdate() }) {
                    Text(stringResource(R.string.action_download_install))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        uriHandler.openUri(Updater.RELEASES_URL)
                        updateDialogVersion = null
                    }
                ) {
                    Text(stringResource(R.string.action_open_update))
                }
            }
        )
    }

    if (updateInProgress) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_available_title)) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.update_downloading))
                }
            },
            confirmButton = {}
        )
    }
}
