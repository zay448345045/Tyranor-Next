# Ethornell Android host

`EthornellActivity` is a fullscreen native game host, not an app management page.
It consumes `LaunchContract.LAUNCH_MODE_ETHORNELL`, `ROOT_URI` (identity), `PATH`
(absolute readable resource directory), `ETHORNELL_USER_DATA_DIR` (fixed game-local
writable directory), `ETHORNELL_NLS` (`sjis`/`gbk`), optional `ETHORNELL_FONT_PATH`
(imported private `files/fonts` file), and `UI_LANGUAGE_TAG` (host UI only).
Same payload re-entry resumes the current session; changed payloads are rejected.
`EthornellPaths.gameUserDataDir(resourceRoot)` defines the active user root:
`<canonical game directory>/savedata`. `validateGameUserDataDir` requires exact
absolute spelling and canonical destination, rejecting symlinks and aliases.
The host validates the root on entry and again before native creation. The native
policy permits only this fixed child as a nested user root; it excludes that tree
from ordinary resource reads. `userDataDir(filesDir, ROOT_URI)` remains the legacy
migration source and identity hashing contract, not the active write destination.
App save operations migrate legacy data without replacing existing target files;
removing a library entry retains game-local saves.

Upstream runtime implements hosted virtual roots and user-data read aliases, including
Sys81 generic Header loading. Local patches 0001–0003 and 0006–0008 retain the
game-local save policy, shared-storage writer lock, integer graph-text arguments,
numeric host failure diagnostics and draw-time font-id fallback. The upstream Graph91:00
implementation sets the forced presentation flag for the Amachoco ABI.
Commercial-game slot save/readback and format compatibility require separate
acceptance.

The current bundled arm64-v8a `libethornell.so` is 26,908,280 bytes with SHA-256
`d63d42256f87ac8429be535c6af482369f2752a6dfa19d3e87f8a4f47be706bb`.
Its embedded source revision and provenance identify local `ethornell-rs` revision
`d9a742f4d0ef83f5c4d3e65cbde0663154ac2750`, with local patches 0001, 0002,
0003, 0006, 0007 and 0008 retained (`dirty=true`, `release_ready=false`). The main-session
`verify_provenance.py --local-static` run exited 0; that is static ELF, provenance
and APK-byte evidence only, not strict clean-source, reproducible-build, device or
commercial-game acceptance.

On 2026-12-02, an earlier build of the same day was exercised on Pixel_Tablet AVD,
Android 15/API 36, `emulator-5554`, using isolated package
`com.tyranor.next.ethornelltest`.
`EthornellPrivateActivityTest#closeFixtureNormallyAndReenterAfterAcknowledgedExit`
passed one test in 7.139 s, including two real Closed/destroy-ACK/process-exit/new-PID
rounds without test kills on the successful path. An earlier attempt was obstructed
by the emulator's system/System UI ANR dialog retaining window focus and therefore
`PAUSE_FOCUS`; choosing Wait cleared that environmental dialog before the pass. This
is not evidence that a product close bug was fixed. SJIS and GBK
`EthornellDeviceTest` runs each reported `OK (10 tests)`, meaning five core cases
passed and five were assumption-skipped: the skipped cases were the optional real
sample without `game_path` and four shared-storage/Sys80/OFD cases restricted to
`com.tyranor.next.startuptest` with `startup_test=true`. Skips are not passes.
`EthornellPauseDeviceTest` passed 3/3 in 3.655 s, covering only direct-JNI pause
reasons, clock/CANCEL, Surface and pixels. Real MotionEvent/Handler integration,
real menu/focus interleaving, touch feel and commercial-game compatibility were not
accepted in this round.

The current library was then exercised on 2026-12-02 on a Lenovo TB375FC
(`HA2DY81R`, Android 16/API 36) with the same isolated package. A real commercial
sample that previously aborted in Graph92:9C on a restored Windows font id now opens
the load screen, and a 120 s private-Activity run reported `OK (1 test)` with the host
alive to `phase=end` and an unchanged game `BGIError.txt`. On the same source with
temporary diagnostics, a human tap on the game's own load-confirmation modal completed
the load without a crash; the clean rebuilt library repeated the load-screen smoke run
only. Injected adb taps are not delivered to that game-drawn modal, so the automated
pass stops at the modal.

`LaunchContract.ETHORNELL_DISPATCH_TOKEN` is a required one-shot random launch token.
`EthornellDispatchRegistry` persists ISSUED/CLAIMED/TERMINAL/REVOKED under the same JVM
and OS metadata lock with nofollow opens, forced file contents, atomic rename and
directory sync. Host claim happens before user-data/native initialization; cleanup
ACK writes TERMINAL before process exit. Missing/revoked/terminal token replays are
rejected, including Recents reconstruction after the original process ended.
The app can discover issuer-death leftovers through bounded `records(filesDir)`;
`revokeUnclaimed` atomically competes with claim, never timeout-releasing a claimed
session. `isOwnerAlive` uses exact /proc PID/starttime/UID/process-name evidence,
not ActivityManager list absence. `retireDeadClaim` transitions to TERMINAL under
the same lock only on confirmed missing PID or changed starttime; unknown evidence
throws IOException. `issue` reclaims only terminal/revoked records. Metadata scan
is capped at 4096 entries; corrupt/oversized/unconfirmed records fail closed and
are not silently deleted. This metadata lock is not the native writer flock.

All native calls and library loading run on `Ethornell-engine`. Choreographer submits
one replaceable monotonic timestamp. The VM gate is 16 ms, with no catch-up passes.
Input edges are FIFO; only adjacent moves coalesce. Ordinary gameplay input received
while paused is dropped and is not replayed on resume. Android/canonical keycodes are
explicitly mapped to Windows descriptors. Back opens a host menu with reachable
right-click, backlog, and a separate exit confirmation; exit then requests the
runtime's game-close semantics rather than killing it.
The same menu toggles an optional virtual mouse layer (default hidden; prefs
`ethornell_virtual_mouse`): single-finger drag moves the cursor relatively, tap is
left click, a 350 ms long press or a two-finger quick tap is right click, and a
two-finger vertical drag scrolls (40 dp per notch, remainder kept). Real mouse
input always passes through; closing the layer restores direct touch outside the
floating handle.
Only once Closed and native destroy ACK have completed (or initialization failed
and cleanup completed without a runtime), the host clears its registry, finishes
the task and terminates its pre-verified own process. This prevents an Android-cached
empty `:ethornell` process from leaving the launcher's conservative guard permanently BUSY.
This terminal policy is never triggered directly by request_close/WM_CLOSE.

The menu's game-menu/right-click and backlog/wheel actions are explicit one-shot
pulses. Each waits until the Activity is resumed, the window has focus, and a valid
Surface is attached; host destruction drops a pending pulse. Before injection, only
`PAUSE_FOCUS` is cleared in `EthornellSession` FIFO order, while the ACTIVITY, AUDIO
and DIALOG bits remain unchanged. The pointer moves to the current attached Surface
center, never a stale pointer or letterbox coordinate.

Touch retains single-finger left-click and the separate physical-mouse route. A
two-finger tap emits right-click, and vertical two-finger movement emits wheel events
through `com.core.games.MultiTouchWheelTracker`, shared with the Framebuffer host;
its existing 48 px step, direction and gesture-state rules are reused. The second
finger cancels a pending primary left press or releases an already pressed one. Any
emitted wheel step suppresses the final right-click. CANCEL, out-of-bounds handling
and lifecycle cleanup must not leave a button stuck.

Activity, focus, audio and dialog suspension are independent mask bits. Runtime
Surface/request suspension remains independent. The audio focus request opts in
to pause callbacks when the system requests ducking. Unplug/noisy suspends until
focus is requested on foreground resume. The runtime owns audio output route recovery.
There is no background audio service, IME implementation, file picker or shell intent.

`surfaceDestroyed` closes its generation and blocks until native detach/destroy ACK.
A daemon supervisor independent of the worker terminates **only this pre-verified
`:ethornell` process** if ACK does not arrive. The provisional bring-up fault budgets
are 1.5 s for detach and 15 s for other native commands. They are not measured
performance guarantees: slow-init/present injection tests and real-device measurements
must tune/validate them before release. Fault termination does not promise saved progress.

JNI uses RegisterNatives, bounded standard UTF-8 conversion, shim registry handles,
RTLD_NOW/LOCAL fixed SONAME loading, exact v1 structures, and explicit borrowed window
ownership. `engine/src/main/cpp/ethornell_android.h` is copied byte-for-byte from
`ethornell-rs/platform/android/include/ethornell_android.h`; compare hashes whenever
updating the runtime. ABI v1 retains ndk-context for the isolated process lifetime;
the shim retains one Application GlobalRef across session destroy/create failures,
and releases it only on safe library unload or VM/process teardown.

This implementation and JVM/native builds do **not** establish game compatibility,
16KB-device compliance, API26 runtime loading, release R8 loading, or licensing.
Game-local save import/export is enabled through the fixed `<game>/savedata` user-root
capability; this management scope does not establish commercial-game slot save/readback
or PC-format compatibility. Those runtime behaviors require separate acceptance.

## Opt-in private Debug input-route diagnostics

Native Debug builds alone may enable ABI flags bit1 using an owner-created empty
`files/ethornell_debug/.ethornell-input-trace` file (metadata directory 0700, file
0600; no symlinks). It is checked only at session creation; remove it and start a
new session to disable. Release builds ignore it. No Intent or exported entry
enables this option. The matching Rust host uses bit1 only for targeted input
routing, not full VM/debug_graph traces. `EthornellInputTrace` logs only negotiated
kind1/codes1001,1002/request0 `input_route` and `input_gate` fixed numeric fields,
at most 384 bytes and a shared 64-event session budget; other positive diagnostics
are not printed. Code1002 reads profile-approved guest state after the real 90BC
write without altering guest data.
