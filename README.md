# CrynaTpa 1.0.1 (Paper 26.3)

A configurable player-to-player teleport request plugin for Paper 26.3.

## Requirements
- Paper 26.3
- Java/JDK 25 (Paper 26.x requirement)
- Gradle 8.14+ (or the Gradle wrapper in your IDE)

## Build
Run from this project folder:

```bash
gradle clean build
```

The JAR is `build/libs/CrynaTpa-1.0.1.jar`.

## Install
1. Back up the server and remove any older CrynaTpa JAR from `plugins/`.
2. Put the new JAR in `plugins/`.
3. Start/restart the Paper 26.3 server (do not use `/reload`).
4. Check console for `CrynaTpa enabled.` and run `/plugins`.
5. Edit `plugins/CrynaTpa/config.yml`; then run `/crynatpa reload`.

## Commands
- `/tpa <player>` — request to teleport to them
- `/tpahere <player>` — request that they teleport to you
- `/tpaccept [player]` — accept a request (without a name accepts the latest)
- `/tpdeny [player]` — deny a request (without a name denies the latest)
- `/tpcancel` or `/tpacancel` — cancel all your outgoing requests
- `/tptoggle` — persistently toggle incoming requests
- `/crynatpa reload` — reload config

## Permissions
- `crynatpa.use` — all player commands (default true)
- `crynatpa.admin` — admin command and bypass request toggle (default op)
- `crynatpa.bypass.cooldown` — bypass request cooldown (default op)
- `crynatpa.bypass.delay` — bypass teleport warmup (default op)

## Two-player test checklist
1. Join with PlayerA and PlayerB.
2. As A run `/tpa PlayerB`; B should receive clickable accept/deny buttons.
3. As B run `/tpaccept`; A should teleport after configured delay.
4. Repeat with `/tpahere PlayerA`; accepting should move the accepting player to the requester.
5. Test `/tpdeny`, `/tpcancel`, `/tptoggle`, request expiry, cooldown, moving during warmup, and taking damage during warmup.
6. Restart the server and verify `/tptoggle` preference remains saved.
7. Check console for errors after every test.

If any test fails, provide the full console log from startup through the failed command and the exact Paper build number.

## GitHub Actions build (mobile-friendly)
The included `.github/workflows/build.yml` builds the plugin automatically whenever you push the project to GitHub. Open the repository's **Actions** tab, open the successful **Build CrynaTpa** run, and download the `CrynaTpa-1.0.1` artifact. The workflow uses Java 25 and Gradle 9.2.1.

## Important verification note
The source ZIP has been reviewed and its archive integrity checked. This workspace only has Java 21, while Paper 26.3 requires Java 25, so a Paper 26.3 compilation and live-server test could not be honestly claimed here. The included GitHub Actions workflow performs the actual Java 25 build. A successful build is not the same as a live-server test; complete the two-player checklist above on a backup/test server before replacing the live plugin.
