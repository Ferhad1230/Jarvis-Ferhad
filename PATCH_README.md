# patch.zip içindəkilər

Bu zip `app/src/main/java/com/jarvis/ui/...` yolu altında Jarvis-in Mark-2 HUD
görünüşünü (mark2.css / Mark2.tsx) Kotlin + Jetpack Compose ilə təkrarlayan bir
UI dəsti daşıyır.

## Fərziyyələr (lazım olsa dəyişin)
- Paket adı: `com.jarvis.ui`. Əsl layihənizin paketi fərqlidirsə, bütün
  fayllarda `com.jarvis.ui` sətrini öz paketinizlə əvəz edin (find & replace).
- Modul yolu: `app/src/main/java/...`. Modulunuzun adı `app`-dan fərqlidirsə
  (məs. `mobile`), extract olunandan sonra qovluğu uyğun yerə köçürün.
- `MainActivity.kt` nümunədir — öz mövcud Activity-nizlə birləşdirin, ya da
  bunu ayrıca test ekranı kimi saxlayın.

## Lazım olan Gradle asılılıqları
`app/build.gradle(.kts)`-də bunların olduğundan əmin olun (adətən Compose
layihələrində onsuz da var):

```kotlin
dependencies {
    implementation("androidx.compose.material3:material3:1.2.0")
    implementation("androidx.activity:activity-compose:1.9.0")
}
```

İkonlar (`HudIcons.kt`) Canvas üzərində əl ilə çəkilib — `material-icons-extended`
asılılığına **ehtiyac yoxdur**.

## Fayllar
- `theme/HudColors.kt` — mark2.css-dəki rəng palitrası
- `components/CutCornerShape.kt` — "kəsik künc" panel forması (clip-path qarşılığı)
- `components/HudPanel.kt` — status paneli (notch + başlıq + meta)
- `components/ScanlineOverlay.kt` — holoqram skan-xətti animasiyası
- `components/HudButton.kt` — fırlanan halqalı dairəvi HUD düyməsi
- `components/HudIcons.kt` — mic/göz/göndər/söndür ikonları (əlavə asılılıqsız)
- `components/RadialGauge.kt` — CPU/RAM tipli radial göstərici
- `components/DigitalClock.kt` — parlaq rəqəmsal saat
- `screens/Mark2HudScreen.kt` — tam ekran tərtibatı (nümunə datalarla)
- `MainActivity.kt` — istifadə nümunəsi

## Şrift
CSS-də `Rajdhani` şrifti istifadə olunur. Hazırda `FontFamily.Monospace`
qoyulub. Eyni görünüşü istəsəniz: Rajdhani `.ttf`-i `res/font/`-a əlavə edin,
`FontFamily(Font(R.font.rajdhani))` yaradıb `DigitalClock.kt` və
`HudPanel.kt`/`Mark2HudScreen.kt`-də istifadə edin.
