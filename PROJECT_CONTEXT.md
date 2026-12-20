# RebyB Vokey — Project & App Context Summary

> **Quick Reference for Developers & AI Agents**
> This document captures the complete architecture, runtime lifecycle, modules, dependencies, Termux build pipeline, and verified state of **RebyB Vokey** (`com.rebyb.vokey`).

---

## 1. Project Identity & Repository
- **App Name**: `RebyB Vokey`
- **Package / Application ID**: `com.rebyb.vokey`
- **Version**: `1.0.0` (`versionCode = 1`)
- **SDK Targets**: `minSdk = 26` (Android 8.0), `compileSdk = 36`, `targetSdk = 36`
- **GitHub Repository**: `https://github.com/Bhuwneshwar/RebyB-max-ai-BT` (branch `main`, public)
- **Deliverable APK**: `RebyB-Vokey.apk` (root copy of verified `app/build/outputs/apk/debug/app-debug.apk`, `21 MB`, `arm64-v8a`)

---

## 2. Tech Stack & Verified Versions
Configured in `gradle/libs.versions.toml` and `app/build.gradle.kts`:
- **Gradle Wrapper**: `9.9.0-bin` (`gradle/wrapper/gradle-wrapper.properties`)
- **Android Gradle Plugin (AGP)**: `9.5.1` (uses AGP 9 built-in Kotlin compilation; do not apply `org.jetbrains.kotlin.android` in `:app`)
- **Kotlin**: `2.4.21` (`org.jetbrains.kotlin.plugin.compose`)
- **Java Toolchain**: OpenJDK 21 in Ubuntu proot; `compileOptions` `VERSION_17`
- **UI**: Jetpack Compose Material 3 (`androidx.compose:compose-bom:2025.02.00`, `androidx.activity:activity-compose:1.10.1`, `material-icons-core`)
- **Core / Lifecycle**: `androidx.core:core-ktx:1.15.0`, `androidx.lifecycle:lifecycle-runtime-ktx:2.8.7`
- **Offline Wake-Word Engine**: `com.alphacephei:vosk-android:0.3.75@aar` + `net.java.dev.jna:jna:5.18.1@aar`
- **AI HTTP & JSON**: Built-in `java.net.HttpURLConnection` (SSE streaming + JSON fallback) & `org.json`
- **Testing**: `junit:junit:4.13.2`

---

## 3. End-to-End Runtime Architecture

### High-Level Pipeline
1. **App Launch (`RebyBVokeyApp` + `MainActivity`)**:
   - `RebyBVokeyApp` initializes application-scoped singletons:
     - `SettingsManager` (`SharedPreferences` `"rebyb_vokey_settings"`)
     - `ConversationManager` (`SharedPreferences` `"rebyb_vokey_history"`)
     - `WakeWordModelManager` (`filesDir/models/wakeword`)
     - `AudioManagerController`
     - `BluetoothAudioManager` (starts device topology monitoring immediately)
   - `MainActivity` binds to `VoiceAssistantService` via `LocalBinder` (`BIND_AUTO_CREATE`) to display live `VoiceServiceState` without starting the microphone until user action.
2. **Start Listening (Foreground Service)**:
   - User taps **Start Listening** while `MainActivity` is visible (required by Android 14+ microphone foreground service restrictions).
   - `MainActivity` checks/requests `RECORD_AUDIO` (and optional `BLUETOOTH_CONNECT` on API 31+ / `POST_NOTIFICATIONS` on API 33+), then calls `ContextCompat.startForegroundService(..., VoiceAssistantService.startIntent(context))`.
   - `VoiceAssistantService` promotes itself via `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_MICROPHONE)`, acquires a bounded `PowerManager.PARTIAL_WAKE_LOCK` (30-min safety timeout), activates Bluetooth communication audio routing if preferred & available, and enters standby or direct command capture.
3. **Wake-Word Standby (`WakeWordDetector`)**:
   - Captures 16 kHz mono 16-bit PCM via `AudioRecord` (using `preferredBluetoothMicDevice` when a Bluetooth mic is connected).
   - Feeds frames to `org.vosk.Recognizer(model, 16000f, grammarJson)` restricted to the configured wake word (`["max", "hey max", "ok max", "hello max", "[unk]"]`) with sensitivity-mapped RMS energy gate and partial/final matching.
   - Completely local/offline; zero continuous audio is sent to any server.
   - On detection: `AudioRecord` stops and releases cleanly *before* notifying Main thread, preventing mic conflicts with `SpeechRecognizer`.
4. **Activation & Speech Capture (`ActivationSoundPlayer` → `TextToSpeechManager` → `SpeechRecognizerManager`)**:
   - Plays a short `ToneGenerator` chime.
   - Speaks `"Haan boss, main sun rahi hoon, boliye!"` using preferred female Hindi (`hi-IN`) TTS voice and Bluetooth/phone audio routing.
   - On TTS completion, `SpeechRecognizerManager` starts listening (`hi-IN` / `en-IN` / Hinglish hints, optional Android 12+ on-device recognizer).
5. **AI Processing & Streamed Voice Reply (`AIClient` + `AIProvider`)**:
   - `VoiceCommandClassifier` first checks local voice-control intents:
     - `"Stop listening"` / `"listening band karo"` → stops service (`SLEEPING`).
     - `"Vokey sleep"` / `"Goodbye"` → exits active chat to wake-word standby (or stops if no model).
   - Otherwise, `VoiceAssistantService` sets `AssistantStatus.THINKING` and calls `AIClient.generateReply(...)` with the RebyB Vokey Hindi/Hinglish Boss system prompt + last 14 turns from `ConversationManager`.
   - `OpenAICompatibleProvider` streams SSE tokens (`"stream": true`); `VoiceAssistantService` splits complete sentences and queues them onto `TextToSpeechManager` (`QUEUE_FLUSH` then `QUEUE_ADD`), finishing with `enqueueCompletionMarker` (`playSilentUtterance`) so `onReplyFinished` runs only after all speech finishes.
6. **Conversation Mode Loop**:
   - **Continuous Mode**: After TTS finishes speaking the reply, `VoiceAssistantService` waits `280ms` and restarts `SpeechRecognizerManager` without requiring `"Max"` again (returns to wake-word standby after 2 consecutive silence timeouts or `"Vokey sleep"` / `"Goodbye"`).
   - **Single Command Mode**: Returns immediately to wake-word standby after one question + reply.

---

## 4. Module Inventory (`app/src/main/java/com/rebyb/vokey/`)

| File | Responsibility |
| --- | --- |
| `RebyBVokeyApp.kt` | Application singleton container for managers and Bluetooth monitoring. |
| `MainActivity.kt` | Compose UI host, permission launchers, service binding, AI connection test trigger. |
| `service/VoiceAssistantService.kt` | Foreground `microphone|location|camera` (conditional on granted permissions) service, non-dismissible active notification (`FLAG_NO_CLEAR` + `ACTION_RESTORE_NOTIFICATION`), `PARTIAL_WAKE_LOCK`, full voice/AI/TTS/standby state machine, BT auto-start/stop flags, and Bluetooth incoming-call voice announcement/decision loop. |
| `service/VokeyCallScreeningService.kt` | `CallScreeningService` (`ROLE_CALL_SCREENING`): checks if a Bluetooth headset is connected, silences ringtone (`setSilenceCall`), resolves caller name, and triggers `VoiceAssistantService` announcement. |
| `service/VokeyEmailNotificationListenerService.kt` | `NotificationListenerService`: captures incoming email notifications (Gmail, Outlook, Yahoo, K-9, etc.) locally for `get_latest_email`. |
| `wakeword/WakeWordModelManager.kt` | Downloads (`vosk-model-small-en-in-0.4.zip`, ~36 MB) or imports ZIP into `filesDir/models/wakeword` with Zip-Slip protection & validation (`am/final.mdl`, `conf/mfcc.conf`). |
| `wakeword/WakeWordDetector.kt` | `AudioRecord` + Enhanced Vosk spotter: `setWords(true)` confidence gating, confusable negative decoys, multi-frame stability guard, 2s rolling PCM ring buffer, room noise floor & Boss voice verification. |
| `wakeword/VoiceEnrollmentManager.kt` | `"Hey Google"` style 3-sample wake-word enrollment, ambient noise floor calibration, 16-band acoustic voiceprint (`VoiceprintMath`), and persistent PCM storage. |
| `wakeword/SherpaWakeModelManager.kt` | On-demand `.tar.bz2` & `.onnx` downloader for Sherpa Neural KWS (~15 MB) and Boss Neural Voice-Match (`nemo_en_speakerverification_speakernet.onnx`, ~22 MB). |
| `wakeword/SherpaKwsDetector.kt` | `KeywordSpotter` zipformer KWS engine with pure-Kotlin `KwsBpeTokenizer` (`tokens.txt` BPE subword encoding) + Boss voice verification gate. |
| `wakeword/SherpaSpeakerVerifier.kt` | Neural Speaker Verification (`SpeakerEmbeddingExtractor` + `SpeakerEmbeddingManager`) verifying enrolled Boss voiceprint on wake events. |
| `speech/SpeechRecognizerManager.kt` | Main-Looper `SpeechRecognizer` wrapper (standard + Android 12+ `createOnDeviceSpeechRecognizer`), live partial transcripts, RMS level, Hinglish error mapping. |
| `speech/TextToSpeechManager.kt` | `TextToSpeech` wrapper with female `hi-IN` scoring, `MarkdownSpeechFormatter` plain-text conversion, rate/pitch control, `AudioManagerController` focus, `enqueueCompletionMarker`, immediate `stop()` interruption. |
| `speech/MarkdownSpeechFormatter.kt` | Pure Kotlin converter stripping Markdown formatting (headings, bold/italic, code blocks, links, tables, bullets) into clean plain text before TTS playback. |
| `speech/ActivationSoundPlayer.kt` | Non-blocking `ToneGenerator` chime on wake-word detection. |
| `audio/BluetoothAudioManager.kt` | Separately inspects `GET_DEVICES_INPUTS` and `GET_DEVICES_OUTPUTS`; routes HFP/SCO & LE Audio via `setCommunicationDevice` (API 31+) or SCO fallback; exposes bonded devices; emits connect/disconnect callbacks. |
| `audio/BluetoothAutoStartReceiver.kt` | Manifest receiver & `BluetoothAutoStartCoordinator` + `BluetoothDeviceMatcher`: auto-starts listening when a target Bluetooth headphone connects (with Android 14/15 tap-to-start notification fallback) and auto-stops when it disconnects (toggle-gated). |
| `audio/AudioManagerController.kt` | Selects `USAGE_VOICE_COMMUNICATION` vs `USAGE_ASSISTANT` `AudioAttributes` and manages `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`. |
| `ai/AIProvider.kt` | `OpenAICompatibleProvider` (SSE + tool_calls streaming) and `GeminiNativeProvider` (`:generateContent` + functionDeclarations/functionCall), with 15s/35s timeouts and HTTP status mapping. |
| `ai/AIClient.kt` | Provider router, custom system prompt + long-term memory injection, tool-calling execution loop (with HTTP 400 fallback), configurable temperature/context turns, 2-retry transient backoff, and `testConnection()`. |
| `ai/MemoryManager.kt` | Persistent long-term user facts (`SharedPreferences` `"rebyb_vokey_memory"`, max 50 items) injected into AI system prompt and manageable via UI or AI tools. |
| `ai/AIToolRegistry.kt` | `AndroidAIToolExecutor` + `inspectBuiltInTools`: full suite of 30+ built-in on-device tools (Device/Flashlight/Wait/BT, Math/Weather/Web/Scrape/HTTP, Notes & Todo CRUD, Location/Wi-Fi, SMS/CallLog, Audio Recording, Shell, Email, Camera, Contacts/Calling) + MCP-style Tool Groups. |
| `ai/MathEvaluator.kt` | Pure Kotlin arithmetic & scientific math evaluator (`+ - * / % ^ () sqrt sin cos tan log ln`, `% of`). |
| `ai/NotesAndTodoManager.kt` | Shared `NotesTodoEngine` + `SharedPreferences` persistence (`rebyb_vokey_notes_todos`) backing both AI CRUD tools and `NotesTodosScreen` UI. |
| `ai/WebAndUtilityTools.kt` | Keyless Open-Meteo weather, DuckDuckGo web search, HTML scraper, HTTP client, `CameraManager` torch flashlight, and bounded wait timer. |
| `ai/Phase2PhoneAndSystemTools.kt` | On-device Wi-Fi info, GPS/Network location, `READ_SMS`/`SEND_SMS`, `READ_CALL_LOG`, `MediaRecorder` `.m4a` recording, and guarded `sh -c` shell executor. |
| `ai/EmailReaderManager.kt` | Combined `get_latest_email` executor supporting TLS `SSLSocket` IMAP (`BODY.PEEK`) and `EmailNotificationStore` notification cache fallback. |
| `ai/CameraCaptureTools.kt` | `Camera2` JPEG capture (`take_photo` rear, `take_selfie` front) saving to `Pictures/RebyB-Vokey` with Android 15 lock-policy error handling. |
| `ai/ToolGroupManager.kt` | User-defined MCP-style `IntentToolGroup` → `IntentToolItem` → `IntentToolParam` CRUD, JSON persistence, identifier sanitization, pure-Kotlin JSON schema importer (OpenAI/Gemini/Anthropic/Vokey), and required-param validation. |
| `ui/ToolGroupsScreen.kt` | Dark Compose UI for creating, editing, saving, toggling, importing JSON schemas, editing parameters, and test-broadcasting Intent Tool Groups. |
| `ai/ContactsHelper.kt` | Filtered `ContactsContract` lookup (SQL `LIKE` + Devanagari transliteration/phonetic fallback, max 5 results) and `TelecomManager.placeCall` / `ACTION_CALL` / `ACTION_DIAL` outgoing call placement. |
| `conversation/ConversationManager.kt` | Persists up to 100 chat turns as JSON in `SharedPreferences`. |
| `conversation/VoiceCommandClassifier.kt` | Classifies `"Vokey sleep"`, `"Goodbye"`, and `"Stop listening"` phrases. |
| `ai/OpenCodeModelCatalog.kt` | Live `/zen/v1/models` & `/models` parser + HTTP client with `User-Agent`. |
| `ai/PersonaManager.kt` | Persistent AI Personas (4 presets + Custom CRUD, wake greetings, pitch/speed, matcher). |
| `speech/SherpaTtsModelManager.kt` | On-demand `.tar.bz2` downloader/extractor (Tar-Slip safe) for Piper Priyamvada & Kokoro-82M. |
| `speech/SherpaTtsEngine.kt` | Offline `OfflineTts` + `piper-phonemize` + 16-bit `AudioTrack` queue with BT routing & fallback. |
| `speech/HinglishToDevanagariTransliterator.kt` | Pure-Kotlin offline Roman Hinglish/English loanword -> Devanagari transliterator for clearer Hindi TTS. |
| `settings/SettingsManager.kt` | `StateFlow<AssistantSettings>` persisted in `MODE_PRIVATE` `SharedPreferences` (API keys stored locally only, never hardcoded). |
| `ui/AssistantModels.kt` | Data models and enums (`AssistantStatus`, `ConversationMode`, `AssistantLanguage`, `AiProviderType`, `VoicePreference`, `BluetoothStatus`, `AssistantSettings`, `ConversationMessage`). |
| `ui/AssistantScreen.kt` | Dark UI main screen: branding, BT & AI pills, `Notes & Todos` & `Built-in Tools` & 1-tap `Persona` pills, `MicOrbAnimation`, Start/Stop buttons, wake-word card, and `Conversation History (N)` button opening `ConversationHistoryView`. |
| `ui/BuiltInToolsScreen.kt` | Live built-in tools inventory screen showing search, category filters, params, readiness/permission status, and Screen-OFF capability. |
| `ui/NotesTodosScreen.kt` | Interactive dark UI with `Notes` & `Todos` tabs (create, search, filter, edit, toggle, delete) synced live with AI CRUD tools. |
| `ui/SettingsScreen.kt` | Dark Settings screen: wake word, Vosk model manager, AI provider/key, AI tools toggles & permissions (Location, SMS/CallLog, Camera, Shell), Email Reader (Notification Access + IMAP), voice/TTS, Bluetooth auto-start/stop & device picker, Battery Optimization shortcut. |
| `ui/components/MicOrbAnimation.kt` | Custom Compose `Canvas` animated microphone orb reactive to status and RMS level. |
| `ui/theme/Theme.kt` | Dark Material 3 color scheme (`RebyBVokeyTheme`). |

---

## 5. Manifest Permissions & Android Platform Constraints
Declared in `app/src/main/AndroidManifest.xml`:
- `RECORD_AUDIO`, `INTERNET`, `WAKE_LOCK`, `MODIFY_AUDIO_SETTINGS`, `CAMERA`
- `ACCESS_WIFI_STATE`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`
- `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_LOCATION`, `FOREGROUND_SERVICE_CAMERA` (`VoiceAssistantService` requests `location|camera` types conditionally only when those runtime permissions are granted)
- `READ_SMS`, `SEND_SMS`, `READ_CALL_LOG`, `READ_CONTACTS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS`, `READ_PHONE_STATE` (`BIND_NOTIFICATION_LISTENER_SERVICE` on `VokeyEmailNotificationListenerService`)
- `POST_NOTIFICATIONS` (Android 13+), `SYSTEM_ALERT_WINDOW` (optional background popup / auto-start exemption)
- `BLUETOOTH`, `BLUETOOTH_ADMIN` (`maxSdkVersion="30"`), `BLUETOOTH_CONNECT` (Android 12+)
- `<queries>` for `android.speech.RecognitionService` and `android.intent.action.TTS_SERVICE`

**Platform Constraints**:
- System hardware-DSP `VoiceInteractionService` / `AlwaysOnHotwordDetector` is restricted to privileged/pre-installed system apps; third-party apps must start their microphone foreground service while visible and recommend disabling Android Battery Optimization (**Unrestricted**).
- `A2DP`-only Bluetooth headsets have speaker output without a Bluetooth microphone; `BluetoothAudioManager` detects this and keeps phone mic input active without forcing broken SCO routing.

---

## 6. Termux Build & Test Pipeline
- **Build Environment**: Termux on `aarch64` Android + Ubuntu `proot-distro` container (`ubuntu`) with OpenJDK `21.0.13.1`, Android SDK (`platforms;android-36`, `build-tools;36.0.0`), and global `/root/.gradle/gradle.properties` overriding `aapt2` to Termux's arm64 binary + `/root/.gradle/init.d/antigem-arm64.gradle` filtering native libs to `arm64-v8a`.
- **Note on `adev`**: `/data/user/0/ai.antigem/files/usr/bin/adev` has a hardcoded `/data/data/com.termux` shebang, so `build.sh` invokes `proot-distro login ubuntu --shared-tmp` directly.
- **Commands**:
  - `bash ./build.sh test --offline` → runs `testDebugUnitTest` (`AIClientTest` 4 + `BluetoothAutoStartTest` 3 + `ContactsHelperTest` 3 + `OpenCodeCatalogTest` 2 + `PersonasAndVoiceTest` 7 + `Phase1BuiltInToolsTest` 4 + `Phase2ToolsTest` 2 + `Phase3EmailAndCameraTest` 3 + `ToolGroupManagerTest` 6 + `VoiceCommandClassifierTest` 4 + `WakeWordCombinedTest` 5 = 43/43 passing)
  - `bash ./build.sh --offline` → runs `assembleDebug`, verifies with `apksigner`, and exports `RebyB-Vokey.apk`
  - `bash ./build.sh release --offline` → builds & verifies release APK
- **Git Hygiene (`.gitignore`)**: Ignores `.gradle/`, `.kotlin/`, `build/`, `app/build/`, `app/libs/*.aar` (`build.sh` auto-fetches `sherpa-onnx-2.0.4.aar`), `local.properties`, `*.jks`, `*.keystore`, while explicitly tracking `!RebyB-Vokey.apk`.

---

## 7. Current Status & Planned Next Work
- **Completed**: All 10 initial build phases + AI Config Functions + Contacts/Calling Tools + Immediate Non-Dismissible Active Notification + MCP-Style Intent Tool Groups + Bluetooth Incoming Call Announcer + Built-in `reject_call` & `set_bluetooth` + Particular BT Auto-Start/Stop + Built-in Tools Phases 1–3 + Native OpenCode Preset + AI Personas + Layer 1 Android Sweet Neural TTS + Layer 2 Sherpa-ONNX Offline Neural TTS (`Priyamvada` & `Kokoro-82M`) + Offline Hinglish → Devanagari TTS Transliterator + Button-hosted Conversation History + Combined "Hey Google" Wake-Word System (Enhanced Vosk decoys/confidence + 3x Voice Enrollment & Acoustic Calibration + Optional Sherpa Neural KWS & Speaker Voice-Match).
- **Pending / Discussed Next Feature** *(not yet implemented)*: Dedicated Tasker Plugin Event (`com.joaomgcd:taskerpluginlibrary`) + Wake-Word (`"Max"`) Broadcast Intent trigger (`ACTION_WAKE_WORD_DETECTED`) — planned earlier and paused pending user confirmation.

---

## 8. Conversation Summary & User Preferences (Session Handoff)
- **User Language & Workflow**: Prefers simple Hinglish explanations, always planning before major architectural changes, zero hardcoded API keys, running JVM unit tests + `apksigner`-verified `RebyB-Vokey.apk` build + pushing updates to `Bhuwneshwar/RebyB-max-ai-BT` (`main`).
- **Device & Automation Context**: Non-root `aarch64` Android 15 phone; uses **MacroDroid** (`com.arlosoft.macrodroid`) for system automation (`ACTION_AI_TOOL`, `ACTION_MACRO_TOOL`, `ACTION_CALL_DECISION` explicit package-targeted broadcasts).
- **Key Decisions Made**:
  1. Built offline `"Max"` wake-word detection using local Vosk (`vosk-android:0.3.75`) instead of Picovoice Porcupine so custom wake words work without cloud access keys.
  2. Verified on-device filtered `ContactsContract` lookup (max 5 matches + Devanagari transliteration) instead of dumping full contacts into LLM context.
  3. Built MCP-style 2-level Intent Tool Groups (`ToolGroupManager` + `ToolGroupsScreen`) and omitted empty `"parameters"` schemas for zero-arg tools so Gemini/OpenAI/Groq tool calling works without HTTP 400.
  4. Explained Android 13–15 OS block on injecting TTS into cellular call uplink; implemented Approach 1 (`VokeyCallScreeningService` + `ROLE_CALL_SCREENING` + Bluetooth-only ringtone silencing + caller announcement + voice Answer/Reject + silence no-op).
