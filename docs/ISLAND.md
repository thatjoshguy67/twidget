# Testing Twidget with Island

Build from this checkout using the normal Twidget Android environment.

```sh
./gradlew :app:assembleGithubDebug :app:assemblePlayDebug
./gradlew :island-sdk:testDebugUnitTest :app:testGithubDebugUnitTest :app:testPlayDebugUnitTest
./gradlew :app:assembleGithubRelease :app:assemblePlayRelease
adb -s DEVICE install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

Both debug flavours use the same application ID and signing key. Install one at a time. Keep the existing compatible Island or Essentials installation. No host build or host source checkout is required.

## First connection

1. Open Twidget debug and complete onboarding. Refresh the selected profile. For the other cards, open the posting streak and enable Your Brief in Twidget. Wait for a valid Brief.
2. In Twidget settings open Island. It follows the primary account by default. Select a specific account to pin it. Followers and the streak card are enabled by default. The compact pill and evening reminders start off. Brief starts with a private “Brief ready” preview. Disable “Hide Brief headline” to show the dashboard headline and description while unlocked.
3. In the host open Island → Island apps → Twidget and approve the pairing. Tap the settings gear beside Twidget and verify it opens Twidget’s Island settings directly, including with the dashboard already open. Repeat independently in the other host if desired. A pairing switch in Twidget permits the host to request access. Only paired hosts receive data.
4. Open Island’s Brief overview. Check the spelled-out follower and streak squares and the wide Your Brief card. Switch between Numbers and Words in Twidget’s preview to compare the wide numeric card with the square widget typography. The preview uses cached data and updates with account, pill, card and privacy changes. It does not trigger a refresh or an alert. Check that a visible Brief uses the dashboard’s subject icon. The private variant uses a neutral icon and top-follower Briefs use a community symbol to avoid sharing avatars. Island can override shape and ordering. The pinned host uses half the width after an 8dp gap for a pair of squares. It can promote a lone square to a wide row or use a carousel for three or more squares. On Android 11+ tap Followers to see the exact count, daily change when available and seven local days of observations. Missing and estimated days stay blank. Swipe back and tap Streak to verify the week and best streak. Swipe back and tap Your Brief to open the full activity for that account. The compact follower pill still opens the dashboard. Older hosts may show wide cards or open the launcher.
5. Turn on the compact pill. Compare the abbreviated value with the exact count and signed daily change on the card. No change appears without a real baseline today or yesterday. A new observation crossing a configured follower target requests a five-second peek. Ordinary refreshes stay quiet.
6. Choose an evening reminder time while a streak is active and there is no original post today. Keep Island running. Expect one short alert when coverage includes today, is complete and less than 15 minutes old, and the network is validated. Verify silence after posting and refreshing activity, on incomplete coverage, offline, and on a second bind that day. Check midnight and timezone changes.
7. Switch accounts, remove a test account, turn off individual cards and disable Brief. Verify old data disappears. Revoke one host in Twidget and check that the other remains connected. To reconnect, allow pairing in Twidget and toggle Twidget off and on in the host. Also check revocation from the host.
8. Test process recovery by terminating only the debug process on a test device and letting the host reconnect. Force-stop may require manually opening Twidget. Verify no duplicate alert. Check both Fold8 displays, dark and light themes, power saver, lock and unlock. Inspect the lock screen with the private preview enabled.

## Implementation

The source module is vendored from [Essentials island-sdk at 6bab48e](https://github.com/sameerasw/essentials/tree/6bab48e215a2dfc7fcc641a6d15fb9b656706da5/island-sdk). See the [provider guide](https://github.com/sameerasw/essentials/blob/6bab48e215a2dfc7fcc641a6d15fb9b656706da5/docs/ISLAND_PROVIDERS.md) and [MIT licence](../island-sdk/LICENSE). The local build uses AGP’s built-in Kotlin, JVM 17, SDK 37.2, minSdk 26 and upstream Gson 2.14.0. The SDK consumer rules preserve the AIDL and JSON classes. Local changes filter sends by current grant and allow a single revoked host to be cleared and detached. No Compose module is included.

On Android 11 and later the service supplies native Android views inside host-requested card surfaces. The host controls dimensions, clipping, order and taps. The provider renders a bounded snapshot for transitions and uses static artwork in power saver. Surface ownership and snapshot delivery are scoped to the verified calling host. Hosts that ignore custom drawing still get the native templates. Followers and Streak use Island’s Brief pages with no direct tap action. Your Brief retains its direct action. On older Android versions both metrics open the dashboard.

The service observes local stores only while bound. A shared timer handles day boundaries, follower expiry after 24 hours and the evening slot. In the first 15 minutes after the chosen time it may make one stale-cache refresh per account and local day through ActivityClient. There is no polling, alarm or persistent work. A sleeping or disconnected host can miss the slot. Brief uses only the existing presentation. Host rendering, ordering, rate limits and tap support depend on the installed host version.
