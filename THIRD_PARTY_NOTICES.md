# Third-party notices

The [MIT license](LICENSE) covers this project's original code and documentation. Dependencies retain their own terms. The source tree includes the Gradle Wrapper. Gradle resolves the Android libraries and test tools during the build. No compiled Android application or external poster collection is distributed here.

| Component | Version used | License |
| --- | --- | --- |
| [AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) Activity Compose, Lifecycle, Room | 1.9.2, 2.8.5, 2.6.1 | Apache-2.0 |
| [Jetpack Compose](https://developer.android.com/jetpack/compose/bom) Foundation, Material 3 and Compose for TV | BOM 2024.09.00, TV Foundation 1.0.0-alpha11, TV Material 1.0.0 | Apache-2.0 |
| [AndroidX Media3](https://github.com/androidx/media/blob/release/LICENSE) ExoPlayer, HLS, UI and OkHttp data source | 1.4.1 | Apache-2.0 |
| [Kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) and [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) | 1.9.24, 1.8.1 | Apache-2.0 |
| [OkHttp](https://github.com/square/okhttp/blob/master/LICENSE.txt) | 4.12.0 | Apache-2.0 |
| [Coil](https://github.com/coil-kt/coil/blob/2.7.0/LICENSE.txt) | 2.7.0 | Apache-2.0 |
| [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd/blob/nanohttpd-project-2.3.1/LICENSE.md) | 2.3.1 | [BSD-3-Clause, including the original notice](licenses/NanoHTTPD-BSD-3-Clause.txt) |
| [ZXing core](https://github.com/zxing/zxing/blob/master/LICENSE) | 3.5.3 | Apache-2.0 |
| [Gson](https://github.com/google/gson/blob/main/LICENSE) | 2.11.0 | Apache-2.0 |
| [Gradle Wrapper](https://github.com/gradle/gradle/blob/v8.7.0/LICENSE) | 8.7 | Apache-2.0 |
| [Android Gradle Plugin](https://developer.android.com/build/releases/gradle-plugin), Compose compiler and [KSP](https://github.com/google/ksp/blob/main/LICENSE) | 8.5.2, 1.5.14, 1.9.24-1.0.20 | Apache-2.0 |
| [JUnit](https://github.com/junit-team/junit4/blob/main/LICENSE-junit.txt) (tests) | 4.13.2 | EPL-1.0 |

The [Apache License 2.0](licenses/Apache-2.0.txt) is also included in the wrapper JAR. The [Gradle 8.7 distribution](https://gradle.org/releases/) includes its own `NOTICE` file. Use `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` to inspect transitive dependencies before distributing binaries. Preserve all applicable copyright and license notices.

The three bundled backgrounds are generated artwork. The supplied tile artwork in v1.1.0 comprises three gradient launcher tiles with raised white icons and a layered blue folder tile. Runtime artwork from third-party services remains subject to their providers' terms. Sony, BRAVIA, Apple TV, Quark and TMDB are used for identification. This product uses the TMDB API when configured but is not endorsed or certified by TMDB.
