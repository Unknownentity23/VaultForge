package com.vaultforge.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.vaultforge.app.data.MediaEntry
import com.vaultforge.app.data.NfoParser
import com.vaultforge.app.data.StealthManager
import com.vaultforge.app.data.VaultPrefs
import com.vaultforge.app.ui.BrowserScreen
import com.vaultforge.app.ui.DecoyCalculatorScreen
import com.vaultforge.app.ui.VaultPlayerScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var prefs: VaultPrefs
    private var suppressNextAutoLock = false
    private var onFolderPicked: ((String) -> Unit)? = null
    private var onPermissionCheckRefresh: (() -> Unit)? = null

    private val folderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { treeUri ->
            resolveTreeUriToPath(treeUri)?.let { resolvedPath ->
                onFolderPicked?.invoke(resolvedPath)
            }
        }
    }

    private val legacyStoragePerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        onPermissionCheckRefresh?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = VaultPrefs(this)
        applySecureFlag(prefs.secureScreenEnabled)

        setContent {
            val scope = rememberCoroutineScope()
            var hasPermission by remember { mutableStateOf(checkStoragePermission()) }
            var isUnlocked by remember { mutableStateOf(!prefs.decoyEnabled) }
            var entries by remember { mutableStateOf<List<MediaEntry>>(emptyList()) }
            var isScanning by remember { mutableStateOf(false) }
            var activeVideo by remember { mutableStateOf<MediaEntry?>(null) }
            var playFromBeginning by remember { mutableStateOf(false) }
            var prefsRevision by remember { mutableIntStateOf(0) }
            var statusMessage by remember { mutableStateOf<String?>(null) }

            fun rescanLibrary() {
                if (!hasPermission) return
                scope.launch {
                    isScanning = true
                    val folders = prefs.vaultFolders
                    val result = withContext(Dispatchers.IO) {
                        if (prefs.autoNoMediaEnabled && folders.isNotEmpty()) {
                            StealthManager.ensureNoMediaRecursive(this@MainActivity, folders)
                        }
                        NfoParser.scanFolders(folders)
                    }
                    entries = result
                    prefsRevision++
                    isScanning = false
                }
            }

            onPermissionCheckRefresh = {
                hasPermission = checkStoragePermission()
                if (hasPermission) rescanLibrary()
            }

            onFolderPicked = { path ->
                prefs.addFolder(path)
                statusMessage = "Added folder: $path"
                rescanLibrary()
            }

            DisposableEffect(Unit) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            val nowGranted = checkStoragePermission()
                            if (nowGranted != hasPermission) {
                                hasPermission = nowGranted
                                if (nowGranted) rescanLibrary()
                            }
                            suppressNextAutoLock = false
                        }
                        Lifecycle.Event.ON_STOP -> {
                            if (prefs.decoyEnabled && !suppressNextAutoLock) {
                                activeVideo = null
                                isUnlocked = false
                            }
                        }
                        else -> Unit
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(hasPermission, isUnlocked) {
                if (hasPermission && isUnlocked && entries.isEmpty() && prefs.vaultFolders.isNotEmpty()) {
                    rescanLibrary()
                }
            }

            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFE50914))) {
                when {
                    !isUnlocked -> {
                        DecoyCalculatorScreen(
                            secretPin = prefs.decoyPin,
                            onUnlock = { isUnlocked = true }
                        )
                    }

                    !hasPermission -> {
                        PermissionGateScreen(
                            onGrant = { requestStoragePermission() }
                        )
                    }

                    activeVideo != null -> {
                        VaultPlayerScreen(
                            entry = activeVideo!!,
                            prefs = prefs,
                            startFromBeginning = playFromBeginning,
                            onSuppressAutoLock = { suppressNextAutoLock = true },
                            onBack = {
                                activeVideo = null
                                playFromBeginning = false
                                prefsRevision++
                            }
                        )
                    }

                    else -> {
                        BrowserScreen(
                            entries = entries,
                            isScanning = isScanning,
                            prefs = prefs,
                            prefsRevision = prefsRevision,
                            statusMessage = statusMessage,
                            onClearStatus = { statusMessage = null },
                            onRefresh = { rescanLibrary() },
                            onPickFolder = {
                                suppressNextAutoLock = true
                                folderPicker.launch(null)
                            },
                            onAddManualFolder = { path ->
                                prefs.addFolder(path)
                                statusMessage = "Added: $path"
                                rescanLibrary()
                            },
                            onRemoveFolder = { path ->
                                prefs.removeFolder(path)
                                rescanLibrary()
                            },
                            onRunNoMediaSweep = {
                                scope.launch {
                                    val count = withContext(Dispatchers.IO) {
                                        StealthManager.ensureNoMediaRecursive(this@MainActivity, prefs.vaultFolders)
                                    }
                                    statusMessage = if (count > 0) {
                                        "Created $count .nomedia files across vault folders"
                                    } else {
                                        "All vault folders already protected with .nomedia"
                                    }
                                }
                            },
                            onToggleSecureScreen = { enabled ->
                                applySecureFlag(enabled)
                            },
                            onLockNow = {
                                activeVideo = null
                                isUnlocked = false
                            },
                            onPrefsMutated = { prefsRevision++ },
                            onPlay = { entry, fromStart ->
                                playFromBeginning = fromStart
                                activeVideo = entry
                            }
                        )
                    }
                }
            }
        }
    }

    private fun applySecureFlag(enabled: Boolean) {
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private fun checkStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestStoragePermission() {
        suppressNextAutoLock = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            legacyStoragePerm.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    private fun resolveTreeUriToPath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val parts = docId.split(":")
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val relPath = parts.getOrNull(1).orEmpty()
        return if (volume.equals("primary", ignoreCase = true)) {
            "/storage/emulated/0/$relPath".trimEnd('/')
        } else {
            "/storage/$volume/$relPath".trimEnd('/')
        }
    }
}

@Composable
private fun PermissionGateScreen(onGrant: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0D))
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Storage Access Required",
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "VaultForge needs All Files Access to read MediaForge .nfo sidecars, local posters, and inject .nomedia files directly into your folders.",
            color = Color(0xFF9EA4B4),
            fontSize = 14.sp
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onGrant,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE50914))
        ) {
            Text("Grant Storage Permission")
        }
    }
}
