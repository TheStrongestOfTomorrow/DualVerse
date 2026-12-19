package com.dualverse.ui.screens

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dualverse.core.accounts.AccountManager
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
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vmManager: VirtualMachineManager,
    private val accountManager: AccountManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        loadInitialData()
        observeVmState()
        observeInstances()
    }

    private fun loadInitialData() {
        viewModelScope.launch {
            val games = loadInstalledGames()
            _uiState.update { it.copy(
                installedGames = games,
                popularGames = getPopularGames(games)
            )}
        }
    }

    private fun observeVmState() {
        viewModelScope.launch {
            vmManager.state.collect { state ->
                val vmState = when (state) {
                    is VirtualMachineManager.State.Running -> VmState.RUNNING
                    is VirtualMachineManager.State.Starting -> VmState.STARTING
                    is VirtualMachineManager.State.Stopped -> VmState.STOPPED
                    is VirtualMachineManager.State.Error -> VmState.ERROR
                    else -> VmState.STOPPED
                }

                val errorMsg = (state as? VirtualMachineManager.State.Error)?.message
                _uiState.update {
                    it.copy(
                        vmState = vmState,
                        error = errorMsg ?: it.error
                    )
                }
            }
        }
    }

    /** Surfaces created instances as session cards — previously this list
     *  was never populated, so clones appeared to vanish. */
    private fun observeInstances() {
        viewModelScope.launch {
            vmManager.instances.collect { map ->
                _uiState.update { state ->
                    state.copy(
                        activeInstances = map.size,
                        activeSessions = map.values.map { inst ->
                            SessionInfo(
                                id = inst.id,
                                appName = labelFor(inst.appPackage),
                                accountName = "Clone of ${labelFor(inst.appPackage)}",
                                status = inst.state.name
                            )
                        }
                    )
                }
            }
        }
    }

    fun startVirtualMachine() {
        viewModelScope.launch {
            _uiState.update { it.copy(vmState = VmState.STARTING) }

            vmManager.startVirtualMachine()
                .onSuccess {
                    Timber.i("VM started successfully")
                    _uiState.update { it.copy(
                        vmState = VmState.RUNNING,
                        error = null,
                        message = "Environment ready"
                    )}
                }
                .onFailure { error ->
                    Timber.e(error, "Failed to start VM")
                    _uiState.update { it.copy(
                        vmState = VmState.ERROR,
                        error = error.message ?: "Failed to start the virtual environment"
                    )}
                }
        }
    }

    fun stopVirtualMachine() {
        viewModelScope.launch {
            vmManager.stopVirtualMachine()
                .onSuccess {
                    Timber.i("VM stopped successfully")
                    _uiState.update { it.copy(vmState = VmState.STOPPED, message = "Environment stopped") }
                }
                .onFailure { error ->
                    Timber.e(error, "Failed to stop VM")
                    _uiState.update { it.copy(error = error.message ?: "Failed to stop the environment") }
                }
        }
    }

    fun showAppPicker() {
        _uiState.update { it.copy(showAppPicker = true) }
    }

    fun hideAppPicker() {
        _uiState.update { it.copy(showAppPicker = false) }
    }

    fun cloneApp(packageName: String) {
        viewModelScope.launch {
            try {
                // Wait for the environment instead of racing it: the old code
                // fired startVirtualMachine() without joining, then cloned
                // into a machine that wasn't up.
                if (vmManager.state.value !is VirtualMachineManager.State.Running) {
                    _uiState.update { it.copy(vmState = VmState.STARTING, message = "Starting environment…") }
                    val start = vmManager.startVirtualMachine()
                    if (start.isFailure) {
                        _uiState.update { it.copy(
                            vmState = VmState.ERROR,
                            error = start.exceptionOrNull()?.message ?: "Failed to start the virtual environment"
                        )}
                        return@launch
                    }
                }

                val instance = vmManager.createInstance(packageName)
                Timber.i("Created instance for: $packageName")
                _uiState.update { it.copy(
                    vmState = VmState.RUNNING,
                    message = "Clone created: ${labelFor(packageName)} (${instance.id})",
                    error = null
                )}
            } catch (e: Exception) {
                Timber.e(e, "Failed to create instance")
                _uiState.update { it.copy(error = e.message ?: "Clone failed") }
            }
        }
    }

    fun launchGame(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            _uiState.update { it.copy(error = "${labelFor(packageName)} is not installed on this device") }
            return
        }
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            _uiState.update { it.copy(message = "Launching ${labelFor(packageName)}…") }
        } catch (e: Exception) {
            Timber.e(e, "Failed to launch $packageName")
            _uiState.update { it.copy(error = "Could not launch ${labelFor(packageName)}") }
        }
    }

    fun cloneGame(packageName: String) = cloneApp(packageName)

    fun startDualInstance() {
        showAppPicker()
    }

    fun switchToSession(sessionId: String) {
        _uiState.update { it.copy(message = "Switched to session $sessionId") }
    }

    fun stopSession(sessionId: String) {
        viewModelScope.launch {
            vmManager.destroyInstance(sessionId)
                .onSuccess {
                    Timber.i("Stopped session: $sessionId")
                    _uiState.update { it.copy(message = "Session stopped") }
                }
                .onFailure { error ->
                    Timber.e(error, "Failed to stop session")
                    _uiState.update { it.copy(error = error.message ?: "Failed to stop session") }
                }
        }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private fun labelFor(packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName.substringAfterLast('.')
    }

    /** Real installed games (via AccountManager) merged with the curated
     *  showcase list so the UI always has rows to interact with. */
    private fun loadInstalledGames(): List<AppInfo> {
        val seeds = listOf(
            AppInfo("com.roblox.client", "Roblox"),
            AppInfo("com.pubg.krmobile", "PUBG Mobile"),
            AppInfo("com.dts.freefireth", "Free Fire"),
            AppInfo("com.mobile.legends", "Mobile Legends"),
            AppInfo("com.miHoYo.GenshinImpact", "Genshin Impact"),
            AppInfo("com.activision.callofduty.shooter", "COD Mobile")
        )
        val merged = LinkedHashMap<String, AppInfo>()
        try {
            accountManager.getInstalledGames().forEach { game ->
                merged[game.packageName] = AppInfo(game.packageName, game.name)
            }
        } catch (e: Exception) {
            Timber.w(e, "Could not query installed games")
        }
        seeds.forEach { app ->
            if (!merged.containsKey(app.packageName)) merged[app.packageName] = app
        }
        return merged.values.toList()
    }

    private fun getPopularGames(allGames: List<AppInfo>): List<GameInfo> {
        return allGames.map { app ->
            GameInfo(
                packageName = app.packageName,
                name = app.name,
                status = if (_uiState.value.vmState == VmState.RUNNING) "Ready" else "VM Offline"
            )
        }
    }
}
