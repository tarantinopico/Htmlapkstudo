# HTML APK Studio

Offline nativní Android aplikace (Kotlin + Jetpack Compose + Material Design 3, jeden modul `:app`, jedna `MainActivity`, `minSdk = 30`, `targetSdk = 36`), která umí přímo v telefonu **bez internetu, serveru, účtu, Firebase, NDK, rootu nebo Termuxu** vytvářet, podepisovat (`v1/v2/v3`), ověřovat a exportovat samostatná instalovatelná APK ze statických HTML/CSS/JS projektů.

Projekt je připraven pro **plně automatické sestavení přes GitHub Actions** ihned po exportu z Google AI Studio — bez nutnosti instalovat Android Studio nebo mít po ruce vývojářský počítač.

---

## 1. Export z Google AI Studio do GitHubu a stažení APK

### Postup krok za krokem
1. **Export projektu z Google AI Studio**:
   - Exportujte projekt jako ZIP archiv (nebo jej propojte přímo s GitHubem, pokud je volba dostupná).
2. **Vytvoření repozitáře na GitHubu**:
   - Na [github.com](https://github.com) vytvořte nový repozitář (veřejný nebo soukromý).
   - Nahrajte do něj **všechny** soubory projektu včetně skryté složky **`.github/workflows/`** a souborů `gradlew`, `gradlew.bat`, `gradle/wrapper/*` (pokud nahráváte přes webové rozhraní GitHubu, přetáhněte rozbalený obsah složky nebo použijte `git push`, aby se skrytá složka `.github` nevynechala).
   - Výchozí větev pojmenujte **`main`** nebo **`master`** (workflow reaguje na obě).
3. **Automatické spuštění workflow `Build HTML APK Studio`**:
   - Ihned po `push` do větve `main` / `master` (případně při `pull_request` nebo ručně přes záložku **Actions -> Build HTML APK Studio -> Run workflow**) se spustí dva joby:
     1. **`build-and-verify`**: ověří Gradle Wrapper (`9.3.1`), připraví JDK `21`, Android SDK (`platforms;android-36.1`, `platforms;android-36`, `build-tools;36.0.0`), sestaví samostatné univerzální APK (`:app:assembleDebug`), zkontroluje jeho nenulovou velikost, spustí `:app:testDebugUnitTest` (který má navíc deklarovanou Gradle závislost na `:app:assembleDebug`), spustí `:app:lintDebug`, ověří výsledek pomocí `zipalign -c -P 16 4`, `apksigner verify --min-sdk-version 30` a `aapt2 dump badging`, a při nastavení volitelných Secrets sestaví i podepsaný Release APK. Diagnostické artefakty (reporty testů, Lint, výstupy `apksigner`/`aapt2`/`zipalign` a Gradle problems report) se nahrávají vždy (`if: always()`).
     2. **`emulator-e2e`**: spustí Android 14 (API 34) emulátor, provede celou instrumentační sadu (`connectedDebugAndroidTest`), vytáhne vygenerované APK soubory ze Studia (`alpha-v1`, `alpha-v2`, `beta-v1`, `remote-url`), ověří je nástroji `zipalign -c -P 16 4`/`apksigner`/`aapt2`, nainstaluje je vedle sebe, prověří aktualizaci `alpha-v1 -> alpha-v2` se zachováním dat, odinstaluje Studio a ověří, že samostatné APK nadále běží, a nakonec vypne Wi-Fi/data v emulátoru a ověří čistě offline build. Při jakémkoli výsledku uloží logcat, test reporty a auditní výstupy.
4. **Kde stáhnout hotový APK soubor**:
   - Otevřete na GitHubu záložku **Actions**, klikněte na dokončený běh **Build HTML APK Studio**.
   - V dolní části stránky v sekci **Artifacts** stáhněte archiv **`HTML-APK-Studio`** (obsahuje `HTML-APK-Studio.apk` a kontrolní součet `HTML-APK-Studio.apk.sha256`).
   - Pokud jste navíc nastavili podpisové Secrets a vytvořili Git tag `v*` (viz kapitola 3), najdete hotové podepsané APK přímo v sekci **Releases** jako **`HTML-APK-Studio-<tag>.apk`**.

---

## 2. Instalace APK do telefonu (Android 11+)

1. Rozbalte stažený archiv **`HTML-APK-Studio.zip`** v telefonu a klepněte na **`HTML-APK-Studio.apk`**.
2. Pokud Android zobrazí dotaz na zabezpečení, povolte v **Nastavení -> Instalovat neznámé aplikace** instalaci pro aplikaci, ze které soubor otevíráte (např. *Soubory* nebo prohlížeč).
3. U sestavení podepsaného vývojovým (`debug`) certifikátem může systém Android / Google Play Protect zobrazit upozornění na neznámého vývojáře — potvrďte **Přesto nainstalovat** (případně *Další podrobnosti -> Přesto nainstalovat*). Pro čisté produkční distribuce bez debug varování použijte vlastní release klíč (kapitola 3).
4. Spusťte **HTML APK Studio**. Všechny generátorové funkce včetně offline vytváření, podepisování a instalace výsledných APK fungují přímo v telefonu bez internetu.

---

## 3. Trvalý podpisový klíč a vydávání verzí (`release-apk.yml`)

Vývojový podpis (`debug.keystore`) je ideální pro testování v CI a na vlastním zařízení, ale pokud chcete aplikaci aktualizovat dlouhodobě bez ztráty dat nebo ji distribuovat mimo testy, nastavte v GitHub repozitáři vlastní trvalý release keystore:

### Vytvoření klíče a převod do Base64 (jednorázově)
```bash
keytool -genkeypair -v \
  -keystore studio-release.jks \
  -storetype PKCS12 \
  -alias upload \
  -keyalg RSA -keysize 2048 \
  -validity 10000 \
  -dname "CN=HTML APK Studio, O=YourTeam, C=CZ"

base64 -w 0 studio-release.jks
```

### Nastavení GitHub Secrets
V repozitáři otevřete **Settings -> Secrets and variables -> Actions -> New repository secret** a přidejte tyto 4 proměnné:

| Název Secretu | Popis |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Obsah `.jks` souboru zakódovaný v Base64 (`base64 -w 0 ...`). |
| `ANDROID_KEYSTORE_PASSWORD` | Heslo ke keystore souboru. |
| `ANDROID_KEY_ALIAS` | Alias klíče uvnitř keystore (workflow automaticky přemapuje libovolný alias na interní alias `upload`, aniž by měnil `app/build.gradle.kts`). |
| `ANDROID_KEY_PASSWORD` | Heslo k privátnímu klíči. |

### Spuštění vydání nové verze
- Jakmile jsou tyto 4 Secrets nastavené:
  - Každý běžný build (`build-apk.yml`) navíc vytvoří i artefakt **`HTML-APK-Studio-release`**.
  - Vytvoření a nahrání tagu začínajícího na `v` (např. `git tag v1.0.0 && git push origin v1.0.0` nebo vytvoření tagu v UI GitHubu) automaticky spustí workflow **`Release Signed APK`** (`.github/workflows/release-apk.yml`), které sestaví podepsané release APK, ověří podpis přes `zipalign` + `apksigner`, vygeneruje `.sha256` a zveřejní **GitHub Release**.

---

## 4. Aktualizace aplikace bez ztráty dat

Stejná pravidla platí jak pro samotné **HTML APK Studio**, tak pro **samostatné APK vytvořené uvnitř Studia**:

1. **Zachovejte stejný `packageName` (`applicationId`)**: např. `com.vasefirma.mojeapp`.
2. **Zachovejte stejný podpisový klíč**:
   - Pro Studio používejte stále tentýž release keystore (nebo vždy stejný `debug.keystore` při debug sestaveních).
   - Pro HTML projekty ve Studiu si svůj podpisový klíč v *Trezoru klíčů* zálohujte pomocí heslem chráněného exportu **`.studiokey`** (`PBKDF2WithHmacSHA256` + `AES-GCM`), abyste jej mohli obnovit i na novém telefonu.
3. **Zvyšte `versionCode`** (např. z `1` na `2`) a volitelně `versionName`.
4. Android při instalaci provede čistou aktualizaci na místě a **zachová veškerá uložená data aplikace** (`localStorage`, `IndexedDB`, `AndroidBridge.preferences`, interní soubory projektu). Pokud se certifikáty neshodují, Android instalaci bezpečně odmítne a Studio na nesoulad předem upozorní.

---

## 5. Architektura a bezpečnost

### Striktní oddělení režimů (`Studio` vs. `Runtime`)
- **Režim Studio** (výchozí stav bez `assets/runtime_config.json`):
  - Správa projektů, integrovaný editor kódu (`JetBrains Mono`, zvýrazňování syntaxe, Undo/Redo, vyhledávání/nahrazení, autosave), konfigurátor identity a adaptivní ikony, izolovaný sandbox náhled, offline APK builder, trezor podpisových klíčů (`KeyVaultManager`) a kompletní dokumentace SDK.
- **Režim Runtime** (aktivuje se výhradně neměnným `assets/runtime_config.json` vloženým při sestavení výsledného APK):
  - `MainActivity` vyhodnotí `RuntimeConfigLoader.resolveBootstrapMode(applicationContext)` ještě před inicializací jakéhokoli stavu Studia.
  - Při poškození nebo porušení invariantů `runtime_config.json` (např. `sourceMode = "url"` při `bridgeEnabled = true`, neplatný `packageName`, `..` v entrypointu) aplikace provede **fail-closed** a **nikdy nepřepne do režimu Studio**.
  - Samostatná Runtime APK zobrazuje pouze `WebView` přes dostupnou plochu se skutečnými systémovými lištami Androidu a správnými `WindowInsets` (včetně IME klávesnice), bez lišt Studia, reklam či přístupu k trezoru klíčů.

### Offline APK Builder Engine (`com.example.builder`)
1. **`TemplatePreflight`**: kontroluje `applicationInfo.sourceDir`. Detekuje případnou split instalaci (App Bundle), neúplný základní split odmítne a umožní import + ověření univerzálního standalone APK ze stejného buildu.
2. **`AxmlEditor`**: čistě kotlinovský binární parser/rewriter `AndroidManifest.xml` (UTF-8 i UTF-16LE `ResXMLTree`, `RES_XML_RESOURCE_MAP_TYPE`). Plně kvalifikuje třídy aktivit/providerů před přepisem `package`, nastaví `label`, `versionCode`, `versionName`, `screenOrientation`, `usesCleartextTraffic`, odděleně přepíše autority všech providerů (`${targetPackage}.fileprovider` i `${targetPackage}.androidx-startup`) i balíčkem vázaná oprávnění (`${targetPackage}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`), nastaví `debuggable="false"`, ponechá pouze povolená oprávnění a spolehlivě odstraní `android.permission.REQUEST_INSTALL_PACKAGES`.
3. **`IconGenerator`**: generuje adaptivní ikony (`ic_launcher_bg_bitmap.png`, `ic_launcher_fg_bitmap.png`) i legacy čtvercové/kruhové mipmap PNG (5 presetů + vlastní obrázek přes bezoprávňový Android Photo Picker).
4. **`ApkZipAligner`**: deterministický ZIP writer odstraňující staré `META-INF/*.SF/.RSA/.MF` podpisy i dokumentaci Studia (`assets/studio_docs/`), s `4B` zarovnáním nekomprimovaných entries (`resources.arsc`, média) a `16384B` (`16 KB`) zarovnáním nativních `.so` knihoven pro Android 15/16.
5. **`ApkSigningManager` & `KeyVaultManager`**: generuje `RSA_2048` a `ECDSA_P256` PKCS12 klíče přes BouncyCastle, chrání je v `noBackupFilesDir/keystore_vault/` (`AndroidKeyStore` AES-GCM wrapping) a podepisuje výsledná APK pomocí Google `apksig` (`KeyConfig.Jca`, `v1 + v2 + v3`).

### Android Bridge SDK `1.0.0` (`com.example.bridge`)
- Normativní specifikace: `app/src/main/assets/studio_docs/03_ANDROID_BRIDGE_SDK.md`
- Odvozené veřejné artefakty: `app/src/main/assets/bridge/android-bridge.js` a `android-bridge.d.ts`
- Transport výhradně přes `WebViewCompat.addWebMessageListener` se zamčenou kontrolou `isMainFrame && sourceOrigin == "https://appassets.androidplatform.net"`.
- Vzdálený režim `REMOTE_URL` má Bridge natvrdo vypnutý a povoluje jen `https:` (nebo `http:` jen při výslovném povolení cleartext traffic), blokuje `file:`, `content:`, `javascript:`, `data:`.
- Nativní autorizace všech 13 modulů (`files`, `permissions`, `haptics`, `clipboard`, `http`, `device`, `systemUI`, `app`, `share`, `preferences`, `dialog`, `screen`, `events`) v `BridgeDispatcher`.
- `files`: ochrana proti symlinkům, úniku mimo povolené kořeny (`..`), Zip Slip, Zip Bomb, znepřístupnění interních dat Studia (`keystore_vault`, `studio_store`), ochrana proti smazání zdrojového souboru při `overwrite` do stejné cesty, blokování přímého spuštění `.html`/`.htm`/`.svg`/`.apk` přes content URL a potvrzovací dialogy před nevratným smazáním.
- `http`: povinný allowlist hostů (včetně validace cíle přesměrování), výchozí zákaz cleartext HTTP a SSRF ochrana proti loopback, RFC1918, CGNAT, link-local i IPv6 ULA (`fc00::/7`) adresám bez výslovného opt-in.

---

## 6. Řešení nejčastějších problémů

- **Workflow se na GitHubu vůbec nespustilo**:
  - Zkontrolujte, že v kořenu repozitáře na GitHubu existuje složka `.github/workflows/build-apk.yml` (při nahrávání přes prohlížeč se skryté složky začínající tečkou někdy nevyberou).
  - Zkontrolujte, že jste nahráli soubory na větev `main` nebo `master`.
- **Release workflow selhalo na chybějícím Secretu**:
  - Pro spuštění `release-apk.yml` (tag `v*`) musí být nastaveny **všechny čtyři** Secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`).
- **Instalace aktualizace na telefonu skončila chybou „Aplikace nebyla nainstalována / Balíček je v konfliktu“**:
  - Nové APK bylo podepsáno jiným certifikátem než nainstalovaná verze, nebo nemá vyšší `versionCode`. Pro zachování dat musíte použít stejný keystore a zvýšit `versionCode`.
- **Studio hlásí `SPLIT APK` na telefonu**:
  - Aplikace byla do telefonu nainstalována jako rozdělený App Bundle bez kompletního základního APK. Použijte kompletní univerzální APK z GitHub Actions artefaktu **`HTML-APK-Studio`**, nebo jej importujte přímo na kartě *APK Builder -> Importovat univerzální šablonu (.apk)*.

---

## 7. Matice ověření (`PASS` / `FAIL` / `NEPROVEDENO`)

Níže je poctivý přehled toho, co bylo skutečně ověřeno v lokálním prostředí Google AI Studio a co se automaticky provede až na běžícím emulátoru v GitHub Actions nebo ručně na fyzickém telefonu:

| Kontrola / Test | Stav | Důkaz / Poznámka |
| --- | --- | --- |
| Čisté sestavení Debug APK (`./gradlew clean :app:assembleDebug`) | **PASS** | `app/build/outputs/apk/debug/app-debug.apk` sestaveno z čistého stavu bez Firebase/Google Services/Secrets pluginů. |
| Jednotkové testy z čistého stavu i samostatně (`:app:testDebugUnitTest --rerun-tasks`) | **PASS** | **9 / 9 testů prošlo (0 selhání, 0 přeskočeno)** (`ApkBuilderPocUnitTest`: 2, `BridgeAndBuilderUnitTest`: 6, `ExampleUnitTest`: 1); automatická Gradle závislost `:app:testDebugUnitTest -> :app:assembleDebug` + deterministický vstup `-Dstudio.template.apk.path`. |
| Statická kontrola Android Lint (`./gradlew :app:lintDebug`) | **PASS** | **0 chyb**, 80 varování; všechny nahlášené deprecation warnings (`SignerConfig.Builder`, `databaseEnabled`, `Icons.Rounded.MenuBook`) opraveny. |
| Externí kontrola `app-debug.apk` (`zipalign -c -P 16 4`, `apksigner verify --min-sdk-version 30`, `aapt2 dump badging`) | **PASS** | Ověřeno proti Android SDK Build Tools `36.0.0`; `package='com.aistudio.htmlapkstudio.vkmqrx'`, `minSdkVersion='30'`, `targetSdkVersion='36'`, `testOnly` nenastaveno, podpis v2 platný, `.so` knihovny zarovnány na 16 KB stránky. |
| Kompilace a zabalení instrumentační sady (`./gradlew :app:assembleDebugAndroidTest`) | **PASS** | `ExampleInstrumentedTest` i `StudioEndToEndInstrumentedTest` bez chyb zkompilovány a zabaleny do `app-debug-androidTest.apk`. |
| Skutečné spuštění `connectedDebugAndroidTest` a instalace vygenerovaných APK na emulátoru (včetně běhu `apksig`/BouncyCastle na Android ART, Bridge JS↔Kotlin, Alpha/Beta side-by-side, upgrade `v1 -> v2`, běh po odinstalaci Studia, offline režim) | **NEPROVEDENO (lokálně)** | Container Google AI Studio nemá `adb` ani Android Emulator. Tento krok se spustí automaticky po nahrání do GitHubu v jobu `emulator-e2e` (`.github/workflows/build-apk.yml`). |
| Ruční testy fyzického hardwaru (haptika vibrátoru, reálná SD/USB karta přes SAF, `MANAGE_EXTERNAL_STORAGE` na reálném telefonu, fyzická gesto/3-tlačítková navigace) | **NEPROVEDENO** | Vyžaduje fyzický telefon Android 11+ (viz postup v kapitole 2 a 4). |

---

## 8. Lokální příkazy pro vývojáře (volitelné)

Projekt nevyžaduje žádné API klíče, `.env`, Firebase ani ruční `local.properties` (`ANDROID_SDK_ROOT` stačí z prostředí):

```bash
./gradlew :app:testDebugUnitTest --no-daemon --console=plain
./gradlew :app:lintDebug --no-daemon --console=plain
./gradlew :app:assembleDebug --no-daemon --console=plain
./gradlew :app:assembleDebugAndroidTest --no-daemon --console=plain
```
