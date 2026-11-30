# Vendored: Android Liquid Glass (Backdrop)

This directory holds a verbatim copy of the `:backdrop` library from
[Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass), because ADR-004 puts
LiquidGlass in the product and the project vendors it rather than depending on an artifact.

| | |
| --- | --- |
| Upstream repository | https://github.com/Kyant0/AndroidLiquidGlass |
| Branch | `android` |
| Commit | `896a94a3ade1cc1a940b92365f942a34971fecda` |
| Commit subject | Bump to 1.0.6 |
| Commit date | 2026-02-14 |
| Library module | `:backdrop`, package `com.kyant.backdrop` |
| Licence | Apache License 2.0 (see `LICENSE` next to this file) |
| Vendored Kotlin files | 26 |
| Vendored Kotlin lines | 2306 |
| Landed at | `designsystem/src/main/java/com/kyant/backdrop/` |

## What was copied, and what was not

Copied: `backdrop/src/main/java/com/kyant/backdrop/**` (26 `.kt` files), byte for byte, and the
repository `LICENSE`.

Not copied, on purpose:

- `backdrop/src/main/AndroidManifest.xml` — it is an empty manifest, and `:designsystem` already has
  its own; a second one would only add a file that differs from upstream by accident.
- `catalog/` and `app/` — demo apps that consume the library, not the library.
- `gradle/`, `gradlew*`, `build.gradle.kts`, `settings.gradle.kts` — upstream builds with AGP 9
  (`compileSdk { version = release(36) }`) and publishes through the Vanniktech plugin. This project
  is on AGP 8.10.1, so the build wiring lives in `designsystem/build.gradle.kts` instead. The
  library gets one compiler flag from upstream (`-Xcontext-parameters`) and one dependency
  (`io.github.kyant0:shapes:1.2.0`, used only by `effects/Lens.kt`), both declared there.

**No source file was edited.** The only local difference from upstream inside the vendored tree is
the absence of the empty manifest.

## How to check that claim

```sh
git clone --branch android --single-branch https://github.com/Kyant0/AndroidLiquidGlass.git /tmp/lg
git -C /tmp/lg rev-parse HEAD          # must print 896a94a3ade1cc1a940b92365f942a34971fecda
cd /tmp/lg/backdrop/src/main/java && find com -name "*.kt" | sort | xargs sha256sum > /tmp/up.sha
cd <repo>/designsystem/src/main/java && find com -name "*.kt" | sort | xargs sha256sum > /tmp/ven.sha
diff /tmp/up.sha /tmp/ven.sha           # no output means every file matches
```

## Per-file sha256

```
3ae69a98d3a4fce81e57e64b284ed42ee6b41b0fd18f293644728df5a533c484
kyant/backdrop/Backdrop.kt
4e6c397023efd97debe49c0fcbebc1d841531d0dcee1be5cf628d750dfddc11a
kyant/backdrop/BackdropEffectScope.kt
724b9810fd4c37737eed17aef7d0ffadeedb5b4ecc1cd9521169de52025df3c7
kyant/backdrop/backdrops/Backdrop.kt
0d88198bcd204a794cb0f476ddc0fab17203948621e691212654dedf4f0e1f66
kyant/backdrop/backdrops/CanvasBackdrop.kt
1d9dee52a6568a562bec2a6ff9144debd6d816f5b886d6d7823621838230a0f1
kyant/backdrop/backdrops/CombinedBackdrop.kt
59b7a40f6c30eda542b7bcf806b56e2830c024dfae00893e78ceed95b19b8187
kyant/backdrop/backdrops/EmptyBackdrop.kt
2f1c428707e2158f3f048e1b0d4f74010980046368a5ecabc47f9775509d3745
kyant/backdrop/backdrops/LayerBackdrop.kt
33c1fee1a085ebe0697330b39acff976fbe726bffe070b063ba881e9c6205d62
kyant/backdrop/backdrops/LayerBackdropModifier.kt
c37d3157b0ec8cf0bf6fadba35ab25736f09c23ec0203bf887122ed94bb2cf96
kyant/backdrop/DrawBackdropModifier.kt
f5757852679846acf4a298b3036079bcb8b522f14a347e77fc35f27d167ede53
kyant/backdrop/effects/Blur.kt
b7092537cccc9fc69e1adbc379af0856b8cf07d7a1f1cbe828552bc8c8ba5f84
kyant/backdrop/effects/ColorFilter.kt
43d48e67946a578bb257828ec27aab705632628838969e8358a1a8087be846b1
kyant/backdrop/effects/Lens.kt
5fcfb7a68ad3f211ad9536e59d9e0a16de68aabb95343856508925bc0d2aed26
kyant/backdrop/effects/RenderEffect.kt
eaf687a1888783f2d93988a6298f0b544add4d8577dfdc0cfd10b85824ac483c
kyant/backdrop/highlight/Highlight.kt
06c7f83ef9a22a2301370ec54f0b6bccfa128e772ad78b4ee401ed045429f642
kyant/backdrop/highlight/HighlightModifier.kt
9b2371f996ec87e150c0fd1dd826894f603ef83216d1199db1e8ee9d09d6288d
kyant/backdrop/highlight/HighlightStyle.kt
884062199f9f4c0d16753b0ad186da0724bfac436cae9fedd93fea9430a6d030
kyant/backdrop/InverseLayerScope.kt
3f1179b3b458ffbf5141884b742a1e468f41eaa8f811f260d27b123c400661ae
kyant/backdrop/LayerRecorder.kt
49f442cf711034ba1431e5c6a26b23b2e5d1bc45d392781b986ff0eae4effbb2
kyant/backdrop/Outline.kt
1f19ff7ec4ff72221c39b4f49320c295b17e36522fb730584463dc12c5b770ec
kyant/backdrop/RuntimeShaderCache.kt
6495a99eb610ddb21c9e711f90ccb4dbaa6a738b9343235d0f6c418329fa8ccc
kyant/backdrop/Shaders.kt
c710c3e2728462c2f5241db7b61598a8df291d7fa5f4a84a5cf05cf5e9b37bfa
kyant/backdrop/shadow/InnerShadow.kt
24786f12ca8d437faed9485fe1d3c388c099c0db7c1c5ab06cdc1ecb8a84b6f5
kyant/backdrop/shadow/InnerShadowModifier.kt
26595a8f1719a65449a927566a7c97c746928d82f87c7669bd60233e0dd1f3ec
kyant/backdrop/shadow/Shadow.kt
5f2301374d5b5be5300e7f186d526c2860350a0112ef8c51e4023ded1981a254
kyant/backdrop/shadow/ShadowModifier.kt
fc7306e6c4a9397bf08377fd318ac133270185382bfcc57cfd8f8602107089ad
kyant/backdrop/ShapeProvider.kt
```
