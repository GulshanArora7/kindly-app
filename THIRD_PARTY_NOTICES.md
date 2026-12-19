# Third-party notices

Kindly itself is licensed under the GNU Affero General Public License v3.0 (see `LICENSE`). It
includes, or downloads at your request, work by other people under their own licences. This
file lists them. The licence texts referred to are in the `licenses/` folder.

If you spot something missing or wrong here, please open an issue.

## Included in the app

| What | Used for | From | Licence |
|---|---|---|---|
| ONNX Runtime 1.19.2 | Running the keyword, speech and voice models on the phone | Microsoft, https://github.com/microsoft/onnxruntime | MIT (`licenses/MIT-ONNX-Runtime.txt`) |
| AndroidX libraries: Core, Activity, Lifecycle, Fragment, Biometric | Android building blocks | The Android Open Source Project, https://developer.android.com/jetpack/androidx | Apache License 2.0 (`licenses/Apache-2.0.txt`) |
| Jetpack Compose: UI, Foundation, Material 3, Material Icons | The app's screens | The Android Open Source Project, https://developer.android.com/jetpack/compose | Apache License 2.0 |
| Kotlin standard library | The language the app is written in | JetBrains, https://github.com/JetBrains/kotlin | Apache License 2.0 |
| kotlinx.coroutines 1.9.0 | Running work in the background | JetBrains, https://github.com/Kotlin/kotlinx.coroutines | Apache License 2.0 |
| OkHttp 4.12.0 and Okio | Fetching web pages for Web answers, connecting only to an address that was checked | Square, https://github.com/square/okhttp | Apache License 2.0 |
| jsoup 1.18.3 | Reading the text of a web page for Web answers | Jonathan Hedley and contributors, https://jsoup.org | MIT (the licence text is at https://jsoup.org/license) |
| Keyword model `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (in `app/src/main/assets/wake`) | Hearing the name "Kindly" | The k2-fsa project, https://github.com/k2-fsa/sherpa-onnx | Apache License 2.0 |
| Unbounded typeface | Headings | The Unbounded Project Authors, https://github.com/googlefonts/unbounded | SIL Open Font License 1.1 (`licenses/Unbounded-OFL.txt`) |
| Manrope typeface | Reading text | The Manrope Project Authors, https://github.com/googlefonts/manrope | SIL Open Font License 1.1 (`licenses/Manrope-OFL.txt`) |

## Downloaded only if you choose the feature

These are not in the app. Kindly fetches them from their publisher when you switch the feature
on, checks each file against a pinned SHA-256, and keeps them on your phone. You can remove them
under Settings → Voice and speech → Storage.

| What | Used for | From | Licence |
|---|---|---|---|
| Speaker model (WeSpeaker ResNet34) | "Only respond to my voice" | The WeSpeaker project, https://github.com/wenet-e2e/wespeaker; the file is published by the k2-fsa project | As published by the WeSpeaker project; see its repository for the terms of the model |

## Used only to build and test

These help build and test Kindly and are not part of the installed app.

| What | From | Licence |
|---|---|---|
| Gradle and the Android Gradle Plugin | Gradle Inc.; The Android Open Source Project | Apache License 2.0 |
| JUnit 4 | https://github.com/junit-team/junit4 | Eclipse Public License 1.0 |
| Robolectric | https://github.com/robolectric/robolectric | MIT |
| Roborazzi | https://github.com/takahirom/roborazzi | Apache License 2.0 |
| JSON-java (org.json) | https://github.com/stleary/JSON-java | Public domain |
| kotlinx-coroutines-test, Compose UI test | JetBrains; The Android Open Source Project | Apache License 2.0 |

## Services you choose to connect

Kindly talks to the AI model provider and, optionally, the transcription service that you
configure with your own key. Those are services, not software included here, and your use of
them is governed by your agreement with each provider.
