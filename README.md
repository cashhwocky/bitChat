# bitChat

A native Android offline AI chat client using the same Gemma 3 1B IT INT4 model and MediaPipe 0.10.27 CPU runtime as bitVee. Optional INT8 variant is pinned and SHA-256 checked. Each model must pass a real nonempty inference test before being marked ready. INT8 has not been device-tested by the developer yet.

## Features
- Local conversations, search, rename, deletion, and copying
- Light, dark and system appearance
- Model download, verification, switching and removal
- Local streaming inference and bounded conversation context
- History persistence toggle, clear all chats, model terms and source links

Requires arm64 Android 11 or later. The models are separate downloads, roughly 555 MB and 1.05 GB. No cloud keys or account needed. Responses are generated locally, and models may be wrong.

## Build
Use JDK 17, Gradle 8.9 and Android SDK 35. Run `gradle :app:assembleRelease`. GitHub Actions builds and publishes an APK on a successful main-branch build. Preview builds use debug signing; uninstalling an older build may be necessary and deletes its local app data.

Model source: https://huggingface.co/MiCkSoftware/Gemma3-1B-IT-LiteRT. Gemma terms and use policy must be accepted in-app.

## Arithmetic
The built-in offline calculator handles numeric expressions, including parentheses, decimals and operator precedence. It bypasses the language model and is labeled Calculator. Algebra and general reasoning remain model-dependent. CI runs calculator regression tests before publishing.

## Voice and image attachments
Talk to V supports alternating speech turns with Android speech recognition and offline TTS voices. Compatible installed services are required; optional system recognition may use the internet. The microphone stops when the voice dialog closes or the activity backgrounds. Image attachments use bundled ML Kit Latin OCR and general image labels, not a multimodal LLM. Extracted text and labels are saved with chat history if enabled; original image pixels are not stored. No paid API required.

## Vee system assistant
Select bitChat under Android's default assistant apps. The ACTION_ASSIST activity uses the same local model and voice preferences, with a translucent glass panel, typed fallback and explicit phone actions. The old Vee recognition-service stub is deliberately not installed. Power-button gesture support depends on the ROM. Voice input still requires a functioning Android recognition provider and speech output requires an installed offline voice.

## Experimental 1.1 preview
Separate install (com.bitdroid.chat.preview); stable chat history/models remain in the stable app and are not migrated. Gemma 4 E2B uses LiteRT-LM CPU, pinned public download with checksum and text/image inference probes. Research explicitly opts in to Wikipedia and MusicBrainz queries; it displays retrieved excerpts and source links, not a comprehensive web search. Memory is user-editable local notes. PDF extraction is limited to 12 pages on Android 15+, text files to 12,000 characters; model context is further bounded. No paid key. Device and CI compatibility remain experimental.
