package com.dualverse.ui.screens

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dualverse.core.virtualization.VirtualMachineManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class AccountsViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountsUiState())
    val uiState: StateFlow<AccountsUiState> = _uiState.asStateFlow()

    init {
        loadAccounts()
    }

    private fun loadAccounts() {
        _uiState.update { it.copy(
            accounts = listOf(
                AccountInfo("1", "Main Account", "Roblox", true),
                AccountInfo("2", "Alt Account", "Roblox", false),
                AccountInfo("3", "PUBG Primary", "PUBG Mobile", false)
            )
        )}
    }

    fun showAddAccountDialog() {
        _uiState.update { it.copy(showAddDialog = true) }
    }

    fun dismissAddAccountDialog() {
        _uiState.update { it.copy(showAddDialog = false) }
    }

    fun addAccount(name: String, appName: String) {
        val trimmedName = name.trim()
        val trimmedApp = appName.trim()
        if (trimmedName.isEmpty() || trimmedApp.isEmpty()) {
            _uiState.update { it.copy(message = "Fill in both account name and app") }
            return
        }
        _uiState.update { state ->
            state.copy(
                accounts = state.accounts + AccountInfo(
                    id = System.currentTimeMillis().toString(),
                    name = trimmedName,
                    appName = trimmedApp,
                    isActive = false
                ),
                showAddDialog = false,
                message = "Account \"$trimmedName\" added"
            )
        }
    }

    fun switchAccount(id: String) {
        _uiState.update { state ->
            val target = state.accounts.find { it.id == id } ?: return@update state
            state.copy(
                accounts = state.accounts.map { it.copy(isActive = it.id == id) },
                message = "Switched to ${target.name}"
            )
        }
    }

    fun deleteAccount(id: String) {
        _uiState.update { state ->
            val target = state.accounts.find { it.id == id }
            state.copy(
                accounts = state.accounts.filterNot { it.id == id },
                message = target?.let { "Deleted ${it.name}" } ?: "Account removed"
            )
        }
    }

    fun launchAccount(id: String) {
        val account = _uiState.value.accounts.find { it.id == id } ?: return
        val packageName = packageForAppName(account.appName)
        if (packageName == null) {
            _uiState.update { it.copy(message = "No app linked to \"${account.appName}\"") }
            return
        }
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            _uiState.update { it.copy(error = "${account.appName} is not installed on this device") }
            return
        }
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            _uiState.update { it.copy(message = "Launching ${account.appName}…") }
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch %s", packageName)
            _uiState.update { it.copy(error = "Could not launch ${account.appName}") }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun packageForAppName(appName: String): String? = when (appName) {
        "Roblox" -> "com.roblox.client"
        "PUBG Mobile" -> "com.pubg.krmobile"
        "Free Fire" -> "com.dts.freefireth"
        "Mobile Legends" -> "com.mobile.legends"
        "Genshin Impact" -> "com.miHoYo.GenshinImpact"
        "COD Mobile" -> "com.activision.callofduty.shooter"
        else -> null
    }
}

@HiltViewModel
class GamesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vmManager: VirtualMachineManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(GamesUiState())
    val uiState: StateFlow<GamesUiState> = _uiState.asStateFlow()

    init {
        loadGames()
    }

    private fun loadGames() {
        val seeds = listOf(
            GameItem("com.roblox.client", "Roblox"),
            GameItem("com.pubg.krmobile", "PUBG Mobile"),
            GameItem("com.dts.freefireth", "Free Fire"),
            GameItem("com.mobile.legends", "Mobile Legends"),
            GameItem("com.miHoYo.GenshinImpact", "Genshin Impact")
        )
        _uiState.update { state ->
            state.copy(games = seeds.map { game ->
                game.copy(isInstalled = isInstalled(game.packageName))
            })
        }
    }

    fun launchGame(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            _uiState.update { it.copy(message = "${nameFor(packageName)} is not installed on this device") }
            return
        }
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            _uiState.update { it.copy(message = "Launching ${nameFor(packageName)}…") }
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch %s", packageName)
            _uiState.update { it.copy(message = "Could not launch ${nameFor(packageName)}") }
        }
    }

    fun cloneGame(packageName: String) {
        viewModelScope.launch {
            try {
                if (vmManager.state.value !is VirtualMachineManager.State.Running) {
                    _uiState.update { it.copy(message = "Starting environment…") }
                    val start = vmManager.startVirtualMachine()
                    if (start.isFailure) {
                        _uiState.update { it.copy(message = start.exceptionOrNull()?.message ?: "Failed to start the environment") }
                        return@launch
                    }
                }
                val instance = vmManager.createInstance(packageName)
                _uiState.update { state ->
                    state.copy(
                        games = state.games.map { game ->
                            if (game.packageName == packageName) {
                                game.copy(isCloned = true, accountCount = game.accountCount + 1)
                            } else game
                        },
                        message = "Cloned ${nameFor(packageName)} (${instance.id})"
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Clone failed for %s", packageName)
                _uiState.update { it.copy(message = e.message ?: "Clone failed") }
            }
        }
    }

    fun removeClone(packageName: String) {
        viewModelScope.launch {
            try {
                val toRemove = vmManager.instances.value
                    .filterValues { it.appPackage == packageName }
                    .keys
                toRemove.forEach { id -> vmManager.destroyInstance(id) }
                _uiState.update { state ->
                    state.copy(
                        games = state.games.map { game ->
                            if (game.packageName == packageName) {
                                game.copy(
                                    isCloned = false,
                                    accountCount = (game.accountCount - 1).coerceAtLeast(0)
                                )
                            } else game
                        },
                        message = "Removed clone of ${nameFor(packageName)}"
                    )
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to remove clone for %s", packageName)
                _uiState.update { it.copy(message = e.message ?: "Failed to remove clone") }
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun isInstalled(packageName: String): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(packageName) != null
    } catch (e: Exception) {
        false
    }

    private fun nameFor(packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName.substringAfterLast('.')
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vmManager: VirtualMachineManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        val version = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.2.0"
        } catch (e: Exception) {
            "1.2.0"
        }
        _uiState.update { it.copy(version = version, cacheSize = formatSize(cacheSizeBytes())) }
    }

    fun showMemoryDialog() {
        _uiState.update { it.copy(showMemoryDialog = true) }
    }

    fun showCpuDialog() {
        _uiState.update { it.copy(showCpuDialog = true) }
    }

    fun dismissDialogs() {
        _uiState.update {
            it.copy(showMemoryDialog = false, showCpuDialog = false, showLicenseDialog = false, showClearDataDialog = false)
        }
    }

    fun setMemoryAllocation(memoryMB: Int) {
        _uiState.update { it.copy(memoryAllocation = memoryMB, showMemoryDialog = false, message = "Memory set to ${memoryMB}MB") }
    }

    fun setCpuCores(cores: Int) {
        _uiState.update { it.copy(cpuCores = cores, showCpuDialog = false, message = "CPU set to $cores cores") }
    }

    fun setGpuAcceleration(enabled: Boolean) {
        _uiState.update { it.copy(gpuAcceleration = enabled) }
    }

    fun setBiometricLock(enabled: Boolean) {
        _uiState.update { it.copy(biometricLock = enabled) }
    }

    fun setAntiDetection(enabled: Boolean) {
        _uiState.update { it.copy(antiDetection = enabled) }
    }

    fun setMacRandomization(enabled: Boolean) {
        _uiState.update { it.copy(macRandomization = enabled) }
    }

    fun clearCache() {
        val freed = cacheSizeBytes()
        try {
            context.cacheDir.deleteRecursively()
            context.cacheDir.mkdirs()
        } catch (e: Exception) {
            Timber.e(e, "Failed to clear cache")
            _uiState.update { it.copy(message = "Could not clear cache") }
            return
        }
        _uiState.update { it.copy(cacheSize = "0 MB", message = "Cache cleared (${formatSize(freed)})") }
    }

    fun showClearDataDialog() {
        _uiState.update { it.copy(showClearDataDialog = true) }
    }

    fun confirmClearData() {
        viewModelScope.launch {
            val freed = cacheSizeBytes()
            try {
                context.cacheDir.deleteRecursively()
                context.cacheDir.mkdirs()
            } catch (e: Exception) {
                Timber.e(e, "Failed to clear cache")
            }
            val instances = vmManager.instances.value.keys.toList()
            instances.forEach { id -> vmManager.destroyInstance(id) }
            _uiState.update {
                it.copy(
                    showClearDataDialog = false,
                    cacheSize = "0 MB",
                    message = "Cleared cache (${formatSize(freed)}) and stopped ${instances.size} clone session(s)"
                )
            }
        }
    }

    fun showLicense() {
        _uiState.update { it.copy(showLicenseDialog = true) }
    }

    fun openGitHub() {
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(GITHUB_URL))
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            _uiState.update { it.copy(message = "Opening GitHub…") }
        } catch (e: Exception) {
            Timber.e(e, "No browser available")
            _uiState.update { it.copy(message = "No browser found to open GitHub") }
        }
    }

    fun showVersion() {
        _uiState.update { it.copy(message = "DualVerse ${_uiState.value.version}") }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun cacheSizeBytes(): Long {
        return try {
            context.cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (e: Exception) {
            0L
        }
    }

    private fun formatSize(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) String.format("%.1f GB", mb / 1024) else String.format("%.0f MB", mb)
    }

    companion object {
        const val GITHUB_URL = "https://github.com/TheStrongestOfTomorrow/DualVerse"
    }
}
