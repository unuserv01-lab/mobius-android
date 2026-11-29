# MOBIUS — Personal AI Operating Layer

> **Your Intelligence. Everywhere. Owned by You.**
> *Your phone, with a mind of its own — and it stays yours.*

Internal codename: **Gembul**. Built for **Firebase #BuildHybridAI 2026 (Android track)**.

MOBIUS is an Android app that puts an AI layer on your phone as a floating bubble. It understands
context (foreground app, notifications, time, recent tasks) and works **across apps**. The bubble is
only the entry point — the product is the layer behind it.

- **On-device first.** Gemini Nano (via Firebase AI Logic) handles requests by default.
- **Cloud is borrowed, never default.** Gemini cloud is called only when a task needs it *and* you switched on **Allow cloud AI** (OFF by default). Every routing decision is logged and visible in the app.
- **You own the core.** Orchestrator, memory, permissions and context management run locally. Subagents are temporary workers that report back; only the core decides what is remembered.

> ⚠️ **Hackathon demo, not a Play Store release.** MOBIUS uses an `AccessibilityService` for
> non-accessibility automation, which Google Play restricts. This repo and its demo video are a
> hackathon submission only.

---

## Status — read this first

**Built and running.** Current version is **v9.2.4** (versionCode 15, APK ~62 MB,
`assembleDebug` verified, `apksigner` SHA-256 `46a5…` — updates install over the
previous version without uninstall). v9.2.4 adds self-growing agents (see below).
**APK (v9.2.4, for judges):** [GitHub Release](https://github.com/unuserv01-lab/mobius-android/releases/tag/v9.2.4) (mobius-debug-v9.2.4.apk, 62 MB) · [Google Drive](https://drive.google.com/file/d/1RCBrLv4WUt07vgz6vpJlF8a0HkmD71Z0/view?usp=drivesdk)
(direct download: `https://drive.google.com/uc?id=1RCBrLv4WUt07vgz6vpJlF8a0HkmD71Z0&export=download`).
The app is installed and running on a physical Xiaomi phone (bubble, accessibility,
notifications, usage access all ON). Gemini Nano is **unavailable on the test
Xiaomi** (no AICore) — it falls back to cloud when allowed.

## Verification status

Read this first. We separate what was run from what was only written.

**Run on a real phone (Xiaomi, no Gemini Nano / AICore):**
- The app installs and runs (APK v9.2.4).
- The router detects that Gemini Nano is unavailable and writes that decision to the routing log.
- With "Allow cloud AI" OFF, cloud calls are blocked and logged as "blocked". With it ON, requests go to Gemini in the cloud and the log says why.
- WhatsApp reply flow: partially working (see the status table below).

**Implemented, never run on a Nano-capable device:**
- On-device inference through Firebase AI Logic (`OnDeviceAI`, locked to `ONLY_ON_DEVICE`), Nano triage, and the model download flow. The code compiles against the real SDK, but we have not seen Gemini Nano answer a prompt on any device. We do not claim it works.

**Experimental, not run in a browser:**
- The Chrome extension builds and type-checks. It has not been loaded or run in Chrome, and on-device inference through it is untested.

> **Companion Chrome extension (experimental):** MOBIUS also exists as a Manifest V3 Chrome extension: https://github.com/unuserv01-lab/mobius-extension. I built it for three reasons: Gemini Nano is easier to run on a capable desktop Chrome than on my phone (no AICore); the phone can hand heavy web tasks to a laptop through a small local bridge; and most web work happens in browser tabs. It builds and type-checks, but it has not been loaded or run in a browser, so on-device inference through it is untested. Details in the "Chrome Extension" section below.

| Area | Status |
|---|---|
| Gradle scaffold, manifest, resources | **Built**, APK verified |
| Core / agent / AI / UI Kotlin | **Compiled**, v4 |
| `OnDeviceAI.kt` imports for the experimental on-device SDK | **Verified** against the real AAR (`javap`); `InferenceMode`/`OnDeviceConfig` are top-level `com.google.firebase.ai` |
| Library versions (Firebase 18.2.0 / on-device 16.0.0-beta08 / App Check debug 20.1.0) | **Resolved by Gradle** (Kotlin 2.3.21, Room 2.8.5, Compose BOM 2025.12.01) |
| WhatsApp automation (view ids, Send-button label) | Written against WhatsApp's known layout, **needs a physical device to verify**; WhatsApp can change its UI at any time |
| Gemini Nano | **Unavailable on the test Xiaomi** (no AICore) — falls back to cloud when allowed |
| Cloud path | App Check **unenforced** (monitoring only; Google auto-enforces again 21 Jan 2027); model `gemini-3.8-flash`; last live test got a temporary Gemini 503 (free-tier overload), not an app bug |
| Two-layer Tools + Skills (v4) | **Built**: 12 closed tool primitives (incl. swipe via `dispatchGesture`), JSON skills + `SkillRegistry` + deterministic `SkillRunner`, example skill `shopee_price_search` — end-to-end routing on a real device **untested** |
| Voice input (v4) | **Built**: bubble mic button → Android `SpeechRecognizer` (free, id-ID) — on-device **untested** |
| Multi-language output (v9.2.2) | **Built + tested on phone**: the language asked for in the command wins (e.g. "ringkas halaman ini menggunakan bahasa jepang" → Japanese summary), for summaries, WA replies and skill summaries. Static UI strings stay EN/ID. |
| WA reply, open-chat fallback (v9.2.2–v9.2.3) | **Built + partly tested on phone**: with the watcher ON, replying falls back to the open WhatsApp chat when there is no recent notification; echo guard stops the model parroting a long message (200-char quote + regenerate-once + generic fallback). **Still failing on phone (29 Nov):** "no WhatsApp window found" when no WA chat is actually open and no recent notification exists — the fallback needs a real open WA chat (see *Phone-test findings*). |
| Self-growing agents (v9.2.4) | **Built** (unit tests pass; phone test pending): loop → skill, `fetch_page` tool, DynamicAgent — see *Self-growing agents (v9.2.4)* below. |

Build note: the build shell runs as root while `HOME=/home/hatch`, so Gradle must be
told `export GRADLE_USER_HOME=/home/hatch/.gradle` (plus `JAVA_HOME` = JDK 21,
`JAVA_TOOL_OPTIONS=-Djava.net.preferIPv4Stack=true`, `ANDROID_HOME` = Android SDK),
or it reads an empty cache under `/root/.gradle`. Use the cached Gradle 8.9 binary
directly; `./gradlew` cannot download its distribution through the proxy.

## Deviations from the original brief (deliberate)

1. **Bubbles API not implemented.** Only the `SYSTEM_ALERT_WINDOW` overlay (chat-head style) is built. The Bubbles API needs conversation shortcuts and a system opt-in, and cannot float over arbitrary apps the same way.
2. **Remote Config and Authentication are not wired in.** I couldn't verify their artifact versions and neither is needed for the MVP. They are listed under future work. Firebase AI Logic and App Check (the hard requirements) are in.
3. **Extra files beyond the section-4 tree:** `MobiusApp.kt` (composition root, App Check, WorkManager), `AppConfig.kt` (constants), plus resources, Gradle wrapper, `.gitignore`. Concrete agents live in `AgentFactory.kt`; Room entities/DAO and the TTL worker live in `MemoryStore.kt`; `BootReceiver` lives in `BubbleService.kt`.
4. **App name lives in one place:** `mobiusAppName` in `app/build.gradle.kts`. It feeds `AppConfig.APP_NAME` (Kotlin) and `@string/app_name` (launcher label). Rename there only.
5. **Confirm-before-send** (default ON) was added: an AI-drafted message is never sent without your approval unless you turn this off in Settings.

---

## Architecture

```
 BUBBLE (overlay) ──tap──▶ CORE ORCHESTRATOR (local)
                            ├─ TaskRouter      intent → subagent type
                            ├─ ContextManager  foreground app, notifications, time, recent tasks
                            ├─ PermissionManager  opt-in gate + preferences (DataStore)
                            └─ MemoryStore     Room — written ONLY by the core
                                   │
                  ┌────────────────┴───────────────┐
              AI ROUTER                      AGENT FACTORY
        Nano first · cloud gated             one SubAgent per task
        logs every decision                  (temp scope + TempStore, destroyed after)
          │          │                              │
   Gemini Nano   Gemini cloud                 reports result to the core
   (on-device)   (borrowed)                          │
                                       Accessibility · NotificationListener · Intents → other apps
```

Full detail: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md). Permissions: [`docs/PERMISSIONS.md`](docs/PERMISSIONS.md).

### The ten principles, and where they are enforced

| | Principle | Where |
|---|---|---|
| P1 | Core runs locally | network access is limited to ai/, fetch_page (read-only GET), and the optional laptop bridge (RemoteGateway) |
| P2 | Subagent = temporary worker | `AgentFactory` creates one per task; `AgentScope.runAndDestroy` |
| P3 | On-device AI first | `AIRouter` tries `OnDeviceAI` first for light tasks |
| P4 | Cloud = borrowed | `AIRouter` is the only caller of `CloudAI`; needs *Allow cloud AI* |
| P5 | Memory owned by core | `AgentTools` has **no** `MemoryStore`; `Orchestrator.finish()` is the only writer |
| P6 | Task done = runtime stopped | `AgentScope.destroy()` in `finally`; `TtlCleanupWorker` (WorkManager) |
| P7 | Bubble = entry point | `bubble/` only forwards text to `Orchestrator.submit()` |
| P8 | Permissions opt-in | `PermissionManager` + onboarding; every feature degrades (see PERMISSIONS.md) |
| P9 | Zero capital | Gemini Developer API free tier, no paid services |
| P10 | Privacy by design | notifications in RAM only (10 min TTL); memory never sent to cloud |

---

## How Firebase AI Logic is used (runtime, not just imported)

- **`ai/OnDeviceAI.kt`** — `Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(..., onDeviceConfig = OnDeviceConfig(mode = InferenceMode.ONLY_ON_DEVICE))` → `generateContent(prompt)`. Also `FirebaseAIOnDevice.checkStatus()` / `download()` for Nano availability.
- **`ai/CloudAI.kt`** — the same SDK with the cloud model only.
- **`ai/AIRouter.kt`** — our own routing on top (instead of the SDK's built-in `PREFER_ON_DEVICE`) because we must enforce the user's *Allow cloud AI* gate and log every decision. It uses `ONLY_ON_DEVICE` for Nano and a cloud-only model for cloud, so the SDK can never silently go to the cloud on our behalf.

> **Note:** "Allow cloud AI" gates AI model calls only (Gemini, OpenRouter, Lebrel, custom providers). The signed-in Google account is used for Gmail, Calendar, Drive and Docs tools — not for AI — and is governed by sign-in, not by this toggle.
- **App Check** — `MobiusApp.installAppCheck()` installs `DebugAppCheckProviderFactory` (debug tokens are accepted for the submission).

Prompts are called for: **intent parsing** (every task), **reply drafting** (WhatsApp task), **chat answers**.

If Nano is unavailable: the log shows `blocked: Nano unavailable … cloud needed but "Allow cloud AI" is OFF` and the app asks you to enable cloud; with cloud enabled it shows `cloud (Gemini): Nano unavailable … -> cloud (allowed by user)`.

## The end-to-end task

> “Reply to the last WhatsApp message” (optionally: “… and say I'll be 10 minutes late”)

1. Bubble → Orchestrator. 2. Nano classifies intent (`reply_whatsapp`). 3. `ReplyTask` subagent reads the last WhatsApp notification (NotificationListener). 4. Drafts a reply (or uses your dictated words). 5. You approve it. 6. It fires the notification's own PendingIntent to open that exact chat, types the text and presses **Send** via the AccessibilityService, then checks the input box cleared. 7. It reports `Replied to X at HH:mm` and is destroyed. 8. The core stores that one line (TTL) and the bubble shows “Done”.

Safety notes: the Send button is matched **only** if labelled Send/Kirim/Enviar/… (WhatsApp reuses that slot for the voice-message button, which must never be pressed). If anything is not found, nothing is sent and the bubble says why.

## Self-growing agents (v9.2.4)

MOBIUS can now grow new capabilities by itself. Behaviour lives in **data**, not in
code: the LLM writes a definition, it is validated, and a generic engine runs it.
No new agent class + rebuild is needed to add a capability.

1. **Loop → skill.** When the planning loop finishes a new task successfully, the
   Orchestrator asks: "Save how I did this as a skill?" The successful tool-call
   trace is converted into a Skill definition (`LoopTraceToSkill.kt`) — typed values
   become parameters, send-steps are marked risky so replay still asks approval —
   and it is saved **only if you approve**. Next time the same request comes in, the
   saved skill runs directly instead of re-planning from scratch.
2. **Tool `fetch_page`.** Reads a web page directly over HTTP (`FetchPageTool.kt`) —
   readable text (max 8.000 chars) + prices found (Rp/IDR/$/USD/€/£, ranges, max 20).
   Use it when the screen reader cannot read a page (e.g. shopping sites like
   Alibaba that draw their own interface). Read-only (GET only, http/https only,
   15 s timeout, never throws). Registered in `SkillRunner` and `PlanningAgent`, so
   skills and the planning loop can use it; the LLM tool lists in `PromptBuilder`
   describe it.
3. **DynamicAgent — generate a subagent.** Say **"buatkan agen pencari harga"**
   and the LLM writes an agent definition (name, instructions, allowed tools, step
   cap, trigger phrases) which is validated and stored
   (`AgentDefinition.kt` + `AgentDefinitionStore`, persisted to
   `dynamic_agents/definitions.json` so it survives restarts). The generic
   `DynamicAgent` runs it with a ReAct loop (observe → one JSON step → execute →
   observe), capped at the definition's max steps, aborting after 3 consecutive tool
   failures. Tools outside the definition's allowed list are refused; sending a
   message is never executed by the loop — it stops and reports that sending needs
   your explicit confirmation. Invoke a saved agent by its trigger phrase, e.g.
   "bandingkan harga sepatu".

**Phrases that trigger "create a new agent"** (substring match, case-insensitive):
"buatkan agen", "buat agen", "bikin agen", "buat subagent", "buatkan subagent",
"bikin subagent", "agen baru", "subagent baru", "tambah agen", "buat agen baru",
"create agent", "create a new agent", "new agent", "make an agent",
"build an agent". Saying **"build agent" (without "an") does NOT match** — that
is a known gap (see *Phone-test findings*); use "buatkan agen …" or
"build an agent …" instead.

**Honest limits:** all three are proven by unit tests in the VM (full suite
189 tests, only the pre-existing ThemeTest fails) but **live behaviour on the
phone is still being tested** — whether the LLM writes good definitions, whether
a real shop serves readable HTML to `fetch_page`, and whether the loop behaves
on a real screen.

## The Chrome extension — the other half of MOBIUS

MOBIUS is not only this Android app. The same layer also exists as a **Chrome
Extension** (Manifest V3) — a companion to this Android entry for Firebase
#BuildHybridAI 2026 (not a separate submission). Repo: [unuserv01-lab/mobius-extension](https://github.com/unuserv01-lab/mobius-extension).

> **Experimental:** builds and type-checks; has not been loaded or run in a browser; on-device inference through it is untested.

**What it is meant to do:** a floating bubble + Side Panel in the browser, with the same
Core Orchestrator, hybrid AI routing (Gemini Nano on-device first, cloud only
when allowed) and permission gates. It is intended to summarise the active page, draft smart
replies on WhatsApp Web, search prices (Shopee / Tokopedia skills), and since
v9.2.4 it includes the same self-growing agents (loop → skill, `fetch_page`,
DynamicAgent) — none of this has been run in a browser yet.

**Why the extension was built — three reasons:**

1. **The phone is the remote control, the laptop is the worker.** The Android
   phone alone cannot do heavy web work. Through the **laptop bridge** (a small
   local server, `bridge/bridge.mjs`, port 8787), the phone sends a task —
   e.g. "cari harga sepatu di Shopee" — and the extension running in the laptop's
   Chrome is meant to claim it, run it, and post the result back. The phone you already
   own becomes the remote for the browser you work in.
2. **On-device Nano could run there — untested.** Gemini Nano needs a capable
   machine (Chrome 138+ with the Prompt API on desktop). The test Xiaomi has no
   AICore, so Nano has never run on the phone. On a laptop with enough RAM/VRAM,
   the extension is where the on-device path could be tested — but it has not
   been, so on-device inference through the extension is untested.
3. **The browser is where the web work happens.** Shopping, WhatsApp Web,
   reading long pages — all of it lives in browser tabs, not in phone apps.
   The extension puts the MOBIUS layer there, so the same assistant works
   across the phone *and* the browser, with the same memory, permissions and
   approval rules.

In short: the app is MOBIUS on the phone you carry; the extension is MOBIUS in
the browser you work in — and the bridge lets the phone drive the browser.

## Phone-test findings (29 Nov 2026, v9.2.4 on the test Xiaomi)

1. **"balas pesan terakhir di halaman ini" → "no WhatsApp window found".**
   The open-chat fallback only works when a WhatsApp chat is **actually open**
   (a WA window exists in the accessibility tree) and the WA watcher is ON.
   If you give the command from inside the MOBIUS app itself, with no WA chat
   open and no notification in the last 10 minutes, MOBIUS has nothing to read
   from — the error is accurate. Workaround: open the WA chat first (or wait for
   a new WA message), then give the command.
2. **"build agent untuk membalas pesan lintas aplikasi" → planning loop failed
   on `com.miui.home` ("No text found on screen").** Root cause: "build agent"
   is not in the create-agent phrase list (only "build an agent" is), so the
   request was not routed to DynamicAgent create mode and fell through to the
   planning loop — which then failed because the screen was the MIUI home
   launcher, which exposes no readable text. The planning loop also fails on any
   screen with no readable text (home screen, image-only pages).

## Build and run

1. **Android Studio** (current stable), JDK 21, a **physical Android device** (see the [ML Kit GenAI supported devices](https://developers.google.com/ml-kit/genai) for Nano-capable hardware).
2. Create a Firebase project; in **Build → AI Logic** enable the **Gemini Developer API**. Add an Android app with package `com.mobius`, download **`google-services.json`** into `app/`. (A `google-services.json` for the hackathon Firebase project is already included in this repo — replace it with your own project's file if you fork. It is a public client config, not a secret.)
3. Open the project, let Gradle sync. If sync complains about versions (AGP / compileSdk / Firebase), bump them in `build.gradle.kts` / `app/build.gradle.kts`; the Firebase versions to use are on the [official hybrid inference page](https://firebase.google.com/docs/ai-logic/hybrid/android/get-started).
4. Run once; copy the **App Check debug token** from Logcat (tag `DebugAppCheckProvider`) and register it in **Firebase console → App Check → Apps → Manage debug tokens**. Also enable App Check enforcement for AI Logic if you want it enforced.
5. In the app, walk through onboarding. **Sideloaded APK?** On Android 13+ open *App info → ⋮ → Allow restricted settings* before enabling Accessibility / Notification access.
6. On a Nano-capable phone: Settings → *Check* → *Download Nano* if offered.
7. Tap **Start bubble**, open WhatsApp contacts' conversation from another phone, then ask via the bubble.

A source build is signed with a different debug key than the release APK, so uninstall the release APK before installing a source build.

## MVP scope

**In:** bubble overlay (drag, tap, text input, **voice input** via mic button), orchestrator + TaskRouter + ContextManager, hybrid routing with visible log, one cross-app task (WhatsApp reply), Room memory with TTL + History, permission onboarding, **two-layer Tools + Skills** (12 closed tool primitives, JSON skills, deterministic Runner, example Shopee price-search skill), this README, demo shot list.

**Out / future:** Bubbles API, Remote Config feature flags, anonymous Auth, multi-app chains, scheduled autonomous tasks, cloud sync, Wear OS, iOS (hybrid inference is Android-only today), a Play-Store-safe variant.

## Demo

See [`docs/DEMO_SHOTLIST.md`](docs/DEMO_SHOTLIST.md) (≤ 3 minutes).

## License

Apache License 2.0 — see [`LICENSE`](LICENSE).
