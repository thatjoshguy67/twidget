# Changelog

All notable changes to Twidget are documented here.

## [Unreleased]

## [1.4.0-beta.4]

Beta 4 makes it quicker to add accounts, switch your main account and import X Analytics.

### Accounts

- Long-press a profile in Top followers to add it to Twidget.
- Long-press an account in the navigation rail to import X Analytics, open account settings or remove the account from Twidget.
- In Accounts, swipe right towards the yellow star to set your main account. Swipe left towards the red bin to remove an account. Twidget asks you to confirm before removing it.
- When you add an account, Twidget checks more than one source if needed. You can keep shared history off.
- If Twidget can’t find a handle, it can suggest a close spelling from X or your saved Top followers. Check the photo, display name and handle before you choose. You can still report connection problems.

### Dashboard and widgets

- New dashboards put your follower count, posting streak and Top followers near the top. Reset your layout to try it on an existing account. Your saved layout stays as it is until you reset it.
- If recent posts won’t load, Twidget can use original posts saved on your device to confirm your posting streak, even on the first check.
- On One UI, see-through widgets set to System now choose light or dark text to suit your wallpaper and update when you change it. Thanks, @fahadalijaved!

### Notices

- After any upcoming preview, you’ll see the latest beta if you’re on a beta, or the latest stable release if you’re on stable. Your version and older releases follow. If you’re on the latest version, you’ll see it once.
- Headings and bold text are heavier so you can scan release notes more easily.

## [1.4.0-beta.3]

Beta 3 focuses on keeping your account, posting streak and Brief up to date when a data source has trouble.

### Accounts and Dashboard

- Enter your @handle as usual. If FxTwitter can’t find your account, Twidget can now use vxTwitter to find and verify your profile.
- When FxTwitter is unavailable, Twidget can also use recent public posts from vxTwitter to update your posting streak and weekly interactions. If there isn’t enough history to confirm a reset, you’ll keep your last known streak.
- Top Followers can show the last completed ranking while the server asks Twidget to wait before refreshing.
- Remove buttons now stay inside cards in Edit Mode, even on narrow screens.

### Your Brief

- The widget and Dashboard card now stay in sync with your Brief when you reopen it or refresh your stats. This fixes cases where both said your Brief was unavailable even though you could read it.
- Twidget can ask your AI provider to complete an incomplete response and retry a temporary failure. When you hit a usage limit, it waits before trying again.
- Animated dots stay visible around Dashboard and Brief cards without covering the top edge of cards and chips.

### Settings and problem reports

- Keep your place in the About credits when you fold or unfold your phone.
- Problem reports now suggest a more specific title that you can edit. Optional diagnostics include more detail about retries and recovery.
- If you opt in to sharing media publicly, eligible reports can go straight to GitHub. Other moderation checks still apply.

## [1.4.0-beta.2]

Beta 2 brings One UI Sans Flex to Twidget, adds interactive charts and makes it easier to report a problem right from the app.

### One UI Sans Flex

Say hello to **One UI Sans Flex**. It adjusts the width of letters and numbers to fit your cards, so even big counts stay readable.

New installs use One UI Sans Flex by default. Updating keeps your current font. Follow the orange dots to **Settings → Appearance → App font** to try One UI Sans Flex.

We’re still fine-tuning the font. If you spot any awkward spacing or clipped text, please send us a screenshot.

### Dashboard and charts

- Likes are now purple in **Engagement mix**, and even a single repost gets a visible segment.
- The **Followers** card now shows the past week as a blue line with a soft gradient underneath. Tap or slide across the chart to see your follower count for each day.
- Add the new **Unfollows** card in Edit Mode to see daily losses. Tap or slide across the bars to check the figures. Estimates show the dates they cover, and striped gaps mark days with no data.
- Expanded stat cards now show a small trend line beside the main figure. Tap or slide along the line to check individual values.
- You can now resize **Following**, **Posts** and **Profile likes** in Edit Mode. They stay wide until you shrink them, and Twidget remembers your choice for each account.
- New labels distinguish replies you sent from replies you received. The likes per post card also shows how many posts went into the average.
- Fixed cards jumping when you switched layouts mid-animation and the card drawer getting in the way of editing.
- Posting streaks now count original posts separately from replies. The expanded **Posting streak** card and Your Brief both show your personal best and the past seven days. A green tick means you posted, a grey cross means you didn’t, and an empty ring means activity data is unavailable.
- If part of the dashboard fails to refresh, Twidget tells you which section needs another try.
- Fixed repeated **Top followers** alerts when the same person stayed at #1 across scans.

### Haptics and widgets

- Twidget now uses different haptic feedback as you pick up, move and drop dashboard cards. Thanks to @evowizz for his [research into MSDL haptics on Android](https://evowizz.dev/blog/android-haptics).
- The new **Haptics intensity** slider in **Settings → Appearance** has four levels. **System** is the default. Slide down to **Minimal** or **Off**, or up to **Expressive**.
- **Expressive** adds longer, more playful haptics. You’ll feel taps speed up as you hold a dashboard card and a little bounce when you drop it, for example.
- Widget settings show only the selected account. Tap it to choose **Follow main account** or pin the widget to a specific profile, including your current main one.
- Widget previews better match the rounded corners on your home screen. Widgets also size themselves more reliably when first added.
- Fixed Material follower widgets showing a translucent background on Android 12 and later.

### Your Brief and Tweet Reviews

- Updated the backgrounds in Your Brief and let more of the colour show through the cards. Your Brief also keeps your place when it refreshes.
- Cleaned up animations and restored natural spacing in Tweet Review excerpts.
- AI settings explain when Your Brief runs on your device. Saved Tweet Reviews show which cloud provider wrote them, even after you switch providers.
- Reviews distinguish missing counts from zero. If the quote count is missing, you’ll still see likes, replies and reposts without a misleading total.
- Fixed an issue that could save a review to the wrong account when you switched profiles during a refresh.
- ChatGPT sign-in now tells you when it times out. You can retry a failed Gemini Nano download from Settings.

### Accounts and analytics

- Fixed a setup issue that could tell you a valid account didn’t exist. Adding another account now has its own confirmation.
- Before deleting saved stats, you’ll see which account you’re clearing and what stays on your device.
- Fixed cases where removed accounts reappeared after a refresh or removing an old username cleared the renamed account.
- X Analytics imports show the account, date range and whether your data will stay on your device or be shared. Twidget checks the account again before saving and preserves days with zero follows or unfollows.

### Report a problem

Open **Settings → Report a problem** or start a report directly from an error message. After a crash, you can review the details the next time you open Twidget.

You can attach a screenshot or video and choose whether to include app logs. Reports may appear on public GitHub issues, so check for personal information before sending. [Learn how reports are handled](https://tjg.gg/blog/twidget-privacy-policy#reporting-a-problem).

### Languages and other improvements

- Fixed release previews in **Notices** changing width while you read them.
- Twidget and its widgets are now available in Vietnamese. Thank you, @hoanghuysoft!
- Refreshed the follower list filters and the font tip. Thanks, @aaronthetechie1!
- GitHub updates now catch incomplete downloads before installation. Cancelling a download is also more reliable.

## [1.4.0-beta.1]

A redesigned dashboard, smarter insights and new ways to see your profile data. An update worthy of jumping straight to v1.4.0! Here's everything new.

### Dashboard and analytics

The dashboard is completely reworked, with an all new layout and refreshed card designs. This should mean a better experience for a wide range of screen sizes.

- Rearrange and resize dashboard cards, with separate layouts for each account. Because different profiles may prioritise different types of data.
- Press and hold a card to enter Edit Mode, resize a card, to add and remove cards, and rearrange cards.
- Drag cards from the catalogue into the dashboard, with edge scrolling and haptic feedback while rearranging.
- Made a mistake? You can now undo changes, to bring it back to how it was before.
- All cards are designed to fit in a new grid system. The layout of these cards can adapt based on your screen size. So a phone can view two columns, and a tablet four. Foldables are also optimised.
- Added all new cards, like Engagement Mix, Follower count and Original vs Replies.
- Older cards also got improvements. Follower graph shows unfollows, ratio cards get new comparison design, and stat cards can be expanded to show additional info.

### Tweet Report

A new AI powered feature, Tweet Reviews can give you feedback on your posts. See post stats, audience reception, see what worked and what can be improved.

- Compare a tweet against your other recent tweets, and get rankings.
- View a tweet's stats, like impressions, engagements, likes, etc...
- Get insights into how your tweet performed, how it could be tweaked to perform better.
- Uses data from the open source X algorithm to inform its results.
- Check in at regular intervals on a tweet to see how its performance adapts over time.
- Distinguish posts, replies and threads in the review list. Discover standout replies against their own reply baseline, or choose to show all replies.

**This feature requires a cloud AI provider.** It's too demanding for a local model.

### Your Brief

Your Brief got a massive facelift, with new card designs, dynamic backgrounds, rich insights and more options.

- Use your ChatGPT subscription to power features like Tweet Review, as well as Your Brief rankings.
- You can also use an OpenAI API key, as well as the existing Gemini API option.
- Improved reliability and support for on-device Gemini Nano, for Your Brief rankings and card descriptions.
- Add insights for audience momentum, conversations, content patterns, weekly recaps, hashtags and posting experiments, with supporting charts and figures.
- Added dynamic backgrounds that adjust based on the time of day. They animate, and look stunning. The review and analytics import screens share the new animated materials.
- Adapt posting-window guidance to whether the account’s stronger posting window is upcoming, open or past, using measured views from comparable-age tweets.
- Cards can refresh independently without forcing an entire regeneration.
- Your Brief can regenerate itself when you open Twidget, reducing how long you're staring at a loading screen.
- Added a new Dynamic widget style, with a background gradient that adapts throughout the day. Has adjustable opacity, with blur on One UI devices.

### Appearance

Twidget gets a One UI 9.5 refresh.

- Updated drawer implementation to newer floating style.
- Added outline effects to SESL elements, like floating toolbars, buttons, dialogs, etc... (You can turn those off in Settings > Appearance if you prefer)
- Change the app's icon to one of three styles, with more coming in the future.

### Languages, widgets and other stuff

- Added Spanish, Catalan and Dutch alongside English, German and French. Complete resource coverage for the supported languages, including diagnostics and failure messages. Thanks to @wigettagaming for Spanish and Catalan, and @DaManMikeyschool for Dutch!
  Preserve regional number/date conventions and let translated buttons wrap.
- Add Settings → Widgets with previews and separate defaults for Followers, Your Brief and Samsung lock-screen widgets.
- Celebrate reached account goals once per target with a short blue/silver effect that respects reduced motion.

- Discontinued the scheduled tweets feature, as it was added to the main X app recently.
- Removed the tweet composer, Buffer connection, scheduling cards and generated tweet rewrites. You can do this directly in the X app now, so Twidget can be more focused on data insights.

### Contributors

- Thanks to @aaronthetechie1 for German translations and onboarding/animation work, @wigettagaming for Spanish and Catalan, and @DaManMikeyschool for Dutch localisation and Gemini Nano fixes.

## [1.3.1-beta.1] - 2026-10-15

A bigger change to Top Followers, safer handling when an X account changes its
@handle, and setup animations inspired by Samsung's setup wizard. This beta also
brings a new home for widget settings and a smaller app. These changes are since
stable 1.3.0.

### Top Followers

Top Followers now uses activity to decide which accounts need automatic scans.
Keeping running costs down helps keep Twidget free and open source, with no
paywall.

- Full scans now run weekly by default. Automatic scans pause after seven days
  without Top Followers activity for that account.
- When you come back, the bridge returns cached rankings immediately, then
  checks whether a refresh is due. You can see the saved results while waiting
  for a new scan.
- Reduced repeated storage writes by limiting how often activity is saved and
  combining pending saves.
- Rankings may update less often or be slightly less accurate or complete than
  before. Please tell us how this works for you through
  [GitHub issues](https://github.com/thatjoshguy67/twidget/issues), especially if
  the results seem stale or incomplete.

### When an X handle changes

When someone changes their @handle on X, Twidget can now follow the same account
and carry its data over to the new name. Profile sync saves X's permanent account
ID and uses it to find the account's current handle if the old one disappears or
is reused by someone else.

- Keep account history, widgets, goals, streaks, imported analytics, cached
  rankings, and scheduled posts together under the new handle.
- To update a handle yourself, open **Settings → Accounts**, long-press the
  account, and choose **Change handle**. Use this when automatic detection cannot
  find the change, including older accounts with no saved account ID. The dialog
  warns you to make sure the new handle belongs to the same person for accounts
  saved before identity tracking.
- Where an account ID is saved, Twidget blocks a move to a different person's
  handle. If the new handle already has local data, the change is also blocked
  and existing data is kept. Even leftover goals or cached data count as a
  conflict; accounts are not merged automatically on your device.
- With shared history enabled, verified history and follower rankings can move
  on the bridge too. Transfers are queued and retried if you are offline. Older
  bridge records without a saved account ID need an administrator-verified
  transfer; changing the handle locally does not automatically move those records.

### Smaller app

- **About 10% smaller app.** The universal APK is 9.9% smaller than 1.3.0, and the
  estimated Play download on a typical phone is about 11.6% smaller. Most of the
  saving comes from a much smaller bundled Google Sans Flex font and artwork
  converted to WebP, even with new widget previews added.

### Widgets and customisation

- Added **Settings → Widgets**, with device previews and separate defaults for
  Followers, Your Brief, and Samsung lock screen widgets. Add a home screen
  widget directly from its card.
- Swipe between One UI and Material styles in the widget editor, with live
  previews and smoother wallpaper transitions.

### Setup and animations

- Brought setup closer to the style of Samsung's setup wizard, with blurred
  letter-by-letter title reveals, matching haptics, and a spring entrance for
  the main button. A visible back button appears after the welcome screen.
- Added animated titles to About and a blue heading sweep and staggered summary
  reveal to Your Brief.

### Other changes

- Notices now groups Upcoming, Latest version, and Older releases, with shorter
  summaries and clearer version labels and beta badges.
- Made scheduling bulk actions more responsive when pinning, duplicating,
  deleting, or restoring posts.
- Cleaned up the dashboard header: the expanded header now shows just when you
  last synced, and your @handle appears in the collapsed toolbar instead of both
  being squeezed into one line.
- Show saved dashboard cards immediately on launch while refreshing quietly in
  the background.
- Fixed Gemini Nano being unavailable on Play and GitHub release builds.

### Contributors

- Thanks to [aaronthetechie1](https://github.com/aaronthetechie1) for the
  animations, onboarding changes, and German follower-widget wording.
- Thanks to [SadLinusGuy0](https://github.com/SadLinusGuy0) for widget settings,
  dashboard improvements, account-handle migration, optimisations, and fixes.

[1.3.1-beta.1]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.3.0...twidget-v1.3.1-beta.1

## [1.3.0] - 2026-10-10

One UI 9 throughout the app, a dashboard you can make your own, and widgets that
fit your device. This is the stable release of the 1.3.0 beta changes, with French
localisation and the latest fixes included. These changes are since stable 1.2.1.

### One UI 9 and app appearance

- Rebuilt the interface on SESL9, with floating toolbars, softer cards, scrolling
  fades, and layouts that adapt to phones, tablets, and foldables.
- Reorganised Settings into smaller categories, including a dedicated Appearance
  page for app fonts, widget defaults, and light, dark, or system themes.
- Choose One UI Sans, Google Sans Flex, or the system font for the app separately
  from your widget font. Headings, charts, dialogs, and controls follow your choice
  while respecting device text scaling.
- Refined the welcome screen, privacy links, API-key dialog, and tablet toolbars.
  Fixed clipped notices, shadows, and drawer clearance above system navigation.

### Your dashboard

- Press and hold a card, or tap Edit dashboard, to rearrange your dashboard.
  Cards animate into edit mode with soft shadows and haptic feedback.
- Added a grouped card picker with live previews. Hold a preview to drag a new
  card directly into position on your dashboard.
- Improved half-width card placement, drag autoscroll, and transitions when
  dropping cards or leaving edit mode. Card navigation stays disabled while editing.
- Refined metric and streak cards, including a personal-best streak state,
  clearer chart labels, and headings that fit smaller cards.

### Home screen widgets

- Added One UI and Material 3 Expressive styles for follower and Your Brief
  widgets. Defaults follow your device; customise the style, font, platform logo,
  and theme per widget or in Appearance settings.
- One UI widgets keep their opacity and blur controls. Material widgets use
  wallpaper colours and Google Sans Flex, with an optional contained username.
- Improved follower typography, wrapping, spacing, and baselines across widget
  sizes. Counts make better use of the available space when resizing.
- Made resizing quicker and more accurate, and kept artwork within Android's
  bitmap memory limit to avoid oversized widget updates.
- Improved positive and negative delta contrast on dark and wallpaper-coloured
  backgrounds. Compact platform icons now scale with the count rather than
  dominating when long numbers shrink.
- Updated widget picker previews and fixed configuration-preview flicker,
  opacity controls, logo updates, and automatic theme changes.

### Your Brief, languages, and follower rankings

- Added French throughout the app and widgets, including dates and follower
  counts written in words. Improved language selection on older Android versions.
- Corrected one-day streak wording in English, German, and French. German Brief
  copy now uses native noun capitalisation and clearer restart wording, and compact
  summaries preserve the difference between an active streak and one to restart.
- Improved Brief fallback and goal wording, and simplified the Gemini API-key
  dialog with an inline privacy link and clearer actions.
- Limited tall tweet images while preserving shorter images' proportions. Your
  Brief now lets you scroll through all photos in a tweet.
- Improved remote Top Followers scans, ranked browsing, search clearance, and
  the return-to-top action.
- Thanks to [Dy (evowizz)](https://evowizz.dev/) for the French localisation and
  build improvements, and [Aaron the Techie](https://x.com/aaronthetechie) for German.
  Dy now has a personal thank-you in About, with his avatar and website link.

### Scheduling, imports, and feedback

- Paste images from the clipboard into the tweet composer. Refined thread
  reordering and added haptic feedback for selection, saving, scheduling, and errors.
- Added clearer feedback to manual refreshes and improved app haptics, with
  waveform fallbacks where hardware primitives are unavailable.
- Improved X Analytics imports when export and history timestamps differ slightly.
  Import failures show clearer count comparisons and retry guidance.
- Added native One UI snackbars for scheduling feedback and made chart-estimate
  tips dismissible across refreshes, accounts, and app restarts.

### Distribution and maintenance

- Prepared the Google Play distribution without the APK updater or its install
  permissions. GitHub builds retain download notifications and pause, resume,
  and stop controls for app updates.
- Fixed beta version-code ordering, duplicate update downloads, and update
  actions that remained unavailable after a release was detected.
- Modernised the build with AGP 9.4.1, Gradle 9.8, and a shared build-logic module.
  Target SDK is now 37; minimum support remains Android 8.0 (API 26).
- Updated bridge dependencies to address reported security issues.

[1.3.0]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.2.1...twidget-v1.3.0

## [1.3.0-beta.4] - 2026-10-02

A smoother dashboard editing experience, a new card picker, and more refinements
to home screen widgets, typography, and Your Brief. These changes are since beta.3.

### Dashboard editing and card picker

- Press and hold a card to enter edit mode, with a subtle press animation and
  haptic build-up. You can also use the new Edit dashboard button at the bottom
  of the list.
- Cards shrink slightly and gain soft shadows in edit mode, with smooth
  transitions when entering and leaving. Releasing a dragged card gives it a
  gentle bounce.
- Improved rearranging, especially for half-width cards, and made edge scrolling
  more reliable while dragging up or down the dashboard.
- Replaced the add-card dialog with a drawer of grouped card previews. Categories
  open and close together in an accordion animation, with available-card counts
  and disabled states when everything has been added.
- Press and hold a preview to drag a new card straight onto the dashboard and
  choose its position. The picker adapts to phones, tablets, and foldables.
- Disabled card navigation and other content actions during editing, while
  keeping remove controls available.
- Refined preview shadows, rounded corners, remove controls, and scrolling fades.
  Improved editing performance and shadow visibility in dark mode.
- Fixed toolbar jumps between normal and edit modes, and kept the tablet toolbar
  floating when opening its overflow menu.

### Haptic feedback

- Added quick-rise feedback when opening Your Brief and on the welcome and final
  onboarding steps.
- Use supported haptic primitives, with waveform fallbacks for devices that do
  not support an effect. Hold feedback waits briefly before starting so scrolling
  can cancel it.
- Added a Haptics page in Debug settings to preview app effects and individual
  primitives, plus a Force waveforms toggle for comparison.

### Home screen widgets

- Improved follower text fitting, emphasis, spacing, and baselines across widget
  sizes and font choices. Counts make better use of the space when resizing.
- Further reduced rendering work during resizing for a quicker response.
- Added an optional contained username for Material widgets and refined widget
  proportions and footer logo sizing.
- Updated widget defaults in Settings to match the individual widget settings.
  Fixed wallpaper-preview flicker, scrolling, and native control sizing.

### Cards, Your Brief, and other fixes

- Refined dashboard metric and streak cards, including a new personal-best
  streak state and colours that adapt to light and dark mode.
- Capped tweet-image height in the dashboard and Your Brief, cropping tall images
  while preserving the aspect ratio of shorter ones. Your Brief now lets you
  scroll through every image in tweets with multiple photos.
- Made chart deltas and scale labels follow the selected app font, and fitted
  long small-card headings onto one line.
- Improved Top Followers browsing with a rank-aware fast scroller, better search
  clearance, and a more reliable return-to-top action.
- Added native One UI snackbars for scheduling feedback and corrected widget
  logo updates while preserving individual widget choices.
- Updated English and German wording and patched bridge dependencies flagged by
  the security audit.

[1.3.0-beta.4]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.3.0-beta.3...twidget-v1.3.0-beta.4

## [1.3.0-beta.3] - 2026-09-25

New home screen widget styles, faster resizing, and refinements to typography,
Your Brief, updates, and onboarding. These changes are since beta.2.

### Home screen widgets

- Added One UI and Material 3 Expressive styles for follower and Your Brief
  widgets. One UI is the default on One UI devices; other Android skins default
  to Material. Switch styles per widget or set defaults in Settings → Appearance.
- One UI keeps its opacity, blur, and One UI Sans styling. Material uses fully
  opaque wallpaper colours and Google Sans Flex, with font, logo, and
  light/dark/system choices still available.
- Lightened Material widget backgrounds in dark mode and made widgets follow
  device theme changes without needing a tap or app refresh.
- Refined Google Sans Flex weight, width, roundness, and emphasis. Follower hero
  text makes better use of the available space, platform logos are smaller and
  aligned with the handle, and larger widgets use rounded, condensed deltas.
- Made resizing faster and more accurate by following the launcher's allocated
  size, reusing text-fitting work, and discarding outdated renders.
- Corrected Your Brief spacing and dial artwork, and allowed long strip
  headlines to wrap beside the icon.
- Rebuilt widget picker previews to match the device's native widget style and
  current theme, including the correct fonts, logo colours, and Brief layout.
  Removed the oversized 4×4 and 4×6 picker entries.
- Fixed widget settings previews, appearance row separators, and the opacity
  slider's initial position when switching from Material to One UI.

### App appearance and Your Brief

- Refined Google Sans Flex throughout the app, including headings, setting
  labels, and toggles, while preserving the device's text scaling.
- Redesigned the Gemini API-key dialog with shorter copy, an inline privacy
  link, a clearer input field, and separate Cancel and Save actions. Longer
  content scrolls while the actions remain accessible.
- Added German translations for the redesigned dialog and more Brief diagnostic
  text, and corrected German verified-follower goal wording. Thanks to
  [Aaron the Techie](https://x.com/aaronthetechie) for the Brief translations.
- Refreshed the first-launch welcome screen and matched its privacy link to the
  app accent colour.

### Imports, updates, and distribution

- Improved X Analytics imports to allow small differences between export and
  saved-history update times. Import failures now show clearer count comparisons
  and guidance for choosing a file or retrying.
- Added update download notifications with progress and pause, resume, and stop
  controls, including live updates on supported Android 16 devices.
- Prevented duplicate update downloads, kept detected updates immediately
  actionable, and centred the About-page loading spinner.
- Corrected Google Play beta version codes so newer betas can upgrade existing
  installs, separated upload builds from validation builds, and kept APK-updater
  permissions out of the Play distribution.

[1.3.0-beta.3]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.3.0-beta.2...twidget-v1.3.0-beta.3

## [1.3.0-beta.2] - 2026-09-20

A small follow-up to beta.1, fixing the toolbar and dashboard issues reported
since that build.

### Fixes since beta.1

- Fixed missing backgrounds behind the floating back and drawer buttons in
  beta/release builds, including the issue reported on Pixel devices.
- Replaced the large chart-estimate notice with a native tips card and shorter
  wording. Tap **Got it** to dismiss it; it stays dismissed across refreshes,
  app restarts, and accounts.
- Fixed clipped dashboard notice text, including the private-account notice.
- Added English and German wording for the dismissible chart tip.

[1.3.0-beta.2]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.3.0-beta.1...twidget-v1.3.0-beta.2

## [1.2.1] - 2026-09-13

A localisation patch. German now covers the rest of the app, and the repo has
a guide for adding more languages.

- **German localisation.** Brief cards, summaries, and goal copy now follow
  the app language. So do notifications, dashboard insights, and the
  milestone, streak, and Top Followers screens. Widget deltas and the update
  notification were tightened, widget language says **App default** instead
  of system default, and changing language rebuilds Brief as well as the
  widgets. Thanks again to [Aaron the Techie](https://x.com/aaronthetechie).
- **Localisation docs.** [`docs/LOCALISATION.md`](docs/LOCALISATION.md) and
  `scripts/translations.sh` explain how to add a language, keep Android and
  Brief copy in sync, and check what is still English-only.

[1.2.1]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.2.0...twidget-v1.2.1

## [1.2.0] - 2026-09-12

Make Twidget more personal with Your Brief, new ways to follow your progress,
and colours that match your style. This update also brings German language
support, richer follower rankings, and more reliable scheduling.

### Your Brief

- **Your account, at a glance.** Meet Your Brief, a personal overview of account
  changes, tweet performance, milestones, and scheduled posts. The most relevant
  insights appear first, with actions to help you decide what to do next.
- **Choose what matters to you.** Toggle content categories on or off in
  Your Brief settings. Your next Brief reflects your activity, with clearer summaries,
  follower context, and progress towards your goals.
- **Runs on-device.** On supported devices, Gemini Nano can refine the wording
  on-device. You can also use Gemini Cloud with your own API key from Google AI Studio.
- **A Brief for your home screen.** Add the new Your Brief widget in a variety
  of sizes, with the same customisation as the Followers widget. Choose One UI
  Sans or Google Sans Flex, with text that adapts to the space available.

### Goals, streaks, and history

- **See your next milestone.** Set goals from the dashboard and follow your
  progress towards each target. Enter your own follower goal or choose a preset.
- **Keep your posting streak going.** A new daily streak card tracks consecutive
  days with original posts, rewarding consistent activity.
- **Explore more of your history.** Open expanded charts and view longer time
  ranges as your account history grows.

### Your Top Followers

- **Explore your follower rankings.** Browse, search, and filter your entire
  follower list from the dashboard, with smoother scrolling and clearer refresh
  and rescan options.
- **Keep rankings up to date.** With shared history enabled, requested scans can
  run on the Twidget bridge and refresh daily, even while your phone is offline. Receive
  a notification when a new follower enters the highest-ranked results.
- **More ways to scan.** Use your own compatible official X API credentials for
  follower scans, alongside TwitterAPIs. Bridge scans retain progress and let
  opted-in users tracking the same account reuse completed results.

### Colours and widgets

- **Match your device's colour palette.** On One UI 4.0+, Twidget's UI will adapt
  to your device's colour palette, letting you have a consistent look and feel
  with the rest of your phone. Other Android skins, and custom colour palettes,
  coming in a future release.
- **More readable widgets.** Follower and Brief widgets have improved font
  weights, spacing, and text wrapping across narrow, tall, and compact layouts.
- **Better use of larger screens.** Your Brief arranges cards in independent
  columns on tablets and foldables, with refined dashboard spacing and layouts.

### German language support

- **Use Twidget in German.** Choose your app language in Settings, or select a
  language for individual widgets. German text, number formatting, and dates
  are supported across more of the app. Thanks [Aaron the Techie](https://x.com/aaronthetechie) <3
- **Localisations welcome.** If you want your language represented in Twidget,
  feel free to contribute!

### Scheduling

- **Clearer publishing status.** Overdue Buffer posts now show **Awaiting
  confirmation** until Buffer reports the result. They stay out of upcoming
  Brief content while remaining cancellable and continuing background checks.
  Successful publications and publishing errors trigger the appropriate
  notification. Records saved by older betas are rechecked too.
- **Easier composing.** Scheduled posts have richer link previews, and thread
  composition controls and interactions have been refined.

### App updates

- **Know when an update is ready.** Twidget checks for updates in the background
  every six hours. Update notifications show the available version and offer
  **Remind me later** and **Install now** actions.
- **Easier-to-read release notes.** Paragraphs and lists now wrap naturally,
  with properly aligned continuation lines.

### Other improvements

- Clearer tweet performance explanations, with quote tweets and retweets
  reported separately and less repeated follower-change text.
- More reliable Brief loading, saved summaries, and on-device model selection,
  including useful summaries when AI is unavailable.
- Improved goal editing, icons, and light and dark appearances throughout the app.

[1.2.0]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.1.1...twidget-v1.2.0

## [1.2.0-beta.2] - 2026-08-09

The second Twidget 1.2 beta makes Your Brief more consistent and useful, reconciles
Buffer posts after their scheduled time, improves widget typography, and adds
proactive update and Top Followers notifications.

### Added

- Added six-hour background update checks with a notification that shows the
  available version and offers **Remind me later** and **Install now** actions.
- Added a Google Sans Flex option to the Your Brief widget alongside
  One UI Sans.
- Added background bridge syncing for opted-in Top Followers rankings and a
  notification when a new follower enters the highest-ranked results.

### Changed

- Your Brief now writes sentence-case dashboard headings, expanded-page titles,
  grammatically correct subheadings, and a separate concise description for
  the dashboard card and home-screen widget.
- Refined Your Brief cards with clearer follower context, correctly routed schedule
  and composer actions, exact goal progress and remaining-follower copy, and
  more useful names and explanations for posting and scheduling guidance.
- Prioritized tweet insights by engagements, impressions, likes, quote tweets,
  and retweets; quote tweets and retweets are now reported separately instead
  of being combined as shares.
- Changing Your Brief content categories now regenerates the next brief and excludes disabled categories and their schedule data from the refresh.
- Reworked Your Brief and Followers widget typography with accurate variable-font
  weights, improved heading spacing, responsive two-line descriptions,
  body text on narrower tall widgets, and vertically centred one-row layouts.
- Moved follower-change context out of the chart card so the page summary and
  follower card no longer repeat the same sentence.
- Improved Top Followers refresh, rescan confirmation, empty-state guidance,
  bridge-backed daily ranking updates, and server/client sync behavior.

### Fixed

- Scheduled Buffer posts are now treated as published once their scheduled time
  passes, moved below upcoming posts and drafts, and removed from upcoming Brief
  content unless Buffer reports a real publishing error or the post is known not
  to be live.
- Fixed follower-goal editing so typed values work with or without grouping
  commas and do not have to match one of the picker presets.
- Fixed release-note Markdown so source-wrapped paragraphs and list items flow
  naturally, with continuation lines aligned beneath the list text.
- Fixed truncated or repetitive Brief summaries, including singular follower
  grammar, and kept dashboard/widget descriptions to a useful two-line length.
- Raised debug-build version codes above the corresponding beta build so debug
  APKs can be installed over the latest beta without a downgrade error.

[1.2.0-beta.2]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.2.0-beta.1...twidget-v1.2.0-beta.2

## [1.1.1] - 2026-07-26

Twidget 1.1.1 moves scheduled publishing to Buffer, makes Top Followers scans
more resilient and accessible, and improves onboarding and adaptive layouts
across phones, tablets, and launchers.

### Added

- Added an included, rate-limited TwitterAPIs trial for one Top Followers scan
  per account each day. Personal keys in Advanced settings take priority and
  remove Twidget's daily limit.
- Participating shared-history installs can reuse trusted completed Top
  Followers rankings when the same account is added elsewhere.
- Added a dedicated onboarding permissions step for notifications and exact
  reminders before account setup.
- Buffer drafts and scheduled posts can attach local images and videos, with
  Twidget securely hosting the media before Buffer publishes it.
- The native composer now uses Android's active keyboard for spell checking,
  autocorrection, and word suggestions.
- Drafts can be pinned with quick actions, a long-press context menu, and bulk
  pin, unpin, and delete selection mode.
- Added initial Samsung Modes and Routines support for refreshing Twidget
  statistics on compatible Galaxy devices.

### Changed

- Replaced Postpone cloud scheduling and API-key onboarding with Buffer OAuth,
  encrypted refresh-token rotation, connected X-channel mapping, and
  Buffer-backed draft and schedule syncing.
- Long-running Top Followers scans now continue as foreground work after the
  app leaves the screen and show progress through Android Live Updates on
  supported devices.
- Redesigned scheduled-post cards with clearer dates and actions, more readable
  post text, and responsive media thumbnails.
- Kept the shared-history choice in initial onboarding only, so adding another
  account cannot accidentally change the install-wide privacy setting.
- Reorganized the Android source tree for clearer feature ownership and easier
  maintenance.
- Prepared Play Store distribution with Android 16 targeting and signed App
  Bundles for debug, beta, and stable release workflows.

### Fixed

- Hardened Buffer request throttling, media synchronization, refresh-token
  handling, and background schedule updates.
- Buffer publishing now sends a confirmation after a successful post and a
  detailed notification when publishing fails.
- Buffer refreshes now preserve per-item media added to X threads and use
  Buffer thumbnails for reliable in-app previews.
- Made Top Followers scans resumable and more reliable when the app is
  backgrounded or interrupted.
- Restricted shared Top Followers ranking publication to authenticated,
  server-side publishers so public clients cannot replace cached results.
- Kept Scheduling scoped to the account selected in the drawer, including
  queue filtering, Buffer channel selection, and newly composed posts.
- Limited imported scheduling media to 100 MiB and delete partial private
  copies when a provider omits or misreports the file size.
- Prevented cancelled Top Followers scans from committing an in-flight page,
  promoted scans to foreground work immediately, and validated nonexistent
  handles during onboarding.
- Improved adaptive dashboard layouts, chart spacing, widget sizing, and
  blank-state handling across phones, tablets, and non-One UI launchers.

[1.1.1]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.1.1-beta.2...twidget-v1.1.1

## [1.1.0] - 2026-07-14

Stable release of Twidget 1.1, bringing scheduled publishing, richer analytics, release notices, and more reliable widgets across launchers.

### Added

- A complete scheduling workspace with calendar and agenda views, local reminder notifications, Postpone integration, drafts, account mapping, and recovery after reboot.
- A native One UI composer for single tweets and threads, including media attachments, camera capture, date and time selection, character limits, a dedicated Draft action, and publish checklists.
- Detailed X Analytics CSV imports covering followers, impressions, engagements, likes, bookmarks, shares, replies, reposts, profile visits, posts, video views, and media views.
- Import validation against trusted snapshots, honest gaps for unavailable data, diagnostic rejection messages, and blending of verified imports into dashboard cards and averages.
- Configurable analytics cards and range-aware insights surfaced directly on the dashboard.
- An in-app Notices feed backed by GitHub Releases, with prerelease labels, offline caching, unread indicators, changelog previews, and full in-app release notes.
- Automatic update checks when the app launches, respecting the selected stable or beta release channel.
- Pull-to-refresh on the About page to immediately recheck the selected update channel.
- Debug builds now expose a debug-only update channel backed by the latest successful, production-signed CI build, using public sidecar metadata that does not consume the GitHub API quota.

### Changed

- Scheduling now uses native One UI calendar, card, switcher, pop-over, floating-toolbar, and composer patterns throughout.
- The composer header is shorter, with a plain Draft action beside the contained Save action.
- Analytics remain embedded in the dashboard; the redundant standalone Analytics page and drawer entry were removed.
- Notices are now a toolbar action with an orange unread dot; redundant drawer and About-page entries were removed.
- Home-screen widgets render to the exact launcher-provided size while preserving artwork proportions, including on non-One UI launchers.
- Private-account analytics now explain their limited availability instead of presenting incomplete data without context.
- GitHub release workflows now place these human-written notes before generated commit and pull-request links.

### Fixed

- Fixed blank or incorrectly sized widgets on non-One UI launchers and prevented artwork from stretching or cropping at unusual launcher dimensions.
- Fixed analytics imports that contain untracked follower removals while continuing to reject genuinely inconsistent histories.
- Restored analytics-import shortcuts and kept the import action available from the account menu.
- Fixed dashboard card touch feedback, chart interactions, and drawer avatar tint persistence.
- Fixed scheduling switcher expansion, composer token highlighting, floating chrome insets, and several light-theme notice/composer surface artifacts.
- Prevented the expanded About-page update control from being clipped on tablets, foldables, and other large-screen layouts.
- Debug builds can now move to beta or stable builds of the same base version, so testers are not stranded on older builds.

[1.1.0]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.1.0-beta.1...twidget-v1.1.0

## [1.1.0-beta.1] - 2026-07-13

First beta of Twidget 1.1, focused on scheduled publishing, richer analytics, release notices, and more reliable widgets across launchers.

### Added

- A complete scheduling workspace with calendar and agenda views, local reminder notifications, Postpone integration, drafts, account mapping, and recovery after reboot.
- A native One UI composer for single tweets and threads, including media attachments, camera capture, date and time selection, character limits, a dedicated Draft action, and publish checklists.
- Detailed X Analytics CSV imports covering followers, impressions, engagements, likes, bookmarks, shares, replies, reposts, profile visits, posts, video views, and media views.
- Import validation against trusted snapshots, honest gaps for unavailable data, diagnostic rejection messages, and blending of verified imports into dashboard cards and averages.
- Configurable analytics cards and range-aware insights surfaced directly on the dashboard.
- An in-app Notices feed backed by GitHub Releases, with prerelease labels, offline caching, unread indicators, changelog previews, and full in-app release notes.
- Automatic update checks when the app launches, respecting the selected stable or beta release channel.

### Changed

- Scheduling now uses native One UI calendar, card, switcher, pop-over, floating-toolbar, and composer patterns throughout.
- The composer header is shorter, with a plain Draft action beside the contained Save action.
- Analytics remain embedded in the dashboard; the redundant standalone Analytics page and drawer entry were removed.
- Notices are now a toolbar action with an orange unread dot; redundant drawer and About-page entries were removed.
- Home-screen widgets render to the exact launcher-provided size while preserving artwork proportions, including on non-One UI launchers.
- Private-account analytics now explain their limited availability instead of presenting incomplete data without context.
- GitHub release workflows now place these human-written notes before generated commit and pull-request links.

### Fixed

- Fixed blank or incorrectly sized widgets on non-One UI launchers and prevented artwork from stretching or cropping at unusual launcher dimensions.
- Fixed analytics imports that contain untracked follower removals while continuing to reject genuinely inconsistent histories.
- Restored analytics-import shortcuts and kept the import action available from the account menu.
- Fixed dashboard card touch feedback, chart interactions, and drawer avatar tint persistence.
- Fixed scheduling switcher expansion, composer token highlighting, floating chrome insets, and several light-theme notice/composer surface artifacts.

[1.1.0-beta.1]: https://github.com/thatjoshguy67/twidget/compare/twidget-v1.0.0-beta.1...twidget-v1.1.0-beta.1

## [1.0.0] - 2026-07-10

First public release of Twidget, an X/Twitter follower dashboard and Samsung One UI widget app. Rebuilt from the One UI blur widget demo into a follower tracker.

### Added

- Follower dashboard for followers, following, posts, likes, and recent post analytics, with local history and One UI metric charts.
- Four data sources with automatic fallback: direct FxTwitter, the shared bridge, a self-hosted bridge, and the official X API using your own credentials called directly from the device.
- Direct FxTwitter weekly analytics, so FxTwitter mode does not depend on the bridge for dashboard analytics or post media.
- Three-step One UI onboarding: app intro, X handle entry with the shared-history opt-in, and widget setup. X API credentials are configured in Advanced options instead.
- Home-screen widgets in compact strip, 2x1, square, and large sizes with tint, opacity, colour mode, logo, font, and per-widget account options.
- Samsung lock-screen and AOD widgets (1x1 and 2x1) with monotone rendering.
- Multiple tracked accounts with a default-account star selector and long-press delete; widgets pinned to a deleted account revert to the default.
- Background refresh on a configurable interval (15–240 minutes) via WorkManager, plus refresh-on-launch.
- Included the optional FxTwitter/Rettiwt `bridge/` Node service for self-hosting and pooled history.
- Bridge smoke tests and CI checks for security defaults, authentication, syntax, and dependency vulnerabilities.
- Deterministic unit tests for provider fallback, analytics filtering/pagination, history migration, metric provenance, official-X likes handling, encrypted credential envelopes, and update-channel version selection.
- Hidden debug menu, unlocked by tapping the version in About seven times: rerun onboarding, a dummy profile with an editable follower count for widget testing, and a log of bridge traffic.

### Changed

- Hardened the bridge with bounded rate-limit/cache state, expensive-route budgets, upstream concurrency limits, duplicate request coalescing, stale-cache fallback, optional token enforcement, security headers, and shorter HTTP timeouts.
- Limited pooled-history registration and stopped ordinary profile lookups from silently creating persistent accounts.
- Disabled Wayback amplification, client history uploads, public official-X proxying, and bridge OAuth by default; each now requires an explicit opt-in.
- Background refresh now includes every tracked account, not only the default and widget-pinned accounts.
- FxTwitter analytics now follows bounded pagination and labels capped or cyclic results as sampled instead of presenting a partial set as complete.
- API credentials and cached bearer tokens migrate from plaintext preferences to Android Keystore-backed AES-GCM storage.
- Split bridge configuration: the shared Twidget bridge is fixed and token-free, while a self-hosted URL and token live in their own Advanced options section and are used only when that source is selected.
- Sharing history is now the bridge opt-in for FxTwitter mode — with it off, the app talks to FxTwitter only, with no bridge fallback.
- Advanced options shows each source in its own section with a live status row and an info dialog behind an (i) button.
- Replaced unmanaged background threads with a bounded executor and lifecycle/request guards so saturated or stale work cannot leave the UI or widgets loading indefinitely.
- Added optional PostgreSQL history persistence plus Redis-backed shared limits, caches, registration budgets, and scheduled-job locks for multi-replica bridge deployments.
- Added bridge history retention/deletion controls, an operator-only deletion endpoint, and per-metric provenance through JSON and PostgreSQL storage.

### Fixed

- Prevented demo follower counts from appearing as real data after onboarding or when a cached profile is incomplete.
- Preserved legitimate no-change history days during migration and normalized bridge day timestamps across time zones.
- Fixed high-resolution profile-image query rewriting and avoided repeated compatibility-route waits after non-404 bridge failures.
- Prevented the official X provider from recording a false zero likes count when X omits that metric.
- Prevented unavailable historical metrics from becoming known zeroes, while preserving legitimate observed zero values.
- Removed the onboarding widget preview's hard-coded follower delta; unknown movement is no longer displayed as an invented gain.

[1.0.0]: https://github.com/thatjoshguy67/twidget/releases/tag/twidget-v1.0.0
