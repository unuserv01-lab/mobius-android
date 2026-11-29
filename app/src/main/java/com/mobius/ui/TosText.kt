package com.mobius.ui

/**
 * v8.7 — Terms of Use (English), shown on the front page before MOBIUS takes
 * over any permission. Pure Kotlin (no Compose) so the content is unit-testable
 * ([TosTextTest]): the short text must always carry the responsibility clause,
 * the full text must always carry all seven sections.
 *
 * Text is verbatim from the drafts Tuan approved 27 Nov 2026
 * (~/workspace/your_files/tos-mobius-halaman-depan-en.txt — full,
 * tos-mobius-versi-singkat-en.txt — short). English only, by Tuan's order:
 * the front-page TOS is English.
 *
 * Deliberately NOT in [MobiusStrings]: that class already has 282 constructor
 * parameters (ART-verifier risk, diagnosed 26 Nov 2026) — a legal text does
 * not belong in the UI-strings table.
 */
object TosText {

    /** Short version: what the front page shows first. */
    const val SHORT = """TERMS OF USE — MOBIUS (short version)

MOBIUS is a personal AI agent on your phone. It acts on your instructions: reading the screen, opening apps, and sending messages on your behalf.

That makes MOBIUS a sensitive app. It can see and touch your private information. Every action it takes is on your instruction, and all consequences are YOUR FULL RESPONSIBILITY.

As a safeguard, risky actions always ask for your approval first. You can revoke permissions at any time from your device settings.

By tapping "Agree", you confirm that you understand the above and agree to the full Terms of Use."""

    /** Full version: shown when the user taps "Read full terms". */
    const val FULL = """TERMS OF USE — MOBIUS
(Personal AI Operating Layer)

By installing and using MOBIUS, you agree to all the terms below. If you do not agree, do not proceed with the installation and do not grant the app any permissions.

1. WHAT IS MOBIUS

MOBIUS is a personal AI layer on your own phone. It acts as an agent that works on your instructions: reading the screen, opening apps, writing and sending messages, and performing other tasks on your device, as you instruct it.

2. THIS APP IS SENSITIVE

Because of how it works, MOBIUS needs deep access to your device, including:
- reading screen content and notifications (accessibility),
- opening and controlling other apps,
- sending messages and taking actions on your behalf,
- accessing accounts and data connected on your device.

That means MOBIUS can see and touch your private information. Do not grant permissions you do not understand, and do not use MOBIUS on a device that is not yours.

3. FULL RESPONSIBILITY LIES WITH THE USER

Every action MOBIUS takes is an action taken ON YOUR INSTRUCTION AND ON YOUR BEHALF, and all consequences are YOUR FULL RESPONSIBILITY. This includes, without exception:
- messages sent, replied to, or forwarded on your behalf;
- any action the agent takes in other apps;
- any content, decision, or error arising from your instructions.

The developer and the app are not responsible for any loss, error, or consequence arising from the use of MOBIUS. You command it, you own it.

4. CONSENT AND PERMISSIONS

By tapping "Agree" and granting permissions (accessibility, notifications, overlay, and any other permissions requested), you confirm that:
- you understand what MOBIUS can do;
- you grant these permissions consciously and voluntarily;
- you are responsible for everything that happens while these permissions are active.

You can revoke permissions at any time from your device settings. Once revoked, MOBIUS can no longer perform actions that require those permissions.

5. DATA AND PRIVACY

MOBIUS is designed to process data on your device wherever possible. When a feature uses a cloud service (for example, an AI model), the data needed for that feature is sent to that service provider, according to your settings and permissions. MOBIUS does not sell your data.

6. LIMITATIONS

MOBIUS is provided "as is", without any warranty. An AI agent can misunderstand instructions, misread the screen, or act incorrectly. Always review important actions before and after they are performed.

7. AGREEMENT

By proceeding, you confirm that you have read, understood, and agreed to all the terms above, and that you accept that all consequences of using MOBIUS are your full responsibility.

— MOBIUS, 2026"""
}
