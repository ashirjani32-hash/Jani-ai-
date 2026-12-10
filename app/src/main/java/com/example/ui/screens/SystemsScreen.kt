package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.auth.signOut
import com.example.features.CommandRouter
import com.example.features.CommandSuggestion
import com.example.features.JaniCommandType
import com.example.memory.JaniLanguage
import com.example.memory.UiState
import com.example.memory.UserProfileSettings
import com.example.security.JaniVoicePreset
import com.example.ui.components.HoloGlassCard
import com.example.ui.components.LanguageSelectorRow
import com.example.ui.theme.HoloAmber
import com.example.ui.theme.HoloBorder
import com.example.ui.theme.HoloBorderGlow
import com.example.ui.theme.HoloCyan
import com.example.ui.theme.HoloMint
import com.example.ui.theme.HoloRose
import com.example.ui.theme.HoloVoid
import com.example.viewmodel.ApiKeyTestState
import com.example.viewmodel.JaniViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemsScreen(
    viewModel: JaniViewModel,
    onSignedOut: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val profileState by viewModel.profileState.collectAsStateWithLifecycle()
    val profile = (profileState as? UiState.Success)?.data ?: UserProfileSettings()
    val selectedLang = JaniLanguage.fromCode(profile.preferredLanguage)

    val selectedVoicePreset by viewModel.selectedVoicePreset.collectAsStateWithLifecycle()
    val customTtsVoiceName by viewModel.customTtsVoiceName.collectAsStateWithLifecycle()
    val availableHindiVoices by viewModel.voiceManager.availableHindiVoices.collectAsStateWithLifecycle()
    val alwaysOnEnabled by viewModel.alwaysOnEnabled.collectAsStateWithLifecycle()
    val savedApiKey by viewModel.freeGeminiApiKey.collectAsStateWithLifecycle()
    val apiKeyTestState by viewModel.apiKeyTestState.collectAsStateWithLifecycle()

    var apiKeyDraft by rememberSaveable { mutableStateOf(savedApiKey) }
    var showApiKey by remember { mutableStateOf(false) }
    var commandResultMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(savedApiKey) {
        if (savedApiKey != apiKeyDraft && apiKeyDraft.isBlank()) {
            apiKeyDraft = savedApiKey
        }
    }

    val alwaysOnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micGranted) {
            viewModel.enableAlwaysOnMode(context)
        } else {
            commandResultMsg = "Microphone permission is required for Screen-Off Always-On listening."
        }
    }

    val user = Firebase.auth.currentUser

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        HoloGlassCard(
            borderColor = HoloBorderGlow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(
                    text = stringResource(R.string.systems_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = HoloCyan
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Hindi AI Voices, Screen-Off Listening, Free API Key & Commands",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Always-On Screen-Off Listening Card
        HoloGlassCard(
            borderColor = if (alwaysOnEnabled) HoloMint else HoloBorder,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Hearing,
                            contentDescription = null,
                            tint = if (alwaysOnEnabled) HoloMint else HoloCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "ALWAYS-ON SCREEN-OFF MODE",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (alwaysOnEnabled) HoloMint else HoloCyan
                            )
                            Text(
                                text = if (alwaysOnEnabled) "Active • Listening even when screen is off" else "Off • Listen only when mic is active",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Switch(
                        checked = alwaysOnEnabled,
                        onCheckedChange = { enable ->
                            if (enable) {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                val needsNotif = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                                if (hasMic && !needsNotif) {
                                    viewModel.enableAlwaysOnMode(context)
                                } else {
                                    val perms = buildList {
                                        if (!hasMic) add(Manifest.permission.RECORD_AUDIO)
                                        if (needsNotif) add(Manifest.permission.POST_NOTIFICATIONS)
                                    }.toTypedArray()
                                    alwaysOnPermissionLauncher.launch(perms)
                                }
                            } else {
                                viewModel.disableAlwaysOnMode(context)
                            }
                        },
                        modifier = Modifier.testTag("systems_always_on_switch")
                    )
                }

                Text(
                    text = "Keeps Jani listening silently in the background even when your phone screen locks. Shows a silent notification with a Stop button.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            )
                        } catch (_: Exception) {
                            commandResultMsg = "Open phone Settings -> Battery -> Jani AI -> Unrestricted."
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                ) {
                    Icon(
                        imageVector = Icons.Filled.BatteryChargingFull,
                        contentDescription = null,
                        tint = HoloCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Allow Background Battery Access (Recommended)")
                }
            }
        }

        // Hindi AI Voice Models Card
        HoloGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.RecordVoiceOver,
                        contentDescription = null,
                        tint = HoloCyan,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "HINDI & URDU AI VOICE MODELS",
                        style = MaterialTheme.typography.labelMedium,
                        color = HoloCyan
                    )
                }
                Text(
                    text = "Tap any AI voice model below to select and preview how Jani speaks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                JaniVoicePreset.entries.forEach { preset ->
                    val isSelected = selectedVoicePreset == preset && customTtsVoiceName == null
                    Surface(
                        onClick = { viewModel.previewVoicePreset(preset) },
                        shape = MaterialTheme.shapes.medium,
                        color = if (isSelected) HoloCyan.copy(alpha = 0.14f) else HoloVoid.copy(alpha = 0.45f),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) HoloCyan else HoloBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_preset_${preset.id.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSelected) HoloCyan else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = preset.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { viewModel.previewVoicePreset(preset) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Test ${preset.displayName}",
                                    tint = if (isSelected) HoloMint else HoloCyan
                                )
                            }
                        }
                    }
                }

                if (availableHindiVoices.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "DEVICE HINDI / URDU TTS VOICES",
                        style = MaterialTheme.typography.labelSmall,
                        color = HoloMint
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableHindiVoices.take(6).forEach { voice ->
                            val isSelected = customTtsVoiceName == voice.name
                            OutlinedButton(
                                onClick = { viewModel.previewDeviceVoice(voice.name, voice.label) },
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) HoloMint else HoloBorder
                                ),
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = null,
                                    tint = if (isSelected) HoloMint else HoloCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = voice.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) HoloMint else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Free Gemini API Key Card
        HoloGlassCard(
            borderColor = if (savedApiKey.isNotBlank()) HoloMint else HoloBorder,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Key,
                            contentDescription = null,
                            tint = if (savedApiKey.isNotBlank()) HoloMint else HoloCyan,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "FREE GEMINI API KEY",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (savedApiKey.isNotBlank()) HoloMint else HoloCyan
                        )
                    }
                    TextButton(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                                )
                            } catch (_: Exception) {
                            }
                        }
                    ) {
                        Text("Get Free Key", style = MaterialTheme.typography.labelSmall, color = HoloCyan)
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = HoloCyan,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Text(
                    text = if (savedApiKey.isNotBlank()) {
                        "Active Engine: Free Gemini API Key (Google AI Studio)"
                    } else {
                        "Active Engine: Default Keyless Cloud AI (or paste a free Gemini key below)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (savedApiKey.isNotBlank()) HoloMint else MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = {
                        apiKeyDraft = it
                        viewModel.resetApiKeyTestState()
                    },
                    label = { Text("Gemini API Key (AIza...)") },
                    placeholder = { Text("Paste free key from aistudio.google.com/apikey") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                                tint = HoloCyan
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = HoloCyan,
                        unfocusedBorderColor = HoloBorder,
                        focusedContainerColor = HoloVoid.copy(alpha = 0.45f),
                        unfocusedContainerColor = HoloVoid.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("free_api_key_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.saveAndVerifyFreeGeminiApiKey(apiKeyDraft) },
                        enabled = apiKeyDraft.isNotBlank() && apiKeyTestState !is ApiKeyTestState.Testing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HoloCyan,
                            contentColor = HoloVoid
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("save_api_key_button")
                    ) {
                        if (apiKeyTestState is ApiKeyTestState.Testing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = HoloVoid
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Verifying…")
                        } else {
                            Text("Save & Test Key")
                        }
                    }

                    if (savedApiKey.isNotBlank() || apiKeyDraft.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                apiKeyDraft = ""
                                viewModel.clearFreeGeminiApiKey()
                            },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("clear_api_key_button")
                        ) {
                            Text("Use Default")
                        }
                    }
                }

                when (val state = apiKeyTestState) {
                    is ApiKeyTestState.Success -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloMint
                        )
                    }
                    is ApiKeyTestState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = HoloRose
                        )
                    }
                    else -> Unit
                }
            }
        }

        // Voice & Language Calibration
        HoloGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "LANGUAGE & SPEECH CALIBRATION",
                    style = MaterialTheme.typography.labelMedium,
                    color = HoloCyan
                )
                LanguageSelectorRow(
                    selectedLanguage = selectedLang,
                    onSelectLanguage = { viewModel.updateLanguage(it) }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Speak Replies", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Speak Jani's responses aloud via Android TTS",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = profile.autoSpeak,
                        onCheckedChange = { viewModel.toggleAutoSpeak() }
                    )
                }

                Column {
                    Text(
                        text = "Speech Rate: ${String.format("%.2fx", profile.speechRate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = profile.speechRate.toFloat().coerceIn(0.5f, 2.0f),
                        onValueChange = { viewModel.updateSpeechRate(it.toDouble()) },
                        valueRange = 0.5f..2.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = HoloCyan,
                            activeTrackColor = HoloCyan
                        )
                    )
                }
            }
        }

        // Command Console
        HoloGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "VERIFIED ANDROID COMMANDS",
                    style = MaterialTheme.typography.labelMedium,
                    color = HoloMint
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CommandButton(
                        icon = Icons.Filled.Search,
                        label = "Web Search",
                        onClick = {
                            val res = CommandRouter.execute(
                                context,
                                CommandSuggestion(JaniCommandType.WEB_SEARCH, "Jani AI news")
                            )
                            commandResultMsg = res.message
                        }
                    )
                    CommandButton(
                        icon = Icons.Filled.Alarm,
                        label = "5m Timer",
                        onClick = {
                            val res = CommandRouter.execute(
                                context,
                                CommandSuggestion(JaniCommandType.SET_TIMER, "300")
                            )
                            commandResultMsg = res.message
                        }
                    )
                    CommandButton(
                        icon = Icons.Filled.Phone,
                        label = "Dialer",
                        onClick = {
                            val res = CommandRouter.execute(
                                context,
                                CommandSuggestion(JaniCommandType.DIAL_NUMBER, "")
                            )
                            commandResultMsg = res.message
                        }
                    )
                    CommandButton(
                        icon = Icons.Filled.Email,
                        label = "Email",
                        onClick = {
                            val res = CommandRouter.execute(
                                context,
                                CommandSuggestion(JaniCommandType.COMPOSE_EMAIL, "Note from Jani AI")
                            )
                            commandResultMsg = res.message
                        }
                    )
                    CommandButton(
                        icon = Icons.Filled.Settings,
                        label = "Settings",
                        onClick = {
                            val res = CommandRouter.execute(
                                context,
                                CommandSuggestion(JaniCommandType.OPEN_SETTINGS, "")
                            )
                            commandResultMsg = res.message
                        }
                    )
                }

                if (!commandResultMsg.isNullOrBlank()) {
                    Text(
                        text = commandResultMsg!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = HoloCyan
                    )
                }
            }
        }

        // Honest Capability Boundaries (Anti-Hallucination Transparency)
        HoloGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "TRANSPARENT CAPABILITY CONTRACT",
                    style = MaterialTheme.typography.labelMedium,
                    color = HoloAmber
                )
                CapabilityRow(
                    supported = true,
                    text = "Multilingual AI chat (English, Urdu, Hindi) via Cloud AI or your own free Gemini API Key"
                )
                CapabilityRow(
                    supported = true,
                    text = "Permanent per-user Firestore memory across restarts"
                )
                CapabilityRow(
                    supported = true,
                    text = "Always-On Screen-Off listening with selectable Hindi voices & Vision Lab"
                )
                CapabilityRow(
                    supported = false,
                    text = "No silent background phone calls, OS shell access, or live autonomous web scraping (launches Android Intents with your confirmation instead)"
                )
            }
        }

        // Account & Security Card
        HoloGlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = HoloMint,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "SECURE CLOUD IDENTITY",
                        style = MaterialTheme.typography.labelMedium,
                        color = HoloMint
                    )
                }

                Text(
                    text = user?.email ?: user?.displayName ?: "Authenticated Google User",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Firebase App Check & Zero-Trust Firestore Isolation Active",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = {
                        viewModel.disableAlwaysOnMode(context)
                        signOut(
                            credentialManager = credentialManager,
                            scope = scope,
                            onSignOutComplete = onSignedOut
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HoloRose.copy(alpha = 0.2f),
                        contentColor = HoloRose
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.systems_sign_out))
                }
            }
        }
    }
}

@Composable
private fun CommandButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.minimumInteractiveComponentSize()
    ) {
        Icon(icon, contentDescription = null, tint = HoloCyan, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CapabilityRow(supported: Boolean, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = if (supported) Icons.Filled.CheckCircle else Icons.Filled.Info,
            contentDescription = null,
            tint = if (supported) HoloMint else HoloAmber,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
