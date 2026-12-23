# Changelog

> **Tags:**
> - 💥 Breaking Change
> - 🚀 New Feature
> - 🐛 Bug Fix
> - 👎 Deprecation
> - 📝 Documentation
> - 🏠 Internal
> - 💅 Polish

## [Unreleased]

### All connectors

### Comscore

### Conviva

* 🚀 Updated the Conviva SDK to 4.1.0.
* 🚀 Added reporting of the `LIVE_LATENCY` and `IS_AT_LIVE_EDGE` playback metrics for live streams.
* 🐛 Fixed an issue where the duration of a Google IMA pre-roll ad was reported to Conviva as the content length. ([#122](https://github.com/THEOplayer/android-connector/pull/122))
* 🐛 Fixed an issue where a playback failure during an ad was reported to Conviva with the ad duration as the content length. ([#122](https://github.com/THEOplayer/android-connector/pull/122))
* 🐛 Fixed an issue where ad breaks that failed before any ad started were reported to Conviva without an ad position, and failed OptiView Ads breaks were reported as Client Side. ([#121](https://github.com/THEOplayer/android-connector/pull/121))
* 🐛 Fixed an issue where a stream URL set with `setContentInfo` or in the connector's metadata was replaced by the player's source URL. ([#126](https://github.com/THEOplayer/android-connector/pull/126))
* 🐛 Fixed an issue where no bitrate was reported to Conviva for audio-only DASH streams or while the video track was disabled. ([#126](https://github.com/THEOplayer/android-connector/pull/126))
* 🐛 Fixed an issue where bitrate values reported to Conviva were truncated instead of rounded to the nearest kbps. ([#126](https://github.com/THEOplayer/android-connector/pull/126))
* 🐛 Fixed an issue where content metadata set right after setting a source, or in a source change listener added before the connector, was reported for the previous source and then discarded. ([#126](https://github.com/THEOplayer/android-connector/pull/126))
* 🐛 Fixed an issue where destroying one Conviva connector stopped Conviva reporting for all other players in the app. The Conviva SDK is now released only when the last connector is destroyed. ([#126](https://github.com/THEOplayer/android-connector/pull/126))

### MediaSession

### Nielsen

### Uplynk

### Yospace

## [11.2.0] (2026-11-18)

### Comscore

* 💥 Raised the minimum supported Android API level to 24 (Android 7.0), because the connector relies on the OptiView Player IMA integration, which requires API 24 since OptiView Player 11.11.0. ([#118](https://github.com/THEOplayer/android-connector/pull/118))

### Conviva

* 💥 Raised the minimum supported Android API level to 24 (Android 7.0), because the connector relies on the OptiView Player IMA integration, which requires API 24 since OptiView Player 11.11.0. ([#118](https://github.com/THEOplayer/android-connector/pull/118))
* 🐛 Fixed an issue where the pre-roll ad break of the Google IMA integration was counted in Conviva's Video Startup Time, because it was reported with a `podPosition` value the Conviva SDK did not accept. ([#116](https://github.com/THEOplayer/android-connector/pull/116))
* 🐛 Fixed an issue where ad breaks from the Google IMA integration were reported to Conviva only when the first ad started playing, so the time spent loading the ad creative was counted in Video Startup Time. The ad break is now reported as soon as the break begins. ([#119](https://github.com/THEOplayer/android-connector/pull/119))
* 🐛 Fixed an issue where Google IMA ad requests that failed before any ad started (for example an empty VAST or an unreachable ad tag) were reported to Conviva without a surrounding ad break, so they were not counted as failed ad attempts. ([#119](https://github.com/THEOplayer/android-connector/pull/119))

### Nielsen

* 💥 Raised the minimum supported Android API level to 24 (Android 7.0), because the connector relies on the OptiView Player IMA integration, which requires API 24 since OptiView Player 11.11.0. ([#118](https://github.com/THEOplayer/android-connector/pull/118))

## [11.1.3] (2026-08-28)

### Conviva

* 🐛 Fixed an issue where OptiView Ads ad breaks that failed before an ad became available were not reported as failed ad attempts. ([#108](https://github.com/THEOplayer/android-connector/pull/108))
* 🚀 Added reporting of ad-break position to Conviva. ([#108](https://github.com/THEOplayer/android-connector/pull/108))

### Yospace

* 📝 Clarified that the connector provides a Server-Side Ad Insertion (SSAI) integration. ([#93](https://github.com/THEOplayer/android-connector/pull/93))

## [11.1.2] (2026-07-07)

### All connectors

* 🐛 Fixed dependency compatibility with OptiView Player by reverting the Kotlin compiler to 2.2.10 and AndroidX Core to 1.17.0. ([#102](https://github.com/THEOplayer/android-connector/pull/102))

## [11.1.1] (2026-07-07)

### Comscore

* 🚀 Updated the Comscore SDK to 6.14.0. ([#98](https://github.com/THEOplayer/android-connector/pull/98))

### Conviva

* 🚀 Updated the Conviva SDK to 4.0.51. ([#98](https://github.com/THEOplayer/android-connector/pull/98))

### MediaSession

* 🐛 Fixed an issue where default playback actions no longer worked when no custom playback callback was set. ([#100](https://github.com/THEOplayer/android-connector/pull/100))

### Yospace

* 🐛 Fixed an issue where failing to load a non-linear ad image could crash the app. ([#90](https://github.com/THEOplayer/android-connector/pull/90))
* 🐛 Fixed an issue where stream-start event listeners were not removed correctly. ([#89](https://github.com/THEOplayer/android-connector/pull/89))
* 💥 Raised the minimum supported Yospace SDK version to 3.10.0 and updated session-property handling for newer SDK versions. ([#89](https://github.com/THEOplayer/android-connector/pull/89))

## [11.1.0] (2026-05-07)

### MediaSession

* 🐛 Fixed an issue where changes to `enabledPlaybackActions` were not applied to the media session's playback state. ([#74](https://github.com/THEOplayer/android-connector/pull/74))
* 🚀 Added an optional `PlaybackCallback` to intercept and override playback actions triggered by the media session. ([#74](https://github.com/THEOplayer/android-connector/pull/74))

## [11.0.1] (2026-04-16)

### All connectors

* 💥 Added support for OptiView Player 11, which is now the minimum supported OptiView Player version. ([#83](https://github.com/THEOplayer/android-connector/pull/83))

## [11.0.0] (2026-04-16)

### Conviva

* 🐛 Fixed an issue where ad bitrate was reported incorrectly. ([#80](https://github.com/THEOplayer/android-connector/pull/80))
* 🐛 Fixed an issue where ad event listeners were not removed when destroying the connector. ([#80](https://github.com/THEOplayer/android-connector/pull/80))

[Unreleased]: https://github.com/THEOplayer/android-connector/compare/11.2.0...HEAD
[11.2.0]: https://github.com/THEOplayer/android-connector/compare/11.1.3...11.2.0
[11.1.3]: https://github.com/THEOplayer/android-connector/compare/11.1.2...11.1.3
[11.1.2]: https://github.com/THEOplayer/android-connector/compare/11.1.1...11.1.2
[11.1.1]: https://github.com/THEOplayer/android-connector/compare/11.1.0...11.1.1
[11.1.0]: https://github.com/THEOplayer/android-connector/compare/11.0.1...11.1.0
[11.0.1]: https://github.com/THEOplayer/android-connector/compare/11.0.0...11.0.1
[11.0.0]: https://github.com/THEOplayer/android-connector/commits/11.0.0
