# RebyB Vokey — Personal Android AI Voice Assistant

RebyB Vokey is a native Kotlin + Jetpack Compose Android AI voice assistant built directly on-device in Termux (`proot-distro` Ubuntu + Android SDK).

> For full architecture, module inventory, threading/lifecycle notes, and platform constraints, see [PROJECT_CONTEXT.md](PROJECT_CONTEXT.md).

## Key Features
- **Local Offline Wake-Word Detection**: Uses `AudioRecord` + **Vosk** (`vosk-android:0.3.75`) grammar spotting for `"Max"` (configurable in Settings) without streaming continuous microphone audio to external servers.
- **Screen-Off Microphone Foreground Service**: `VoiceAssistantService` runs with `FOREGROUND_SERVICE_MICROPHONE`, persistent notification controls, and bounded `PARTIAL_WAKE_LOCK` after the user starts listening while the app is visible.
- **Bluetooth Headset Integration**: `BluetoothAudioManager` separately checks `GET_DEVICES_INPUTS` and `GET_DEVICES_OUTPUTS`, routes both microphone input and TTS voice output via `setCommunicationDevice` (API 31+) or SCO fallback, and automatically restores phone audio on disconnect.
- **Hindi / Hinglish Speech Recognition & TTS**: Supports Hindi, English, and Hinglish via `SpeechRecognizer` (with Android 12+ on-device option) and female Hindi `TextToSpeech` voice selection with speed/pitch tuning and speech interruption.
- **Modular AI Conversation Engine**: Configurable OpenAI-compatible (OpenAI, Gemini, Groq, OpenRouter, custom servers) and native Gemini REST providers with SSE streaming, sentence-buffered TTS, history context, timeouts, and retries. API keys are entered in Settings and stored only in private `SharedPreferences`.
- **Conversation Modes**:
  - **Continuous Mode**: Keeps conversing after wake-word activation until `"Vokey sleep"`, `"Stop listening"`, or `"Goodbye"`.
  - **Single Command Mode**: Handles one command and returns to wake-word standby.

## Project Structure
```text
app/src/main/
├── AndroidManifest.xml
├── java/com/rebyb/vokey/
│   ├── MainActivity.kt
│   ├── RebyBVokeyApp.kt
│   ├── service/VoiceAssistantService.kt
│   ├── audio/{AudioManagerController,BluetoothAudioManager}.kt
│   ├── wakeword/{WakeWordDetector,WakeWordModelManager}.kt
│   ├── speech/{ActivationSoundPlayer,SpeechRecognizerManager,TextToSpeechManager}.kt
│   ├── ai/{AIClient,AIProvider}.kt
│   ├── conversation/{ConversationManager,VoiceCommandClassifier}.kt
│   ├── settings/SettingsManager.kt
│   └── ui/{AssistantModels,AssistantScreen,SettingsScreen}.kt
└── test/java/com/rebyb/vokey/
    ├── AIClientTest.kt
    └── VoiceCommandClassifierTest.kt
```

## Termux Build & Install Commands
```bash
cd ~/.gemini/antigravity-cli/scratch/rebyb-vokey

# 1. Run JVM unit tests
bash ./build.sh test --offline

# 2. Build debug APK (outputs app/build/outputs/apk/debug/app-debug.apk and RebyB-Vokey.apk)
bash ./build.sh --offline

# 3. Install via Android installer (or adb install -r RebyB-Vokey.apk)
termux-open app/build/outputs/apk/debug/app-debug.apk
```

## Background & Hotword Limitations
Android restricts hardware DSP `VoiceInteractionService` / `AlwaysOnHotwordDetector` always-on listening to pre-installed system assistant apps. User-installed apps must start a visible `microphone` foreground service while the app is open, and users should set Battery Optimization to **Unrestricted** in Android Settings for reliable screen-off operation.

## Troubleshooting
- **Gradle fails with `No space left on device`**: Ensure at least 1–2 GB free storage on the device.
- **Wake-word model missing**: Tap **Download Model** (~36 MB) on the main screen or in Settings, or use **Import ZIP** with `vosk-model-small-en-in-0.4.zip`.
- **AI says key needed**: Open **Settings → AI API Provider**, select your provider, enter your API key, and tap **Test AI Connection**.
